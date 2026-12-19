package com.aitoolbox.app.tts

import com.aitoolbox.app.asr.ModelFile
import com.aitoolbox.app.asr.RemoteModel
import java.io.Closeable

/** PRESET = giọng có sẵn (chọn ngôn ngữ / giọng). CLONE = nhân bản giọng từ đoạn âm thanh mẫu. */
enum class TtsKind { PRESET, CLONE }

enum class TtsEngineKind { MMS, KOKORO, CHATTERBOX }

enum class TtsTier(val label: String) {
    LIGHT("Nhẹ"), MEDIUM("Vừa"), HEAVY("Nặng"), XHEAVY("Rất nặng")
}

data class TtsVoice(val id: String, val label: String)

/** Mô hình đọc văn bản (Text To Speech), tải từ Hugging Face. */
data class TtsModelSpec(
    override val id: String,
    override val name: String,
    override val desc: String,
    override val repo: String,
    override val files: List<ModelFile>,
    override val sizeMb: Int,
    override val speedHint: String,
    val kind: TtsKind,
    val engine: TtsEngineKind,
    val tier: TtsTier,
    /** MMS: mã ngôn ngữ ISO 639-3 ("vie", "eng"…). Kokoro / Chatterbox: "eng". */
    val lang: String = "",
    val langName: String = "",
    /** Giọng chọn được (Kokoro). MMS chỉ có một giọng cho mỗi ngôn ngữ. */
    val voices: List<TtsVoice> = emptyList(),
    val custom: Boolean = false,
    /** RAM khuyến nghị (GB), 0 = không cần lưu ý. */
    val ramGb: Int = 0,
) : RemoteModel {
    /** remote bắt đầu bằng http thì dùng nguyên URL (vd. từ điển phát âm trên GitHub). */
    override fun url(f: ModelFile) =
        if (f.remote.startsWith("http")) f.remote else "https://huggingface.co/$repo/resolve/main/${f.remote}"
}

/** Tham số lúc đọc. */
data class TtsOptions(
    val speed: Float = 1f,
    val voice: String? = null,
    /** Chatterbox: độ biểu cảm 0..1.5. */
    val exaggeration: Float = 0.5f,
)

interface TtsEngine : Closeable {
    val sampleRate: Int

    /** Trả về PCM mono float [-1, 1] ở [sampleRate]. onProgress(0..1, thông báo). */
    fun synthesize(
        text: String, opts: TtsOptions, shouldStop: () -> Boolean,
        onProgress: (Float, String) -> Unit,
    ): FloatArray
}

object TtsCatalog {
    const val KOKORO_REPO = "onnx-community/Kokoro-82M-v1.0-ONNX"
    const val CHATTERBOX_REPO = "onnx-community/chatterbox-ONNX"
    const val CMUDICT_URL = "https://raw.githubusercontent.com/cmusphinx/cmudict/master/cmudict.dict"

    /** (mã MMS, tên hiển thị). MMS-TTS không có tiếng Nhật / tiếng Trung. */
    val mmsLangs = listOf(
        "vie" to "Tiếng Việt", "eng" to "English", "fra" to "Français", "deu" to "Deutsch",
        "spa" to "Español", "por" to "Português", "rus" to "Русский", "kor" to "한국어",
        "ind" to "Bahasa Indonesia", "tha" to "ไทย", "tur" to "Türkçe", "hin" to "हिन्दी", "ara" to "العربية",
    )

    private fun mms(code: String, langName: String, fp32: Boolean): TtsModelSpec {
        val repo = "Xenova/mms-tts-$code"
        return TtsModelSpec(
            id = if (fp32) "tts-mms-$code-fp32" else "tts-mms-$code",
            name = "MMS · $langName" + if (fp32) " (đầy đủ)" else "",
            desc = if (fp32)
                "Bản fp32 gốc, giọng ít méo hơn bản int8 nhưng nặng gấp ~4 lần. Một giọng cố định. Giấy phép CC-BY-NC (phi thương mại)."
            else
                "Gói ngôn ngữ $langName của Meta MMS (VITS, int8). Một giọng cố định, chạy nhanh trên máy yếu. Giấy phép CC-BY-NC (phi thương mại). Nếu tải lỗi 404 thì repo chưa có ngôn ngữ này: dùng \"Thêm gói ngôn ngữ\" với repo của bạn.",
            repo = repo,
            files = listOf(
                ModelFile(if (fp32) "onnx/model.onnx" else "onnx/model_quantized.onnx", "model.onnx"),
                ModelFile("vocab.json", "vocab.json"),
            ),
            sizeMb = if (fp32) 145 else 40,
            speedHint = if (fp32) "⚡⚡" else "⚡⚡⚡⚡",
            kind = TtsKind.PRESET, engine = TtsEngineKind.MMS,
            tier = if (fp32) TtsTier.MEDIUM else TtsTier.LIGHT,
            lang = code, langName = langName,
        )
    }

    val kokoroVoices = listOf(
        TtsVoice("af_heart", "Heart · nữ Mỹ"), TtsVoice("af_bella", "Bella · nữ Mỹ"),
        TtsVoice("af_nicole", "Nicole · nữ Mỹ (nhẹ nhàng)"), TtsVoice("af_sarah", "Sarah · nữ Mỹ"),
        TtsVoice("af_sky", "Sky · nữ Mỹ"), TtsVoice("am_adam", "Adam · nam Mỹ"),
        TtsVoice("am_michael", "Michael · nam Mỹ"), TtsVoice("am_eric", "Eric · nam Mỹ"),
        TtsVoice("bf_emma", "Emma · nữ Anh"), TtsVoice("bf_isabella", "Isabella · nữ Anh"),
        TtsVoice("bm_george", "George · nam Anh"), TtsVoice("bm_lewis", "Lewis · nam Anh"),
    )

    private fun kokoro(fp32: Boolean): TtsModelSpec = TtsModelSpec(
        id = if (fp32) "tts-kokoro-fp32" else "tts-kokoro-int8",
        name = if (fp32) "Kokoro 82M · fp32" else "Kokoro 82M · int8",
        desc = (if (fp32) "Bản đầy đủ, chất lượng cao nhất của Kokoro, nặng và chậm hơn." else "Giọng tiếng Anh tự nhiên nhất trong nhóm, nhiều giọng nam / nữ Mỹ, Anh.") +
            " Chỉ tiếng Anh. Phiên âm bằng từ điển CMUdict + luật dự phòng trong app (từ lạ có thể đọc chưa chuẩn). Giấy phép Apache-2.0.",
        repo = KOKORO_REPO,
        files = buildList {
            add(ModelFile(if (fp32) "onnx/model.onnx" else "onnx/model_quantized.onnx", "model.onnx"))
            add(ModelFile("tokenizer.json", "tokenizer.json"))
            add(ModelFile(CMUDICT_URL, "cmudict.dict"))
            kokoroVoices.forEach { add(ModelFile("voices/${it.id}.bin", "voice_${it.id}.bin")) }
        },
        sizeMb = if (fp32) 335 else 100,
        speedHint = if (fp32) "🐢" else "⚡",
        kind = TtsKind.PRESET, engine = TtsEngineKind.KOKORO,
        tier = if (fp32) TtsTier.XHEAVY else TtsTier.HEAVY,
        lang = "eng", langName = "English", voices = kokoroVoices, ramGb = if (fp32) 6 else 4,
    )

    /**
     * Chatterbox (Resemble AI, MIT) bản ONNX của onnx-community: nhân bản giọng tiếng Anh từ 5–10 giây âm thanh mẫu.
     * Tên file lấy theo repo; nếu máy chủ báo 404, mở repo và sửa lại hậu tố (_q4, _fp16…) ở đây.
     */
    private val chatterbox = TtsModelSpec(
        id = "tts-chatterbox-q4",
        name = "Chatterbox · nhân bản giọng (q4)",
        desc = "Nhân bản giọng bằng mô hình thần kinh: đưa 5–10 giây giọng mẫu (sạch, một người nói), đọc văn bản tiếng Anh bằng giọng đó. " +
            "Rất nặng và chậm (vài chục giây cho mỗi câu), cần máy RAM từ 8 GB, nên cắm sạc. Tên tensor và tokenizer theo bản ONNX của onnx-community, chưa kiểm chứng trên máy thật.",
        repo = CHATTERBOX_REPO,
        files = listOf(
            ModelFile("onnx/speech_encoder.onnx", "speech_encoder.onnx"),
            ModelFile("onnx/speech_encoder.onnx_data", "speech_encoder.onnx_data", optional = true),
            ModelFile("onnx/embed_tokens.onnx", "embed_tokens.onnx"),
            ModelFile("onnx/embed_tokens.onnx_data", "embed_tokens.onnx_data", optional = true),
            ModelFile("onnx/language_model_q4.onnx", "language_model_q4.onnx"),
            ModelFile("onnx/language_model_q4.onnx_data", "language_model_q4.onnx_data", optional = true),
            ModelFile("onnx/conditional_decoder.onnx", "conditional_decoder.onnx"),
            ModelFile("onnx/conditional_decoder.onnx_data", "conditional_decoder.onnx_data", optional = true),
            ModelFile("tokenizer.json", "tokenizer.json"),
        ),
        sizeMb = 1700, speedHint = "🐢",
        kind = TtsKind.CLONE, engine = TtsEngineKind.CHATTERBOX, tier = TtsTier.XHEAVY,
        lang = "eng", langName = "English", ramGb = 8,
    )

    /** Gói ngôn ngữ người dùng tự thêm (repo Hugging Face có onnx + vocab.json kiểu MMS). Nạp từ Prefs. */
    val custom = ArrayList<TtsModelSpec>()

    val light: List<TtsModelSpec> = mmsLangs.map { (c, n) -> mms(c, n, false) }
    val medium: List<TtsModelSpec> = listOf("vie", "eng").map { c -> mms(c, mmsLangs.first { it.first == c }.second, true) }
    val kokoroInt8 = kokoro(false)
    val kokoroFp32 = kokoro(true)
    val cloneModels: List<TtsModelSpec> = listOf(chatterbox)

    val presets: List<TtsModelSpec> get() = light + medium + listOf(kokoroInt8, kokoroFp32) + custom
    val all: List<TtsModelSpec> get() = presets + cloneModels

    fun byId(id: String?) = all.firstOrNull { it.id == id }

    // ---------- gói ngôn ngữ tự thêm ----------
    /** Mỗi dòng: tên \t repo \t đường dẫn onnx trong repo \t mã ngôn ngữ. */
    fun loadCustom(raw: String) {
        custom.clear()
        raw.lines().filter { it.isNotBlank() }.forEach { line ->
            val p = line.split('\t')
            if (p.size >= 4) custom += makeCustom(p[0], p[1], p[2], p[3])
        }
    }

    fun serializeCustom(): String =
        custom.joinToString("\n") { "${it.langName}\t${it.repo}\t${it.files.first().remote}\t${it.lang}" }

    fun makeCustom(langName: String, repo: String, onnxPath: String, code: String): TtsModelSpec {
        val key = (repo + "_" + onnxPath).lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return TtsModelSpec(
            id = "tts-custom-$key",
            name = "MMS · $langName (của bạn)",
            desc = "Gói ngôn ngữ thêm từ repo $repo (file $onnxPath + vocab.json, kiểu VITS ký tự của MMS).",
            repo = repo,
            files = listOf(ModelFile(onnxPath, "model.onnx"), ModelFile("vocab.json", "vocab.json")),
            sizeMb = 0, speedHint = "⚡⚡",
            kind = TtsKind.PRESET, engine = TtsEngineKind.MMS, tier = TtsTier.LIGHT,
            lang = code, langName = langName, custom = true,
        )
    }

    fun addCustom(spec: TtsModelSpec): Boolean {
        if (all.any { it.id == spec.id }) return false
        custom += spec; return true
    }

    fun removeCustom(id: String) { custom.removeAll { it.id == id } }
}
