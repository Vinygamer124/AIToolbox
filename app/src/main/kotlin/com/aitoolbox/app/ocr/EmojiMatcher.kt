package com.aitoolbox.app.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Tìm các khối "giống emoji" (nhiều màu, gần vuông) trong ảnh một dòng chữ. */
object EmojiFinder {
    fun find(bmp: Bitmap): List<Rect> {
        val w = bmp.width
        val h = bmp.height
        if (w < 8 || h < 8) return emptyList()
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val mask = BooleanArray(w * h)
        var any = 0
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
            if (mx - mn >= 56 && mx >= 60) { mask[i] = true; any++ }
        }
        if (any < h * h / 10) return emptyList()
        val k = max(1, h / 14)
        val dil = dilate(mask, w, h, k)

        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val out = ArrayList<Rect>()
        for (s in dil.indices) {
            if (!dil[s] || seen[s]) continue
            var sp = 0
            stack[sp++] = s; seen[s] = true
            var x0 = w; var x1 = -1; var y0 = h; var y1 = -1
            var cnt = 0
            while (sp > 0) {
                val p = stack[--sp]
                val y = p / w; val x = p - y * w
                cnt++
                if (x < x0) x0 = x; if (x > x1) x1 = x
                if (y < y0) y0 = y; if (y > y1) y1 = y
                if (x > 0 && dil[p - 1] && !seen[p - 1]) { seen[p - 1] = true; stack[sp++] = p - 1 }
                if (x < w - 1 && dil[p + 1] && !seen[p + 1]) { seen[p + 1] = true; stack[sp++] = p + 1 }
                if (y > 0 && dil[p - w] && !seen[p - w]) { seen[p - w] = true; stack[sp++] = p - w }
                if (y < h - 1 && dil[p + w] && !seen[p + w]) { seen[p + w] = true; stack[sp++] = p + w }
            }
            val bw = x1 - x0 + 1
            val bh = y1 - y0 + 1
            if (bh < h * 0.5f || bw < h * 0.45f || bw > h * 1.9f) continue
            val aspect = bw.toFloat() / bh
            if (aspect < 0.55f || aspect > 1.8f) continue
            if (cnt.toFloat() / (bw * bh) < 0.35f) continue
            // bỏ phần nới do dilate
            out += Rect(max(0, x0 + k), max(0, y0 + k), min(w, x1 + 1 - k), min(h, y1 + 1 - k))
            if (out.size >= 8) break
        }
        return out.filter { it.width() > 3 && it.height() > 3 }.sortedBy { it.left }
    }

    private fun dilate(m: BooleanArray, w: Int, h: Int, k: Int): BooleanArray {
        val a = BooleanArray(w * h)
        for (y in 0 until h) {
            var last = -1000000
            for (x in 0 until w) { if (m[y * w + x]) last = x; if (x - last <= k) a[y * w + x] = true }
            last = 1000000
            for (x in w - 1 downTo 0) { if (m[y * w + x]) last = x; if (last - x <= k) a[y * w + x] = true }
        }
        val b = BooleanArray(w * h)
        for (x in 0 until w) {
            var last = -1000000
            for (y in 0 until h) { if (a[y * w + x]) last = y; if (y - last <= k) b[y * w + x] = true }
            last = 1000000
            for (y in h - 1 downTo 0) { if (a[y * w + x]) last = y; if (last - y <= k) b[y * w + x] = true }
        }
        return b
    }
}

internal object EmojiPrep {
    fun tightBounds(bmp: Bitmap, bg: Int): Rect? {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        var x0 = w; var x1 = -1; var y0 = h; var y1 = -1
        for (y in 0 until h) for (x in 0 until w) {
            if (diff(px[y * w + x], bg) > 24) {
                if (x < x0) x0 = x; if (x > x1) x1 = x
                if (y < y0) y0 = y; if (y > y1) y1 = y
            }
        }
        return if (x1 < 0) null else Rect(x0, y0, x1 + 1, y1 + 1)
    }

    fun diff(a: Int, b: Int): Int =
        abs(((a shr 16) and 255) - ((b shr 16) and 255)) + abs(((a shr 8) and 255) - ((b shr 8) and 255)) + abs((a and 255) - (b and 255))

    /** Màu nền ≈ trung vị các điểm viền quanh khung. */
    fun borderColor(src: Bitmap, r: Rect): Int {
        val xs = ArrayList<Int>(); val ys = ArrayList<Int>(); val zs = ArrayList<Int>()
        fun add(x: Int, y: Int) {
            val c = src.getPixel(x.coerceIn(0, src.width - 1), y.coerceIn(0, src.height - 1))
            xs += (c shr 16) and 255; ys += (c shr 8) and 255; zs += c and 255
        }
        val step = max(1, (r.width() + r.height()) / 24)
        var x = r.left
        while (x < r.right) { add(x, r.top - 1); add(x, r.bottom); x += step }
        var y = r.top
        while (y < r.bottom) { add(r.left - 1, y); add(r.right, y); y += step }
        if (xs.isEmpty()) return Color.WHITE
        xs.sort(); ys.sort(); zs.sort()
        return Color.rgb(xs[xs.size / 2], ys[ys.size / 2], zs[zs.size / 2])
    }

    /** Cắt vùng r (nới 10%), đặt giữa khung vuông màu bg. */
    fun cropPadSquare(src: Bitmap, r: Rect, bg: Int, margin: Float = 0.1f): Bitmap {
        val mx = (r.width() * margin).toInt(); val my = (r.height() * margin).toInt()
        val l = max(0, r.left - mx); val t = max(0, r.top - my)
        val rr = min(src.width, r.right + mx); val bb = min(src.height, r.bottom + my)
        val w = max(1, rr - l); val h = max(1, bb - t)
        val side = max(w, h)
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(bg)
        c.drawBitmap(src, Rect(l, t, l + w, t + h), Rect((side - w) / 2, (side - h) / 2, (side - w) / 2 + w, (side - h) / 2 + h), null)
        return out
    }

    /** Điểm gần màu nền -> trắng, để so với mẫu emoji vẽ trên nền trắng. */
    fun whiten(bmp: Bitmap, bg: Int) {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) if (diff(px[i], bg) < 36) px[i] = Color.WHITE
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }
}

/**
 * Khớp emoji bằng ảnh: vẽ sẵn từng emoji của hệ thống (font màu của máy) rồi mã hoá bằng MobileCLIP;
 * khối emoji cắt từ ảnh được mã hoá y hệt và lấy emoji gần nhất (cosine). Chỉ mục lưu cạnh mô hình.
 */
class EmojiMatcher(private val dir: File, threads: Int) : Closeable {
    private companion object {
        const val MAGIC = 0x454D4F31
        val BMP_RANGES = listOf(
            0x203C..0x203C, 0x2049..0x2049, 0x2122..0x2122, 0x2139..0x2139, 0x2194..0x2199, 0x21A9..0x21AA,
            0x231A..0x231B, 0x2328..0x2328, 0x23CF..0x23CF, 0x23E9..0x23F3, 0x23F8..0x23FA, 0x24C2..0x24C2,
            0x25AA..0x25AB, 0x25B6..0x25B6, 0x25C0..0x25C0, 0x25FB..0x25FE, 0x2600..0x2604, 0x260E..0x260E,
            0x2611..0x2611, 0x2614..0x2615, 0x2618..0x2618, 0x261D..0x261D, 0x2620..0x2620, 0x2622..0x2623,
            0x2626..0x2626, 0x262A..0x262A, 0x262E..0x262F, 0x2638..0x263A, 0x2640..0x2640, 0x2642..0x2642,
            0x2648..0x2653, 0x265F..0x2660, 0x2663..0x2663, 0x2665..0x2666, 0x2668..0x2668, 0x267B..0x267B,
            0x267E..0x267F, 0x2692..0x2697, 0x2699..0x2699, 0x269B..0x269C, 0x26A0..0x26A1, 0x26A7..0x26A7,
            0x26AA..0x26AB, 0x26B0..0x26B1, 0x26BD..0x26BE, 0x26C4..0x26C5, 0x26C8..0x26C8, 0x26CE..0x26CF,
            0x26D1..0x26D1, 0x26D3..0x26D4, 0x26E9..0x26EA, 0x26F0..0x26F5, 0x26F7..0x26FA, 0x26FD..0x26FD,
            0x2702..0x2702, 0x2705..0x2705, 0x2708..0x270D, 0x270F..0x270F, 0x2712..0x2712, 0x2714..0x2714,
            0x2716..0x2716, 0x271D..0x271D, 0x2721..0x2721, 0x2728..0x2728, 0x2733..0x2734, 0x2744..0x2744,
            0x2747..0x2747, 0x274C..0x274C, 0x274E..0x274E, 0x2753..0x2755, 0x2757..0x2757, 0x2763..0x2764,
            0x2795..0x2797, 0x27A1..0x27A1, 0x27B0..0x27B0, 0x27BF..0x27BF, 0x2934..0x2935, 0x2B05..0x2B07,
            0x2B1B..0x2B1C, 0x2B50..0x2B50, 0x2B55..0x2B55, 0x3030..0x3030, 0x303D..0x303D, 0x3297..0x3297,
            0x3299..0x3299,
        )
        val HIGH_RANGES = listOf(
            0x1F004..0x1F004, 0x1F0CF..0x1F0CF, 0x1F170..0x1F251, 0x1F300..0x1F64F, 0x1F680..0x1F6FF,
            0x1F7E0..0x1F7F0, 0x1F90C..0x1F9FF, 0x1FA70..0x1FAFF,
        )
    }

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(File(dir, "vision.onnx").absolutePath, OrtUtil.options(threads))
    private val inName: String = session.inputNames.first()
    private val size: Int
    private val outIndex: Int
    private var names: Array<String> = emptyArray()
    private var vecs = FloatArray(0)
    private var dim = 0

    init {
        val shape = (session.inputInfo[inName]!!.info as TensorInfo).shape
        size = if (shape.size == 4 && shape[2] > 0) shape[2].toInt() else 256
        val idx = session.outputNames.toList().indexOf("image_embeds")
        outIndex = if (idx >= 0) idx else 0
    }

    val ready: Boolean get() = names.isNotEmpty()
    private val indexFile: File get() = File(dir, "emoji_index.bin")

    fun load(): Boolean {
        val f = indexFile
        if (!f.exists()) return false
        return runCatching {
            DataInputStream(BufferedInputStream(f.inputStream())).use { ins ->
                if (ins.readInt() != MAGIC) return@use false
                val n = ins.readInt()
                val d = ins.readInt()
                val nm = Array(n) { ins.readUTF() }
                val bytes = ByteArray(n * d * 4)
                ins.readFully(bytes)
                val v = FloatArray(n * d)
                ByteBuffer.wrap(bytes).asFloatBuffer().get(v)
                names = nm; vecs = v; dim = d
                true
            }
        }.getOrDefault(false)
    }

    /** Lập chỉ mục emoji (chỉ lần đầu, vài chục giây). */
    fun build(onProgress: (Float) -> Unit, shouldStop: () -> Boolean) {
        val list = candidates()
        val nm = ArrayList<String>()
        val vv = ArrayList<FloatArray>()
        list.forEachIndexed { i, s ->
            if (shouldStop()) error("Đã huỷ")
            val bmp = renderTemplate(s)
            if (bmp != null) {
                vv += embed(bmp); nm += s
                bmp.recycle()
            }
            if (i % 8 == 0) onProgress((i + 1f) / list.size)
        }
        if (vv.isEmpty()) error("Máy không có font emoji màu để lập chỉ mục")
        val d = vv[0].size
        val flat = FloatArray(vv.size * d)
        vv.forEachIndexed { i, v -> System.arraycopy(v, 0, flat, i * d, d) }
        val tmp = File(dir, "emoji_index.tmp")
        DataOutputStream(BufferedOutputStream(tmp.outputStream())).use { out ->
            out.writeInt(MAGIC); out.writeInt(nm.size); out.writeInt(d)
            nm.forEach { out.writeUTF(it) }
            val bb = ByteBuffer.allocate(flat.size * 4)
            bb.asFloatBuffer().put(flat)
            out.write(bb.array())
        }
        indexFile.delete()
        tmp.renameTo(indexFile)
        names = nm.toTypedArray(); vecs = flat; dim = d
        onProgress(1f)
    }

    /** Emoji gần nhất với vùng rect của src, nếu độ giống ≥ thresh. */
    fun match(src: Bitmap, rect: Rect, thresh: Float): Pair<String, Float>? {
        if (!ready) return null
        val r = Rect(max(0, rect.left), max(0, rect.top), min(src.width, rect.right), min(src.height, rect.bottom))
        if (r.width() < 4 || r.height() < 4) return null
        val bg = EmojiPrep.borderColor(src, r)
        val sq = EmojiPrep.cropPadSquare(src, r, bg)
        EmojiPrep.whiten(sq, bg)
        val q = embed(sq)
        sq.recycle()
        var best = -1
        var bs = -2f
        for (i in names.indices) {
            var d = 0f
            val o = i * dim
            for (k in 0 until dim) d += vecs[o + k] * q[k]
            if (d > bs) { bs = d; best = i }
        }
        return if (best >= 0 && bs >= thresh) names[best] to bs else null
    }

    private fun embed(sq: Bitmap): FloatArray {
        val s = size
        val scaled = if (sq.width == s && sq.height == s) sq else Bitmap.createScaledBitmap(sq, s, s, true)
        val px = IntArray(s * s)
        scaled.getPixels(px, 0, s, 0, 0, s, s)
        if (scaled !== sq) scaled.recycle()
        val plane = s * s
        val data = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val c = px[i]
            data[i] = ((c shr 16) and 255) / 255f
            data[plane + i] = ((c shr 8) and 255) / 255f
            data[2 * plane + i] = (c and 255) / 255f
        }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, s.toLong(), s.toLong())).use { t ->
            session.run(mapOf(inName to t)).use { r ->
                val o = r.get(outIndex) as OnnxTensor
                val fb = o.floatBuffer
                val v = FloatArray(fb.remaining())
                fb.get(v)
                var n = 0.0
                for (x in v) n += x * x
                val inv = (1.0 / Math.sqrt(n + 1e-12)).toFloat()
                for (i in v.indices) v[i] *= inv
                return v
            }
        }
    }

    private fun candidates(): List<String> {
        val paint = Paint()
        val out = ArrayList<String>()
        for (rg in BMP_RANGES) for (cp in rg) {
            val s = String(Character.toChars(cp)) + "\uFE0F"
            if (paint.hasGlyph(s)) out += s
        }
        for (rg in HIGH_RANGES) for (cp in rg) {
            if (cp in 0x1F3FB..0x1F3FF) continue
            val s = String(Character.toChars(cp))
            if (paint.hasGlyph(s)) out += s
        }
        return out
    }

    private fun renderTemplate(s: String): Bitmap? {
        val side = 160
        val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.textSize = side * 0.78f
        p.textAlign = Paint.Align.CENTER
        val fm = p.fontMetrics
        c.drawText(s, side / 2f, side / 2f - (fm.ascent + fm.descent) / 2f, p)
        val r = EmojiPrep.tightBounds(bmp, Color.WHITE)
        if (r == null) { bmp.recycle(); return null }
        val out = EmojiPrep.cropPadSquare(bmp, r, Color.WHITE)
        bmp.recycle()
        return out
    }

    override fun close() { runCatching { session.close() } }
}
