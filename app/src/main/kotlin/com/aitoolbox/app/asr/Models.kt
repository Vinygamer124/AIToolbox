package com.aitoolbox.app.asr

import java.io.Closeable

data class Cue(val start: Double, val end: Double, val text: String)

enum class EngineKind { WHISPER, CTC }

/** [optional] = file phụ (vd. .onnx_data): nếu máy chủ trả 404 thì bỏ qua thay vì báo lỗi. */
data class ModelFile(val remote: String, val local: String, val optional: Boolean = false)

/** Thứ gì tải được từ Hugging Face về máy (mô hình nhận dạng giọng nói hoặc mô hình tách âm). */
interface RemoteModel {
    val id: String
    val name: String
    val desc: String
    val sizeMb: Int
    val speedHint: String
    val repo: String
    val files: List<ModelFile>
    fun url(f: ModelFile): String
}

data class ModelSpec(
    override val id: String,
    override val name: String,
    override val desc: String,
    val kind: EngineKind,
    override val repo: String,
    override val files: List<ModelFile>,
    override val sizeMb: Int,
    override val speedHint: String,
    val multilingual: Boolean = false,
) : RemoteModel {
    override fun url(f: ModelFile) = "https://huggingface.co/$repo/resolve/main/${f.remote}"
}

/** Bố cục ONNX giống Xenova nhưng nằm ở repo khác (vd. PhoWhisper của huuquyet). */
private fun whisperFilesVi() = whisperFiles()

private fun whisperFiles() = listOf(
    ModelFile("onnx/encoder_model_quantized.onnx", "encoder.onnx"),
    ModelFile("onnx/decoder_model_merged_quantized.onnx", "decoder.onnx"),
    ModelFile("vocab.json", "vocab.json"),
)

object ModelCatalog {
    // Toàn bộ là mô hình CHỈ TIẾNG ANH, bản int8 (quantized) cho điện thoại.
    val all: List<ModelSpec> = listOf(
        ModelSpec(
            "whisper-tiny-en", "Whisper Tiny.en", "Nhanh nhất, nhẹ pin. Hợp video ngắn, giọng rõ.",
            EngineKind.WHISPER, "Xenova/whisper-tiny.en", whisperFiles(), 41, "⚡⚡⚡⚡"
        ),
        ModelSpec(
            "whisper-base-en", "Whisper Base.en", "Cân bằng tốt giữa tốc độ và độ chính xác. Khuyên dùng.",
            EngineKind.WHISPER, "Xenova/whisper-base.en", whisperFiles(), 80, "⚡⚡⚡"
        ),
        ModelSpec(
            "whisper-small-en", "Whisper Small.en", "Chính xác cao, chậm và nóng máy hơn. Nên cắm sạc.",
            EngineKind.WHISPER, "Xenova/whisper-small.en", whisperFiles(), 250, "⚡"
        ),
        ModelSpec(
            "distil-small-en", "Distil-Whisper Small.en", "Độ chính xác gần Small nhưng decoder nhẹ hơn nhiều.",
            EngineKind.WHISPER, "onnx-community/distil-small.en", whisperFiles(), 130, "⚡⚡"
        ),
        ModelSpec(
            "wav2vec2-base-960h", "Wav2Vec2 Base 960h (CTC)", "Không sinh câu, chỉ ra chữ + mốc thời gian chính xác theo từng từ. Không có dấu câu.",
            EngineKind.CTC, "Xenova/wav2vec2-base-960h",
            listOf(ModelFile("onnx/model_quantized.onnx", "model.onnx"), ModelFile("vocab.json", "vocab.json")),
            96, "⚡⚡"
        ),
        ModelSpec(
            "wav2vec2-large-lv60-self", "Wav2Vec2 Large LV60 self (CTC, int8)",
            "Bản lớn, chính xác hơn Base 960h rõ rệt (WER LibriSpeech ~2% so với ~3%), vẫn cho mốc thời gian từng từ nhưng không có dấu câu. Chỉ tiếng Anh. Nặng và chậm; bản int8 do bên thứ ba xuất ONNX.",
            EngineKind.CTC, "shinjibass/singscope-align",
            listOf(ModelFile("en/model_int8.onnx", "model.onnx"), ModelFile("en/vocab.json", "vocab.json")),
            318, "⚡"
        ),
        ModelSpec(
            "whisper-base-multi", "Whisper Base (đa ngữ) – Tiếng Việt", "Hỗ trợ tiếng Việt và câu pha tiếng Anh. Nhanh nhưng độ chính xác tiếng Việt ở mức khá.",
            EngineKind.WHISPER, "Xenova/whisper-base", whisperFiles(), 80, "⚡⚡⚡", true
        ),
        ModelSpec(
            "whisper-small-multi", "Whisper Small (đa ngữ) – Tiếng Việt", "Khuyên dùng cho tiếng Việt: chính xác hơn rõ rệt, chậm và nóng máy hơn. Nên cắm sạc.",
            EngineKind.WHISPER, "Xenova/whisper-small", whisperFiles(), 250, "⚡", true
        ),
        ModelSpec(
            "whisper-tiny-multi", "Whisper Tiny (đa ngữ)", "Nhỏ và nhanh nhất cho đa ngữ. Tiếng Việt chỉ ở mức tạm, hợp video ngắn, giọng rõ.",
            EngineKind.WHISPER, "Xenova/whisper-tiny", whisperFiles(), 42, "⚡⚡⚡⚡", true
        ),
        // PhoWhisper (VinAI): Whisper tinh chỉnh trên ~844 giờ tiếng Việt nhiều giọng vùng miền, cùng bố cục ONNX với Whisper.
        ModelSpec(
            "phowhisper-tiny", "PhoWhisper Tiny – Tiếng Việt", "Whisper tinh chỉnh cho tiếng Việt, nhẹ và nhanh. Tốt hơn Whisper Tiny đa ngữ cho tiếng Việt.",
            EngineKind.WHISPER, "huuquyet/PhoWhisper-tiny", whisperFilesVi(), 42, "⚡⚡⚡⚡", true
        ),
        ModelSpec(
            "phowhisper-base", "PhoWhisper Base – Tiếng Việt", "Cân bằng tốc độ và độ chính xác cho tiếng Việt. Nên thử đầu tiên.",
            EngineKind.WHISPER, "huuquyet/PhoWhisper-base", whisperFilesVi(), 78, "⚡⚡⚡", true
        ),
        ModelSpec(
            "phowhisper-small", "PhoWhisper Small – Tiếng Việt", "Chính xác nhất trong bộ PhoWhisper chạy được trên điện thoại; chậm và nóng máy. Nên cắm sạc.",
            EngineKind.WHISPER, "huuquyet/PhoWhisper-small", whisperFilesVi(), 250, "⚡", true
        ),
    )

    fun byId(id: String?) = all.firstOrNull { it.id == id }
}

/** Điều khiển giảm tốc khi máy nóng / pin yếu. */
fun interface Throttle { fun waitIfNeeded(shouldStop: () -> Boolean) }

interface SpeechEngine : Closeable {
    /** Chạy nhận dạng toàn bộ file PCM; gọi onCue mỗi khi có phụ đề mới. */
    fun transcribe(
        pcm: PcmFile,
        throttle: Throttle,
        shouldStop: () -> Boolean,
        onProgress: (Float) -> Unit,
        onCue: (Cue) -> Unit,
    )
}
