package com.subtitleai.app.asr

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** File PCM 16-bit mono 16 kHz trên đĩa — đọc theo cửa sổ nên video dài hàng giờ vẫn không tốn RAM. */
class PcmFile(val file: File) : Closeable {
    private val raf = RandomAccessFile(file, "r")
    val samples: Long = file.length() / 2
    val seconds: Double get() = samples / 16000.0

    fun read(start: Long, count: Int): FloatArray {
        val out = FloatArray(count)
        val s0 = max(0L, start)
        val s1 = min(samples, start + count)
        if (s1 <= s0) return out
        val n = (s1 - s0).toInt()
        val bytes = ByteArray(n * 2)
        synchronized(raf) { raf.seek(s0 * 2); raf.readFully(bytes) }
        val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val off = (s0 - start).toInt()
        for (i in 0 until n) out[off + i] = sb.get(i) / 32768f
        return out
    }

    override fun close() { raf.close() }
}

private class Resampler(private val src: Int) {
    private val ratio = src / 16000.0
    private var buf = FloatArray(1 shl 16)
    private var len = 0
    private var pos = 0.0

    fun push(x: FloatArray, n: Int, out: (Float) -> Unit) {
        if (len + n > buf.size) buf = buf.copyOf(max(buf.size * 2, len + n))
        System.arraycopy(x, 0, buf, len, n); len += n
        if (src == 16000) { for (i in 0 until len) out(buf[i]); len = 0; return }
        while (true) {
            val end = pos + ratio
            val i1 = ceil(end).toInt()
            if (i1 > len) break
            val i0 = pos.toInt()
            var acc = 0.0; var w = 0.0
            for (i in i0 until i1) {
                val ww = min(end, i + 1.0) - max(pos, i.toDouble())
                acc += buf[i] * ww; w += ww
            }
            out((acc / w).toFloat()); pos = end
        }
        val drop = min(pos.toInt(), len)
        if (drop > 0) { System.arraycopy(buf, drop, buf, 0, len - drop); len -= drop; pos -= drop }
    }
}

object AudioExtractor {
    /** Giải mã track âm thanh của video -> PCM 16k mono. Trả về số mẫu. */
    fun extract(
        ctx: Context, uri: Uri, out: File,
        onProgress: (Float) -> Unit, shouldStop: () -> Boolean,
    ): Long {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        var track = -1
        for (i in 0 until ex.trackCount) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; break }
        }
        if (track < 0) { ex.release(); error("Video không có âm thanh") }
        ex.selectTrack(track)
        val inFmt = ex.getTrackFormat(track)
        val mime = inFmt.getString(MediaFormat.KEY_MIME)!!
        val durUs = if (inFmt.containsKey(MediaFormat.KEY_DURATION)) inFmt.getLong(MediaFormat.KEY_DURATION) else 0L
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(inFmt, null, null, 0)
        codec.start()

        var sr = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var pcmFloat = false
        var resampler = Resampler(sr)
        var total = 0L
        val info = MediaCodec.BufferInfo()
        val chunk = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        var mono = FloatArray(8192)
        var inDone = false
        var outDone = false
        var lastReport = 0L

        BufferedOutputStream(FileOutputStream(out), 1 shl 17).use { os ->
            fun flush() { os.write(chunk.array(), 0, chunk.position()); chunk.clear() }
            val sink: (Float) -> Unit = { f ->
                if (chunk.remaining() < 2) flush()
                chunk.putShort((f.coerceIn(-1f, 1f) * 32767f).toInt().toShort()); total++
            }
            try {
                while (!outDone) {
                    if (shouldStop()) error("Đã huỷ")
                    if (!inDone) {
                        val ii = codec.dequeueInputBuffer(5000)
                        if (ii >= 0) {
                            val ib = codec.getInputBuffer(ii)!!
                            val n = ex.readSampleData(ib, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true
                            } else {
                                codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance()
                            }
                        }
                    }
                    val oi = codec.dequeueOutputBuffer(info, 5000)
                    when {
                        oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = codec.outputFormat
                            val nsr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            pcmFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                            if (nsr != sr) { sr = nsr; resampler = Resampler(sr) }
                        }
                        oi >= 0 -> {
                            val ob = codec.getOutputBuffer(oi)!!
                            ob.position(info.offset); ob.limit(info.offset + info.size)
                            ob.order(ByteOrder.LITTLE_ENDIAN)
                            val bytesPer = if (pcmFloat) 4 else 2
                            val frames = info.size / (bytesPer * max(1, ch))
                            if (mono.size < frames) mono = FloatArray(frames)
                            for (fi in 0 until frames) {
                                var acc = 0f
                                for (c in 0 until ch) acc += if (pcmFloat) ob.float else ob.short / 32768f
                                mono[fi] = acc / ch
                            }
                            resampler.push(mono, frames, sink)
                            if (info.presentationTimeUs - lastReport > 500_000 && durUs > 0) {
                                lastReport = info.presentationTimeUs
                                onProgress((info.presentationTimeUs.toFloat() / durUs).coerceIn(0f, 1f))
                            }
                            codec.releaseOutputBuffer(oi, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                        }
                    }
                }
                flush()
            } finally {
                runCatching { codec.stop() }; codec.release(); ex.release()
            }
        }
        return total
    }
}
