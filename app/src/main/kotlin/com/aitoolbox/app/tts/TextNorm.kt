package com.aitoolbox.app.tts

import java.text.Normalizer

/** Một đoạn văn để đọc + khoảng nghỉ (ms) sau đoạn đó. */
data class TtsChunk(val text: String, val pauseMs: Int)

object TextNorm {
    // ---------------------------------------------------------------- Tiếng Anh
    private val ONES = arrayOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
        "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )
    private val TENS = arrayOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val SCALE_EN = arrayOf("", " thousand", " million", " billion", " trillion")

    private fun enUnder1000(n: Int): String {
        val sb = StringBuilder()
        val h = n / 100; val r = n % 100
        if (h > 0) sb.append(ONES[h]).append(" hundred")
        if (r > 0) {
            if (h > 0) sb.append(" ")
            if (r < 20) sb.append(ONES[r])
            else { sb.append(TENS[r / 10]); if (r % 10 > 0) sb.append(" ").append(ONES[r % 10]) }
        }
        return sb.toString()
    }

    fun enInt(n0: Long): String {
        if (n0 < 0) return "minus " + enInt(-n0)
        if (n0 < 20) return ONES[n0.toInt()]
        val parts = ArrayList<String>()
        var n = n0; var i = 0
        while (n > 0 && i < SCALE_EN.size) {
            val g = (n % 1000).toInt()
            if (g > 0) parts.add(0, enUnder1000(g) + SCALE_EN[i])
            n /= 1000; i++
        }
        return parts.joinToString(" ")
    }

    private fun enDigits(s: String) = s.map { ONES[it - '0'] }.joinToString(" ")

    private fun enYear(y: Int): String {
        val a = y / 100; val b = y % 100
        return when {
            y in 2000..2009 -> if (y == 2000) "two thousand" else "two thousand " + ONES[y - 2000]
            b == 0 -> enInt(a.toLong()) + " hundred"
            b < 10 -> enInt(a.toLong()) + " oh " + ONES[b]
            else -> enInt(a.toLong()) + " " + enInt(b.toLong())
        }
    }

    private fun enOrdinal(n: Long): String {
        val w = enInt(n)
        val last = w.substringAfterLast(' ')
        val repl = when (last) {
            "one" -> "first"; "two" -> "second"; "three" -> "third"; "five" -> "fifth"; "eight" -> "eighth"
            "nine" -> "ninth"; "twelve" -> "twelfth"
            else -> when {
                last.endsWith("y") -> last.dropLast(1) + "ieth"
                else -> last + "th"
            }
        }
        return w.dropLast(last.length) + repl
    }

    /** Đổi số / ký hiệu sang chữ để bộ phiên âm đọc được. */
    fun expandEnglish(text: String): String {
        var t = text
        t = Regex("\\$\\s?(\\d[\\d,]*)(?:\\.(\\d{1,2}))?").replace(t) { m ->
            val whole = m.groupValues[1].replace(",", "").toLongOrNull() ?: return@replace m.value
            val cents = m.groupValues[2]
            enInt(whole) + (if (whole == 1L) " dollar" else " dollars") +
                (if (cents.isNotEmpty() && cents.toInt() > 0) " and " + enInt(cents.padEnd(2, '0').toLong()) + " cents" else "")
        }
        t = Regex("(\\d+)(st|nd|rd|th)\\b").replace(t) { m -> m.groupValues[1].toLongOrNull()?.let { enOrdinal(it) } ?: m.value }
        t = Regex("\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?%?|\\d+(?:\\.\\d+)?%?").replace(t) { m ->
            var v = m.value
            val pct = v.endsWith("%"); if (pct) v = v.dropLast(1)
            val clean = v.replace(",", "")
            val out = if (clean.contains('.')) {
                val ip = clean.substringBefore('.'); val fp = clean.substringAfter('.')
                (ip.toLongOrNull()?.let { enInt(it) } ?: return@replace m.value) + " point " + enDigits(fp)
            } else {
                val n = clean.toLongOrNull() ?: return@replace m.value
                if (clean.length == 4 && n in 1100..2099 && !v.contains(',')) enYear(n.toInt()) else enInt(n)
            }
            if (pct) "$out percent" else out
        }
        return t.replace("&", " and ").replace("@", " at ").replace("+", " plus ")
    }

    // -------------------------------------------------------------- Tiếng Việt
    private val VI_D = arrayOf("không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín")
    private val SCALE_VI = arrayOf("", " nghìn", " triệu", " tỷ", " nghìn tỷ")

    private fun viTwo(t: Int, u: Int): String = when {
        t == 0 -> VI_D[u]
        t == 1 -> if (u == 0) "mười" else "mười " + (if (u == 5) "lăm" else VI_D[u])
        else -> VI_D[t] + " mươi" + when (u) { 0 -> ""; 1 -> " mốt"; 4 -> " tư"; 5 -> " lăm"; else -> " " + VI_D[u] }
    }

    /** [full] = nhóm này không đứng đầu (cần đọc "không trăm" / "lẻ"). */
    private fun viUnder1000(n: Int, full: Boolean): String {
        val h = n / 100; val t = (n / 10) % 10; val u = n % 10
        val sb = StringBuilder()
        if (h > 0 || full) {
            sb.append(VI_D[h]).append(" trăm")
            if (t == 0 && u > 0) sb.append(" lẻ ").append(if (u == 5) "năm" else VI_D[u])
            else if (t > 0) sb.append(" ").append(viTwo(t, u))
        } else sb.append(viTwo(t, u))
        return sb.toString()
    }

    fun viInt(n0: Long): String {
        if (n0 < 0) return "âm " + viInt(-n0)
        if (n0 == 0L) return "không"
        val groups = ArrayList<Int>()
        var n = n0
        while (n > 0) { groups += (n % 1000).toInt(); n /= 1000 }
        val parts = ArrayList<String>()
        for (i in groups.indices.reversed()) {
            val g = groups[i]
            if (g == 0) continue
            val leading = i == groups.size - 1
            parts += viUnder1000(g, !leading) + SCALE_VI.getOrElse(i) { "" }
        }
        return parts.joinToString(" ")
    }

    private fun viDigits(s: String) = s.map { VI_D[it - '0'] }.joinToString(" ")

    fun expandVietnamese(text: String): String {
        var t = text
        // 1.000.000 (dấu chấm ngăn cách hàng nghìn) và 3,5 (dấu phẩy thập phân).
        t = Regex("\\d{1,3}(?:\\.\\d{3})+(?:,\\d+)?%?|\\d+(?:,\\d+)?%?").replace(t) { m ->
            var v = m.value
            val pct = v.endsWith("%"); if (pct) v = v.dropLast(1)
            val intPart = v.substringBefore(',').replace(".", "")
            val frac = if (v.contains(',')) v.substringAfter(',') else ""
            val n = intPart.toLongOrNull() ?: return@replace m.value
            val lead = if (intPart.length > 1 && intPart.startsWith("0")) viDigits(intPart) else viInt(n)
            val out = lead + if (frac.isNotEmpty()) " phẩy " + viDigits(frac) else ""
            if (pct) "$out phần trăm" else out
        }
        return t.replace("&", " và ").replace("@", " a còng ")
    }

    // ------------------------------------------------------------ Dùng chung
    fun clean(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace('\u00A0', ' ').replace('\t', ' ')
            .replace(Regex("[ ]{2,}"), " ").trim()

    fun forLang(text: String, lang: String): String {
        val c = clean(text)
        return when (lang) {
            "eng" -> expandEnglish(c)
            "vie" -> expandVietnamese(c)
            else -> c
        }
    }

    /**
     * Tách văn bản thành các câu ngắn (≤ [maxChars]) để mô hình không quá dài; giữ dấu câu cuối để ngữ điệu đúng.
     * Khoảng nghỉ: hết đoạn 520 ms, hết câu 330 ms, dấu phẩy / chấm phẩy 160 ms.
     */
    fun chunks(text: String, maxChars: Int): List<TtsChunk> {
        val out = ArrayList<TtsChunk>()
        val paragraphs = text.split(Regex("\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        for ((pi, para) in paragraphs.withIndex()) {
            val sentences = Regex("[^.!?…]+[.!?…]*[\"')\\]”’]*\\s*").findAll(para).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
            for ((si, s) in sentences.withIndex()) {
                val lastInPara = si == sentences.lastIndex
                val endPause = if (lastInPara) 520 else 330
                if (s.length <= maxChars) { out += TtsChunk(s, endPause); continue }
                // Câu dài: cắt ở dấu phẩy / chấm phẩy / khoảng trắng gần nhất.
                var rest = s
                while (rest.length > maxChars) {
                    var cut = rest.lastIndexOfAny(charArrayOf(',', ';', ':'), maxChars)
                    var pause = 160
                    if (cut < maxChars / 3) { cut = rest.lastIndexOf(' ', maxChars); pause = 60 }
                    if (cut <= 0) { cut = maxChars - 1; pause = 0 }
                    out += TtsChunk(rest.substring(0, cut + 1).trim(), pause)
                    rest = rest.substring(cut + 1).trim()
                }
                if (rest.isNotEmpty()) out += TtsChunk(rest, endPause)
            }
            if (pi < paragraphs.lastIndex && out.isNotEmpty()) out[out.lastIndex] = out.last().copy(pauseMs = 560)
        }
        return out.filter { c -> c.text.any { it.isLetterOrDigit() } }
    }
}
