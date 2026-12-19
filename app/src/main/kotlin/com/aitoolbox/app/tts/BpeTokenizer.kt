package com.aitoolbox.app.tts

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.regex.Pattern

/**
 * Tokenizer BPE đọc thẳng từ tokenizer.json của Hugging Face (vừa đủ cho Chatterbox):
 * thay khoảng trắng bằng token [SPACE], tách theo từ / dấu câu, rồi gộp cặp theo bảng merges.
 * Nếu post_processor có [START]/[STOP] thì bọc hai đầu như tokenizer gốc.
 */
class BpeTokenizer(file: File) {
    private val vocab = HashMap<String, Int>()
    private val rank = HashMap<String, Int>()
    private val unk: Int
    private val startId: Int?
    private val stopId: Int?
    private val useSpaceToken: Boolean
    private val piece = Pattern.compile("[\\p{L}\\p{N}_]+|[^\\p{L}\\p{N}_\\s]+")

    init {
        val root = JSONObject(file.readText())
        val model = root.getJSONObject("model")
        val v = model.getJSONObject("vocab")
        for (k in v.keys()) vocab[k] = v.getInt(k)
        model.optJSONArray("merges")?.let { merges ->
            for (i in 0 until merges.length()) {
                val m = merges.get(i)
                val key = if (m is JSONArray) m.getString(0) + " " + m.getString(1) else m.toString()
                rank.putIfAbsent(key, i)
            }
        }
        root.optJSONArray("added_tokens")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                vocab[o.getString("content")] = o.getInt("id")
            }
        }
        unk = vocab["[UNK]"] ?: 1
        useSpaceToken = vocab.containsKey(SPACE)
        val post = root.optJSONObject("post_processor")?.toString() ?: ""
        val wrap = post.contains("[START]") && vocab.containsKey("[START]") && vocab.containsKey("[STOP]")
        startId = if (wrap) vocab["[START]"] else null
        stopId = if (wrap) vocab["[STOP]"] else null
    }

    private fun bpe(word: String): List<Int> {
        val syms = ArrayList<String>()
        var i = 0
        while (i < word.length) {
            val cp = word.codePointAt(i); val n = Character.charCount(cp)
            syms += word.substring(i, i + n); i += n
        }
        while (syms.size > 1) {
            var best = Int.MAX_VALUE; var at = -1
            for (j in 0 until syms.size - 1) {
                val r = rank[syms[j] + " " + syms[j + 1]] ?: continue
                if (r < best) { best = r; at = j }
            }
            if (at < 0) break
            syms[at] = syms[at] + syms[at + 1]
            syms.removeAt(at + 1)
        }
        return syms.map { vocab[it] ?: unk }
    }

    fun encode(text: String): IntArray {
        val ids = ArrayList<Int>()
        startId?.let { ids += it }
        val parts = if (useSpaceToken) text.split(' ') else listOf(text)
        for ((pi, part) in parts.withIndex()) {
            if (pi > 0) ids += vocab[SPACE]!!
            val m = piece.matcher(part)
            while (m.find()) ids += bpe(m.group())
        }
        stopId?.let { ids += it }
        return ids.toIntArray()
    }

    private companion object { const val SPACE = "[SPACE]" }
}
