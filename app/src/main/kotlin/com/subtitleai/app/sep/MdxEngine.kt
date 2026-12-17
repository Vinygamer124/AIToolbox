package com.subtitleai.app.sep

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import com.subtitleai.app.asr.Throttle
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Chạy mô hình MDX-Net (ONNX) giống quy trình của UVR:
 *  trộn stereo 44,1 kHz -> cắt khối (hop*(dimT-1) mẫu) -> STFT (n_fft, hop 1024, Hann, center/reflect)
 *  -> ONNX -> iSTFT -> bỏ n_fft/2 mẫu mỗi đầu khối -> nối lại.
 * Đầu ra ghi thẳng ra WAV theo luồng nên không giữ cả bài trong RAM.
 */
class MdxEngine(dir: File, private val spec: SepModelSpec, private val threads: Int) : Closeable {
    private companion object { const val HOP = 1024 }

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inName: String
    private val dimF: Int
    private val dimT: Int
    private val nFft = spec.nFft
    private val nBins = nFft / 2 + 1
    private val trim = nFft / 2
    private val chunk: Int
    private val gen: Int
    private val window = DoubleArray(nFft)
    private val invEnv: DoubleArray

    private val workers = threads.coerceIn(1, 4)
    private val pool = Executors.newFixedThreadPool(workers) { r -> Thread(r, "mdx-fft").apply { isDaemon = true } }
    private val ffts: Array<MixedFft>
    private val wRe: Array<DoubleArray>
    private val wIm: Array<DoubleArray>
    private val oRe: Array<DoubleArray>
    private val oIm: Array<DoubleArray>
    private val accL: Array<DoubleArray>
    private val accR: Array<DoubleArray>

    private val specArr: FloatArray
    private val predArr: FloatArray
    private val negArr: FloatArray
    private val inBuf: java.nio.FloatBuffer

    init {
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            addConfigEntry("session.intra_op.allow_spinning", "0")
        }
        session = env.createSession(File(dir, "model.onnx").absolutePath, opts)
        inName = session.inputNames.first()
        val shape = (session.inputInfo[inName]!!.info as TensorInfo).shape
        // Đối chiếu với thông số khai báo: lệch dim_f nghĩa là sai mô hình / sai cấu hình.
        if (shape.size == 4 && shape[2] > 0 && shape[2].toInt() != spec.dimF)
            error("Mô hình có dim_f=${shape[2]} nhưng cấu hình là ${spec.dimF}")
        dimF = spec.dimF
        dimT = if (shape.size == 4 && shape[3] > 0) shape[3].toInt() else spec.dimT
        chunk = HOP * (dimT - 1)
        gen = chunk - 2 * trim
        if (gen <= 0) error("Khối quá ngắn so với n_fft")

        for (i in 0 until nFft) window[i] = 0.5 - 0.5 * cos(2.0 * PI * i / nFft)   // Hann tuần hoàn (như torch.hann_window)
        // Đường bao tổng w² của overlap-add (chỉ phụ thuộc số khung) -> nghịch đảo dùng cho mọi khối.
        val env0 = DoubleArray(chunk + nFft)
        for (t in 0 until dimT) for (j in 0 until nFft) env0[t * HOP + j] += window[j] * window[j]
        invEnv = DoubleArray(env0.size) { 1.0 / max(env0[it], 1e-11) }

        ffts = Array(workers) { MixedFft(nFft) }
        wRe = Array(workers) { DoubleArray(nFft) }
        wIm = Array(workers) { DoubleArray(nFft) }
        oRe = Array(workers) { DoubleArray(nFft) }
        oIm = Array(workers) { DoubleArray(nFft) }
        accL = Array(workers) { DoubleArray(chunk + nFft) }
        accR = Array(workers) { DoubleArray(chunk + nFft) }

        val n = 4 * dimF * dimT
        specArr = FloatArray(n); predArr = FloatArray(n); negArr = FloatArray(n)
        inBuf = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    }

    private fun parallel(count: Int, body: (w: Int, from: Int, to: Int) -> Unit) {
        if (workers == 1) { body(0, 0, count); return }
        val per = (count + workers - 1) / workers
        val fs = ArrayList<java.util.concurrent.Future<*>>()
        for (w in 0 until workers) {
            val a = w * per; val b = min(count, a + per)
            if (a < b) fs += pool.submit(Runnable { body(w, a, b) })
        }
        fs.forEach { it.get() }
    }

    /** STFT hai kênh cùng lúc: ghép L + i·R vào một FFT rồi tách lại theo tính đối xứng Hermite. */
    private fun stft(l: FloatArray, r: FloatArray, out: FloatArray) {
        val plane = dimF * dimT
        parallel(dimT) { w, t0, t1 ->
            val fft = ffts[w]; val re = wRe[w]; val im = wIm[w]; val yr = oRe[w]; val yi = oIm[w]
            for (t in t0 until t1) {
                val base = t * HOP - trim
                for (j in 0 until nFft) {
                    var q = base + j                       // chỉ số trong tín hiệu gốc, đệm reflect hai đầu
                    if (q < 0) q = -q else if (q >= chunk) q = 2 * (chunk - 1) - q
                    val wv = window[j]
                    re[j] = l[q] * wv; im[j] = r[q] * wv
                }
                fft.forward(re, im, yr, yi)
                for (k in 0 until dimF) {
                    val idx = k * dimT + t
                    if (k < 3) {                           // UVR xoá 3 bin thấp nhất
                        out[idx] = 0f; out[plane + idx] = 0f; out[2 * plane + idx] = 0f; out[3 * plane + idx] = 0f
                        continue
                    }
                    val k2 = nFft - k
                    val zr = yr[k]; val zi = yi[k]; val zr2 = yr[k2]; val zi2 = yi[k2]
                    out[idx] = (0.5 * (zr + zr2)).toFloat()                 // L re
                    out[plane + idx] = (0.5 * (zi - zi2)).toFloat()         // L im
                    out[2 * plane + idx] = (0.5 * (zi + zi2)).toFloat()     // R re
                    out[3 * plane + idx] = (-0.5 * (zr - zr2)).toFloat()    // R im
                }
            }
        }
    }

    /** iSTFT + overlap-add; chỉ tính phần giữa khối [trim, chunk-trim) vì phần biên bị bỏ. */
    private fun istft(pred: FloatArray, outL: FloatArray, outR: FloatArray) {
        val plane = dimF * dimT
        // Xoá hết bộ đệm trước (kể cả worker không nhận khung nào) để không cộng nhầm dữ liệu khối trước.
        for (w in 0 until workers) { java.util.Arrays.fill(accL[w], 0.0); java.util.Arrays.fill(accR[w], 0.0) }
        parallel(dimT) { w, t0, t1 ->
            val fft = ffts[w]; val zr = wRe[w]; val zi = wIm[w]; val yr = oRe[w]; val yi = oIm[w]
            val aL = accL[w]; val aR = accR[w]
            val inv = 1.0 / nFft
            for (t in t0 until t1) {
                java.util.Arrays.fill(zr, 0.0); java.util.Arrays.fill(zi, 0.0)
                for (k in 0 until dimF) {
                    val idx = k * dimT + t
                    val lr = pred[idx].toDouble(); val li = pred[plane + idx].toDouble()
                    val rr = pred[2 * plane + idx].toDouble(); val ri = pred[3 * plane + idx].toDouble()
                    if (k == 0) { zr[0] = lr; zi[0] = rr; continue }     // DC: phần ảo bị bỏ (như irfft)
                    zr[k] = lr - ri; zi[k] = li + rr                     // Z = Ls + i·Rs
                    val k2 = nFft - k
                    if (k2 >= nBins) { zr[k2] = lr + ri; zi[k2] = -li + rr }   // nửa đối xứng: conj
                }
                fft.inverseUnscaled(zr, zi, yr, yi)                      // yr = l·n, yi = r·n
                val s = t * HOP
                for (j in 0 until nFft) {
                    val wv = window[j] * inv
                    aL[s + j] += yr[j] * wv
                    aR[s + j] += yi[j] * wv
                }
            }
        }
        for (i in trim until chunk - trim) {
            var sl = 0.0; var sr = 0.0
            for (w in 0 until workers) { sl += accL[w][i + trim]; sr += accR[w][i + trim] }
            val e = invEnv[i + trim]
            outL[i] = (sl * e).toFloat(); outR[i] = (sr * e).toFloat()
        }
    }

    private fun runModel(input: FloatArray, out: FloatArray) {
        inBuf.clear(); inBuf.put(input); inBuf.rewind()
        val shape = longArrayOf(1, 4, dimF.toLong(), dimT.toLong())
        OnnxTensor.createTensor(env, inBuf, shape).use { t ->
            session.run(mapOf(inName to t)).use { res ->
                val o = res.get(0) as OnnxTensor
                o.floatBuffer.get(out)
            }
        }
    }

    private fun predict(denoise: Boolean) {
        runModel(specArr, predArr)
        if (denoise) {                                  // trung bình f(x) và −f(−x): giảm nhiễu nhưng chậm gấp đôi
            for (i in specArr.indices) negArr[i] = -specArr[i]
            runModel(negArr, specArr)                   // dùng lại specArr làm bộ đệm đầu ra
            for (i in predArr.indices) predArr[i] = (predArr[i] - specArr[i]) * 0.5f
        }
    }

    /**
     * @param vocalOut / musicOut  null = không ghi stem đó.
     */
    fun separate(
        pcm: StereoPcm,
        vocalOut: WavWriter?, musicOut: WavWriter?,
        denoise: Boolean, throttle: Throttle,
        shouldStop: () -> Boolean, onProgress: (Float) -> Unit,
    ) {
        val total = pcm.frames
        val nChunks = ((total + gen - 1) / gen).toInt()
        val l = FloatArray(chunk); val r = FloatArray(chunk)
        val oL = FloatArray(chunk); val oR = FloatArray(chunk)
        val pL = FloatArray(gen); val pR = FloatArray(gen)
        val sL = FloatArray(gen); val sR = FloatArray(gen)
        val comp = spec.compensate
        for (ci in 0 until nChunks) {
            if (shouldStop()) return
            throttle.waitIfNeeded(shouldStop)
            if (shouldStop()) return
            pcm.read(ci.toLong() * gen - trim, chunk, l, r)
            stft(l, r, specArr)
            if (shouldStop()) return
            predict(denoise)
            istft(predArr, oL, oR)
            val n = min(gen.toLong(), total - ci.toLong() * gen).toInt()
            for (j in 0 until n) {
                val a = oL[trim + j] * comp; val b = oR[trim + j] * comp
                pL[j] = a; pR[j] = b                       // stem chính
                sL[j] = l[trim + j] - a; sR[j] = r[trim + j] - b   // phần còn lại = trộn − stem chính
            }
            if (spec.primaryIsVocal) { vocalOut?.write(pL, pR, n); musicOut?.write(sL, sR, n) }
            else { musicOut?.write(pL, pR, n); vocalOut?.write(sL, sR, n) }
            onProgress((ci + 1f) / nChunks)
        }
    }

    override fun close() {
        runCatching { pool.shutdownNow() }
        runCatching { session.close() }
    }
}
