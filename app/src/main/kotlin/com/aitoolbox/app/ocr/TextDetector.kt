package com.aitoolbox.app.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.RectF
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * PP-OCR DB (PP-OCRv6 det): ảnh -> bản đồ xác suất chữ -> các hộp chữ.
 * Hậu xử lý gọn: ngưỡng nhị phân, nhóm vùng liên thông, nới hộp (unclip) theo công thức DB.
 */
class TextDetector(dir: File, threads: Int) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(File(dir, "det.onnx").absolutePath, OrtUtil.options(threads))
    private val inName: String = session.inputNames.first()

    fun detect(
        src: Bitmap, maxSide: Int,
        thresh: Float = 0.3f, boxThresh: Float = 0.5f, unclip: Float = 1.5f,
    ): List<RectF> {
        val w = src.width
        val h = src.height
        if (w < 8 || h < 8) return emptyList()
        val longS = max(w, h)
        val shortS = min(w, h)
        var scale = 1f
        if (shortS < 64) scale = 64f / shortS                       // dải chữ mỏng: phóng lên cho dễ thấy
        val cap = if (shortS < 64) maxSide * 2 else maxSide
        if (longS * scale > cap) scale = cap.toFloat() / longS
        val tw = max(32, (w * scale / 32f).roundToInt() * 32)
        val th = max(32, (h * scale / 32f).roundToInt() * 32)

        val bmp = if (tw == w && th == h) src else Bitmap.createScaledBitmap(src, tw, th, true)
        val px = IntArray(tw * th)
        bmp.getPixels(px, 0, tw, 0, 0, tw, th)
        if (bmp !== src) bmp.recycle()

        val plane = tw * th
        val data = FloatArray(3 * plane)
        // PaddleOCR đọc ảnh BGR rồi chuẩn hoá mean/std: kênh 0 = B.
        for (i in 0 until plane) {
            val c = px[i]
            data[i] = ((c and 255) / 255f - 0.485f) / 0.229f
            data[plane + i] = (((c shr 8) and 255) / 255f - 0.456f) / 0.224f
            data[2 * plane + i] = (((c shr 16) and 255) / 255f - 0.406f) / 0.225f
        }

        val prob: FloatArray
        val ow: Int
        val oh: Int
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, th.toLong(), tw.toLong())).use { input ->
            session.run(mapOf(inName to input)).use { res ->
                val out = res.get(0) as OnnxTensor
                val shape = out.info.shape
                oh = shape[shape.size - 2].toInt()
                ow = shape[shape.size - 1].toInt()
                val fb = out.floatBuffer
                prob = FloatArray(oh * ow)
                fb.get(prob, 0, min(prob.size, fb.remaining()))
            }
        }
        return boxesFromMap(prob, ow, oh, w, h, thresh, boxThresh, unclip)
    }

    private fun boxesFromMap(
        prob: FloatArray, mw: Int, mh: Int, imgW: Int, imgH: Int,
        thresh: Float, boxThresh: Float, unclip: Float,
    ): List<RectF> {
        val n = mw * mh
        val visited = BooleanArray(n)
        val stack = IntArray(n)
        val out = ArrayList<RectF>()
        val sx = imgW.toFloat() / mw
        val sy = imgH.toFloat() / mh
        for (start in 0 until n) {
            if (visited[start] || prob[start] <= thresh) continue
            var sp = 0
            stack[sp++] = start
            visited[start] = true
            var minX = Int.MAX_VALUE; var maxX = -1; var minY = Int.MAX_VALUE; var maxY = -1
            var count = 0
            var sum = 0.0
            while (sp > 0) {
                val p = stack[--sp]
                val y = p / mw
                val x = p - y * mw
                count++; sum += prob[p]
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= mh) continue
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx < 0 || nx >= mw) continue
                        val q = ny * mw + nx
                        if (!visited[q] && prob[q] > thresh) { visited[q] = true; stack[sp++] = q }
                    }
                }
            }
            if (count < 10) continue
            if (sum / count < boxThresh) continue
            val bw = (maxX - minX + 1).toFloat()
            val bh = (maxY - minY + 1).toFloat()
            if (min(bw, bh) < 3f) continue
            val d = bw * bh * unclip / (2f * (bw + bh))        // distance = area * ratio / perimeter
            val x0 = ((minX - d) * sx).coerceIn(0f, imgW.toFloat())
            val y0 = ((minY - d) * sy).coerceIn(0f, imgH.toFloat())
            val x1 = ((maxX + 1 + d) * sx).coerceIn(0f, imgW.toFloat())
            val y1 = ((maxY + 1 + d) * sy).coerceIn(0f, imgH.toFloat())
            if (x1 - x0 >= 4f && y1 - y0 >= 4f) out += RectF(x0, y0, x1, y1)
        }
        return out
    }

    override fun close() { runCatching { session.close() } }
}
