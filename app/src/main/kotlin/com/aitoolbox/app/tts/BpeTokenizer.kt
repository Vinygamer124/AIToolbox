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
    private val gpt2 = Pattern.compile("'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^\\s\\p{L}\\p{N}]+|\\s+(?!\\S)|\\s+")
    /** true = ByteLevel BPE kiểu GPT-2 (Chatterbox Turbo); false = BPE theo ký tự kèm [SPACE] (Chatterbox gốc). */
    private val byteLevel: Boolean
    private val added = ArrayList<String>()
    private val byteToChar = HashMap<Int, Char>()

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
        val pre = root.optJSONObject("pre_tokenizer")?.toString() ?: ""
        byteLevel = pre.contains("ByteLevel")
        root.optJSONArray("added_tokens")?.let { arr ->
            for (i in 0 until arr.length()) {
                val c = arr.getJSONObject(i).getString("content")
                if (c.length > 1) added += c
            }
        }
        added.sortByDescending { it.length }
        if (byteLevel) {
            // bytes_to_unicode của GPT-2
            val bs = ArrayList<Int>()
            for (b in 33..126) bs += b
            for (b in 161..172) bs += b
            for (b in 174..255) bs += b
            var n = 0
            for (b in 0..255) {
                if (b in bs) byteToChar[b] = b.toChar() else { byteToChar[b] = (256 + n).toChar(); n++ }
            }
        }
        unk = vocab["[UNK]"] ?: vocab["<|endoftext|>"] ?: 1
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

    private fun encodeByteLevel(text: String, ids: MutableList<Int>) {
        // Cắt theo token thêm (vd. [laugh]) trước, phần còn lại qua regex GPT-2 + BPE trên byte.
        var rest = text
        while (rest.isNotEmpty()) {
            var at = -1; var tok = ""
            for (a in added) { val i = rest.indexOf(a); if (i >= 0 && (at < 0 || i < at)) { at = i; tok = a } }
            val plain = if (at < 0) rest else rest.substring(0, at)
            val m = gpt2.matcher(plain)
            while (m.find()) {
                val sb = StringBuilder()
                for (b in m.group().toByteArray(Charsets.UTF_8)) sb.append(byteToChar[b.toInt() and 0xFF]!!)
                ids += bpe(sb.toString())
            }
            if (at < 0) break
            ids += vocab[tok] ?: unk
            rest = rest.substring(at + tok.length)
        }
    }

    fun encode(text: String): IntArray {
        val ids = ArrayList<Int>()
        startId?.let { ids += it }
        if (byteLevel) {
            encodeByteLevel(text, ids)
            stopId?.let { ids += it }
            return ids.toIntArray()
        }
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
