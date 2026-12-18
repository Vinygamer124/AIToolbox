package com.aitoolbox.app.asr

import java.io.Closeable

data class Cue(val start: Double, val end: Double, val text: String)

enum class EngineKind { WHISPER, CTC }

data class ModelFile(val remote: String, val local: String)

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
            "whisper-base-multi", "Whisper Base (đa ngữ) – Tiếng Việt", "Hỗ trợ tiếng Việt và câu pha tiếng Anh. Nhanh nhưng độ chính xác tiếng Việt ở mức khá.",
            EngineKind.WHISPER, "Xenova/whisper-base", whisperFiles(), 80, "⚡⚡⚡", true
        ),
        ModelSpec(
            "whisper-small-multi", "Whisper Small (đa ngữ) – Tiếng Việt", "Khuyên dùng cho tiếng Việt: chính xác hơn rõ rệt, chậm và nóng máy hơn. Nên cắm sạc.",
            EngineKind.WHISPER, "Xenova/whisper-small", whisperFiles(), 250, "⚡", true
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
