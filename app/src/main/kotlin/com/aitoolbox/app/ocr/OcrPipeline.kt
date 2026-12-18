package com.aitoolbox.app.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import java.io.Closeable
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private class EmojiHit(val rect: Rect, val emoji: String)

internal object Tokenizer {
    private fun isCjk(s: String): Boolean {
        if (s.isEmpty()) return false
        val cp = s.codePointAt(0)
        return cp in 0x4E00..0x9FFF || cp in 0x3040..0x30FF || cp in 0xAC00..0xD7AF || cp in 0x3400..0x4DBF
    }

    /** Chia ký tự CTC thành từ; biên mỗi ký tự = trung điểm tới ký tự kề. Toạ độ cộng offX. */
    fun tokens(chars: List<RecChar>, offX: Float, top: Float, bottom: Float, segW: Float): List<OcrToken> {
        val n = chars.size
        if (n == 0) return emptyList()
        val h = bottom - top
        val c = FloatArray(n) { (chars[it].x0 + chars[it].x1) / 2f }
        val left = FloatArray(n)
        val right = FloatArray(n)
        for (i in 0 until n) {
            left[i] = if (i == 0) max(0f, c[0] - (if (n > 1) (c[1] - c[0]) / 2f else h * 0.3f)) else (c[i - 1] + c[i]) / 2f
            right[i] = if (i == n - 1) min(segW, c[i] + (if (n > 1) (c[i] - c[i - 1]) / 2f else h * 0.3f)) else (c[i] + c[i + 1]) / 2f
        }
        val out = ArrayList<OcrToken>()
        val sb = StringBuilder()
        var wl = 0f
        var wr = 0f
        fun flush(space: Boolean) {
            if (sb.isNotEmpty()) {
                out += OcrToken(sb.toString(), offX + wl, top, offX + wr, bottom, space)
                sb.setLength(0)
            } else if (space && out.isNotEmpty()) {
                out[out.size - 1] = out[out.size - 1].copy(spaceAfter = true)
            }
        }
        for (i in 0 until n) {
            val s = chars[i].ch
            if (s.isBlank()) { flush(true); continue }
            if (isCjk(s)) {
                flush(false)
                out += OcrToken(s, offX + left[i], top, offX + right[i], bottom, false)
                continue
            }
            if (sb.isEmpty()) wl = left[i]
            sb.append(s)
            wr = right[i]
        }
        flush(false)
        return out
    }
}

internal object ReadingOrder {
    /** Nhóm hộp theo hàng (chồng lấn dọc), hàng từ trên xuống, trong hàng từ trái sang. */
    fun sort(boxes: List<RectF>): List<RectF> {
        val sorted = boxes.sortedWith(compareBy({ it.top }, { it.left }))
        val rows = ArrayList<MutableList<RectF>>()
        for (b in sorted) {
            val row = rows.lastOrNull()
            if (row != null) {
                val f = row[0]
                val ov = min(f.bottom, b.bottom) - max(f.top, b.top)
                if (ov > 0.5f * min(f.height(), b.height())) { row += b; continue }
            }
            rows += mutableListOf(b)
        }
        return rows.flatMap { r -> r.sortedBy { it.left } }
    }
}

/** Ảnh -> vùng chữ (DB) -> đọc từng dòng (CTC) -> thêm emoji nếu có bộ khớp emoji. */
class OcrPipeline(
    private val det: TextDetector,
    private val rec: TextRecognizer,
    private val emoji: EmojiMatcher?,
) : Closeable {

    fun run(src: Bitmap, o: OcrOptions, shouldStop: () -> Boolean = { false }): OcrResult {
        val boxes = det.detect(src, o.maxSide)
        val lines = ArrayList<OcrLine>()
        for (b in ReadingOrder.sort(boxes)) {
            if (shouldStop()) break
            readLine(src, b, o)?.let { lines += it }
        }
        return OcrResult(src.width, src.height, lines)
    }

    private fun readLine(src: Bitmap, b: RectF, o: OcrOptions): OcrLine? {
        val l = floor(b.left).toInt().coerceIn(0, src.width - 1)
        val t = floor(b.top).toInt().coerceIn(0, src.height - 1)
        val r = ceil(b.right).toInt().coerceIn(l + 1, src.width)
        val bt = ceil(b.bottom).toInt().coerceIn(t + 1, src.height)
        val w = r - l
        val h = bt - t
        if (w < 4 || h < 4) return null
        val crop = Bitmap.createBitmap(src, l, t, w, h)
        try {
            val em = if (o.emoji && emoji != null && emoji.ready) emoji else null
            val hits = ArrayList<EmojiHit>()
            if (em != null) {
                for (rc in EmojiFinder.find(crop)) {
                    val m = em.match(crop, rc, o.emojiThresh)
                    if (m != null) hits += EmojiHit(rc, m.first)
                }
            }
            val tokens = ArrayList<OcrToken>()
            val scores = ArrayList<Float>()
            val top = t.toFloat()
            val bottom = bt.toFloat()

            // Đoạn chữ = phần nằm giữa các emoji.
            val segs = ArrayList<IntArray>()
            var cursor = 0
            for (hit in hits.sortedBy { it.rect.left }) {
                if (hit.rect.left > cursor) segs += intArrayOf(cursor, hit.rect.left)
                cursor = max(cursor, hit.rect.right)
            }
            if (w > cursor) segs += intArrayOf(cursor, w)
            val minSeg = max(6, (0.4f * h).toInt())
            for (s in segs) {
                val sw = s[1] - s[0]
                if (sw < minSeg) continue
                val sub = if (s[0] == 0 && s[1] == w) crop else Bitmap.createBitmap(crop, s[0], 0, sw, h)
                val rr = rec.recognize(sub)
                if (sub !== crop) sub.recycle()
                if (rr.chars.isNotEmpty() && rr.score >= o.minScore) {
                    tokens += Tokenizer.tokens(rr.chars, (l + s[0]).toFloat(), top, bottom, sw.toFloat())
                    scores += rr.score
                }
            }
            for (hit in hits) {
                tokens += OcrToken(
                    hit.emoji, (l + hit.rect.left).toFloat(), top, (l + hit.rect.right).toFloat(), bottom,
                    spaceAfter = false, emoji = true,
                )
                scores += 1f
            }
            // Hộp gần vuông mà chữ đọc không ra: có thể là một emoji đơn (kể cả emoji đen trắng).
            if (em != null && hits.isEmpty()) {
                val asp = w.toFloat() / h
                val weak = tokens.isEmpty() || (scores.isNotEmpty() && scores.average() < 0.5)
                if (weak && asp in 0.6f..1.6f) {
                    val m = em.match(crop, Rect(0, 0, w, h), o.emojiThresh)
                    if (m != null) {
                        tokens.clear(); scores.clear()
                        tokens += OcrToken(m.first, l.toFloat(), top, r.toFloat(), bottom, false, true)
                        scores += m.second
                    }
                }
            }
            if (tokens.isEmpty()) return null
            tokens.sortBy { it.x0 }
            for (i in 0 until tokens.size - 1) {
                val a = tokens[i]
                val c = tokens[i + 1]
                if (a.emoji || c.emoji) tokens[i] = a.copy(spaceAfter = (c.x0 - a.x1) > 0.15f * h)
            }
            return OcrLine(l.toFloat(), top, r.toFloat(), bottom, tokens, scores.average().toFloat())
        } finally {
            crop.recycle()
        }
    }

    override fun close() {
        det.close(); rec.close(); emoji?.close()
    }
}
