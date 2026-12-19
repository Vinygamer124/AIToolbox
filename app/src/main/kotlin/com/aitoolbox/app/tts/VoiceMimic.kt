package com.aitoolbox.app.tts

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * "Nhân bản nhẹ" bằng xử lý tín hiệu, không cần mô hình thần kinh: lấy giọng của một mô hình có sẵn rồi
 *  1) dịch cao độ trung vị về gần giọng mẫu (đổi tốc độ phát + WSOLA trả lại độ dài, kéo theo dải formant),
 *  2) áp bộ lọc theo đường bao phổ trung bình dài hạn của giọng mẫu (sáng / trầm / hơi thở).
 * Kết quả chỉ GẦN âm sắc và cao độ của mẫu, không tái tạo được cách phát âm riêng như mô hình thần kinh.
 */
object VoiceMimic {
    private const val N = 1024
    private const val HOP = 256

    fun apply(x: FloatArray, sr: Int, ref: FloatArray, refSr: Int, strength: Float): FloatArray {
        val s = strength.coerceIn(0f, 1f)
        if (x.size < N * 2 || s <= 0f) return x
        val r = Dsp.resample(ref, refSr, sr)
        var y = x

        val fx = medianF0(x, sr)
        val fr = medianF0(r, sr)
        if (fx > 0 && fr > 0) {
            val ratio = (fr / fx).pow((0.9 * s)).coerceIn(0.7, 1.45)
            if (abs(ratio - 1.0) > 0.02) {
                val shifted = Dsp.resampleStep(y, ratio)       // cao độ ×ratio, ngắn đi ratio lần
                y = Dsp.timeScale(shifted, 1.0 / ratio, sr)     // kéo dài lại về độ dài cũ
            }
        }

        val ly = avgLogSpectrum(y)
        val lr = avgLogSpectrum(r)
        if (ly != null && lr != null) {
            val diff = DoubleArray(N / 2 + 1) { lr[it] - ly[it] }
            val sm = smooth(diff, 16)
            val binHz = sr.toDouble() / N
            val g = DoubleArray(N / 2 + 1) { k ->
                if (k * binHz < 80.0) 1.0 else exp((sm[k] * 0.85 * s).coerceIn(-1.2, 1.2))
            }
            y = applyGain(y, g)
        }
        Dsp.normalize(y, 0.92f)
        return y
    }

    // ------------------------------------------------------------------ cao độ
    private fun medianF0(x: FloatArray, sr: Int): Double {
        val s = Dsp.resample(x, sr, 8000)
        val frame = 320; val hop = 80
        val minLag = 20; val maxLag = 114
        if (s.size < frame + maxLag + 1) return 0.0
        var maxRms = 0.0
        var p = 0
        while (p + frame <= s.size) { maxRms = max(maxRms, Dsp.rms(s, p, p + frame)); p += hop }
        if (maxRms < 1e-4) return 0.0
        val f0s = ArrayList<Double>()
        val r = DoubleArray(maxLag + 2)
        p = 0
        while (p + frame + maxLag < s.size) {
            if (Dsp.rms(s, p, p + frame) < maxRms * 0.1) { p += hop; continue }
            var e0 = 0.0
            for (i in 0 until frame) e0 += s[p + i] * s[p + i]
            var rmax = 0.0
            for (lag in minLag - 1..maxLag + 1) {
                var c = 0.0; var e1 = 0.0
                for (i in 0 until frame) { c += s[p + i] * s[p + i + lag]; e1 += s[p + i + lag] * s[p + i + lag] }
                r[lag] = c / sqrt(e0 * e1 + 1e-12)
                if (lag in minLag..maxLag) rmax = max(rmax, r[lag])
            }
            if (rmax >= 0.5) {
                for (lag in minLag..maxLag) {
                    if (r[lag] >= 0.9 * rmax && r[lag] >= r[lag - 1] && r[lag] >= r[lag + 1]) { f0s += 8000.0 / lag; break }
                }
            }
            p += hop
        }
        if (f0s.size < 5) return 0.0
        f0s.sort()
        return f0s[f0s.size / 2]
    }

    // ------------------------------------------------------------------ đường bao phổ
    private fun hann() = DoubleArray(N) { 0.5 - 0.5 * cos(2.0 * PI * it / N) }

    /** Trung bình ln|X| trên các khung có tiếng (bỏ khung im lặng). */
    private fun avgLogSpectrum(x: FloatArray): DoubleArray? {
        val frames = (x.size - N) / HOP + 1
        if (frames < 4) return null
        val energy = DoubleArray(frames) { f -> Dsp.rms(x, f * HOP, f * HOP + N) }
        val maxE = energy.max()
        if (maxE < 1e-4) return null
        val fft = Fft(N); val w = hann()
        val re = DoubleArray(N); val im = DoubleArray(N)
        val acc = DoubleArray(N / 2 + 1)
        var cnt = 0
        for (f in 0 until frames) {
            if (energy[f] < maxE * 0.15) continue
            for (i in 0 until N) { re[i] = x[f * HOP + i] * w[i]; im[i] = 0.0 }
            fft.transform(re, im, false)
            for (k in 0..N / 2) acc[k] += ln(sqrt(re[k] * re[k] + im[k] * im[k]) + 1e-6)
            cnt++
        }
        if (cnt < 3) return null
        for (k in acc.indices) acc[k] /= cnt
        return smooth(acc, 6)
    }

    private fun smooth(a: DoubleArray, half: Int): DoubleArray {
        val out = DoubleArray(a.size)
        for (i in a.indices) {
            val lo = max(0, i - half); val hi = min(a.size - 1, i + half)
            var s = 0.0; for (j in lo..hi) s += a[j]
            out[i] = s / (hi - lo + 1)
        }
        return out
    }

    /** STFT (Hann, hop N/4) nhân độ lợi theo tần số rồi cộng chồng; Hann² với hop N/4 cộng lại bằng 1,5. */
    private fun applyGain(x: FloatArray, g: DoubleArray): FloatArray {
        val fft = Fft(N); val w = hann()
        val re = DoubleArray(N); val im = DoubleArray(N)
        val out = FloatArray(x.size)
        var p = -(N - HOP)
        while (p < x.size) {
            for (i in 0 until N) { val idx = p + i; re[i] = if (idx in x.indices) x[idx] * w[i] else 0.0; im[i] = 0.0 }
            fft.transform(re, im, false)
            for (k in 0..N / 2) {
                re[k] *= g[k]; im[k] *= g[k]
                if (k in 1 until N / 2) { re[N - k] = re[k]; im[N - k] = -im[k] }
            }
            fft.transform(re, im, true)
            for (i in 0 until N) { val idx = p + i; if (idx in x.indices) out[idx] += (re[i] * w[i] / 1.5).toFloat() }
            p += HOP
        }
        return out
    }
}
