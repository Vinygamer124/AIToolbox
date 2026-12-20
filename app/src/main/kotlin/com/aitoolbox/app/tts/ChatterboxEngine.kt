package com.aitoolbox.app.tts

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Chatterbox (Resemble AI) bản ONNX của onnx-community, 4 phần chạy nối tiếp:
 *  speech_encoder   : âm thanh mẫu 24 kHz → (điều kiện giọng, token mẫu, x-vector, đặc trưng mẫu)
 *  embed_tokens     : token chữ / token tiếng → embedding
 *  language_model   : LLaMA có KV-cache, sinh token tiếng (25 token ≈ 1 giây)
 *  conditional_decoder : token tiếng + giọng → sóng âm 24 kHz
 * Quy trình theo ví dụ Python trong thẻ model; CHƯA kiểm chứng trên máy thật.
 */
class ChatterboxEngine(
    private val dir: File,
    private val threads: Int,
    ref24k: FloatArray,
    private val turbo: Boolean = false,
) : TtsEngine {
    /** Tên file theo thư mục mô hình (có hậu tố _q4… tuỳ bản đã tải). */
    private fun find(prefix: String): String =
        dir.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(".onnx") }?.minByOrNull { it.name.length }?.name
            ?: error("Thiếu file $prefix*.onnx")

    override val sampleRate = 24000
    private val env = OrtEnvironment.getEnvironment()
    private val tok = BpeTokenizer(File(dir, "tokenizer.json"))
    private val ref: FloatArray = ref24k.copyOf().also { Dsp.normalize(it, 0.9f) }
    private val rng = Random()

    private class Cond(
        val condEmb: FloatArray, val condShape: LongArray,
        val promptTok: LongArray,
        val xvec: FloatArray, val xvecShape: LongArray,
        val feat: FloatArray, val featShape: LongArray,
    )

    private fun session(name: String) = env.createSession(File(dir, name).absolutePath, TtsOrt.options(threads))

    private fun longs(t: OnnxTensor): LongArray = when ((t.info).type) {
        OnnxJavaType.INT64 -> t.longBuffer.let { b -> LongArray(b.remaining()).also { b.get(it) } }
        OnnxJavaType.INT32 -> t.intBuffer.let { b -> LongArray(b.remaining()) { b.get().toLong() } }
        else -> error("Kiểu token không hỗ trợ: ${t.info.type}")
    }

    private fun encodeReference(): Cond {
        val se = session(find("speech_encoder"))
        try {
            val inp = OnnxTensor.createTensor(env, FloatBuffer.wrap(ref), longArrayOf(1, ref.size.toLong()))
            try {
                if (se.outputNames.size < 4) error("speech_encoder có ${se.outputNames.size} đầu ra, cần 4")
                val res = se.run(mapOf(se.inputNames.first() to inp))
                try {
                    val c = res.get(0) as OnnxTensor
                    val p = res.get(1) as OnnxTensor
                    val x = res.get(2) as OnnxTensor
                    val f = res.get(3) as OnnxTensor
                    // Sao chép ra mảng JVM để giải phóng speech_encoder (rất nặng) ngay sau đây.
                    return Cond(
                        TtsOrt.floats(c), c.info.shape, longs(p),
                        TtsOrt.floats(x), x.info.shape, TtsOrt.floats(f), f.info.shape,
                    )
                } finally { res.close() }
            } finally { inp.close() }
        } finally { se.close() }
    }

    // ------------------------------------------------------------------ sinh token tiếng
    private fun sample(l: FloatArray, gen: List<Int>): Int {
        for (t in gen.toSet()) if (t in l.indices) l[t] = if (l[t] > 0) l[t] / REP_PENALTY else l[t] * REP_PENALTY
        val k = 64
        val idx = IntArray(k) { -1 }; val vals = FloatArray(k) { -Float.MAX_VALUE }
        for (i in l.indices) {
            val v = l[i] / TEMPERATURE
            if (v > vals[k - 1]) {
                var j = k - 1
                while (j > 0 && vals[j - 1] < v) { vals[j] = vals[j - 1]; idx[j] = idx[j - 1]; j-- }
                vals[j] = v; idx[j] = i
            }
        }
        val mx = vals[0]
        var sum = 0.0
        val p = DoubleArray(k)
        for (i in 0 until k) { if (idx[i] < 0) break; p[i] = exp((vals[i] - mx).toDouble()); sum += p[i] }
        var cum = 0.0; var cut = k
        for (i in 0 until k) { if (idx[i] < 0) { cut = i; break }; cum += p[i] / sum; if (cum >= TOP_P) { cut = i + 1; break } }
        var tot = 0.0; for (i in 0 until cut) tot += p[i]
        var r = rng.nextDouble() * tot
        for (i in 0 until cut) { r -= p[i]; if (r <= 0) return idx[i] }
        return idx[0]
    }

    private fun puncNorm(t0: String): String {
        var t = t0.trim()
        if (t.isEmpty()) return "."
        if (t[0].isLowerCase()) t = t[0].uppercaseChar() + t.drop(1)
        t = t.replace(Regex("\\s+"), " ")
        val reps = listOf(
            "..." to ", ", "…" to ", ", ":" to ",", " - " to ", ", ";" to ", ", "—" to "-", "–" to "-",
            " ," to ",", "“" to "\"", "”" to "\"", "‘" to "'", "’" to "'",
        )
        for ((a, b) in reps) t = t.replace(a, b)
        t = t.trimEnd(' ')
        if (t.isNotEmpty() && t.last() !in ".!?-,") t += "."
        return t
    }

    private fun toks(ids: IntArray) = LongArray(ids.size) { ids[it].toLong() }

    override fun synthesize(
        text: String, opts: TtsOptions, shouldStop: () -> Boolean, onProgress: (Float, String) -> Unit,
    ): FloatArray {
        val chunks = TextNorm.chunks(TextNorm.forLang(text, "eng"), 160)
        if (chunks.isEmpty()) error("Không có chữ để đọc")

        onProgress(0f, "Phân tích giọng mẫu…")
        val cond = encodeReference()
        if (shouldStop()) error("Đã huỷ")

        // ---- Giai đoạn A: sinh token tiếng cho từng câu (nạp embed + LM, xong thì giải phóng) ----
        val speech = ArrayList<IntArray>()
        val emb = session(find("embed_tokens"))
        val lm = session(find("language_model"))
        try {
            val pastNames = lm.inputNames.filter { it.startsWith("past_key_values.") }.sortedWith(
                compareBy({ Regex("\\.(\\d+)\\.").find(it)!!.groupValues[1].toInt() }, { if (it.endsWith(".key")) 0 else 1 })
            )
            if (pastNames.isEmpty()) error("language_model không có KV-cache (past_key_values.*)")
            val pastInfo = lm.inputInfo[pastNames.first()]!!.info as ai.onnxruntime.TensorInfo
            if (pastInfo.type == OnnxJavaType.FLOAT16) error("Bản fp16 / q4f16 chưa hỗ trợ trên CPU: hãy dùng bản q4")
            val pastShape = pastInfo.shape
            val heads = pastShape.getOrElse(1) { 16 }.let { if (it > 0) it else 16 }
            val hdim = pastShape.getOrElse(3) { 64 }.let { if (it > 0) it else 64 }
            val hidden = cond.condShape.last().toInt()
            val needPos = lm.inputNames.contains("position_ids")

            for ((ci, ch) in chunks.withIndex()) {
                if (shouldStop()) error("Đã huỷ")
                onProgress(ci / chunks.size.toFloat() * 0.8f, "Sinh giọng câu ${ci + 1}/${chunks.size}…")
                val ids = tok.encode(puncNorm(ch.text))
                val pos = LongArray(ids.size) { if (ids[it] >= START_SPEECH) 0L else (it - 1).toLong() }
                var e = embed(emb, toks(ids), pos, opts.exaggeration)
                var embeds = FloatArray(cond.condEmb.size + e.size).also {
                    System.arraycopy(cond.condEmb, 0, it, 0, cond.condEmb.size)
                    System.arraycopy(e, 0, it, cond.condEmb.size, e.size)
                }
                var seq = embeds.size / hidden
                var attLen = seq
                var pastLen = 0
                val gen = ArrayList<Int>(); gen += START_SPEECH
                val maxNew = min(800, 40 + ch.text.length * 5)

                var prev: OrtSession.Result? = null
                val owned = ArrayList<OnnxTensor>()
                var past = LinkedHashMap<String, OnnxTensor>()
                for (nm in pastNames) {
                    val z = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(1, heads.toLong(), 0, hdim.toLong()))
                    owned += z; past[nm] = z
                }
                try {
                    for (step in 0 until maxNew) {
                        if (shouldStop()) error("Đã huỷ")
                        val inputs = HashMap<String, OnnxTensor>()
                        val tEmb = OnnxTensor.createTensor(env, FloatBuffer.wrap(embeds), longArrayOf(1, seq.toLong(), hidden.toLong()))
                        val tMask = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(attLen) { 1L }), longArrayOf(1, attLen.toLong()))
                        inputs["inputs_embeds"] = tEmb; inputs["attention_mask"] = tMask
                        var tPos: OnnxTensor? = null
                        if (needPos) {
                            tPos = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(seq) { (pastLen + it).toLong() }), longArrayOf(1, seq.toLong()))
                            inputs["position_ids"] = tPos
                        }
                        inputs.putAll(past)
                        val res = lm.run(inputs)
                        tEmb.close(); tMask.close(); tPos?.close()
                        owned.forEach { it.close() }; owned.clear()
                        prev?.close()
                        prev = res
                        val nPast = LinkedHashMap<String, OnnxTensor>()
                        for ((j, nm) in pastNames.withIndex()) nPast[nm] = res.get(1 + j) as OnnxTensor
                        past = nPast
                        pastLen += seq

                        val fb = (res.get(0) as OnnxTensor).floatBuffer
                        val vocab = fb.remaining() / seq
                        val logits = FloatArray(vocab)
                        fb.position((seq - 1) * vocab); fb.get(logits, 0, vocab)
                        val next = sample(logits, gen)
                        gen += next
                        if (next == STOP_SPEECH) break

                        e = embed(emb, longArrayOf(next.toLong()), longArrayOf((step + 1).toLong()), opts.exaggeration)
                        embeds = e; seq = 1; attLen += 1
                        onProgress((ci + min(1f, (step + 1f) / maxNew)) / chunks.size * 0.8f, "Sinh giọng câu ${ci + 1}/${chunks.size}…")
                    }
                } finally {
                    prev?.close(); owned.forEach { runCatching { it.close() } }
                }
                // bỏ token bắt đầu / kết thúc và mọi id ngoài bảng mã tiếng
                speech += gen.drop(1).filter { it < START_SPEECH }.toIntArray()
            }
        } finally { runCatching { emb.close() }; runCatching { lm.close() } }

        // ---- Giai đoạn B: token tiếng → sóng âm ----
        onProgress(0.8f, "Tạo âm thanh…")
        val dec = session(find("conditional_decoder"))
        val out = ArrayList<FloatArray>()
        var total = 0
        try {
            val names = dec.inputNames.toList()
            val nTok = names.firstOrNull { it.contains("token") } ?: names[0]
            val nEmb = names.firstOrNull { it.contains("embed") } ?: names[1]
            val nFeat = names.firstOrNull { it.contains("feat") } ?: names[2]
            for ((ci, toksI) in speech.withIndex()) {
                if (shouldStop()) error("Đã huỷ")
                if (toksI.isEmpty()) continue
                onProgress(0.8f + 0.2f * ci / speech.size, "Tạo âm thanh câu ${ci + 1}/${speech.size}…")
                val tail = if (turbo) 3 else 0               // Turbo: thêm 3 token im lặng ở cuối
                val all = LongArray(cond.promptTok.size + toksI.size + tail)
                System.arraycopy(cond.promptTok, 0, all, 0, cond.promptTok.size)
                for (i in toksI.indices) all[cond.promptTok.size + i] = toksI[i].toLong()
                for (i in 0 until tail) all[cond.promptTok.size + toksI.size + i] = SILENCE_TOKEN.toLong()
                val tT = OnnxTensor.createTensor(env, LongBuffer.wrap(all), longArrayOf(1, all.size.toLong()))
                val tE = OnnxTensor.createTensor(env, FloatBuffer.wrap(cond.xvec), cond.xvecShape)
                val tF = OnnxTensor.createTensor(env, FloatBuffer.wrap(cond.feat), cond.featShape)
                val pcm = try {
                    dec.run(mapOf(nTok to tT, nEmb to tE, nFeat to tF)).use { r -> TtsOrt.floats(r.get(0) as OnnxTensor) }
                } finally { tT.close(); tE.close(); tF.close() }
                var w = Dsp.trimSilence(pcm, sampleRate, 40)
                Dsp.fadeEdges(w, sampleRate)
                val sp = opts.speed.toDouble().coerceIn(0.5, 2.0)
                if (sp != 1.0) w = Dsp.timeScale(w, sp, sampleRate)
                out += w; total += w.size
                val gap = FloatArray((sampleRate * chunks[min(ci, chunks.lastIndex)].pauseMs / 1000 / sp).toInt())
                out += gap; total += gap.size
            }
        } finally { runCatching { dec.close() } }
        if (total == 0) error("Mô hình không sinh được âm thanh. Thử mẫu giọng sạch hơn hoặc văn bản ngắn hơn.")
        onProgress(1f, "Xong")
        val allPcm = FloatArray(total); var o = 0
        for (a in out) { System.arraycopy(a, 0, allPcm, o, a.size); o += a.size }
        return allPcm
    }

    private fun embed(emb: OrtSession, ids: LongArray, pos: LongArray, exag: Float): FloatArray {
        val shape = longArrayOf(1, ids.size.toLong())
        val tIds = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape)
        val tPos = OnnxTensor.createTensor(env, LongBuffer.wrap(pos), shape)
        val tEx = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(exag.coerceIn(0f, 2f))), longArrayOf(1))
        try {
            val inputs = HashMap<String, OnnxTensor>()
            inputs["input_ids"] = tIds
            if (emb.inputNames.contains("position_ids")) inputs["position_ids"] = tPos
            if (emb.inputNames.contains("exaggeration")) inputs["exaggeration"] = tEx
            return emb.run(inputs).use { r -> TtsOrt.floats(r.get(0) as OnnxTensor) }
        } finally { tIds.close(); tPos.close(); tEx.close() }
    }

    override fun close() {}

    private companion object {
        const val START_SPEECH = 6561
        const val STOP_SPEECH = 6562
        const val SILENCE_TOKEN = 4299
        const val REP_PENALTY = 1.2f
        const val TEMPERATURE = 0.8f
        const val TOP_P = 0.95
    }
}
