package com.aitoolbox.app.ocr

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.aitoolbox.app.asr.Cue
import com.aitoolbox.app.asr.Throttle
import java.io.Closeable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Vùng khoanh, toạ độ chuẩn hoá 0..1 theo khung hình (không phụ thuộc xoay/độ phân giải). */
data class Roi(val l: Float, val t: Float, val r: Float, val b: Float) {
    fun serialize() = "$l,$t,$r,$b"
    companion object {
        val FULL = Roi(0f, 0f, 1f, 1f)
        val BOTTOM = Roi(0.04f, 0.70f, 0.96f, 0.97f)
        fun parse(s: String?): Roi? = runCatching {
            val p = s!!.split(',').map { it.toFloat() }
            Roi(p[0], p[1], p[2], p[3])
        }.getOrNull()
    }
}

class VideoFrames(ctx: Context, uri: Uri) : Closeable {
    private val mmr = MediaMetadataRetriever().apply { setDataSource(ctx, uri) }
    val durationMs: Long = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    private val vw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
    private val vh = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
    private val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0

    /** Khung hình tại tMs, giới hạn cạnh dài maxSide. */
    fun frame(tMs: Long, maxSide: Int = 1280): Bitmap? {
        val us = tMs * 1000L
        val fw = if (rot == 90 || rot == 270) vh else vw
        val fh = if (rot == 90 || rot == 270) vw else vh
        if (Build.VERSION.SDK_INT >= 27 && fw > 0 && fh > 0) {
            val s = min(1f, maxSide.toFloat() / max(fw, fh))
            return mmr.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, max(2, (fw * s).toInt()), max(2, (fh * s).toInt()))
        }
        val f = mmr.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST) ?: return null
        val s = min(1f, maxSide.toFloat() / max(f.width, f.height))
        if (s >= 1f) return f
        return Bitmap.createScaledBitmap(f, max(2, (f.width * s).toInt()), max(2, (f.height * s).toInt()), true).also { f.recycle() }
    }

    override fun close() { runCatching { mmr.release() } }
}

object VideoOcr {
    fun crop(frame: Bitmap, roi: Roi): Bitmap {
        val x0 = (roi.l * frame.width).toInt().coerceIn(0, frame.width - 2)
        val y0 = (roi.t * frame.height).toInt().coerceIn(0, frame.height - 2)
        val x1 = (roi.r * frame.width).toInt().coerceIn(x0 + 2, frame.width)
        val y1 = (roi.b * frame.height).toInt().coerceIn(y0 + 2, frame.height)
        return Bitmap.createBitmap(frame, x0, y0, x1 - x0, y1 - y0)
    }

    /** Chữ ký nhỏ (xám 32x16) để biết vùng có đổi không mà khỏi chạy OCR lại. */
    private fun signature(b: Bitmap): IntArray {
        val s = Bitmap.createScaledBitmap(b, 32, 16, true)
        val px = IntArray(32 * 16)
        s.getPixels(px, 0, 32, 0, 0, 32, 16)
        if (s !== b) s.recycle()
        return IntArray(px.size) { val c = px[it]; (((c shr 16) and 255) * 30 + ((c shr 8) and 255) * 59 + (c and 255) * 11) / 100 }
    }

    private fun sigDiff(a: IntArray, b: IntArray): Float {
        var d = 0L
        for (i in a.indices) d += abs(a[i] - b[i])
        return d.toFloat() / a.size
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    fun similarity(a: String, b: String): Float {
        val x = norm(a); val y = norm(b)
        if (x.isEmpty() && y.isEmpty()) return 1f
        if (x.isEmpty() || y.isEmpty()) return 0f
        var prev = IntArray(y.length + 1) { it }
        for (i in 1..x.length) {
            val cur = IntArray(y.length + 1)
            cur[0] = i
            for (j in 1..y.length) {
                cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return 1f - prev[y.length].toFloat() / max(x.length, y.length)
    }

    private class Cur(var startMs: Long, var lastMs: Long, var text: String, var score: Float)

    /** Quét video theo bước stepMs trong vùng roi, gộp các khung cùng chữ thành phụ đề. */
    fun run(
        ctx: Context, uri: Uri, roi: Roi, stepMs: Long, pipe: OcrPipeline, opts: OcrOptions,
        throttle: Throttle, shouldStop: () -> Boolean,
        onProgress: (p: Float, cues: List<Cue>, framesDone: Int) -> Unit,
    ): List<Cue> {
        VideoFrames(ctx, uri).use { vf ->
            val dur = vf.durationMs
            if (dur <= 0) error("Không đọc được độ dài video")
            val cues = ArrayList<Cue>()
            var cur: Cur? = null
            var prevT = -1L
            var prevSig: IntArray? = null
            var prevText = ""
            var prevScore = 0f
            var t = 0L
            var done = 0
            fun close(endMs: Long) {
                val c = cur ?: return
                val e = max(endMs, c.startMs + 300)
                cues += Cue(c.startMs / 1000.0, e / 1000.0, c.text)
                cur = null
            }
            while (t <= dur) {
                if (shouldStop()) break
                throttle.waitIfNeeded(shouldStop)
                val frame = vf.frame(t)
                if (frame != null) {
                    val c = crop(frame, roi)
                    if (c !== frame) frame.recycle()
                    val sig = signature(c)
                    val same = prevSig != null && sigDiff(sig, prevSig) < 2.5f
                    if (!same) {
                        val r = pipe.run(c, opts, shouldStop)
                        prevText = r.lines.joinToString("\n") { it.text }.trim()
                        prevScore = r.score
                    }
                    c.recycle()
                    prevSig = sig
                    val text = prevText
                    val cc = cur
                    if (text.length < 2 || norm(text).isEmpty()) {
                        if (cc != null) close((cc.lastMs + t) / 2)
                    } else if (cc != null && similarity(cc.text, text) >= 0.8f) {
                        cc.lastMs = t
                        if (prevScore > cc.score) { cc.text = text; cc.score = prevScore }
                    } else {
                        val boundary = if (prevT >= 0) (prevT + t) / 2 else t
                        if (cc != null) close((cc.lastMs + t) / 2)
                        cur = Cur(if (cc != null) (cc.lastMs + t) / 2 else boundary, t, text, prevScore)
                    }
                    prevT = t
                }
                done++
                onProgress((t.toFloat() / dur).coerceIn(0f, 1f), cues.toList(), done)
                t += stepMs
            }
            cur?.let { close(min(dur, it.lastMs + stepMs / 2)) }
            return cues
        }
    }
}
