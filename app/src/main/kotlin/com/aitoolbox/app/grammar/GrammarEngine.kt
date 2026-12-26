package com.aitoolbox.app.grammar

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.aitoolbox.app.asr.ModelFile
import com.aitoolbox.app.asr.RemoteModel
import com.aitoolbox.app.ocr.OrtUtil
import com.aitoolbox.app.tts.SentencePiece
import java.io.File
import java.nio.LongBuffer

data class GrammarSpec(
    override val id: String, override val name: String, override val desc: String,
    override val sizeMb: Int, override val speedHint: String, override val repo: String,
    val dirInRepo: String, val suffix: String, val prefix: String,
) : RemoteModel {
    override val files = listOf(
        ModelFile("${dirInRepo}encoder_model$suffix.onnx", "encoder.onnx"),
        ModelFile("${dirInRepo}decoder_model$suffix.onnx", "decoder.onnx"),
        ModelFile("spiece.model", "spiece.model"),
    )
    override fun url(f: ModelFile) = "https://huggingface.co/$repo/resolve/main/${f.remote}"
}

object GrammarCatalog {
    val all = listOf(
        GrammarSpec("gec-en-t5", "Ngữ pháp tiếng Anh · T5 base", "Sửa ngữ pháp và chính tả tiếng Anh",
            260, "Vừa", "Xenova/t5-base-grammar-correction", "onnx/", "_quantized", "grammar: "),
        GrammarSpec("spell-vi-vit5", "Chính tả tiếng Việt · ViT5", "Sửa lỗi gõ, thiếu dấu (không viết lại ngữ pháp)",
            285, "Vừa", "nrl-ai/vn-diacritic-vit5-base-onnx-int8", "", "", ""),
    )
}

/** start/end là vị trí ký tự trong văn bản gốc. */
data class Fix(val start: Int, val end: Int, val replacement: String)

/** T5 seq2seq, giải mã tham lam. Câu ngắn nên không dùng KV cache. */
class GrammarEngine(dir: File, private val spec: GrammarSpec) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val opts = OrtUtil.options(4)
    private val enc = env.createSession(File(dir, "encoder.onnx").path, opts)
    private val dec = env.createSession(File(dir, "decoder.onnx").path, opts)
    private val sp = SentencePiece(File(dir, "spiece.model"))

    private fun longs(v: LongArray) = OnnxTensor.createTensor(env, LongBuffer.wrap(v), longArrayOf(1, v.size.toLong()))

    private fun run(s: OrtSession, inputs: Map<String, OnnxTensor>) = s.run(inputs.filterKeys { it in s.inputNames })

    private fun correct(text: String, stop: () -> Boolean): String {
        val ids = sp.encode(spec.prefix + text).map { it.toLong() }.take(255).toLongArray() + 1L // </s>
        longs(ids).use { input ->
            longs(LongArray(ids.size) { 1L }).use { mask ->
                run(enc, mapOf("input_ids" to input, "attention_mask" to mask)).use { encoded ->
                    val hidden = encoded[0] as OnnxTensor
                    val out = ArrayList<Long>().apply { add(0L) }
                    while (out.size < 256 && !stop()) {
                        val next = longs(out.toLongArray()).use { d ->
                            run(dec, mapOf("input_ids" to d, "encoder_hidden_states" to hidden, "encoder_attention_mask" to mask)).use { r ->
                                val logits = r[0] as OnnxTensor
                                val vocab = logits.info.shape[2].toInt()
                                val buf = logits.floatBuffer
                                val base = (out.size - 1) * vocab
                                var best = 0
                                for (i in 1 until vocab) if (buf.get(base + i) > buf.get(base + best)) best = i
                                best.toLong()
                            }
                        }
                        if (next == 1L) break
                        out += next
                    }
                    return sp.decode(out.drop(1).map { it.toInt() })
                }
            }
        }
    }

    fun check(text: String, stop: () -> Boolean, progress: (Float) -> Unit): List<Fix> {
        val sentences = Regex("[^.!?\\n]+[.!?]*").findAll(text).filter { it.value.isNotBlank() }.toList()
        return sentences.flatMapIndexed { i, m ->
            if (stop()) return@flatMapIndexed emptyList<Fix>()
            val words = Regex("\\S+").findAll(m.value).toList()
            val fixed = correct(words.joinToString(" ") { it.value }, stop)
            progress((i + 1f) / sentences.size)
            if (fixed.isBlank()) emptyList() else diff(words, fixed.trim().split(Regex("\\s+")), m.range.first)
        }
    }

    /** So khớp theo từ (LCS) để biết đoạn nào bị sửa. */
    private fun diff(a: List<MatchResult>, b: List<String>, offset: Int): List<Fix> {
        val l = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed())
            l[i][j] = if (a[i].value == b[j]) l[i + 1][j + 1] + 1 else maxOf(l[i + 1][j], l[i][j + 1])
        val pairs = ArrayList<Pair<Int, Int>>()
        var i = 0; var j = 0
        while (i < a.size && j < b.size) when {
            a[i].value == b[j] -> { pairs += i to j; i++; j++ }
            l[i + 1][j] >= l[i][j + 1] -> i++
            else -> j++
        }
        pairs += a.size to b.size
        val fixes = ArrayList<Fix>()
        var pa = -1; var pb = -1
        for ((x, y) in pairs) {
            var from = pa + 1; var to = x
            var yFrom = pb + 1; var yTo = y
            if (from < to || yFrom < yTo) {
                // Chỉ chèn thêm: gộp một từ giữ nguyên bên cạnh để có chỗ gạch chân.
                if (from == to) { if (from > 0) { from--; yFrom-- } else if (to < a.size) { to++; yTo++ } }
                if (from < to) fixes += Fix(offset + a[from].range.first, offset + a[to - 1].range.last + 1,
                    b.subList(yFrom, yTo).joinToString(" "))
            }
            pa = x; pb = y
        }
        return fixes
    }

    override fun close() { enc.close(); dec.close(); opts.close() }
}
