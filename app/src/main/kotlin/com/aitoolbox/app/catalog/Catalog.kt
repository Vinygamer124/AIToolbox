package com.aitoolbox.app.catalog

import com.aitoolbox.app.asr.EngineKind
import com.aitoolbox.app.asr.ModelCatalog
import com.aitoolbox.app.asr.RemoteModel
import com.aitoolbox.app.image.ImageCatalog
import com.aitoolbox.app.image.ImageTask
import com.aitoolbox.app.ocr.OcrCatalog
import com.aitoolbox.app.sep.SepCatalog

enum class CatId { SPEECH, SEPARATE, OCR, IMAGE }

data class SubCategory(val title: String, val note: String, val models: List<RemoteModel>)
data class Category(val id: CatId, val title: String, val note: String, val subs: List<SubCategory>) {
    val models: List<RemoteModel> get() = subs.flatMap { it.models }
}

/** Danh mục → danh mục con → mô hình, dùng cho tab Mô hình. */
object Catalog {
    val categories: List<Category> = listOf(
        Category(
            CatId.SPEECH, "Giọng nói → phụ đề", "Nhận dạng giọng nói (Whisper, Wav2Vec2) để tạo file .srt",
            listOf(
                SubCategory("Tiếng Anh · Whisper", "Có dấu câu, mốc thời gian theo đoạn",
                    ModelCatalog.all.filter { it.kind == EngineKind.WHISPER && !it.multilingual }),
                SubCategory("Tiếng Anh · mốc từng từ (CTC)", "Chính xác thời gian từng từ, không có dấu câu",
                    ModelCatalog.all.filter { it.kind == EngineKind.CTC }),
                SubCategory("Tiếng Việt · PhoWhisper", "Whisper tinh chỉnh cho tiếng Việt, nên dùng cho video tiếng Việt",
                    ModelCatalog.all.filter { it.id.startsWith("phowhisper") }),
                SubCategory("Đa ngữ · có tiếng Việt", "Whisper gốc, nhiều ngôn ngữ",
                    ModelCatalog.all.filter { it.multilingual && !it.id.startsWith("phowhisper") }),
            ),
        ),
        Category(
            CatId.SEPARATE, "Tách âm thanh", "Tách giọng / nhạc nền bằng MDX-Net (UVR)",
            listOf(
                SubCategory("Tách giọng", "Mô hình cho ra giọng hát / giọng nói",
                    SepCatalog.all.filter { it.primaryIsVocal && it.id != "sep-reverb-hq" }),
                SubCategory("Lấy nhạc nền", "Mô hình cho ra nhạc (instrumental)",
                    SepCatalog.all.filter { !it.primaryIsVocal && !it.id.startsWith("sep-kara") }),
                SubCategory("Karaoke", "Bỏ giọng chính, giữ giọng bè",
                    SepCatalog.all.filter { it.id.startsWith("sep-kara") }),
                SubCategory("Khử vang", "Bỏ echo / vang khỏi giọng (đưa giọng đã tách vào)",
                    SepCatalog.all.filter { it.id == "sep-reverb-hq" }),
            ),
        ),
        Category(
            CatId.OCR, "Nhận dạng chữ (OCR)", "Đọc chữ trong ảnh và video, bôi chọn và sao chép",
            listOf(
                SubCategory("Tìm vùng chữ", "Bước 1: khoanh các dòng chữ trong ảnh. Chọn một", OcrCatalog.det),
                SubCategory("Đọc chữ", "Bước 2: đọc từng dòng (có tiếng Việt). Chọn một", OcrCatalog.rec),
                SubCategory("Emoji", "Tuỳ chọn: nhận ra emoji xen trong chữ", OcrCatalog.emoji),
            ),
        ),
        Category(
            CatId.IMAGE, "Ảnh (Image)", "Phóng to, xoá nền, độ sâu, đổi style, chỉnh màu — chạy ở tab Ảnh",
            listOf(
                SubCategory("Phóng to x4", "Làm nét và phóng to 4 lần. Bản nhẹ chạy nhanh trên điện thoại",
                    ImageCatalog.ofTask(ImageTask.UPSCALE).filter { it.scale == 4 }),
                SubCategory("Phóng to x2", "Phóng to 2 lần (nhiều bản dành cho anime)",
                    ImageCatalog.ofTask(ImageTask.UPSCALE).filter { it.scale == 2 }),
                SubCategory("Xoá nền", "Tách chủ thể, xuất PNG nền trong suốt", ImageCatalog.ofTask(ImageTask.MATTE)),
                SubCategory("Độ sâu", "Bản đồ gần / xa từ một ảnh", ImageCatalog.ofTask(ImageTask.DEPTH)),
                SubCategory("Đổi style", "Biến ảnh thành tranh nổi tiếng hoặc anime", ImageCatalog.ofTask(ImageTask.STYLE)),
                SubCategory("Chỉnh màu", "Tự chỉnh màu / retouch theo nội dung, chọn phong cách ở tab Ảnh", ImageCatalog.ofTask(ImageTask.RETOUCH)),
            ),
        ),
    )

    val all: List<RemoteModel> get() = categories.flatMap { it.models }
}
