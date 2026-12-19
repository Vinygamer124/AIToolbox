package com.aitoolbox.app.image

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import com.aitoolbox.app.ocr.OrtUtil
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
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
        onProgress: (String, Float) -> Unit, shouldStop: () -> Boolean, style: Int = 0,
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
                    ImageTask.STYLE -> restyle(env, session, spec, input, onProgress, shouldStop)
                    ImageTask.RETOUCH -> retouch(env, session, input, style, onProgress, shouldStop)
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

    // ===================================================== CHỈNH MÀU (AdaptivePhotoNet) =====================================================
    private fun retouch(
        env: OrtEnvironment, session: OrtSession, src: Bitmap, style: Int,
        onProgress: (String, Float) -> Unit, shouldStop: () -> Boolean,
    ): Bitmap {
        onProgress("Phân tích ảnh…", 0.1f)
        if (shouldStop()) throw Cancelled()
        // Bản xem trước 224×224, RGB 0..1 (không chuẩn hoá khác).
        val small = Bitmap.createScaledBitmap(src, 224, 224, true)
        val px = pixels(small); small.recycle()
        val plane = 224 * 224
        val d = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val c = px[i]
            d[i] = ((c shr 16) and 255) / 255f; d[plane + i] = ((c shr 8) and 255) / 255f; d[2 * plane + i] = (c and 255) / 255f
        }
        val names = session.inputNames.toList()
        val imgName = names.firstOrNull { it.contains("image", true) } ?: names.first()
        val styleName = names.firstOrNull { it != imgName } ?: "style_id"
        val recipe = FloatArray(21)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(d), longArrayOf(1, 3, 224, 224)).use { ti ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(style.toLong().coerceIn(0, 5))), longArrayOf(1)).use { ts ->
                session.run(mapOf(imgName to ti, styleName to ts)).use { res ->
                    var found = false
                    for (i in 0 until res.size()) { // đầu ra "công thức" là tensor có đúng 21 phần tử
                        val t = res[i] as? OnnxTensor ?: continue
                        val fb = t.floatBuffer
                        if (fb.remaining() == 21) { fb.get(recipe); found = true; break }
                    }
                    if (!found) error("Đầu ra mô hình không có vector 21 tham số")
                }
            }
        }
        onProgress("Áp công thức lên ảnh…", 0.4f)
        return applyRecipe(src, recipe, shouldStop)
    }

    /**
     * Áp 21 tham số lên ảnh. Thứ tự (tự chọn, xấp xỉ): phơi sáng → nhiệt độ/ám màu → vùng tối/sáng (không gian tuyến tính)
     * → tương phản → đường cong 5 điểm → ám màu vùng tối/sáng → bão hoà/rực màu → mờ đen (fade) → vignette.
     */
    private fun applyRecipe(src: Bitmap, r: FloatArray, shouldStop: () -> Boolean): Bitmap {
        val w = src.width; val h = src.height
        val px = pixels(src)
        val gamma = 2.2f
        val toLin = FloatArray(256) { (it / 255f).pow(gamma) }
        val inv = FloatArray(4097) { (it / 4096f).pow(1f / gamma) }
        fun toGamma(v: Float) = inv[(v.coerceIn(0f, 1f) * 4096f).toInt()]

        val gain = 2f.pow(r[0].coerceIn(-2f, 2f))
        val temp = r[1].coerceIn(-1f, 1f); val tint = r[2].coerceIn(-1f, 1f)
        val sh = r[3].coerceIn(-1f, 1f); val hi = r[4].coerceIn(-1f, 1f)
        val contrast = r[5].coerceIn(-1f, 1f)
        val curve = FloatArray(5) { r[6 + it].coerceIn(0f, 1f) }
        val shStr = r[11].coerceIn(0f, 0.3f); val hiStr = r[12].coerceIn(0f, 0.3f)
        val sat = r[13].coerceIn(-1f, 1f); val vib = r[14].coerceIn(-1f, 1f)
        val fade = r[15].coerceIn(0f, 1f); val vig = r[16].coerceIn(0f, 1f)
        val shTint = hueToRgb(atan2(r[17], r[18])); val hiTint = hueToRgb(atan2(r[19], r[20]))

        fun curveAt(x: Float): Float { // nội suy tuyến tính qua 5 điểm tại 0, .25, .5, .75, 1
            val t = x.coerceIn(0f, 1f) * 4f
            val i = min(3, t.toInt()); val f = t - i
            return curve[i] + (curve[i + 1] - curve[i]) * f
        }
        val cx = (w - 1) / 2f; val cy = (h - 1) / 2f
        val maxD2 = cx * cx + cy * cy + 1e-6f

        for (y in 0 until h) {
            if ((y and 63) == 0 && shouldStop()) throw Cancelled()
            for (x in 0 until w) {
                val c = px[y * w + x]
                var rr = toLin[(c shr 16) and 255] * gain
                var gg = toLin[(c shr 8) and 255] * gain
                var bb = toLin[c and 255] * gain
                rr *= 1f + 0.25f * temp; bb *= 1f - 0.25f * temp
                gg *= 1f - 0.15f * tint
                val l = (0.2126f * rr + 0.7152f * gg + 0.0722f * bb).coerceIn(0f, 1f)
                val shMask = (1f - l) * (1f - l); val hiMask = l * l
                val k = (1f + 0.8f * sh * shMask) * (1f + 0.5f * hi * hiMask)
                rr *= k; gg *= k; bb *= k
                // sang không gian gamma cho các bước còn lại
                rr = toGamma(rr); gg = toGamma(gg); bb = toGamma(bb)
                val ct = 1f + contrast
                rr = (rr - 0.5f) * ct + 0.5f; gg = (gg - 0.5f) * ct + 0.5f; bb = (bb - 0.5f) * ct + 0.5f
                rr = curveAt(rr); gg = curveAt(gg); bb = curveAt(bb)
                val l2 = (0.299f * rr + 0.587f * gg + 0.114f * bb).coerceIn(0f, 1f)
                val ms = (1f - l2) * (1f - l2) * shStr; val mh = l2 * l2 * hiStr
                rr += ms * (shTint[0] - 0.5f) + mh * (hiTint[0] - 0.5f)
                gg += ms * (shTint[1] - 0.5f) + mh * (hiTint[1] - 0.5f)
                bb += ms * (shTint[2] - 0.5f) + mh * (hiTint[2] - 0.5f)
                val gray = 0.299f * rr + 0.587f * gg + 0.114f * bb
                val cur = (max(rr, max(gg, bb)) - min(rr, min(gg, bb))).coerceIn(0f, 1f)
                val sk = (1f + sat) * (1f + vib * (1f - cur))
                rr = gray + (rr - gray) * sk; gg = gray + (gg - gray) * sk; bb = gray + (bb - gray) * sk
                val fd = fade * 0.15f
                rr = fd + rr * (1f - fd); gg = fd + gg * (1f - fd); bb = fd + bb * (1f - fd)
                val dx = x - cx; val dy = y - cy
                val vk = 1f - vig * 0.6f * ((dx * dx + dy * dy) / maxD2)
                rr *= vk; gg *= vk; bb *= vk
                px[y * w + x] = (255 shl 24) or
                    ((rr.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 16) or
                    ((gg.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 8) or
                    (bb.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    /** Góc màu (rad) → RGB bão hoà đầy đủ (HSV với S=V=1). */
    private fun hueToRgb(rad: Float): FloatArray {
        val hDeg = ((Math.toDegrees(rad.toDouble()).toFloat() % 360f) + 360f) % 360f / 60f
        val f = hDeg - hDeg.toInt()
        return when (hDeg.toInt() % 6) {
            0 -> floatArrayOf(1f, f, 0f); 1 -> floatArrayOf(1f - f, 1f, 0f); 2 -> floatArrayOf(0f, 1f, f)
            3 -> floatArrayOf(0f, 1f - f, 1f); 4 -> floatArrayOf(f, 0f, 1f); else -> floatArrayOf(1f, 0f, 1f - f)
        }
    }

    // ===================================================== ĐỔI STYLE =====================================================
    private fun restyle(
        env: OrtEnvironment, session: OrtSession, spec: ImageModelSpec, src: Bitmap,
        onProgress: (String, Float) -> Unit, shouldStop: () -> Boolean,
    ): Bitmap {
        val inName = session.inputNames.first()
        val ish = (session.inputInfo[inName]!!.info as TensorInfo).shape
        // NCHW nếu chiều 1 là 3 kênh; NHWC nếu chiều cuối là 3 (kiểu TensorFlow).
        val nchw = !(ish.size == 4 && ish[3] == 3L && ish[1] != 3L)
        val fh = if (nchw) ish.getOrElse(2) { -1L } else ish.getOrElse(1) { -1L }
        val fw = if (nchw) ish.getOrElse(3) { -1L } else ish.getOrElse(2) { -1L }
        val m = 32
        val tw = if (fw > 0) fw.toInt() else (src.width / m.toFloat()).roundToInt().coerceAtLeast(1) * m
        val th = if (fh > 0) fh.toInt() else (src.height / m.toFloat()).roundToInt().coerceAtLeast(1) * m
        onProgress("Đang đổi style…", 0.2f)
        if (shouldStop()) throw Cancelled()
        val planar = prepare(src, spec, tw, th)
        val data: FloatArray
        val shape: LongArray
        if (nchw) { data = planar; shape = longArrayOf(1, 3, th.toLong(), tw.toLong()) }
        else {
            val plane = tw * th
            data = FloatArray(3 * plane)
            for (i in 0 until plane) { data[3 * i] = planar[i]; data[3 * i + 1] = planar[plane + i]; data[3 * i + 2] = planar[2 * plane + i] }
            shape = longArrayOf(1, th.toLong(), tw.toLong(), 3)
        }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { t ->
            session.run(mapOf(inName to t)).use { res ->
                val o = res[0] as OnnxTensor
                val os = o.info.shape
                val outNchw = os.size == 4 && os[1] == 3L
                val oh = (if (outNchw) os[2] else os[1]).toInt(); val ow = (if (outNchw) os[3] else os[2]).toInt()
                val fb = o.floatBuffer
                val arr = FloatArray(3 * oh * ow); fb.get(arr, 0, min(arr.size, fb.remaining()))
                val plane = oh * ow
                val px = IntArray(plane)
                for (i in 0 until plane) {
                    val r: Float; val g: Float; val b: Float
                    if (outNchw) { r = arr[i]; g = arr[plane + i]; b = arr[2 * plane + i] }
                    else { r = arr[3 * i]; g = arr[3 * i + 1]; b = arr[3 * i + 2] }
                    val ri = (r * spec.outMul + spec.outAdd).coerceIn(0f, 255f).toInt()
                    val gi = (g * spec.outMul + spec.outAdd).coerceIn(0f, 255f).toInt()
                    val bi = (b * spec.outMul + spec.outAdd).coerceIn(0f, 255f).toInt()
                    px[i] = (255 shl 24) or (ri shl 16) or (gi shl 8) or bi
                }
                val small = Bitmap.createBitmap(px, ow, oh, Bitmap.Config.ARGB_8888)
                if (ow == src.width && oh == src.height) return small
                return Bitmap.createScaledBitmap(small, src.width, src.height, true).also { small.recycle() }
            }
        }
    }
}
