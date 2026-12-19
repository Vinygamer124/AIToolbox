package com.aitoolbox.app.sep

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Ghép âm thanh WAV (PCM 16-bit stereo, header 44 byte do [WavWriter] ghi) vào video gốc, thay toàn bộ tiếng cũ.
 * Hình được chép nguyên (không mã hoá lại); tiếng mã hoá AAC-LC 192 kbps; đầu ra MP4.
 */
object AudioMux {
    class Cancelled : RuntimeException("Đã huỷ")

    /** @return false nếu tệp nguồn không có luồng hình (chỉ là nhạc) — khi đó không tạo file. */
    fun replaceAudio(
        ctx: Context, videoUri: Uri, wav: File, out: File,
        onProgress: (Float) -> Unit, shouldStop: () -> Boolean,
    ): Boolean {
        val ex = MediaExtractor()
        var muxer: MediaMuxer? = null
        var codec: MediaCodec? = null
        var input: BufferedInputStream? = null
        var done = false
        try {
            ex.setDataSource(ctx, videoUri, null)
            var vIdx = -1
            for (i in 0 until ex.trackCount) {
                if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) { vIdx = i; break }
            }
            if (vIdx < 0) return false
            ex.selectTrack(vIdx)
            val vFmt = ex.getTrackFormat(vIdx)
            val durUs = if (vFmt.containsKey(MediaFormat.KEY_DURATION)) vFmt.getLong(MediaFormat.KEY_DURATION) else 0L

            val rotation = runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(ctx, videoUri)
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                } finally { r.release() }
            }.getOrDefault(0)

            // ---- WAV ----
            val head = ByteArray(44)
            FileInputStream(wav).use { it.read(head) }
            val rate = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getInt(24).takeIf { it in 8000..192000 } ?: 44100
            val inp = BufferedInputStream(FileInputStream(wav), 1 shl 16).also { it.skip(44) }
            input = inp

            // ---- Bộ mã hoá AAC ----
            val aFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 16)
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec = enc
            enc.configure(aFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()

            val mx = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mx
            if (rotation != 0) mx.setOrientationHint(rotation)
            val vTrack = mx.addTrack(vFmt)

            var aTrack = -1
            var started = false
            var inEos = false
            var audioEnded = false
            var fedFrames = 0L
            var lastAudioPts = 0L
            val chunk = ByteArray(1 shl 14)
            val info = MediaCodec.BufferInfo()

            fun pumpOnce() {
                if (!inEos) {
                    val ii = enc.dequeueInputBuffer(0)
                    if (ii >= 0) {
                        val buf = enc.getInputBuffer(ii)!!
                        val want = minOf(chunk.size, buf.capacity()) / 4 * 4
                        val n = inp.read(chunk, 0, want).let { if (it > 0) it / 4 * 4 else it }
                        val pts = fedFrames * 1_000_000L / rate
                        if (n <= 0) {
                            enc.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true
                        } else {
                            buf.clear(); buf.put(chunk, 0, n)
                            enc.queueInputBuffer(ii, 0, n, pts, 0)
                            fedFrames += n / 4
                        }
                    }
                }
                val oi = enc.dequeueOutputBuffer(info, 5_000)
                when {
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        aTrack = mx.addTrack(enc.outputFormat); mx.start(); started = true
                    }
                    oi >= 0 -> {
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0
                        if (info.size > 0 && started) {
                            val ob = enc.getOutputBuffer(oi)!!
                            ob.position(info.offset); ob.limit(info.offset + info.size)
                            mx.writeSampleData(aTrack, ob, info)
                            lastAudioPts = info.presentationTimeUs
                        }
                        enc.releaseOutputBuffer(oi, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) audioEnded = true
                    }
                }
            }

            // Muxer chỉ start được khi đã biết định dạng tiếng: cho bộ mã hoá chạy tới lúc báo định dạng.
            while (!started) { if (shouldStop()) throw Cancelled(); pumpOnce() }

            val vBuf = ByteBuffer.allocate(maxOf(8 shl 20, if (vFmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) vFmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0))
            val vInfo = MediaCodec.BufferInfo()
            var n = 0
            while (true) {
                vBuf.clear()
                val size = ex.readSampleData(vBuf, 0)
                if (size < 0) break
                val t = ex.sampleTime
                vInfo.set(0, size, t, if ((ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                mx.writeSampleData(vTrack, vBuf, vInfo)
                ex.advance()
                // Xen kẽ: giữ tiếng không chạy quá xa so với hình.
                while (!audioEnded && lastAudioPts < t) pumpOnce()
                if ((++n and 31) == 0) {
                    if (shouldStop()) throw Cancelled()
                    if (durUs > 0) onProgress((t.toFloat() / durUs).coerceIn(0f, 1f))
                }
            }
            while (!audioEnded) { if (shouldStop()) throw Cancelled(); pumpOnce() }
            mx.stop()
            done = true
            onProgress(1f)
            return true
        } finally {
            runCatching { input?.close() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            if (!done) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { ex.release() }
            if (!done) runCatching { out.delete() }
        }
    }
}
