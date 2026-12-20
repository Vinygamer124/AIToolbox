package com.aitoolbox.app.tts

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import kotlin.math.sqrt

/**
 * Pocket TTS (Kyutai) bản ONNX của btxev3. Cấu hình và danh sách trạng thái (KV-cache, bộ đệm Mimi) đọc từ bundle.json:
 *  text_conditioner : token → embedding chữ
 *  flow_lm_main     : (sequence, text_embeddings, state_*) → (conditioning, eos_logit, out_state_*)
 *  flow_lm_flow     : (c, s, t, x) → flow_dir  (vòng LSD chạy ở đây)
 *  mimi_decoder     : (latent, state_*) → audio_frame (1920 mẫu / khung, 12,5 khung/giây)
 *  mimi_encoder     : (audio 24 kHz) → embedding giọng (chỉ khi nhân bản)
 * Luồng theo mô tả trong thẻ model; tên tensor lấy từ session, CHƯA kiểm chứng trên máy thật.
 */
class PocketEngine(
    private val dir: File,
    private val spec: TtsModelSpec,
    private val threads: Int,
    private val refVoice24k: FloatArray? = null,
) : TtsEngine {
    override val sampleRate = 24000
    private val env = OrtEnvironment.getEnvironment()
    private val rng = Random()
    private val bundle = JSONObject(File(dir, "bundle.json").readText())
    private val latentDim = bundle.getInt("latent_dim")
    private val condDim = bundle.getInt("conditioning_dim")
    private val temperature = bundle.optDouble("default_temperature", 0.7)
    private val lsdSteps = bundle.optInt("default_lsd_steps", 1).coerceAtLeast(1)
    private val eosThreshold = bundle.optDouble("eos_threshold", -4.0).toFloat()
    private val minFramesBeforeEos = bundle.optInt("min_frames_before_eos", 3)
    private val maxTokens = bundle.optInt("max_token_per_chunk", 50)
    private val frameRate = bundle.optDouble("frame_rate", 12.5)
    private val spm = SentencePiece(File(dir, "tokenizer.model"))

    private class Slot(val inName: String, val outName: String, val dtype: String, val shape: LongArray, val fill: String)
    private class Snap(val slot: Slot, val shape: LongArray, val f: FloatArray?, val l: LongArray?, val b: BooleanArray?)

    private fun slots(key: String): List<Slot> {
        val arr = bundle.getJSONArray(key)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val sh = o.getJSONArray("shape")
            Slot(o.getString("input_name"), o.getString("output_name"), o.getString("dtype"),
                LongArray(sh.length()) { sh.getLong(it) }, o.optString("fill", "zeros"))
        }
    }

    private val lmSlots = slots("flow_lm_state_manifest")
    private val mimiSlots = slots("mimi_state_manifest")

    private fun session(name: String): OrtSession = env.createSession(File(dir, name).absolutePath, TtsOrt.options(threads))

    private fun fresh(s: Slot): OnnxTensor {
        val n = s.shape.fold(1L) { a, b -> a * b }.toInt()
        return when (s.dtype) {
            "int64" -> OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(n) { if (s.fill == "ones") 1L else 0L }), s.shape)
            "bool" -> OnnxTensor.createTensor(env, BooleanArray(n) { s.fill == "ones" })
            else -> OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(n) { if (s.fill == "ones") 1f else 0f }), s.shape)
        }
    }

    private fun snap(s: Slot, t: OnnxTensor): Snap {
        val shape = t.info.shape
        return when (t.info.type) {
            OnnxJavaType.INT64 -> Snap(s, shape, null, t.longBuffer.let { b -> LongArray(b.remaining()).also { b.get(it) } }, null)
            OnnxJavaType.BOOL -> Snap(s, shape, null, null, t.value as BooleanArray)
            else -> Snap(s, shape, TtsOrt.floats(t), null, null)
        }
    }

    private fun restore(sn: Snap): OnnxTensor = when {
        sn.l != null -> OnnxTensor.createTensor(env, LongBuffer.wrap(sn.l), sn.shape)
        sn.b != null -> OnnxTensor.createTensor(env, sn.b)
        else -> OnnxTensor.createTensor(env, FloatBuffer.wrap(sn.f!!), sn.shape)
    }

    private fun ft(data: FloatArray, vararg shape: Long) = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape)

    // ---------------------------------------------------------------- giọng
    private fun readNpyFloats(f: File): FloatArray {
        val b = f.readBytes()
        val ver = b[6].toInt()
        val hl = if (ver == 1) (ByteBuffer.wrap(b, 8, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF)
        else ByteBuffer.wrap(b, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val off = (if (ver == 1) 10 else 12) + hl
        val fb = ByteBuffer.wrap(b, off, b.size - off).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(fb.remaining()).also { fb.get(it) }
    }

    /** voices/<tên>.bin: int32 dim, int32 length (big-endian) rồi float32; tự dò thứ tự byte của float. */
    private fun readVoice(f: File): FloatArray {
        val b = f.readBytes()
        val head = ByteBuffer.wrap(b, 0, 8)
        val dim = head.int; val len = head.int
        if (dim != condDim) error("Giọng ${f.name} có dim $dim, mô hình cần $condDim")
        fun read(order: ByteOrder): FloatArray {
            val fb = ByteBuffer.wrap(b, 8, b.size - 8).order(order).asFloatBuffer()
            return FloatArray(minOf(fb.remaining(), dim * len)).also { fb.get(it) }
        }
        val le = read(ByteOrder.LITTLE_ENDIAN)
        val ok = le.take(256).all { it.isFinite() && kotlin.math.abs(it) < 1e4f }
        return if (ok) le else read(ByteOrder.BIG_ENDIAN)
    }

    // ---------------------------------------------------------------- chạy các đồ thị
    private class MainOut(val res: OrtSession.Result, val cond: FloatArray, val condShape: LongArray, val eos: Float)

    private fun runMain(
        fm: OrtSession, seq: FloatArray?, text: FloatArray?, textLen: Int, state: Map<String, OnnxTensor>,
    ): MainOut {
        val seqName = fm.inputNames.firstOrNull { it.contains("sequence") } ?: fm.inputNames.first()
        val textName = fm.inputNames.firstOrNull { it.contains("text") } ?: fm.inputNames.elementAt(1)
        val tSeq = ft(seq ?: FloatArray(0), 1L, if (seq == null) 0L else 1L, latentDim.toLong())
        val tTxt = ft(text ?: FloatArray(0), 1L, textLen.toLong(), condDim.toLong())
        val inputs = HashMap<String, OnnxTensor>(state)
        inputs[seqName] = tSeq; inputs[textName] = tTxt
        val res = try { fm.run(inputs) } finally { tSeq.close(); tTxt.close() }
        val outs = fm.outputNames.toList()
        val condName = outs.firstOrNull { !it.startsWith("out_state") && !it.contains("eos") } ?: outs[0]
        val eosName = outs.firstOrNull { it.contains("eos") } ?: outs[1]
        val c = res.get(condName).get() as OnnxTensor
        val e = res.get(eosName).get() as OnnxTensor
        return MainOut(res, TtsOrt.floats(c), c.info.shape, TtsOrt.floats(e).firstOrNull() ?: -10f)
    }

    private fun stateFrom(res: OrtSession.Result, list: List<Slot>): Map<String, OnnxTensor> {
        val m = LinkedHashMap<String, OnnxTensor>()
        for (s in list) m[s.inName] = res.get(s.outName).get() as OnnxTensor
        return m
    }

    private fun flowStep(ff: OrtSession, cond: FloatArray, condShape: LongArray): FloatArray {
        val x = FloatArray(latentDim) { (rng.nextGaussian() * sqrt(temperature)).toFloat() }
        val names = ff.inputNames
        val cName = if ("c" in names) "c" else names.first()
        val cInfo = ff.inputInfo[cName]!!.info as TensorInfo
        val cShape = if (cInfo.shape.size == 3) longArrayOf(1, 1, cond.size.toLong()) else longArrayOf(1, cond.size.toLong())
        for (i in 0 until lsdSteps) {
            val tc = ft(cond, *cShape)
            val tx = ft(x, 1L, latentDim.toLong())
            val extra = ArrayList<OnnxTensor>()
            val inputs = HashMap<String, OnnxTensor>()
            inputs[cName] = tc; inputs["x"] = tx
            for ((nm, v) in listOf("s" to i.toFloat() / lsdSteps, "t" to (i + 1f) / lsdSteps)) {
                if (nm in names) {
                    val rank = (ff.inputInfo[nm]!!.info as TensorInfo).shape.size
                    val t = ft(floatArrayOf(v), *LongArray(maxOf(rank, 1)) { 1L }); extra += t; inputs[nm] = t
                }
            }
            try {
                ff.run(inputs).use { r ->
                    val d = TtsOrt.floats(r.get(0) as OnnxTensor)
                    for (k in x.indices) x[k] += d[k] / lsdSteps
                }
            } finally { tc.close(); tx.close(); extra.forEach { it.close() } }
        }
        return x
    }

    // ---------------------------------------------------------------- văn bản
    private fun prep(t0: String): String {
        var t = t0.trim()
        val rep = bundle.optJSONObject("replace_characters")
        if (rep != null) for (k in rep.keys()) t = t.replace(k, rep.getString(k))
        if (bundle.optBoolean("remove_semicolons", false)) t = t.replace(";", ",")
        if (bundle.optBoolean("capitalize_first_letter", true) && t.isNotEmpty()) t = t[0].uppercaseChar() + t.drop(1)
        if (bundle.optBoolean("append_terminal_punctuation", true) && t.isNotEmpty() && t.last() !in ".!?…") t += "."
        if (bundle.optBoolean("pad_with_spaces_for_short_inputs", false) && t.split(' ').size < 5) t = " ".repeat(8) + t
        return t
    }

    /** Cắt thêm theo từ nếu một câu vượt quá số token tối đa của mỗi đoạn. */
    private fun splitByTokens(text: String): List<String> {
        if (spm.encode(text).size <= maxTokens) return listOf(text)
        val out = ArrayList<String>(); var cur = StringBuilder()
        for (w in text.split(' ')) {
            val cand = if (cur.isEmpty()) w else "$cur $w"
            if (cur.isNotEmpty() && spm.encode(cand).size > maxTokens) { out += cur.toString(); cur = StringBuilder(w) }
            else { cur = StringBuilder(cand) }
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    // ---------------------------------------------------------------- tổng hợp
    override fun synthesize(
        text: String, opts: TtsOptions, shouldStop: () -> Boolean, onProgress: (Float, String) -> Unit,
    ): FloatArray {
        val lang = if (spec.lang == "eng") "eng" else ""
        val pieces = ArrayList<TtsChunk>()
        for (c in TextNorm.chunks(TextNorm.forLang(text, lang), 160))
            splitByTokens(prep(c.text)).forEach { pieces += TtsChunk(it, c.pauseMs) }
        if (pieces.isEmpty()) error("Không có chữ để đọc")

        // Giọng: nhân bản từ âm thanh mẫu hoặc giọng có sẵn.
        onProgress(0f, "Chuẩn bị giọng…")
        val voice: FloatArray = if (refVoice24k != null) encodeVoice(refVoice24k) else {
            val id = opts.voice?.takeIf { File(dir, "voice_$it.bin").exists() }
                ?: spec.voices.firstOrNull { File(dir, "voice_${it.id}.bin").exists() }?.id ?: error("Chưa có giọng nào")
            readVoice(File(dir, "voice_$id.bin"))
        }
        val bos = if (bundle.optBoolean("insert_bos_before_voice", false)) readNpyFloats(File(dir, bundle.optString("bos_before_voice_file", "bos_before_voice.npy"))) else FloatArray(0)
        val prefixEmb = bos + voice
        val prefixLen = prefixEmb.size / condDim

        val tc = session("text_conditioner.onnx")
        val fm = session("flow_lm_main.onnx")
        val ff = session("flow_lm_flow.onnx")
        val md = session("mimi_decoder.onnx")
        val out = ArrayList<FloatArray>(); var total = 0
        var mimiPrev: OrtSession.Result? = null
        var mimiState: Map<String, OnnxTensor> = emptyMap()
        val mimiOwned = ArrayList<OnnxTensor>()
        try {
            // 1) nạp giọng vào KV-cache một lần, lưu lại làm "tiền tố".
            val own0 = lmSlots.map { fresh(it) }
            val st0 = lmSlots.indices.associate { lmSlots[it].inName to own0[it] }
            val pre = try { runMain(fm, null, prefixEmb, prefixLen, st0) } finally { own0.forEach { it.close() } }
            val prefix = try { lmSlots.map { snap(it, pre.res.get(it.outName).get() as OnnxTensor) } } finally { pre.res.close() }

            mimiOwned += mimiSlots.map { fresh(it) }
            mimiState = mimiSlots.indices.associate { mimiSlots[it].inName to mimiOwned[it] }
            val latName = md.inputNames.firstOrNull { it.contains("latent") } ?: md.inputNames.first()
            val latShape = (md.inputInfo[latName]!!.info as TensorInfo).shape
            val latDims = when {
                latShape.size == 2 -> longArrayOf(1, latentDim.toLong())
                latShape.size == 3 && latShape[1] == latentDim.toLong() -> longArrayOf(1, latentDim.toLong(), 1)
                else -> longArrayOf(1, 1, latentDim.toLong())
            }

            for ((ci, ch) in pieces.withIndex()) {
                if (shouldStop()) error("Đã huỷ")
                val ids = spm.encode(ch.text)
                if (ids.isEmpty()) continue
                // chữ → embedding
                val tIds = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { ids[it].toLong() }), longArrayOf(1, ids.size.toLong()))
                val textEmb = try { tc.run(mapOf(tc.inputNames.first() to tIds)).use { TtsOrt.floats(it.get(0) as OnnxTensor) } } finally { tIds.close() }
                val textLen = textEmb.size / condDim

                // 2) bắt đầu từ trạng thái giọng, đưa chữ vào
                val own = prefix.map { restore(it) }
                var cur = try { runMain(fm, null, textEmb, textLen, lmSlots.indices.associate { lmSlots[it].inName to own[it] }) }
                finally { own.forEach { it.close() } }
                var latent = FloatArray(latentDim) { Float.NaN }
                val maxFrames = ((ids.size / 3.0 + 2.0) * frameRate * 1.4).toInt()
                val audio = ArrayList<FloatArray>(); var eosAt = -1
                try {
                    for (f in 0 until maxFrames) {
                        if (shouldStop()) error("Đã huỷ")
                        val next = runMain(fm, latent, null, 0, stateFrom(cur.res, lmSlots))
                        cur.res.close(); cur = next
                        if (eosAt < 0 && f >= minFramesBeforeEos && cur.eos > eosThreshold) eosAt = f
                        latent = flowStep(ff, cur.cond, cur.condShape)

                        // giải mã khung ngay (Mimi chạy dạng stream)
                        val tl = ft(latent, *latDims)
                        val inputs = HashMap<String, OnnxTensor>(mimiState); inputs[latName] = tl
                        val r = try { md.run(inputs) } finally { tl.close() }
                        mimiOwned.forEach { it.close() }; mimiOwned.clear()
                        mimiPrev?.close(); mimiPrev = r
                        mimiState = stateFrom(r, mimiSlots)
                        val audName = md.outputNames.firstOrNull { !it.startsWith("out_state") } ?: md.outputNames.first()
                        audio += TtsOrt.floats(r.get(audName).get() as OnnxTensor)
                        if (eosAt >= 0 && f >= eosAt + 3) break
                        if (f % 4 == 0) onProgress((ci + f / maxFrames.toFloat()) / pieces.size, "Đang đọc câu ${ci + 1}/${pieces.size}…")
                    }
                } finally { cur.res.close() }
                var w = FloatArray(audio.sumOf { it.size }); var o = 0
                for (a in audio) { System.arraycopy(a, 0, w, o, a.size); o += a.size }
                w = Dsp.trimSilence(w, sampleRate, 40)
                Dsp.fadeEdges(w, sampleRate)
                val sp = opts.speed.toDouble().coerceIn(0.5, 2.0)
                if (sp != 1.0) w = Dsp.timeScale(w, sp, sampleRate)
                out += w; total += w.size
                val gap = FloatArray((sampleRate * ch.pauseMs / 1000 / sp).toInt()); out += gap; total += gap.size
            }
        } finally {
            mimiOwned.forEach { runCatching { it.close() } }
            runCatching { mimiPrev?.close() }
            runCatching { tc.close() }; runCatching { fm.close() }; runCatching { ff.close() }; runCatching { md.close() }
        }
        if (total == 0) error("Mô hình không sinh được âm thanh")
        onProgress(1f, "Xong")
        val all = FloatArray(total); var o = 0
        for (a in out) { System.arraycopy(a, 0, all, o, a.size); o += a.size }
        return all
    }

    /** Âm thanh mẫu 24 kHz → embedding giọng (dài × conditioning_dim) bằng mimi_encoder. */
    private fun encodeVoice(ref: FloatArray): FloatArray {
        val f = File(dir, "mimi_encoder.onnx")
        if (!f.exists()) error("Thiếu bộ mã hoá giọng (mimi_encoder.onnx): tải lại mô hình này")
        val enc = session("mimi_encoder.onnx")
        try {
            val x = ref.copyOf(minOf(ref.size, 24000 * 15))
            Dsp.normalize(x, 0.9f)
            val name = enc.inputNames.first()
            val rank = (enc.inputInfo[name]!!.info as TensorInfo).shape.size
            val t = ft(x, *(if (rank >= 3) longArrayOf(1, 1, x.size.toLong()) else longArrayOf(1, x.size.toLong())))
            try {
                return enc.run(mapOf(name to t)).use { r ->
                    val v = TtsOrt.floats(r.get(0) as OnnxTensor)
                    if (v.size % condDim != 0) error("Đầu ra bộ mã hoá giọng (${v.size}) không chia hết cho $condDim")
                    v
                }
            } finally { t.close() }
        } finally { enc.close() }
    }

    override fun close() {}
}
