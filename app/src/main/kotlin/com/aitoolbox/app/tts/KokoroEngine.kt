package com.aitoolbox.app.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.max
import kotlin.math.min

internal object TtsOrt {
    fun options(threads: Int): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        setInterOpNumThreads(1)
        addConfigEntry("session.intra_op.allow_spinning", "0")
    }

    /** Đọc tensor float (mọi hình dạng) ra mảng phẳng. */
    fun floats(t: OnnxTensor): FloatArray {
        val fb = t.floatBuffer
        return FloatArray(fb.remaining()).also { fb.get(it) }
    }
}

/**
 * Kokoro-82M (StyleTTS2 + iSTFTNet) bản ONNX của onnx-community.
 * Vào: input_ids [1,N] (id ký tự IPA, bọc 0 hai đầu), style [1,256] (chọn theo số token), speed [1]. Ra: waveform 24 kHz.
 */
class KokoroEngine(private val dir: File, private val spec: TtsModelSpec, threads: Int) : TtsEngine {
    override val sampleRate = 24000
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(File(dir, "model.onnx").absolutePath, TtsOrt.options(threads))
    private val vocab = HashMap<String, Int>()
    private val g2p: EnglishG2p
    private val voiceCache = HashMap<String, FloatArray>()

    init {
        val root = JSONObject(File(dir, "tokenizer.json").readText())
        val v = root.getJSONObject("model").getJSONObject("vocab")
        for (k in v.keys()) vocab[k] = v.getInt(k)
        g2p = EnglishG2p(File(dir, "cmudict.dict"))
    }

    private fun voiceRows(id: String): FloatArray = voiceCache.getOrPut(id) {
        val f = File(dir, "voice_$id.bin")
        require(f.exists()) { "Chưa tải giọng $id" }
        val fb = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        FloatArray(fb.remaining()).also { fb.get(it) }
    }

    private val alt = mapOf("ʤ" to "dʒ", "ʧ" to "tʃ", "ɚ" to "əɹ", "ɡ" to "g")

    private fun tokens(phonemes: String): LongArray {
        val ids = ArrayList<Long>()
        var i = 0
        while (i < phonemes.length) {
            val cp = phonemes.codePointAt(i)
            val s = String(Character.toChars(cp))
            i += Character.charCount(cp)
            val id = vocab[s]
            if (id != null) ids += id.toLong()
            else alt[s]?.forEach { ch -> vocab[ch.toString()]?.let { ids += it.toLong() } }
        }
        return ids.toLongArray()
    }

    override fun synthesize(
        text: String, opts: TtsOptions, shouldStop: () -> Boolean, onProgress: (Float, String) -> Unit,
    ): FloatArray {
        val voiceId = opts.voice?.takeIf { File(dir, "voice_$it.bin").exists() }
            ?: spec.voices.firstOrNull { File(dir, "voice_${it.id}.bin").exists() }?.id
            ?: error("Chưa có giọng nào")
        val rows = voiceRows(voiceId)
        val rowCount = rows.size / 256
        val chunks = TextNorm.chunks(TextNorm.forLang(text, "eng"), 200)
        if (chunks.isEmpty()) error("Không có chữ để đọc")
        val out = ArrayList<FloatArray>()
        var total = 0
        for ((ci, ch) in chunks.withIndex()) {
            if (shouldStop()) error("Đã huỷ")
            onProgress(ci / chunks.size.toFloat(), "Đang đọc câu ${ci + 1}/${chunks.size}…")
            val ids = tokens(g2p.phonemize(ch.text)).let { if (it.size > 500) it.copyOf(500) else it }
            if (ids.isEmpty()) continue
            val input = LongArray(ids.size + 2).also { System.arraycopy(ids, 0, it, 1, ids.size) }
            val row = min(max(ids.size, 0), rowCount - 1)
            val style = rows.copyOfRange(row * 256, row * 256 + 256)
            val tIds = OnnxTensor.createTensor(env, LongBuffer.wrap(input), longArrayOf(1, input.size.toLong()))
            val tStyle = OnnxTensor.createTensor(env, FloatBuffer.wrap(style), longArrayOf(1, 256))
            val tSpeed = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(opts.speed.coerceIn(0.5f, 2f))), longArrayOf(1))
            val pcm = try {
                session.run(mapOf("input_ids" to tIds, "style" to tStyle, "speed" to tSpeed)).use { res ->
                    val name = if (session.outputNames.contains("waveform")) "waveform" else session.outputNames.first()
                    TtsOrt.floats(res.get(name).get() as OnnxTensor)
                }
            } finally { tIds.close(); tStyle.close(); tSpeed.close() }
            val w = Dsp.trimSilence(pcm, sampleRate, 40)
            Dsp.fadeEdges(w, sampleRate)
            out += w; total += w.size
            val gap = FloatArray(sampleRate * ch.pauseMs / 1000)
            out += gap; total += gap.size
        }
        onProgress(1f, "Xong")
        val all = FloatArray(total); var o = 0
        for (a in out) { System.arraycopy(a, 0, all, o, a.size); o += a.size }
        return all
    }

    override fun close() { runCatching { session.close() } }
}
