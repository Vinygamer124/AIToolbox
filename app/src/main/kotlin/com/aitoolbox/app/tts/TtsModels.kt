package com.aitoolbox.app.tts

import com.aitoolbox.app.asr.ModelFile
import com.aitoolbox.app.asr.RemoteModel
import java.io.Closeable

/** PRESET = giọng có sẵn (chọn ngôn ngữ / giọng). CLONE = nhân bản giọng từ đoạn âm thanh mẫu. */
enum class TtsKind { PRESET, CLONE }

enum class TtsEngineKind { MMS, KOKORO, CHATTERBOX, POCKET }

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
    /** "turbo" = Chatterbox Turbo (tokenizer GPT-2, không có exaggeration, thêm token im lặng cuối). */
    val variant: String = "",
) : RemoteModel {
    /** Có thể nhân bản giọng thần kinh từ âm thanh mẫu. */
    val canClone: Boolean get() = engine == TtsEngineKind.CHATTERBOX || engine == TtsEngineKind.POCKET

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

    private fun cbFiles(suffix: String, speechSuffix: String = suffix, dataRequired: Boolean) = buildList {
        for ((n, sfx) in listOf("speech_encoder" to speechSuffix, "embed_tokens" to suffix, "language_model" to suffix, "conditional_decoder" to suffix)) {
            add(ModelFile("onnx/$n$sfx.onnx", "$n$sfx.onnx"))
            add(ModelFile("onnx/$n$sfx.onnx_data", "$n$sfx.onnx_data", optional = !dataRequired))
        }
        add(ModelFile("tokenizer.json", "tokenizer.json"))
    }

    /**
     * Chatterbox Turbo (Resemble AI, MIT, 350M) bản ONNX chính thức: GPT-2 medium + bộ giải mã chưng cất 1 bước.
     * Ở chế độ "giọng có sẵn" dùng default_voice.wav của onnx-community làm giọng mẫu.
     */
    val chatterboxTurbo = TtsModelSpec(
        id = "tts-chatterbox-turbo-q4",
        name = "Chatterbox Turbo · q4",
        desc = "Tiếng Anh, tự nhiên và nhanh hơn Chatterbox gốc, hỗ trợ thẻ cảm xúc như [laugh], [chuckle], [cough] ngay trong văn bản. " +
            "Giọng có sẵn là giọng mặc định của Chatterbox; cũng dùng được để nhân bản từ âm thanh mẫu. Nặng, cần RAM ≥ 6 GB, nên cắm sạc. Giấy phép MIT.",
        repo = "ResembleAI/chatterbox-turbo-ONNX",
        files = cbFiles("_q4", dataRequired = true) +
            ModelFile("https://huggingface.co/onnx-community/chatterbox-ONNX/resolve/main/default_voice.wav", "default_voice.wav"),
        sizeMb = 800, speedHint = "🐢",
        kind = TtsKind.PRESET, engine = TtsEngineKind.CHATTERBOX, tier = TtsTier.HEAVY,
        lang = "eng", langName = "English", ramGb = 6, variant = "turbo",
    )

    /**
     * Chatterbox gốc (500M, LLaMA) bản ONNX của onnx-community: nhân bản giọng tiếng Anh từ 5–10 giây âm thanh mẫu.
     * Cần ONNX Runtime ≥ 1.22 (toán tử GroupQueryAttention 11 đầu vào).
     */
    private val chatterbox = TtsModelSpec(
        id = "tts-chatterbox-q4",
        name = "Chatterbox · nhân bản giọng (q4)",
        desc = "Bản gốc 500M: nhân bản giọng bằng mô hình thần kinh, có thanh biểu cảm. Rất nặng và chậm (vài chục giây cho mỗi câu), RAM ≥ 8 GB. " +
            "Nếu chỉ cần nhân bản tiếng Anh, Chatterbox Turbo nhẹ và nhanh hơn.",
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

    // ------------------------------------------------------------------ Pocket TTS (Kyutai, CC-BY-4.0)
    const val POCKET_REPO = "btxev3/pocket-tts-onnx"
    val pocketVoices = listOf("alba", "marius", "javert", "anna", "vera", "charles", "paul", "jane", "george", "eve")
        .map { TtsVoice(it, it.replaceFirstChar { c -> c.uppercase() }) }

    /** Bản xuất ONNX hướng Android của btxev3 (mỗi thư mục là một mô hình + bundle.json mô tả đồ thị). */
    private fun pocket(
        folder: String, name: String, desc: String, mb: Int, tier: TtsTier, speed: String,
        lang: String, langName: String, fp32: Boolean = false,
    ): TtsModelSpec {
        val sfx = if (fp32) "" else "_int8"
        return TtsModelSpec(
            id = "tts-pocket-$folder",
            name = name, desc = desc, repo = POCKET_REPO,
            files = buildList {
                add(ModelFile("$folder/bundle.json", "bundle.json"))
                add(ModelFile("$folder/tokenizer.model", "tokenizer.model"))
                add(ModelFile("$folder/bos_before_voice.npy", "bos_before_voice.npy"))
                for (g in listOf("text_conditioner", "flow_lm_main", "flow_lm_flow", "mimi_decoder"))
                    add(ModelFile("$folder/$g$sfx.onnx", "$g.onnx"))
                add(ModelFile("$folder/mimi_encoder_int8.onnx", "mimi_encoder.onnx", optional = true))
                pocketVoices.forEach { add(ModelFile("$folder/voices/${it.id}.bin", "voice_${it.id}.bin")) }
            },
            sizeMb = mb, speedHint = speed,
            kind = TtsKind.PRESET, engine = TtsEngineKind.POCKET, tier = tier,
            lang = lang, langName = langName, voices = pocketVoices,
        )
    }

    private const val POCKET_NOTE = " Pocket TTS (Kyutai, CC-BY-4.0): chạy nhanh hơn thời gian thực trên CPU, đọc được thẻ giọng có sẵn hoặc nhân bản từ âm thanh mẫu (đã kèm bộ mã hoá giọng ~20 MB)."

    val pocketEnglish: List<TtsModelSpec> = listOf(
        pocket("english_2m_refl_2026-10", "Pocket TTS · English Tiny",
            "Siêu nhỏ (2M tham số, fp32), chất lượng thấp nhất nhưng gần như tức thì. Tên file fp32 chưa kiểm chứng.$POCKET_NOTE",
            30, TtsTier.LIGHT, "⚡⚡⚡⚡", "eng", "English", fp32 = true),
        pocket("english_7m_refl_2026-10", "Pocket TTS · English Small",
            "7M tham số (int8). Nhỏ gọn, hợp máy yếu.$POCKET_NOTE", 36, TtsTier.LIGHT, "⚡⚡⚡⚡", "eng", "English"),
        pocket("english_18m_refl_2026-10", "Pocket TTS · English Medium",
            "18M tham số (int8). Cân bằng giữa nhẹ và tự nhiên.$POCKET_NOTE", 55, TtsTier.LIGHT, "⚡⚡⚡", "eng", "English"),
        pocket("english_2026-10", "Pocket TTS · English Standard",
            "100M tham số (int8), chất lượng cao nhất của Pocket.$POCKET_NOTE", 150, TtsTier.MEDIUM, "⚡⚡", "eng", "English"),
    )

    /** (thư mục, tên hiển thị, mã, ghi chú). Chưa có tiếng Việt. */
    private val pocketLangs = listOf(
        listOf("french", "Pocket TTS · Français", "fra", "Français"),
        listOf("german", "Pocket TTS · Deutsch", "deu", "Deutsch"),
        listOf("spanish", "Pocket TTS · Español", "spa", "Español"),
        listOf("italian", "Pocket TTS · Italiano", "ita", "Italiano"),
        listOf("portuguese", "Pocket TTS · Português", "por", "Português"),
        listOf("dutch", "Pocket TTS · Nederlands", "nld", "Nederlands"),
        listOf("japanese-takuma104", "Pocket TTS · 日本語", "jpn", "日本語"),
        listOf("korean-33m-ummjevel", "Pocket TTS · 한국어 (Small)", "kor", "한국어"),
        listOf("korean-seastar105", "Pocket TTS · 한국어 (Standard)", "kor", "한국어"),
        listOf("indonesian-anak10thn", "Pocket TTS · Bahasa Indonesia", "ind", "Bahasa Indonesia"),
        listOf("hindi-saryps", "Pocket TTS · हिन्दी", "hin", "हिन्दी"),
        listOf("turkish-wite", "Pocket TTS · Türkçe", "tur", "Türkçe"),
        listOf("polish-shefowl", "Pocket TTS · Polski", "pol", "Polski"),
        listOf("czech-vvolhejn", "Pocket TTS · Čeština", "ces", "Čeština"),
        listOf("greek-myned", "Pocket TTS · Ελληνικά", "ell", "Ελληνικά"),
    )

    val pocketLanguages: List<TtsModelSpec> = pocketLangs.map { (folder, name, code, langName) ->
        val small = folder.contains("33m")
        pocket(
            folder, name,
            "Gói ngôn ngữ $langName." + (if (small) " Bản nhỏ 33M." else " Bản 100M int8.") +
                " Các mô hình cộng đồng thường không có chữ số: hãy viết số thành chữ trước khi đọc.$POCKET_NOTE",
            if (small) 60 else 150, if (small) TtsTier.LIGHT else TtsTier.MEDIUM, if (small) "⚡⚡⚡" else "⚡⚡", code, langName,
        )
    }

    /** Gói ngôn ngữ người dùng tự thêm (repo Hugging Face có onnx + vocab.json kiểu MMS). Nạp từ Prefs. */
    val custom = ArrayList<TtsModelSpec>()

    val light: List<TtsModelSpec> = mmsLangs.map { (c, n) -> mms(c, n, false) }
    val medium: List<TtsModelSpec> = listOf("vie", "eng").map { c -> mms(c, mmsLangs.first { it.first == c }.second, true) }
    val kokoroInt8 = kokoro(false)
    val kokoroFp32 = kokoro(true)
    val cloneModels: List<TtsModelSpec> = listOf(chatterbox)

    val presets: List<TtsModelSpec>
        get() = light + pocketEnglish + medium + pocketLanguages + listOf(kokoroInt8, chatterboxTurbo, kokoroFp32) + custom
    val all: List<TtsModelSpec> get() = presets + cloneModels

    /** Mô hình dùng được cho "Nhân bản thần kinh" (Chatterbox, Pocket). */
    val neuralClone: List<TtsModelSpec> get() = all.filter { it.canClone }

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
