package com.subtitleai.app.sep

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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val SEP_RATE = 44100

/** File PCM 16-bit STEREO xen kẽ 44,1 kHz trên đĩa — đọc theo cửa sổ nên bài dài hàng giờ vẫn không tốn RAM. */
class StereoPcm(val file: File) : Closeable {
    private val raf = RandomAccessFile(file, "r")
    val frames: Long = file.length() / 4
    val seconds: Double get() = frames / SEP_RATE.toDouble()

    /** Đọc [count] khung bắt đầu từ [start]; ngoài phạm vi file thì điền 0. */
    fun read(start: Long, count: Int, l: FloatArray, r: FloatArray) {
        java.util.Arrays.fill(l, 0, count, 0f)
        java.util.Arrays.fill(r, 0, count, 0f)
        val s0 = max(0L, start)
        val s1 = min(frames, start + count)
        if (s1 <= s0) return
        val n = (s1 - s0).toInt()
        val bytes = ByteArray(n * 4)
        synchronized(raf) { raf.seek(s0 * 4); raf.readFully(bytes) }
        val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val off = (s0 - start).toInt()
        for (i in 0 until n) {
            l[off + i] = sb.get(2 * i) / 32768f
            r[off + i] = sb.get(2 * i + 1) / 32768f
        }
    }

    override fun close() { raf.close() }
}

/** Ghi WAV 16-bit stereo theo luồng; header được vá lại khi đóng. */
class WavWriter(private val file: File, private val rate: Int = SEP_RATE) : Closeable {
    private val os = BufferedOutputStream(FileOutputStream(file), 1 shl 17)
    private var dataBytes = 0L
    private var buf = ByteArray(0)
    private var closed = false

    init { os.write(ByteArray(44)) }

    fun write(l: FloatArray, r: FloatArray, count: Int) {
        if (count <= 0) return
        if (buf.size < count * 4) buf = ByteArray(count * 4)
        var o = 0
        for (i in 0 until count) {
            val a = (l[i].coerceIn(-1f, 1f) * 32767f).roundToInt()
            val b = (r[i].coerceIn(-1f, 1f) * 32767f).roundToInt()
            buf[o++] = a.toByte(); buf[o++] = (a shr 8).toByte()
            buf[o++] = b.toByte(); buf[o++] = (b shr 8).toByte()
        }
        os.write(buf, 0, count * 4)
        dataBytes += count * 4L
    }

    override fun close() {
        if (closed) return
        closed = true
        os.flush(); os.close()
        RandomAccessFile(file, "rw").use { raf ->
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()); h.putInt((36 + dataBytes).toInt())
            h.put("WAVE".toByteArray()); h.put("fmt ".toByteArray())
            h.putInt(16); h.putShort(1); h.putShort(2)
            h.putInt(rate); h.putInt(rate * 4); h.putShort(4); h.putShort(16)
            h.put("data".toByteArray()); h.putInt(dataBytes.toInt())
            raf.seek(0); raf.write(h.array())
        }
    }
}

private fun interface PairSink { fun put(l: Float, r: Float) }

/** Nội suy tuyến tính theo luồng, hai kênh dùng chung vị trí. */
private class StereoResampler(private val src: Int, dst: Int) {
    private val step = src.toDouble() / dst
    private var pos = 0.0
    private var prevL = 0f
    private var prevR = 0f

    fun push(l: FloatArray, r: FloatArray, n: Int, out: PairSink) {
        if (n <= 0) return
        if (src == SEP_RATE) { for (i in 0 until n) out.put(l[i], r[i]); return }
        while (true) {
            val i0 = Math.floor(pos).toInt()          // có thể = -1 (nằm giữa mẫu cuối khối trước và mẫu đầu khối này)
            if (i0 + 1 > n - 1) break
            val f = (pos - i0).toFloat()
            val aL = if (i0 < 0) prevL else l[i0]
            val aR = if (i0 < 0) prevR else r[i0]
            out.put(aL + (l[i0 + 1] - aL) * f, aR + (r[i0 + 1] - aR) * f)
            pos += step
        }
        prevL = l[n - 1]; prevR = r[n - 1]
        pos -= n
    }
}

object StereoExtractor {
    /** Giải mã track âm thanh (file nhạc hoặc video) -> PCM stereo 44,1 kHz. Trả về số khung. */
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
        if (track < 0) { ex.release(); error("Tệp không có âm thanh") }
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
        var resampler = StereoResampler(sr, SEP_RATE)
        var total = 0L
        val info = MediaCodec.BufferInfo()
        val chunk = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        var ml = FloatArray(8192)
        var mr = FloatArray(8192)
        var inDone = false
        var outDone = false
        var lastReport = 0L

        BufferedOutputStream(FileOutputStream(out), 1 shl 17).use { os ->
            fun flush() { os.write(chunk.array(), 0, chunk.position()); chunk.clear() }
            val sink = PairSink { l, r ->
                if (chunk.remaining() < 4) flush()
                chunk.putShort((l.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                chunk.putShort((r.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                total++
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
                            if (nsr != sr) { sr = nsr; resampler = StereoResampler(sr, SEP_RATE) }
                        }
                        oi >= 0 -> {
                            val ob = codec.getOutputBuffer(oi)!!
                            ob.position(info.offset); ob.limit(info.offset + info.size)
                            ob.order(ByteOrder.LITTLE_ENDIAN)
                            val c = max(1, ch)
                            val bytesPer = if (pcmFloat) 4 else 2
                            val frames = info.size / (bytesPer * c)
                            if (ml.size < frames) { ml = FloatArray(frames); mr = FloatArray(frames) }
                            for (fi in 0 until frames) {
                                var l = 0f; var r = 0f
                                for (k in 0 until c) {
                                    val v = if (pcmFloat) ob.float else ob.short / 32768f
                                    if (k == 0) l = v else if (k == 1) r = v
                                }
                                ml[fi] = l; mr[fi] = if (c == 1) l else r
                            }
                            resampler.push(ml, mr, frames, sink)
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
