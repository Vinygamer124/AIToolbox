package com.aitoolbox.app.ocr

/** Một "từ" (hoặc một emoji / một chữ CJK) có khung riêng để bôi chọn. Toạ độ theo pixel ảnh gốc. */
data class OcrToken(
    val text: String,
    val x0: Float, val y0: Float, val x1: Float, val y1: Float,
    val spaceAfter: Boolean = false,
    val emoji: Boolean = false,
)

data class OcrLine(
    val x0: Float, val y0: Float, val x1: Float, val y1: Float,
    val tokens: List<OcrToken>,
    val score: Float,
) {
    val text: String get() = joinTokens(tokens)
}

fun joinTokens(tokens: List<OcrToken>): String {
    val sb = StringBuilder()
    tokens.forEachIndexed { i, t ->
        sb.append(t.text)
        if (t.spaceAfter && i < tokens.size - 1) sb.append(' ')
    }
    return sb.toString().trim()
}

class FlatToken(val line: Int, val token: OcrToken)

class OcrResult(val width: Int, val height: Int, val lines: List<OcrLine>) {
    /** Tất cả token theo thứ tự đọc (dòng trên → dưới, trái → phải). */
    val flat: List<FlatToken> = lines.flatMapIndexed { li, l -> l.tokens.map { FlatToken(li, it) } }
    val text: String get() = lines.joinToString("\n") { it.text }
    val score: Float get() = if (lines.isEmpty()) 0f else lines.map { it.score }.average().toFloat()

    /** Văn bản của các token đang chọn; xuống dòng khi sang dòng khác. */
    fun textOf(selected: Set<Int>): String {
        val sb = StringBuilder()
        var lastLine = -1
        var lastTok: OcrToken? = null
        for (i in flat.indices) {
            if (i !in selected) continue
            val f = flat[i]
            if (lastLine >= 0) {
                if (f.line != lastLine) sb.append('\n') else if (lastTok?.spaceAfter == true) sb.append(' ')
            }
            sb.append(f.token.text)
            lastLine = f.line; lastTok = f.token
        }
        return sb.toString().trim()
    }
}

data class OcrOptions(
    val maxSide: Int = 960,
    val emoji: Boolean = true,
    val emojiThresh: Float = 0.72f,
    val minScore: Float = 0.35f,
)
