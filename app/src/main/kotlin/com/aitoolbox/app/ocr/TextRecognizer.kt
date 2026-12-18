package com.aitoolbox.app.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/** Một ký tự CTC kèm vị trí ngang (pixel của ảnh đưa vào recognize). */
class RecChar(val ch: String, val x0: Float, val x1: Float, val p: Float)

class RecResult(val chars: List<RecChar>, val score: Float) {
    val text: String get() = chars.joinToString("") { it.ch }
}

/** PP-OCR CRNN/SVTR + CTC: dòng chữ -> chuỗi ký tự có vị trí để chia từ. */
class TextRecognizer(dir: File, threads: Int) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(File(dir, "rec.onnx").absolutePath, OrtUtil.options(threads))
    private val inName: String = session.inputNames.first()
    private val imgH: Int
    private val staticW: Int
    private val dict: List<String>

    init {
        val shape = (session.inputInfo[inName]!!.info as TensorInfo).shape
        imgH = if (shape.size == 4 && shape[2] > 0) shape[2].toInt() else 48
        staticW = if (shape.size == 4 && shape[3] > 0) shape[3].toInt() else 0
        val lines = File(dir, "dict.txt").readLines(Charsets.UTF_8).toMutableList()
        if (lines.isNotEmpty() && lines[0].startsWith("\uFEFF")) lines[0] = lines[0].substring(1)
        dict = lines
    }

    // Lớp 0 = blank, 1..N = dict, lớp sau cùng = dấu cách.
    private fun charAt(idx: Int): String = when {
        idx <= 0 -> ""
        idx <= dict.size -> dict[idx - 1]
        else -> " "
    }

    fun recognize(crop: Bitmap): RecResult {
        val cw = crop.width
        val chh = crop.height
        if (cw < 2 || chh < 2) return RecResult(emptyList(), 0f)
        var newW = Math.ceil((imgH * cw.toDouble() / chh)).toInt().coerceAtLeast(8)
        val maxW = if (staticW > 0) staticW else 3200
        if (newW > maxW) newW = maxW
        val padW = if (staticW > 0) staticW else max(320, newW)

        val scaled = Bitmap.createScaledBitmap(crop, newW, imgH, true)
        val px = IntArray(newW * imgH)
        scaled.getPixels(px, 0, newW, 0, 0, newW, imgH)
        if (scaled !== crop) scaled.recycle()

        val plane = imgH * padW
        val data = FloatArray(3 * plane)      // phần đệm bên phải = 0
        for (y in 0 until imgH) for (x in 0 until newW) {
            val c = px[y * newW + x]
            val i = y * padW + x
            data[i] = ((c and 255) / 255f - 0.5f) / 0.5f
            data[plane + i] = (((c shr 8) and 255) / 255f - 0.5f) / 0.5f
            data[2 * plane + i] = (((c shr 16) and 255) / 255f - 0.5f) / 0.5f
        }

        val chars = ArrayList<RecChar>()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, imgH.toLong(), padW.toLong())).use { input ->
            session.run(mapOf(inName to input)).use { res ->
                val out = res.get(0) as OnnxTensor
                val shape = out.info.shape
                val steps = shape[shape.size - 2].toInt()
                val classes = shape[shape.size - 1].toInt()
                if (classes <= 1 || steps <= 0) return RecResult(emptyList(), 0f)
                val fb = out.floatBuffer
                val stepPx = padW.toFloat() / steps * (cw.toFloat() / newW)
                var isProb = true
                var prev = 0
                for (t in 0 until steps) {
                    val base = t * classes
                    var best = 0
                    var bv = fb.get(base)
                    var sum = bv
                    for (c in 1 until classes) {
                        val v = fb.get(base + c)
                        sum += v
                        if (v > bv) { bv = v; best = c }
                    }
                    if (t == 0) isProb = abs(sum - 1f) < 0.05f && bv in 0f..1.0001f
                    if (best != 0) {
                        val p = if (isProb) bv else {
                            var se = 0.0
                            for (c in 0 until classes) se += exp((fb.get(base + c) - bv).toDouble())
                            (1.0 / se).toFloat()
                        }
                        if (best != prev) {
                            chars += RecChar(charAt(best), t * stepPx, (t + 1) * stepPx, p)
                        } else if (chars.isNotEmpty()) {
                            val last = chars[chars.size - 1]
                            chars[chars.size - 1] = RecChar(last.ch, last.x0, (t + 1) * stepPx, max(last.p, p))
                        }
                    }
                    prev = best
                }
            }
        }
        val real = chars.filter { it.ch.isNotBlank() }
        val score = if (real.isEmpty()) 0f else real.map { it.p }.average().toFloat()
        return RecResult(chars, score)
    }

    override fun close() { runCatching { session.close() } }
}
