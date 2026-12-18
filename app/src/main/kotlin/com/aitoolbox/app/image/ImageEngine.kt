package com.aitoolbox.app.image

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import com.aitoolbox.app.ocr.OrtUtil
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Chạy mô hình ảnh bằng ONNX Runtime. Mọi hàm chạy trên luồng nền do người gọi chọn. */
object ImageEngine {
    /** Giới hạn số điểm ảnh đầu ra để khỏi hết RAM (≈ 64 triệu điểm = 256 MB ARGB). */
    private const val MAX_OUT_PIXELS = 64_000_000L
    private const val OVERLAP = 16

    class Cancelled : RuntimeException("Đã huỷ")

    fun run(
        dir: File, spec: ImageModelSpec, src: Bitmap, threads: Int, maxSide: Int,
        onProgress: (String, Float) -> Unit, shouldStop: () -> Boolean,
    ): Bitmap {
        require(spec.runnable) { "Mô hình này chưa chạy được trong app" }
        val env = OrtEnvironment.getEnvironment()
        onProgress("Nạp mô hình…", 0f)
        val path = File(dir, spec.files.first().local).absolutePath
        env.createSession(path, OrtUtil.options(threads)).use { session ->
            val input = limitSide(src, maxSide)
            try {
                return when (spec.task) {
                    ImageTask.UPSCALE -> upscale(env, session, spec, input, onProgress, shouldStop)
                    ImageTask.MATTE -> matte(env, session, spec, input, onProgress, shouldStop)
                    ImageTask.DEPTH -> depth(env, session, spec, input, onProgress, shouldStop)
                    ImageTask.RETOUCH -> error("Chưa hỗ trợ")
                }
            } finally {
                if (input !== src) input.recycle()
            }
        }
    }

    private fun limitSide(src: Bitmap, maxSide: Int): Bitmap {
        val m = max(src.width, src.height)
        if (m <= maxSide) return src
        val s = maxSide.toFloat() / m
        return Bitmap.createScaledBitmap(src, (src.width * s).roundToInt().coerceAtLeast(1), (src.height * s).roundToInt().coerceAtLeast(1), true)
    }

    private fun pixels(b: Bitmap): IntArray {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return px
    }

    private fun ceilTo(v: Int, m: Int) = (v + m - 1) / m * m

    // ===================================================== PHÓNG TO =====================================================
    private fun upscale(
        env: OrtEnvironment, session: OrtSession, spec: ImageModelSpec, src: Bitmap,
        onProgress: (String, Float) -> Unit, shouldStop: () -> Boolean,
    ): Bitmap {
        val w = src.width; val h = src.height; val s = spec.scale
        if (w.toLong() * s * h * s > MAX_OUT_PIXELS) error("Ảnh đầu ra quá lớn (${w * s}×${h * s}). Giảm \"Cạnh dài đầu vào\" rồi thử lại.")
        val px = pixels(src)
        val outW = w * s; val outH = h * s
        val out = IntArray(outW * outH)
        val inName = session.inputNames.first()
        val tile = spec.tile
        val m = 32
        val cols = (w + tile - 1) / tile; val rows = (h + tile - 1) / tile
        val total = cols * rows
        var done = 0
        for (ty in 0 until rows) for (tx in 0 until cols) {
            if (shouldStop()) throw Cancelled()
            val x0 = tx * tile; val y0 = ty * tile
            val cw = min(tile, w - x0); val ch = min(tile, h - y0)
            val rx0 = max(0, x0 - OVERLAP); val ry0 = max(0, y0 - OVERLAP)
            val rx1 = min(w, x0 + cw + OVERLAP); val ry1 = min(h, y0 + ch + OVERLAP)
            val rw = rx1 - rx0; val rh = ry1 - ry0
            val pw = ceilTo(rw, m); val ph = ceilTo(rh, m)
            val plane = pw * ph
            val data = FloatArray(3 * plane)
            for (y in 0 until ph) {
                val sy = min(ry0 + y, ry1 - 1) // lặp biên khi đệm cho chia hết 32
                for (x in 0 until pw) {
                    val sx = min(rx0 + x, rx1 - 1)
                    val c = px[sy * w + sx]
                    val i = y * pw + x
                    data[i] = ((c shr 16) and 255) / 255f
                    data[plane + i] = ((c shr 8) and 255) / 255f
                    data[2 * plane + i] = (c and 255) / 255f
                }
            }
            OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, ph.toLong(), pw.toLong())).use { t ->
                session.run(mapOf(inName to t)).use { res ->
                    val o = res[0] as OnnxTensor
                    val shape = o.info.shape // [1,3,ph*s,pw*s]
                    val oh = shape[2].toInt(); val ow = shape[3].toInt()
                    val fb = o.floatBuffer
                    val arr = FloatArray(fb.remaining()); fb.get(arr)
                    val oPlane = oh * ow
                    val offX = (x0 - rx0) * s; val offY = (y0 - ry0) * s
                    for (y in 0 until ch * s) {
                        val dstRow = (y0 * s + y) * outW + x0 * s
                        val srcRow = (offY + y) * ow + offX
                        for (x in 0 until cw * s) {
                            val i = srcRow + x
                            val r = (arr[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                            val g = (arr[oPlane + i].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                            val b = (arr[2 * oPlane + i].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                            out[dstRow + x] = (255 shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                }
            }
            done++
            onProgress("Phóng to x$s: ô $done/$total", done.toFloat() / total)
        }
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, outW, 0, 0, outW, outH)
        return bmp
    }

    // ===================================================== TIỀN XỬ LÝ CHUNG =====================================================
    /** Đưa ảnh về kích thước mô hình cần, chuẩn hoá (x/255 − mean)/std, trả tensor NCHW. */
    private fun prepare(src: Bitmap, spec: ImageModelSpec, tw: Int, th: Int): FloatArray {
        val sc = if (src.width == tw && src.height == th) src else Bitmap.createScaledBitmap(src, tw, th, true)
        val px = pixels(sc)
        if (sc !== src) sc.recycle()
        val plane = tw * th
        val d = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val c = px[i]
            d[i] = (((c shr 16) and 255) / 255f - spec.mean[0]) / spec.std[0]
            d[plane + i] = (((c shr 8) and 255) / 255f - spec.mean[1]) / spec.std[1]
            d[2 * plane + i] = ((c and 255) / 255f - spec.mean[2]) / spec.std[2]
        }
        return d
    }

    /** Kích thước đưa vào mô hình cho MATTE / DEPTH. */
    private fun modelSize(spec: ImageModelSpec, w: Int, h: Int): Pair<Int, Int> {
        if (!spec.keepAspect) return spec.inSize to spec.inSize
        val m = spec.multiple
        val scale = spec.inSize.toFloat() / max(w, h) // cạnh dài = inSize
        val tw = (w * scale / m).roundToInt().coerceAtLeast(1) * m
        val th = (h * scale / m).roundToInt().coerceAtLeast(1) * m
        return tw to th
    }

    /** Chạy một lần, trả về (mảng 1 kênh h*w, rộng, cao) của đầu ra đầu tiên. */
    private fun runSingle(env: OrtEnvironment, session: OrtSession, data: FloatArray, tw: Int, th: Int): Triple<FloatArray, Int, Int> {
        val inName = session.inputNames.first()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, th.toLong(), tw.toLong())).use { t ->
            session.run(mapOf(inName to t)).use { res ->
                val o = res[0] as OnnxTensor
                val shape = o.info.shape
                val oh = shape[shape.size - 2].toInt(); val ow = shape[shape.size - 1].toInt()
                val fb = o.floatBuffer
                val arr = FloatArray(oh * ow); fb.get(arr, 0, min(arr.size, fb.remaining()))
                return Triple(arr, ow, oh)
            }
        }
    }

    private fun normalize01(a: FloatArray, minMax: Boolean) {
        if (minMax) {
            var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
            for (v in a) { if (v < lo) lo = v; if (v > hi) hi = v }
            val r = (hi - lo).takeIf { it > 1e-8f } ?: 1f
            for (i in a.indices) a[i] = (a[i] - lo) / r
        } else for (i in a.indices) a[i] = a[i].coerceIn(0f, 1f)
    }

    /** Ảnh xám (giá trị 0..1) → Bitmap ARGB xám để dùng bộ co giãn của hệ thống. */
    private fun grayBitmap(a: FloatArray, w: Int, h: Int): Bitmap {
        val px = IntArray(w * h) { val v = (a[it].coerceIn(0f, 1f) * 255f + 0.5f).toInt(); (255 shl 24) or (v shl 16) or (v shl 8) or v }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    // ===================================================== XOÁ NỀN =====================================================
    private fun matte(
        env: OrtEnvironment, session: OrtSession, spec: ImageModelSpec, src: Bitmap,
        onProgress: (String, Float) -> Unit, shouldStop: () -> Boolean,
    ): Bitmap {
        val (tw, th) = modelSize(spec, src.width, src.height)
        onProgress("Đang tách nền…", 0.2f)
        if (shouldStop()) throw Cancelled()
        val (alpha, ow, oh) = runSingle(env, session, prepare(src, spec, tw, th), tw, th)
        normalize01(alpha, spec.minMaxOut)
        onProgress("Ghép kênh trong suốt…", 0.9f)
        val small = grayBitmap(alpha, ow, oh)
        val big = if (ow == src.width && oh == src.height) small else Bitmap.createScaledBitmap(small, src.width, src.height, true)
        val a = pixels(big)
        if (big !== small) small.recycle()
        big.recycle()
        val rgb = pixels(src)
        for (i in rgb.indices) rgb[i] = ((a[i] and 255) shl 24) or (rgb[i] and 0xFFFFFF)
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        out.setPixels(rgb, 0, src.width, 0, 0, src.width, src.height) // setPixels nhận ARGB không nhân trước
        return out
    }

    // ===================================================== ĐỘ SÂU =====================================================
    private fun depth(
        env: OrtEnvironment, session: OrtSession, spec: ImageModelSpec, src: Bitmap,
        onProgress: (String, Float) -> Unit, shouldStop: () -> Boolean,
    ): Bitmap {
        val (tw, th) = modelSize(spec, src.width, src.height)
        onProgress("Đang ước lượng độ sâu…", 0.2f)
        if (shouldStop()) throw Cancelled()
        val (d, ow, oh) = runSingle(env, session, prepare(src, spec, tw, th), tw, th)
        normalize01(d, true)
        val rgb = IntArray(ow * oh) { colorMap(d[it]) }
        val small = Bitmap.createBitmap(rgb, ow, oh, Bitmap.Config.ARGB_8888)
        if (ow == src.width && oh == src.height) return small
        return Bitmap.createScaledBitmap(small, src.width, src.height, true).also { small.recycle() }
    }

    /** Bảng màu gần giống "inferno": xa = tối, gần = sáng vàng. */
    private fun colorMap(t: Float): Int {
        val stops = arrayOf(
            floatArrayOf(0.00f, 0f, 0f, 4f), floatArrayOf(0.25f, 87f, 16f, 110f), floatArrayOf(0.50f, 188f, 55f, 84f),
            floatArrayOf(0.75f, 249f, 142f, 9f), floatArrayOf(1.00f, 252f, 255f, 164f),
        )
        val v = t.coerceIn(0f, 1f)
        var i = 0
        while (i < stops.size - 2 && v > stops[i + 1][0]) i++
        val a = stops[i]; val b = stops[i + 1]
        val f = (v - a[0]) / (b[0] - a[0])
        val r = (a[1] + (b[1] - a[1]) * f).toInt(); val g = (a[2] + (b[2] - a[2]) * f).toInt(); val bl = (a[3] + (b[3] - a[3]) * f).toInt()
        return (255 shl 24) or (r shl 16) or (g shl 8) or bl
    }
}
