package com.subtitleai.app.asr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Whisper *.en (ONNX, encoder + decoder_model_merged có KV-cache), giải mã greedy với token thời gian. */
class WhisperEngine(
    dir: File, private val threads: Int,
    private val multi: Boolean = false, private val lang: String = "vi",
) : SpeechEngine {
    private companion object {
        const val MAX_TOKENS = 220
        const val WINDOW = WhisperMel.CHUNK
    }

    // Bản .en: vocab 51864; bản đa ngữ: 51865 (thêm 99 token ngôn ngữ + task).
    private val EOT = if (multi) 50257 else 50256
    private val SOT = EOT + 1
    private val TS_BEGIN = if (multi) 50364 else 50363
    private val LANG_BASE = 50259
    private val TRANSCRIBE = 50359
    private var langTok = if (lang == "vi") LANG_BASE + 19 else -1   // <|vi|>; -1 = tự nhận diện

    private val env = OrtEnvironment.getEnvironment()
    private val enc: OrtSession
    private val dec: OrtSession
    private val mel = WhisperMel(threads)
    private val idToTok: Array<String?>
    private val byteDecoder: Map<Char, Int>

    private val pastNames: List<String>
    private val pastShape = HashMap<String, LongArray>() // [batch, heads, past, headDim]
    private val hasCacheFlag: Boolean

    init {
        fun opts() = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            // Không "spin" khi rảnh: tiết kiệm pin, giảm nóng máy.
            addConfigEntry("session.intra_op.allow_spinning", "0")
        }
        enc = env.createSession(File(dir, "encoder.onnx").absolutePath, opts())
        dec = env.createSession(File(dir, "decoder.onnx").absolutePath, opts())

        val vocab = JSONObject(File(dir, "vocab.json").readText())
        idToTok = arrayOfNulls(EOT + 1)
        for (k in vocab.keys()) { val id = vocab.getInt(k); if (id in idToTok.indices) idToTok[id] = k }

        val bs = ArrayList<Int>()
        for (b in 33..126) bs += b
        for (b in 161..172) bs += b
        for (b in 174..255) bs += b
        val cs = ArrayList(bs)
        var n = 0
        for (b in 0..255) if (b !in bs) { bs += b; cs += 256 + n; n++ }
        byteDecoder = HashMap<Char, Int>().also { m -> bs.indices.forEach { m[cs[it].toChar()] = bs[it] } }

        val re = Regex("past_key_values\\.\\d+\\.(decoder|encoder)\\.(key|value)")
        pastNames = dec.inputNames.filter { re.matches(it) }.sorted()
        for (nm in pastNames) pastShape[nm] = (dec.inputInfo[nm]!!.info as TensorInfo).shape
        hasCacheFlag = dec.inputNames.contains("use_cache_branch")
    }

    private fun decodeText(ids: List<Int>): String {
        val sb = StringBuilder()
        for (id in ids) if (id < EOT) sb.append(idToTok[id] ?: "")
        val bytes = ByteArray(sb.length) { (byteDecoder[sb[it]] ?: 63).toByte() }
        return String(bytes, Charsets.UTF_8).trim()
    }

    override fun transcribe(
        pcm: PcmFile, throttle: Throttle, shouldStop: () -> Boolean,
        onProgress: (Float) -> Unit, onCue: (Cue) -> Unit,
    ) {
        val total = pcm.samples
        var seek = 0L
        var lastText = ""
        var repeats = 0
        while (seek < total && !shouldStop()) {
            throttle.waitIfNeeded(shouldStop)
            if (shouldStop()) break
            val audio = pcm.read(seek, WINDOW)
            val validSamples = min(WINDOW.toLong(), total - seek)
            // Bỏ qua đoạn im lặng: nhanh hơn và tránh Whisper "bịa" chữ.
            var e = 0.0
            for (i in 0 until validSamples.toInt()) e += audio[i] * audio[i]
            val rms = sqrt(e / max(1L, validSamples))
            var advance = WINDOW.toLong()
            if (rms > 0.0012) {
                val (segs, adv) = decodeWindow(audio, validSamples / 16000.0, shouldStop)
                val base = seek / 16000.0
                for (s in segs) {
                    val st = base + s.start
                    if (st >= pcm.seconds) continue
                    val text = s.text.trim()
                    if (text.isEmpty()) continue
                    if (text == lastText) { if (++repeats >= 2) continue } else { repeats = 0; lastText = text }
                    for (c in Srt.split(Cue(st, min(base + s.end, pcm.seconds), text))) onCue(c)
                }
                advance = max((adv * 16000).toLong(), 16000L)
            }
            seek += min(advance, WINDOW.toLong())
            onProgress(min(1f, seek.toFloat() / total))
        }
        onProgress(1f)
    }

    private data class Seg(val start: Double, val end: Double, val text: String)

    private fun decodeWindow(audio: FloatArray, validSec: Double, shouldStop: () -> Boolean): Pair<List<Seg>, Double> {
        val feats = mel.compute(audio)
        val melT = OnnxTensor.createTensor(env, FloatBuffer.wrap(feats), longArrayOf(1, WhisperMel.N_MELS.toLong(), WhisperMel.FRAMES.toLong()))
        val encRes = enc.run(mapOf(enc.inputNames.first() to melT))
        melT.close()
        val hidden = encRes.get(0) as OnnxTensor

        val gen = ArrayList<Int>()
        var firstRes: OrtSession.Result? = null
        var prevRes: OrtSession.Result? = null
        val encKv = HashMap<String, OnnxTensor>()
        val decKv = HashMap<String, OnnxTensor>()
        try {
            var step = 0
            if (multi && langTok < 0) langTok = detectLanguage(hidden)
            var cur = if (multi) longArrayOf(SOT.toLong(), langTok.toLong(), TRANSCRIBE.toLong()) else longArrayOf(SOT.toLong())
            while (step < MAX_TOKENS && !shouldStop()) {
                val inputs = HashMap<String, OnnxTensor>()
                val temp = ArrayList<OnnxTensor>()
                inputs["input_ids"] = OnnxTensor.createTensor(env, LongBuffer.wrap(cur), longArrayOf(1, cur.size.toLong())).also { temp += it }
                inputs["encoder_hidden_states"] = hidden
                for (nm in pastNames) {
                    inputs[nm] = if (step == 0) {
                        val sh = pastShape[nm]!!
                        OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(1, sh[1], 0, sh[3])).also { temp += it }
                    } else if (nm.contains(".encoder.")) encKv[nm]!! else decKv[nm]!!
                }
                if (hasCacheFlag) inputs["use_cache_branch"] = OnnxTensor.createTensor(env, booleanArrayOf(step > 0)).also { temp += it }

                val res = dec.run(inputs)
                temp.forEach { it.close() }

                val logitsT = res.get("logits").get() as OnnxTensor
                val fb = logitsT.floatBuffer
                val vocab = fb.remaining() / cur.size
                val logits = FloatArray(vocab)
                fb.position((cur.size - 1) * vocab); fb.get(logits, 0, vocab)

                // cập nhật KV-cache
                for (nm in pastNames) {
                    val present = nm.replace("past_key_values.", "present.")
                    if (step == 0) {
                        val t = res.get(present).get() as OnnxTensor
                        if (nm.contains(".encoder.")) encKv[nm] = t else decKv[nm] = t
                    } else if (nm.contains(".decoder.")) {
                        decKv[nm] = res.get(present).get() as OnnxTensor
                    }
                }
                if (step == 0) firstRes = res else {
                    if (prevRes !== firstRes) prevRes?.close()
                }
                prevRes = res

                val next = pick(logits, gen)
                if (next == EOT) break
                gen += next
                if (isLooping(gen)) break
                cur = longArrayOf(next.toLong())
                step++
            }
        } finally {
            if (prevRes !== firstRes) prevRes?.close()
            firstRes?.close()
            encRes.close()
        }
        return parse(gen, validSec)
    }

    /** Chạy decoder 1 bước với [SOT] và chọn token ngôn ngữ có logit cao nhất. */
    private fun detectLanguage(hidden: OnnxTensor): Int {
        val temp = ArrayList<OnnxTensor>()
        val inputs = HashMap<String, OnnxTensor>()
        inputs["input_ids"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(SOT.toLong())), longArrayOf(1, 1)).also { temp += it }
        inputs["encoder_hidden_states"] = hidden
        for (nm in pastNames) {
            val sh = pastShape[nm]!!
            inputs[nm] = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(1, sh[1], 0, sh[3])).also { temp += it }
        }
        if (hasCacheFlag) inputs["use_cache_branch"] = OnnxTensor.createTensor(env, booleanArrayOf(false)).also { temp += it }
        val res = dec.run(inputs)
        temp.forEach { it.close() }
        val fb = (res.get("logits").get() as OnnxTensor).floatBuffer
        var best = LANG_BASE + 19; var bv = -Float.MAX_VALUE
        for (i in LANG_BASE until LANG_BASE + 99) { val v = fb.get(i); if (v > bv) { bv = v; best = i } }
        res.close()
        return best
    }

    private fun isLooping(g: List<Int>): Boolean {
        val n = g.size
        if (n >= 12 && (1..8).all { g[n - it] == g[n - 1] }) return true
        for (len in 2..6) {
            if (n >= len * 6) {
                var same = true
                for (i in 1 until 6 * len) if (g[n - i] != g[n - i - len]) { same = false; break }
                if (same) return true
            }
        }
        return false
    }

    /** Chọn token kế tiếp với các luật timestamp của Whisper. */
    private fun pick(l: FloatArray, gen: List<Int>): Int {
        val NEG = Float.NEGATIVE_INFINITY
        val v = l.size
        for (i in SOT until min(TS_BEGIN, v)) l[i] = NEG     // special + notimestamps
        if (gen.isEmpty()) { l[EOT] = NEG; if (220 < v) l[220] = NEG }

        val lastTs = gen.isNotEmpty() && gen.last() >= TS_BEGIN
        val penultTs = gen.size < 2 || gen[gen.size - 2] >= TS_BEGIN
        if (lastTs) {
            if (penultTs) {
                for (i in TS_BEGIN until v) l[i] = NEG      // sau cặp ts phải là chữ
            } else {
                for (i in 0 until EOT) l[i] = NEG           // sau 1 ts: ts hoặc EOT
            }
        }
        val lastTsVal = gen.lastOrNull { it >= TS_BEGIN }
        if (lastTsVal != null) {
            val minTs = if (lastTs && !penultTs) lastTsVal else lastTsVal + 1
            for (i in TS_BEGIN until min(v, minTs)) l[i] = NEG
        }
        if (gen.isEmpty()) {
            for (i in 0 until TS_BEGIN) l[i] = NEG                        // bắt đầu bằng timestamp
            for (i in (TS_BEGIN + 50 + 1) until v) l[i] = NEG             // tối đa 1 s đầu
        }
        // nếu tổng xác suất timestamp > xác suất chữ cao nhất => ép timestamp
        var mx = NEG
        for (x in l) if (x > mx) mx = x
        var sumAll = 0.0
        for (x in l) if (x != NEG) sumAll += exp((x - mx).toDouble())
        val logZ = mx + ln(sumAll).toFloat()
        var tsSum = 0.0
        for (i in TS_BEGIN until v) if (l[i] != NEG) tsSum += exp((l[i] - mx).toDouble())
        val tsLog = if (tsSum > 0) mx + ln(tsSum).toFloat() - logZ else NEG
        var textMax = NEG
        for (i in 0 until TS_BEGIN) if (l[i] > textMax) textMax = l[i]
        val textLog = if (textMax == NEG) NEG else textMax - logZ
        if (tsLog > textLog) for (i in 0 until TS_BEGIN) l[i] = NEG

        var best = 0; var bv = NEG
        for (i in 0 until v) if (l[i] > bv) { bv = l[i]; best = i }
        return best
    }

    private fun parse(gen: List<Int>, validSec: Double): Pair<List<Seg>, Double> {
        val segs = ArrayList<Seg>()
        val cur = ArrayList<Int>()
        var start = 0.0
        var lastEnd = 0.0
        for (t in gen) {
            if (t >= TS_BEGIN) {
                val time = (t - TS_BEGIN) * 0.02
                if (cur.isEmpty()) start = time
                else { segs += Seg(start, time, decodeText(cur)); cur.clear(); start = time; lastEnd = time }
            } else cur += t
        }
        if (cur.isNotEmpty()) segs += Seg(start, min(30.0, max(start + 2.0, validSec)), decodeText(cur))
        val singleTsEnd = gen.isNotEmpty() && gen.last() >= TS_BEGIN &&
            (gen.size < 2 || gen[gen.size - 2] < TS_BEGIN)
        val incomplete = cur.isNotEmpty()
        val adv = when {
            segs.isEmpty() || incomplete || singleTsEnd -> 30.0
            else -> max(1.0, lastEnd)
        }
        return segs to adv
    }

    override fun close() {
        runCatching { enc.close() }; runCatching { dec.close() }; mel.close()
    }
}
