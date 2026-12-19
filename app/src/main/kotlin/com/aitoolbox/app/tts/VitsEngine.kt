package com.aitoolbox.app.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONObject
import java.io.File
import java.nio.LongBuffer

/**
 * Meta MMS-TTS (VITS, token = ký tự, không cần bộ phiên âm) bản ONNX kiểu Xenova.
 * Vào: input_ids [1,T] (ký tự xen token trống id 0), attention_mask [1,T]. Ra: waveform 16 kHz.
 */
class VitsEngine(dir: File, private val spec: TtsModelSpec, threads: Int) : TtsEngine {
    override val sampleRate = 16000
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(File(dir, "model.onnx").absolutePath, TtsOrt.options(threads))
    private val vocab = HashMap<Int, Int>()          // code point → id
    private val inName: String
    private val hasMask: Boolean
    private val outName: String

    init {
        val v = JSONObject(File(dir, "vocab.json").readText())
        for (k in v.keys()) if (k.codePointCount(0, k.length) == 1) vocab[k.codePointAt(0)] = v.getInt(k)
        inName = if (session.inputNames.contains("input_ids")) "input_ids" else session.inputNames.first()
        hasMask = session.inputNames.contains("attention_mask")
        outName = if (session.outputNames.contains("waveform")) "waveform" else session.outputNames.first()
    }

    private fun encode(text: String): LongArray {
        val chars = ArrayList<Int>()
        val lowered = text.lowercase()
        var i = 0
        while (i < lowered.length) {
            val cp = lowered.codePointAt(i); i += Character.charCount(cp)
            vocab[cp]?.let { chars += it }
        }
        // add_blank: xen token id 0 vào giữa và hai đầu.
        val ids = LongArray(chars.size * 2 + 1)
        for ((k, c) in chars.withIndex()) ids[2 * k + 1] = c.toLong()
        return ids
    }

    private fun run(ids: LongArray): FloatArray {
        val shape = longArrayOf(1, ids.size.toLong())
        val inputs = HashMap<String, OnnxTensor>()
        val a = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape); inputs[inName] = a
        var b: OnnxTensor? = null
        if (hasMask) { b = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1L }), shape); inputs["attention_mask"] = b }
        try {
            return session.run(inputs).use { res -> TtsOrt.floats(res.get(outName).get() as OnnxTensor) }
        } finally { a.close(); b?.close() }
    }

    override fun synthesize(
        text: String, opts: TtsOptions, shouldStop: () -> Boolean, onProgress: (Float, String) -> Unit,
    ): FloatArray {
        val chunks = TextNorm.chunks(TextNorm.forLang(text, spec.lang), 170)
        if (chunks.isEmpty()) error("Không có chữ để đọc")
        val out = ArrayList<FloatArray>()
        var total = 0
        for ((ci, ch) in chunks.withIndex()) {
            if (shouldStop()) error("Đã huỷ")
            onProgress(ci / chunks.size.toFloat(), "Đang đọc câu ${ci + 1}/${chunks.size}…")
            val ids = encode(ch.text)
            if (ids.size <= 1) continue                      // toàn ký tự ngoài bảng chữ của mô hình
            var w = Dsp.trimSilence(run(ids), sampleRate, 40)
            val sp = opts.speed.toDouble().coerceIn(0.5, 2.0)
            if (sp != 1.0) w = Dsp.timeScale(w, sp, sampleRate)
            Dsp.fadeEdges(w, sampleRate)
            out += w; total += w.size
            val gap = FloatArray((sampleRate * ch.pauseMs / 1000 / sp).toInt())
            out += gap; total += gap.size
        }
        if (total == 0) error("Văn bản không có ký tự nào mô hình ${spec.langName} đọc được")
        onProgress(1f, "Xong")
        val all = FloatArray(total); var o = 0
        for (a in out) { System.arraycopy(a, 0, all, o, a.size); o += a.size }
        return all
    }

    override fun close() { runCatching { session.close() } }
}
