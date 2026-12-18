package com.aitoolbox.app.image

import com.aitoolbox.app.asr.ModelFile
import com.aitoolbox.app.asr.RemoteModel

/** Mô hình xử lý ảnh (chỉnh sửa / chỉnh màu), tải từ Hugging Face. */
data class ImageModelSpec(
    override val id: String,
    override val name: String,
    override val desc: String,
    override val repo: String,
    override val files: List<ModelFile>,
    override val sizeMb: Int,
    override val speedHint: String,
) : RemoteModel {
    override fun url(f: ModelFile) = "https://huggingface.co/$repo/resolve/main/${f.remote}"
}

object ImageCatalog {
    val all: List<ImageModelSpec> = listOf(
        ImageModelSpec(
            "img-adaptive-photo-6m", "AdaptivePhotoNet 6M",
            "Chỉnh sửa / chỉnh màu ảnh tự động theo nội dung (photo retouching), 6 phong cách. Bản int8 QDQ rất nhẹ cho điện thoại.",
            "Phitran21/AdaptivePhotoNet-6M-ONNX",
            listOf(ModelFile("adaptive_photo_mobile_int8_qdq.onnx", "adaptive_photo.onnx")),
            7, "⚡⚡⚡⚡",
        ),
    )

    fun byId(id: String?) = all.firstOrNull { it.id == id }
}
