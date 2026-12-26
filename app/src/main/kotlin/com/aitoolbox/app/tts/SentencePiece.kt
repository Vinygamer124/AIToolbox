package com.aitoolbox.app.tts

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer

/** SentencePiece Unigram tối giản: đọc file .model (protobuf), chuẩn hoá NFKC, Viterbi theo điểm của từng piece. */
class SentencePiece(file: File) {
    private val pieces = ArrayList<String>()
    private val scores = ArrayList<Float>()
    private val types = ArrayList<Int>()
    private val index = HashMap<String, Int>()
    private var unkId = 0
    private var maxLen = 1
    private var minScore = 0f
    private val byteIds = IntArray(256) { -1 }

    init {
        val b = file.readBytes()
        var p = 0
        fun varint(): Long { var r = 0L; var sh = 0; while (true) { val x = b[p++].toInt() and 0xFF; r = r or ((x and 0x7F).toLong() shl sh); if (x < 0x80) break; sh += 7 }; return r }
        fun skip(wire: Int) {
            when (wire) { 0 -> varint(); 1 -> p += 8; 2 -> p += varint().toInt(); 5 -> p += 4 }
        }
        while (p < b.size) {
            val tag = varint().toInt(); val field = tag ushr 3; val wire = tag and 7
            if (field == 1 && wire == 2) {
                val len = varint().toInt(); val end = p + len
                var piece = ""; var score = 0f; var type = 1
                while (p < end) {
                    val t = varint().toInt(); val f = t ushr 3; val w = t and 7
                    when {
                        f == 1 && w == 2 -> { val l = varint().toInt(); piece = String(b, p, l, Charsets.UTF_8); p += l }
                        f == 2 && w == 5 -> { score = ByteBuffer.wrap(b, p, 4).order(ByteOrder.LITTLE_ENDIAN).float; p += 4 }
                        f == 3 && w == 0 -> type = varint().toInt()
                        else -> skip(w)
                    }
                }
                pieces += piece; scores += score; types += type
            } else skip(wire)
        }
        for (i in pieces.indices) {
            when (types[i]) {
                2 -> unkId = i
                6 -> Regex("<0x([0-9A-Fa-f]{2})>").matchEntire(pieces[i])?.let { byteIds[it.groupValues[1].toInt(16)] = i }
                1, 4 -> { index[pieces[i]] = i; maxLen = maxOf(maxLen, pieces[i].length); minScore = minOf(minScore, scores[i]) }
            }
        }
    }

    fun decode(ids: List<Int>): String = ids.filter { it in pieces.indices && types[it] != 3 && it != unkId }
        .joinToString("") { pieces[it] }.replace('▁', ' ').trim()

    fun encode(text: String): IntArray {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFKC).trim().replace(Regex("\\s+"), " ")
        if (norm.isEmpty()) return IntArray(0)
        val s = "▁" + norm.replace(' ', '▁')
        val n = s.length
        val best = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val from = IntArray(n + 1); val id = IntArray(n + 1)
        best[0] = 0.0
        val unkScore = minScore - 10.0
        for (i in 0 until n) {
            if (best[i] == Double.NEGATIVE_INFINITY) continue
            for (len in 1..minOf(maxLen, n - i)) {
                val pid = index[s.substring(i, i + len)] ?: continue
                val c = best[i] + scores[pid]
                if (c > best[i + len]) { best[i + len] = c; from[i + len] = i; id[i + len] = pid }
            }
            val c = best[i] + unkScore
            if (c > best[i + 1]) { best[i + 1] = c; from[i + 1] = i; id[i + 1] = -1 }
        }
        val out = ArrayList<Int>()
        var j = n
        while (j > 0) {
            val i = from[j]
            if (id[j] >= 0) out += id[j]
            else {
                val bytes = s.substring(i, j).toByteArray(Charsets.UTF_8)
                if (bytes.all { byteIds[it.toInt() and 0xFF] >= 0 }) for (k in bytes.indices.reversed()) out += byteIds[bytes[k].toInt() and 0xFF]
                else out += unkId
            }
            j = i
        }
        out.reverse()
        return out.toIntArray()
    }
}
