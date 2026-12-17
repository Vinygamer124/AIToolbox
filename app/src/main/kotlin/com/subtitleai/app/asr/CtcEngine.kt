package com.subtitleai.app.asr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Wav2Vec2 CTC: argmax theo khung 20 ms -> chữ + mốc thời gian từng từ -> gom thành phụ đề. */
class CtcEngine(dir: File, private val threads: Int) : SpeechEngine {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val tokens: Array<String>

    init {
        session = env.createSession(File(dir, "model.onnx").absolutePath, OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads); setInterOpNumThreads(1)
            addConfiguration("session.intra_op.allow_spinning", "0")
        })
        val v = JSONObject(File(dir, "vocab.json").readText())
        val arr = Array(v.length()) { "" }
        for (k in v.keys()) { val id = v.getInt(k); if (id in arr.indices) arr[id] = k }
        tokens = arr
    }

    private class Word(val text: String, val start: Double, var end: Double)

    override fun transcribe(
        pcm: PcmFile, throttle: Throttle, shouldStop: () -> Boolean,
        onProgress: (Float) -> Unit, onCue: (Cue) -> Unit,
    ) {
        val sr = 16000
        val core = 18 * sr
        val ctx = 1 * sr
        val total = pcm.samples
        val words = ArrayList<Word>()
        var curChars = StringBuilder()
        var wStart = 0.0
        var wEnd = 0.0
        val pending = ArrayList<Word>()

        fun flushCues(force: Boolean) {
            // gom từ -> cue
            var i = 0
            while (i < pending.size) {
                val grp = ArrayList<Word>()
                var j = i
                while (j < pending.size) {
                    val w = pending[j]
                    if (grp.isNotEmpty()) {
                        val gap = w.start - grp.last().end
                        val dur = w.end - grp.first().start
                        val chars = grp.sumOf { it.text.length + 1 } + w.text.length
                        if (gap > 0.7 || dur > 5.5 || chars > 80) break
                    }
                    grp += w; j++
                }
                val closed = j < pending.size
                if (!closed && !force) break
                emit(grp, onCue)
                i = j
            }
            if (i > 0) pending.subList(0, i).clear()
        }

        fun endWord() {
            if (curChars.isNotEmpty()) {
                val w = Word(curChars.toString(), wStart, wEnd)
                pending += w; words += w; curChars = StringBuilder()
            }
        }

        var coreStart = 0L
        while (coreStart < total && !shouldStop()) {
            throttle.waitIfNeeded(shouldStop)
            if (shouldStop()) break
            val from = coreStart - ctx
            val len = ctx + core + ctx
            val x = pcm.read(from, len)
            // chuẩn hoá theo đoạn (do_normalize của Wav2Vec2)
            var mean = 0.0
            for (v in x) mean += v
            mean /= x.size
            var varr = 0.0
            for (v in x) varr += (v - mean) * (v - mean)
            varr /= x.size
            val inv = (1.0 / sqrt(varr + 1e-7)).toFloat()
            val m = mean.toFloat()
            for (i in x.indices) x[i] = (x[i] - m) * inv

            val t = OnnxTensor.createTensor(env, FloatBuffer.wrap(x), longArrayOf(1, x.size.toLong()))
            val res = session.run(mapOf(session.inputNames.first() to t))
            t.close()
            val out = res.get(0) as OnnxTensor
            val shape = out.info.shape
            val frames = shape[1].toInt(); val vocab = shape[2].toInt()
            val fb = out.floatBuffer
            val secPerFrame = x.size.toDouble() / sr / frames
            var prev = -1
            for (f in 0 until frames) {
                var best = 0; var bv = -Float.MAX_VALUE
                val base = f * vocab
                for (k in 0 until vocab) { val q = fb.get(base + k); if (q > bv) { bv = q; best = k } }
                val tAbs = (from.toDouble() / sr) + f * secPerFrame
                val inCore = tAbs >= coreStart.toDouble() / sr && tAbs < (coreStart + core).toDouble() / sr
                if (best != prev && inCore) {
                    val tok = tokens.getOrElse(best) { "" }
                    when {
                        best == 0 || tok.startsWith("<") -> {}
                        tok == "|" -> endWord()
                        else -> {
                            if (curChars.isEmpty()) wStart = tAbs
                            curChars.append(tok); wEnd = tAbs + secPerFrame
                        }
                    }
                }
                if (inCore) {
                    // khoảng lặng dài (nhiều khung pad) cũng kết thúc từ
                    if (best == 0 && curChars.isNotEmpty() && tAbs - wEnd > 0.35) endWord()
                    prev = best
                }
            }
            res.close()
            flushCues(false)
            coreStart += core
            onProgress(min(1f, coreStart.toFloat() / total))
        }
        endWord()
        flushCues(true)
        onProgress(1f)
    }

    private fun emit(grp: List<Word>, onCue: (Cue) -> Unit) {
        if (grp.isEmpty()) return
        var s = grp.joinToString(" ") { it.text }.lowercase()
        s = s.replace(Regex("\\bi\\b"), "I").replace(Regex("\\bi'(m|ll|ve|d)\\b"), "I'$1")
        s = s.replaceFirstChar { it.uppercase() }
        val start = grp.first().start
        val end = max(grp.last().end + 0.25, start + 0.5)
        for (c in Srt.split(Cue(start, end, s))) onCue(c)
    }

    override fun close() { runCatching { session.close() } }
}
