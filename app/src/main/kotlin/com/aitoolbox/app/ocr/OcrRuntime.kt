package com.aitoolbox.app.ocr

import android.content.Context
import com.aitoolbox.app.Prefs
import com.aitoolbox.app.asr.ModelStore

/** Giữ một OcrPipeline dùng chung (nạp mô hình tốn thời gian) cho ảnh và video. */
object OcrRuntime {
    private var key: String? = null
    private var pipe: OcrPipeline? = null

    fun options(prefs: Prefs) = OcrOptions(
        maxSide = prefs.ocrMaxSide, emoji = prefs.ocrEmoji, emojiThresh = prefs.ocrEmojiThresh,
    )

    /** Trả về lỗi tiếng Việt nếu thiếu mô hình, null nếu đủ. */
    fun missing(ctx: Context, prefs: Prefs): String? {
        val store = ModelStore(ctx)
        val d = OcrCatalog.byId(prefs.ocrDetId)
        val r = OcrCatalog.byId(prefs.ocrRecId)
        if (d == null || !store.isInstalled(d)) return "Chưa tải mô hình tìm vùng chữ (tab Mô hình → Nhận dạng chữ)"
        if (r == null || !store.isInstalled(r)) return "Chưa tải mô hình đọc chữ (tab Mô hình → Nhận dạng chữ)"
        return null
    }

    @Synchronized
    fun get(
        ctx: Context, prefs: Prefs, threads: Int,
        onStatus: (String, Float) -> Unit = { _, _ -> },
        shouldStop: () -> Boolean = { false },
    ): OcrPipeline {
        missing(ctx, prefs)?.let { error(it) }
        val store = ModelStore(ctx)
        val d = OcrCatalog.byId(prefs.ocrDetId)!!
        val r = OcrCatalog.byId(prefs.ocrRecId)!!
        val e = OcrCatalog.byId(OcrCatalog.EMOJI_ID)!!
        val withEmoji = prefs.ocrEmoji && store.isInstalled(e)
        val k = "${d.id}|${r.id}|$withEmoji|$threads"
        pipe?.let { if (k == key) return it }
        release()
        onStatus("Nạp mô hình OCR…", 0f)
        val det = TextDetector(store.dir(d), threads)
        val rec = TextRecognizer(store.dir(r), threads)
        var em: EmojiMatcher? = null
        if (withEmoji) {
            val m = EmojiMatcher(store.dir(e), threads)
            if (!m.load()) {
                onStatus("Lập chỉ mục emoji (chỉ lần đầu)…", 0f)
                m.build({ p -> onStatus("Lập chỉ mục emoji (chỉ lần đầu)…", p) }, shouldStop)
            }
            em = m
        }
        val p = OcrPipeline(det, rec, em)
        pipe = p; key = k
        return p
    }

    @Synchronized
    fun release() {
        runCatching { pipe?.close() }
        pipe = null; key = null
    }
}
