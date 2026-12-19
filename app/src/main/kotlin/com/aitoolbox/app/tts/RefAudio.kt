package com.aitoolbox.app.tts

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/** Giải mã đoạn âm thanh / video mẫu thành PCM mono float (giữ nguyên tần số lấy mẫu gốc). */
object RefAudio {
    class Decoded(val pcm: FloatArray, val sampleRate: Int)

    fun decode(ctx: Context, uri: Uri, maxSec: Int, shouldStop: () -> Boolean): Decoded {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        var track = -1
        for (i in 0 until ex.trackCount) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; break }
        }
        if (track < 0) { ex.release(); error("Tệp không có âm thanh") }
        ex.selectTrack(track)
        val inFmt = ex.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(inFmt, null, null, 0)
        codec.start()

        var sr = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var pcmFloat = false
        var buf = FloatArray(sr * min(maxSec, 30))
        var n = 0
        val info = MediaCodec.BufferInfo()
        var inDone = false; var outDone = false
        try {
            while (!outDone && n < buf.size) {
                if (shouldStop()) error("Đã huỷ")
                if (!inDone) {
                    val ii = codec.dequeueInputBuffer(5000)
                    if (ii >= 0) {
                        val ib = codec.getInputBuffer(ii)!!
                        val sz = ex.readSampleData(ib, 0)
                        if (sz < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { codec.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0); ex.advance() }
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
                        if (nsr != sr) {
                            // Hiếm: tần số đổi giữa chừng. Giữ phần đã có, coi như tần số mới (đủ dùng cho giọng mẫu).
                            sr = nsr
                            if (buf.size < sr * min(maxSec, 30)) buf = buf.copyOf(sr * min(maxSec, 30))
                        }
                    }
                    oi >= 0 -> {
                        val ob = codec.getOutputBuffer(oi)!!
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        ob.order(ByteOrder.LITTLE_ENDIAN)
                        val frames = info.size / ((if (pcmFloat) 4 else 2) * max(1, ch))
                        for (fi in 0 until frames) {
                            var acc = 0f
                            for (c in 0 until ch) acc += if (pcmFloat) ob.float else ob.short / 32768f
                            if (n < buf.size) buf[n++] = acc / ch
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release(); ex.release()
        }
        if (n < sr) error("Âm thanh mẫu quá ngắn")
        return Decoded(buf.copyOf(min(n, sr * maxSec)), sr)
    }
}
