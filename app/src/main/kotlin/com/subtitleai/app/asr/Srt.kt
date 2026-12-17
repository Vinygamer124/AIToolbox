package com.subtitleai.app.asr

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object Srt {
    fun time(sec: Double): String {
        val ms = (max(0.0, sec) * 1000).toLong()
        return "%02d:%02d:%02d,%03d".format(ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000)
    }

    fun format(cues: List<Cue>, maxLine: Int = 42): String {
        val sb = StringBuilder()
        cues.forEachIndexed { i, c ->
            sb.append(i + 1).append('\n')
            sb.append(time(c.start)).append(" --> ").append(time(c.end)).append('\n')
            sb.append(wrap(c.text, maxLine)).append("\n\n")
        }
        return sb.toString()
    }

    private fun toSec(s: String): Double {
        val p = s.trim().replace(',', '.').split(':')
        return p[0].toDouble() * 3600 + p[1].toDouble() * 60 + p[2].toDouble()
    }

    fun parse(text: String): List<Cue> {
        val out = ArrayList<Cue>()
        text.replace("\r", "").split("\n\n").forEach { block ->
            val lines = block.trim().split('\n')
            val ti = lines.indexOfFirst { "-->" in it }
            if (ti < 0) return@forEach
            runCatching {
                val (a, b) = lines[ti].split("-->")
                out += Cue(toSec(a), toSec(b), lines.drop(ti + 1).joinToString(" ").trim())
            }
        }
        return out
    }

    /** Ngắt dòng tối đa 2 dòng, cắt gần giữa câu. */
    fun wrap(text: String, maxLine: Int): String {
        val t = text.trim()
        if (t.length <= maxLine) return t
        val mid = t.length / 2
        var best = -1
        for (i in t.indices) if (t[i] == ' ' && (best < 0 || abs(i - mid) < abs(best - mid))) best = i
        return if (best < 0) t else t.substring(0, best) + "\n" + t.substring(best + 1)
    }

    /** Tách cue dài (Whisper segment có thể dài 30s) theo câu, rồi theo độ dài; chia thời gian theo số ký tự. */
    fun split(cue: Cue, maxChars: Int = 84, maxDur: Double = 7.0): List<Cue> {
        val text = cue.text.trim()
        if (text.isEmpty()) return emptyList()
        if (text.length <= maxChars && cue.end - cue.start <= maxDur) return listOf(cue)
        val pieces = ArrayList<String>()
        text.split(Regex("(?<=[.!?])\\s+")).forEach { pieces += breakLong(it, maxChars) }
        if (pieces.size == 1 && cue.end - cue.start > maxDur) {
            val n = Math.ceil((cue.end - cue.start) / maxDur).toInt()
            pieces.clear(); pieces += breakLong(text, max(20, text.length / n + 1))
        }
        val total = pieces.sumOf { it.length }.toDouble().coerceAtLeast(1.0)
        val dur = cue.end - cue.start
        var t = cue.start
        return pieces.map {
            val d = dur * it.length / total
            Cue(t, min(cue.end, t + d).also { e -> t = e }, it.trim())
        }
    }

    private fun breakLong(s: String, maxChars: Int): List<String> {
        if (s.length <= maxChars) return listOf(s)
        val mid = s.length / 2
        var best = -1
        for (i in s.indices) {
            if ((s[i] == ',' || s[i] == ';' || s[i] == ' ') &&
                (best < 0 || abs(i - mid) < abs(best - mid))) best = i
        }
        if (best <= 0) return listOf(s)
        val a = s.substring(0, best + 1).trim()
        val b = s.substring(best + 1).trim()
        return breakLong(a, maxChars) + breakLong(b, maxChars)
    }

    /** Cue cuối cùng: bảo đảm không chồng lấp và độ dài tối thiểu. */
    fun tidy(cues: List<Cue>): List<Cue> {
        val sorted = cues.filter { it.text.isNotBlank() }.sortedBy { it.start }
        return sorted.mapIndexed { i, c ->
            val nextStart = sorted.getOrNull(i + 1)?.start ?: Double.MAX_VALUE
            var e = max(c.end, c.start + 0.6)
            e = min(e, nextStart - 0.02)
            Cue(c.start, max(e, c.start + 0.2), c.text)
        }
    }
}
