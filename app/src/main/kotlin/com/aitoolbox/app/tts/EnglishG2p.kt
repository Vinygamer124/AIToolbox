package com.aitoolbox.app.tts

import java.io.File

/**
 * Chữ → phiên âm IPA kiểu Kokoro (misaki, giọng Mỹ) cho tiếng Anh.
 * Từ có trong CMUdict thì tra từ điển (ARPAbet → IPA); từ lạ dùng luật chữ-sang-âm thô (chỉ là phương án dự phòng).
 * Ký hiệu đôi nguyên âm của misaki: A=eɪ, I=aɪ, O=oʊ, W=aʊ, Y=ɔɪ.
 */
class EnglishG2p(dictFile: File) {
    private val dict = HashMap<String, String>(140_000)

    init {
        dictFile.bufferedReader(Charsets.ISO_8859_1).useLines { lines ->
            for (line in lines) {
                if (line.isBlank() || line.startsWith(";;;")) continue
                val sp = line.indexOf(' ')
                if (sp <= 0) continue
                val word = line.substring(0, sp).lowercase()
                if (word.contains('(')) continue              // bản phát âm phụ: giữ bản đầu
                val phones = line.substring(sp + 1).substringBefore('#').trim().split(' ').filter { it.isNotEmpty() }
                if (phones.isNotEmpty() && word !in dict) dict[word] = arpaToIpa(phones)
            }
        }
    }

    val size get() = dict.size

    /** Cả câu (đã chuẩn hoá số) → chuỗi phiên âm, giữ dấu câu và khoảng trắng. */
    fun phonemize(text: String): String {
        val t = text
            .replace('“', '"').replace('”', '"').replace('‘', '\'').replace('’', '\'')
            .replace('–', '—').replace("--", "—")
        val sb = StringBuilder()
        val re = Regex("[A-Za-z]+(?:'[A-Za-z]+)*|\\s+|[^A-Za-z\\s]")
        for (m in re.findAll(t)) {
            val tok = m.value
            when {
                tok[0].isLetter() -> sb.append(word(tok))
                tok[0].isWhitespace() -> if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
                tok == "-" -> sb.append(' ')
                tok in ",.!?;:—…\"'()" -> sb.append(tok)
                else -> {}
            }
        }
        return sb.toString().trim()
    }

    private fun word(w: String): String {
        val lw = w.lowercase()
        dict[lw]?.let { return it }
        if (lw.endsWith("'s") && lw.length > 2) {
            dict[lw.dropLast(2)]?.let { return it + suffixS(it) }
        }
        if (lw.contains('\'')) dict[lw.replace("'", "")]?.let { return it }
        if (w.length in 2..5 && w.all { it.isUpperCase() }) return spell(lw)   // viết tắt: đọc từng chữ
        return letterToSound(lw.replace("'", ""))
    }

    private fun suffixS(base: String): String {
        val last = base.lastOrNull() ?: return "z"
        return when (last) {
            's', 'z', 'ʃ', 'ʒ', 'ʧ', 'ʤ' -> "ɪz"
            'p', 't', 'k', 'f', 'θ' -> "s"
            else -> "z"
        }
    }

    private fun spell(w: String): String = w.map { LETTER[it] ?: "" }.joinToString(" ")

    private fun arpaToIpa(phones: List<String>): String {
        val sb = StringBuilder()
        for (p in phones) {
            val stress = p.last().takeIf { it.isDigit() }
            val base = if (stress != null) p.dropLast(1) else p
            val v = VOWEL[base]
            if (v != null) {
                sb.append(when (stress) { '1' -> "ˈ"; '2' -> "ˌ"; else -> "" })
                sb.append(
                    when (base) {
                        "AH" -> if (stress == '0') "ə" else "ʌ"
                        "ER" -> if (stress == '0') "ɚ" else "ɜɹ"
                        else -> v
                    }
                )
            } else sb.append(CONS[base] ?: "")
        }
        return sb.toString()
    }

    // ---------------------------------------------------------------- luật dự phòng
    private val RULES = listOf(
        "tion" to "ʃən", "sion" to "ʒən", "igh" to "I", "tch" to "ʧ", "dge" to "ʤ",
        "ch" to "ʧ", "sh" to "ʃ", "th" to "θ", "ph" to "f", "ck" to "k", "ng" to "ŋ", "qu" to "kw", "wh" to "w",
        "gh" to "", "ee" to "i", "ea" to "i", "oo" to "u", "ou" to "W", "ow" to "O", "ai" to "A", "ay" to "A",
        "oa" to "O", "oi" to "Y", "oy" to "Y", "au" to "ɔ", "aw" to "ɔ", "ie" to "i", "ey" to "A", "ew" to "u",
    )
    private val SINGLE = mapOf(
        'a' to "æ", 'b' to "b", 'c' to "k", 'd' to "d", 'e' to "ɛ", 'f' to "f", 'g' to "ɡ", 'h' to "h",
        'i' to "ɪ", 'j' to "ʤ", 'k' to "k", 'l' to "l", 'm' to "m", 'n' to "n", 'o' to "ɑ", 'p' to "p",
        'q' to "k", 'r' to "ɹ", 's' to "s", 't' to "t", 'u' to "ʌ", 'v' to "v", 'w' to "w", 'x' to "ks",
        'y' to "i", 'z' to "z",
    )
    private val VOWEL_LETTERS = "aeiouy"
    private val LONG = mapOf('a' to "A", 'e' to "i", 'i' to "I", 'o' to "O", 'u' to "u")

    private fun letterToSound(w0: String): String {
        var w = w0.filter { it in 'a'..'z' }
        if (w.isEmpty()) return ""
        if (w.startsWith("kn") || w.startsWith("gn")) w = w.substring(1)
        if (w.startsWith("wr")) w = w.substring(1)
        // "e" câm cuối từ làm nguyên âm trước đó dài (make, like…).
        var magicE = false
        if (w.length > 2 && w.endsWith("e") && w[w.length - 2] !in VOWEL_LETTERS) { magicE = true; w = w.dropLast(1) }
        var lastVowelIdx = -1
        if (magicE) for (i in w.indices.reversed()) if (w[i] in VOWEL_LETTERS) { lastVowelIdx = i; break }
        val sb = StringBuilder()
        var i = 0
        var stressed = false
        fun emit(s: String, isVowel: Boolean) {
            if (isVowel && !stressed) { sb.append("ˈ"); stressed = true }
            sb.append(s)
        }
        while (i < w.length) {
            val rule = RULES.firstOrNull { w.startsWith(it.first, i) }
            if (rule != null) {
                val vowelish = rule.second.any { it in "AIOWYiuɔ" } || rule.second.contains('ə')
                emit(rule.second, vowelish); i += rule.first.length; continue
            }
            val c = w[i]
            if (i == lastVowelIdx) { emit(LONG[c] ?: SINGLE[c] ?: "", true); i++; continue }
            if (c == 'c' && i + 1 < w.length && w[i + 1] in "eiy") { emit("s", false); i++; continue }
            if (c == 'g' && i + 1 < w.length && w[i + 1] in "ei") { emit("ʤ", false); i++; continue }
            if (c == 'y' && i == 0) { emit("j", false); i++; continue }
            emit(SINGLE[c] ?: "", c in VOWEL_LETTERS); i++
        }
        return sb.toString()
    }

    companion object {
        private val VOWEL = mapOf(
            "AA" to "ɑ", "AE" to "æ", "AH" to "ʌ", "AO" to "ɔ", "AW" to "W", "AY" to "I", "EH" to "ɛ", "ER" to "ɜɹ",
            "EY" to "A", "IH" to "ɪ", "IY" to "i", "OW" to "O", "OY" to "Y", "UH" to "ʊ", "UW" to "u",
        )
        private val CONS = mapOf(
            "B" to "b", "CH" to "ʧ", "D" to "d", "DH" to "ð", "F" to "f", "G" to "ɡ", "HH" to "h", "JH" to "ʤ",
            "K" to "k", "L" to "l", "M" to "m", "N" to "n", "NG" to "ŋ", "P" to "p", "R" to "ɹ", "S" to "s",
            "SH" to "ʃ", "T" to "t", "TH" to "θ", "V" to "v", "W" to "w", "Y" to "j", "Z" to "z", "ZH" to "ʒ",
        )
        private val LETTER = mapOf(
            'a' to "ˈA", 'b' to "bˈi", 'c' to "sˈi", 'd' to "dˈi", 'e' to "ˈi", 'f' to "ˈɛf", 'g' to "ʤˈi",
            'h' to "ˈAʧ", 'i' to "ˈI", 'j' to "ʤˈA", 'k' to "kˈA", 'l' to "ˈɛl", 'm' to "ˈɛm", 'n' to "ˈɛn",
            'o' to "ˈO", 'p' to "pˈi", 'q' to "kjˈu", 'r' to "ˈɑɹ", 's' to "ˈɛs", 't' to "tˈi", 'u' to "jˈu",
            'v' to "vˈi", 'w' to "dˈʌbəlju", 'x' to "ˈɛks", 'y' to "wˈI", 'z' to "zˈi",
        )
    }
}
