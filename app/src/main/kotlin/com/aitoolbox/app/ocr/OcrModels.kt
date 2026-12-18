package com.aitoolbox.app.ocr

import com.aitoolbox.app.asr.ModelFile
import com.aitoolbox.app.asr.RemoteModel

/** DET = tìm vùng chữ, REC = đọc chữ trong vùng, EMOJI = bộ khớp emoji (tuỳ chọn). */
enum class OcrRole { DET, REC, EMOJI }

data class OcrModelSpec(
    override val id: String,
    override val name: String,
    override val desc: String,
    val role: OcrRole,
    override val repo: String,
    override val files: List<ModelFile>,
    override val sizeMb: Int,
    override val speedHint: String,
) : RemoteModel {
    override fun url(f: ModelFile) = "https://huggingface.co/$repo/resolve/main/${f.remote}"
}

object OcrCatalog {
    private const val PP = "42ailab/PaddleOCR-ONNX"
    private val dictFile = ModelFile("ppocrv6_dict.txt", "dict.txt")

    val det: List<OcrModelSpec> = listOf(
        OcrModelSpec(
            "ocr-det-tiny", "PP-OCRv6 Tiny · tìm vùng chữ",
            "Nhẹ và nhanh nhất (~2 MB). Hợp quét video dài; vùng chữ kém chính xác hơn bản Small.",
            OcrRole.DET, "PaddlePaddle/PP-OCRv6_tiny_det_onnx",
            listOf(ModelFile("inference.onnx", "det.onnx")), 2, "⚡⚡⚡⚡",
        ),
        OcrModelSpec(
            "ocr-det-small", "PP-OCRv6 Small · tìm vùng chữ",
            "Khuyên dùng: cân bằng tốc độ và độ chính xác, nhận cả vùng có emoji.",
            OcrRole.DET, PP, listOf(ModelFile("pp-ocrv6_small_det.onnx", "det.onnx")), 10, "⚡⚡⚡",
        ),
        OcrModelSpec(
            "ocr-det-medium", "PP-OCRv6 Medium · tìm vùng chữ",
            "Chính xác nhất, nặng (~60 MB). Dành cho ảnh chụp nhiều chữ nhỏ.",
            OcrRole.DET, PP, listOf(ModelFile("pp-ocrv6_medium_det.onnx", "det.onnx")), 60, "⚡",
        ),
    )

    val rec: List<OcrModelSpec> = listOf(
        OcrModelSpec(
            "ocr-rec-small", "PP-OCRv6 Small · đọc chữ (50 ngôn ngữ)",
            "Khuyên dùng. Một mô hình cho tiếng Việt (có dấu), Anh, Pháp, Đức, Trung, Nhật… Có mốc vị trí từng từ để bôi chọn.",
            OcrRole.REC, PP, listOf(ModelFile("pp-ocrv6_small_rec.onnx", "rec.onnx"), dictFile), 21, "⚡⚡",
        ),
        OcrModelSpec(
            "ocr-rec-medium", "PP-OCRv6 Medium · đọc chữ (50 ngôn ngữ)",
            "Đọc chính xác hơn với chữ nhỏ, mờ, chữ nghệ thuật. Nặng (~73 MB), chậm hơn.",
            OcrRole.REC, PP, listOf(ModelFile("pp-ocrv6_medium_rec.onnx", "rec.onnx"), dictFile), 73, "⚡",
        ),
    )

    val emoji: List<OcrModelSpec> = listOf(
        OcrModelSpec(
            "ocr-emoji-mobileclip", "MobileCLIP S0 · nhận diện emoji",
            "Bộ khớp emoji: so ảnh từng biểu tượng với emoji của hệ thống (lập chỉ mục 1 lần ở lần quét đầu). Không bắt buộc.",
            OcrRole.EMOJI, "Xenova/mobileclip_s0",
            listOf(ModelFile("onnx/vision_model.onnx", "vision.onnx")), 46, "⚡⚡⚡",
        ),
    )

    val all: List<OcrModelSpec> = det + rec + emoji

    fun byId(id: String?) = all.firstOrNull { it.id == id }
    const val DEFAULT_DET = "ocr-det-small"
    const val DEFAULT_REC = "ocr-rec-small"
    const val EMOJI_ID = "ocr-emoji-mobileclip"
}
