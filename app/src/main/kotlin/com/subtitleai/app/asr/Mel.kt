package com.subtitleai.app.asr

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import java.util.concurrent.Executors

/** Log-mel spectrogram giống WhisperFeatureExtractor (80 mel, n_fft 400, hop 160, cửa sổ 30 s). */
class WhisperMel(threads0: Int) {
    companion object {
        const val SR = 16000
        const val N_FFT = 400
        const val HOP = 160
        const val N_MELS = 80
        const val CHUNK = 30 * SR            // 480000
        const val FRAMES = CHUNK / HOP       // 3000
        private const val BINS = N_FFT / 2 + 1
    }

    private val threads = max(1, threads0)
    private val win = FloatArray(N_FFT) { (0.5 - 0.5 * cos(2 * PI * it / N_FFT)).toFloat() }
    private val cosT = FloatArray(N_FFT) { cos(2 * PI * it / N_FFT).toFloat() }
    private val sinT = FloatArray(N_FFT) { sin(2 * PI * it / N_FFT).toFloat() }
    private val filters: Array<FloatArray> = buildFilters()
    private val pool = Executors.newFixedThreadPool(threads) { r -> Thread(r, "mel").apply { isDaemon = true } }

    private fun hz2mel(f: Double) = if (f < 1000.0) f / (200.0 / 3) else 15.0 + ln(f / 1000.0) / (ln(6.4) / 27.0)
    private fun mel2hz(m: Double) = if (m < 15.0) m * (200.0 / 3) else 1000.0 * exp((ln(6.4) / 27.0) * (m - 15.0))

    private fun buildFilters(): Array<FloatArray> {
        val melMin = hz2mel(0.0); val melMax = hz2mel(8000.0)
        val melF = DoubleArray(N_MELS + 2) { mel2hz(melMin + (melMax - melMin) * it / (N_MELS + 1)) }
        val fdiff = DoubleArray(N_MELS + 1) { melF[it + 1] - melF[it] }
        val freqs = DoubleArray(BINS) { it * SR.toDouble() / N_FFT }
        return Array(N_MELS) { i ->
            val enorm = 2.0 / (melF[i + 2] - melF[i])
            FloatArray(BINS) { k ->
                val lower = (freqs[k] - melF[i]) / fdiff[i]
                val upper = (melF[i + 2] - freqs[k]) / fdiff[i + 1]
                (max(0.0, min(lower, upper)) * enorm).toFloat()
            }
        }
    }

    /** audio: tối đa 480000 mẫu (thiếu thì pad 0). Trả về [80 * 3000] theo thứ tự mel-major. */
    fun compute(audio: FloatArray): FloatArray {
        val n = CHUNK
        val x = if (audio.size == n) audio else audio.copyOf(n)
        fun at(i: Int): Float {
            var j = i
            if (j < 0) j = -j
            if (j >= n) j = 2 * (n - 1) - j
            return x[j]
        }
        val power = Array(FRAMES) { FloatArray(BINS) }
        val per = (FRAMES + threads - 1) / threads
        val futures = (0 until threads).map { ti ->
            pool.submit(Runnable {
                val frame = FloatArray(N_FFT)
                val from = ti * per; val to = min(FRAMES, from + per)
                for (t in from until to) {
                    val s = t * HOP - N_FFT / 2
                    for (i in 0 until N_FFT) frame[i] = at(s + i) * win[i]
                    val p = power[t]
                    for (k in 0 until BINS) {
                        var re = 0f; var im = 0f; var idx = 0
                        for (i in 0 until N_FFT) {
                            val v = frame[i]
                            re += v * cosT[idx]; im -= v * sinT[idx]
                            idx += k; if (idx >= N_FFT) idx -= N_FFT
                        }
                        p[k] = re * re + im * im
                    }
                }
            })
        }
        futures.forEach { it.get() }
        val out = FloatArray(N_MELS * FRAMES)
        var mx = -1e30f
        for (m in 0 until N_MELS) {
            val f = filters[m]
            for (t in 0 until FRAMES) {
                val p = power[t]
                var s = 0f
                for (k in 0 until BINS) s += f[k] * p[k]
                val l = log10(max(s, 1e-10f)).toFloat()
                out[m * FRAMES + t] = l
                if (l > mx) mx = l
            }
        }
        val floor = mx - 8f
        for (i in out.indices) out[i] = (max(out[i], floor) + 4f) / 4f
        return out
    }

    fun close() { pool.shutdownNow() }
}
