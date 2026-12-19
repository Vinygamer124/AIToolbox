package com.aitoolbox.app.tts

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** FFT luỹ thừa của 2 (mảng double), dùng cho bộ mô phỏng âm sắc. */
class Fft(val n: Int) {
    private val cosT = DoubleArray(n / 2) { cos(2.0 * PI * it / n) }
    private val sinT = DoubleArray(n / 2) { -kotlin.math.sin(2.0 * PI * it / n) }
    private val rev = IntArray(n).also { r ->
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    init { require(n >= 2 && (n and (n - 1)) == 0) { "FFT cần cỡ luỹ thừa của 2" } }

    /** Biến đổi tại chỗ. inverse = true: nghịch đảo (đã chia n). */
    fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val half = len / 2; val step = n / len
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + half) {
                    val wr = cosT[k]; val wi = if (inverse) -sinT[k] else sinT[k]
                    val xr = re[j + half] * wr - im[j + half] * wi
                    val xi = re[j + half] * wi + im[j + half] * wr
                    re[j + half] = re[j] - xr; im[j + half] = im[j] - xi
                    re[j] += xr; im[j] += xi
                    k += step
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }
}

object Dsp {
    /** y[i] = x(i·step): step > 1 lấy trung bình vùng (chống răng cưa), step ≤ 1 nội suy tuyến tính. */
    fun resampleStep(x: FloatArray, step: Double): FloatArray {
        if (x.isEmpty() || abs(step - 1.0) < 1e-9) return x.copyOf()
        val n = max(1, (x.size / step).toInt())
        val out = FloatArray(n)
        if (step > 1.0) {
            for (i in 0 until n) {
                val a = i * step; val b = min(x.size.toDouble(), a + step)
                var i0 = floor(a).toInt(); var acc = 0.0; var w = 0.0
                while (i0 < b && i0 < x.size) {
                    val ww = min(b, i0 + 1.0) - max(a, i0.toDouble())
                    if (ww > 0) { acc += x[i0] * ww; w += ww }
                    i0++
                }
                out[i] = if (w > 0) (acc / w).toFloat() else 0f
            }
        } else {
            for (i in 0 until n) {
                val p = i * step; val i0 = floor(p).toInt(); val f = (p - i0).toFloat()
                val a = x[min(i0, x.size - 1)]; val b = x[min(i0 + 1, x.size - 1)]
                out[i] = a + (b - a) * f
            }
        }
        return out
    }

    fun resample(x: FloatArray, from: Int, to: Int): FloatArray =
        if (from == to) x else resampleStep(x, from.toDouble() / to)

    /**
     * WSOLA: đổi độ dài mà GIỮ cao độ. rate > 1 = nhanh hơn (ngắn hơn), rate < 1 = chậm hơn.
     * Cửa sổ ~25 ms, tìm điểm ghép tốt nhất trong ±10 ms.
     */
    fun timeScale(x: FloatArray, rate: Double, sr: Int): FloatArray {
        if (x.size < 1024 || abs(rate - 1.0) < 0.01) return x
        var win = (sr * 0.025).toInt(); if (win % 2 == 1) win++
        val hop = win / 2
        val search = (sr * 0.010).toInt()
        val outLen = (x.size / rate).toInt() + win
        val out = FloatArray(outLen)
        val w = FloatArray(win) { (0.5 - 0.5 * cos(2.0 * PI * it / win)).toFloat() }
        var prev = 0
        for (i in 0 until win) out[i] += x[i] * w[i]
        var k = 1
        while (true) {
            val outPos = k * hop
            if (outPos + win > outLen) break
            val ideal = (k * hop * rate).toInt()
            if (ideal + win >= x.size) break
            val target = prev + hop                // phần "tự nhiên" nối tiếp đoạn trước
            var best = ideal; var bestScore = -Double.MAX_VALUE
            if (target + hop < x.size) {
                val lo = max(0, ideal - search); val hi = min(x.size - win - 1, ideal + search)
                var p = lo
                while (p <= hi) {
                    var s = 0.0; var i = 0
                    while (i < hop) { s += x[p + i] * x[target + i]; i += 2 }
                    if (s > bestScore) { bestScore = s; best = p }
                    p++
                }
            }
            for (i in 0 until win) out[outPos + i] += x[best + i] * w[i]
            prev = best
            k++
        }
        val len = min(outLen, (x.size / rate).toInt())
        return out.copyOf(len)
    }

    fun peak(x: FloatArray): Float { var m = 0f; for (v in x) { val a = abs(v); if (a > m) m = a }; return m }

    fun normalize(x: FloatArray, target: Float = 0.92f) {
        val p = peak(x); if (p < 1e-6f) return
        val g = target / p
        if (g < 1f || p < 0.5f) for (i in x.indices) x[i] *= g
    }

    fun rms(x: FloatArray, from: Int = 0, to: Int = x.size): Double {
        if (to <= from) return 0.0
        var s = 0.0; for (i in from until to) s += x[i] * x[i]
        return sqrt(s / (to - from))
    }

    /** Làm mờ 4 ms hai đầu để không bị tiếng "tách" khi ghép câu. */
    fun fadeEdges(x: FloatArray, sr: Int, ms: Int = 4) {
        val n = min(x.size / 2, sr * ms / 1000)
        for (i in 0 until n) { val g = i / n.toFloat(); x[i] *= g; x[x.size - 1 - i] *= g }
    }

    /** Cắt bớt im lặng đầu / cuối (giữ lại [keepMs] mỗi đầu). */
    fun trimSilence(x: FloatArray, sr: Int, keepMs: Int = 60): FloatArray {
        val thr = 0.004f
        var a = 0; while (a < x.size && abs(x[a]) < thr) a++
        var b = x.size - 1; while (b > a && abs(x[b]) < thr) b--
        if (a >= b) return x
        val keep = sr * keepMs / 1000
        return x.copyOfRange(max(0, a - keep), min(x.size, b + keep))
    }

    /** WAV 16-bit mono. */
    fun writeWav(file: File, pcm: FloatArray, sr: Int) {
        file.parentFile?.mkdirs()
        val data = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in pcm) data.putShort((v.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            val bytes = pcm.size * 2
            h.put("RIFF".toByteArray()); h.putInt(36 + bytes)
            h.put("WAVE".toByteArray()); h.put("fmt ".toByteArray())
            h.putInt(16); h.putShort(1); h.putShort(1)
            h.putInt(sr); h.putInt(sr * 2); h.putShort(2); h.putShort(16)
            h.put("data".toByteArray()); h.putInt(bytes)
            raf.write(h.array()); raf.write(data.array())
        }
    }
}
