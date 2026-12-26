package com.aitoolbox.app.catalog

import com.aitoolbox.app.asr.EngineKind
import com.aitoolbox.app.asr.ModelCatalog
import com.aitoolbox.app.asr.RemoteModel
import com.aitoolbox.app.grammar.GrammarCatalog
import com.aitoolbox.app.image.ImageCatalog
import com.aitoolbox.app.image.ImageTask
import com.aitoolbox.app.ocr.OcrCatalog
import com.aitoolbox.app.sep.SepCatalog
import com.aitoolbox.app.tts.TtsCatalog
import com.aitoolbox.app.tts.TtsTier

enum class CatId { SPEECH, SEPARATE, OCR, IMAGE, TTS, GRAMMAR }

data class SubCategory(val title: String, val note: String, val models: List<RemoteModel>)
data class Category(val id: CatId, val title: String, val note: String, val subs: List<SubCategory>) {
    val models: List<RemoteModel> get() = subs.flatMap { it.models }
}

/** Danh mục → danh mục con → mô hình, dùng cho tab Mô hình. */
object Catalog {
    val categories: List<Category> get() = listOf(
        Category(
            CatId.GRAMMAR, "Ngữ pháp và chính tả", "Gạch chân và sửa lỗi ngay trên máy",
            listOf(SubCategory("Kiểm tra văn bản", "Tiếng Anh và tiếng Việt", GrammarCatalog.all)),
        ),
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
        Category(
            CatId.TTS, "Giọng đọc (Text To Speech)", "Đọc văn bản thành giọng nói, từ nhẹ đến nặng. Hai loại: giọng có sẵn và nhân bản giọng",
            buildList {
                add(SubCategory("Giọng có sẵn · Nhẹ · MMS", "Gói ngôn ngữ MMS int8, mỗi ngôn ngữ một giọng cố định, có tiếng Việt. Tải gói nào dùng gói đó",
                    TtsCatalog.light))
                add(SubCategory("Giọng có sẵn · Nhẹ · Pocket TTS tiếng Anh", "Tiny / Small / Medium: nhỏ nhất, nhanh hơn thời gian thực, 10 giọng có sẵn, kèm bộ mã hoá giọng để nhân bản",
                    TtsCatalog.pocketEnglish.take(3)))
                add(SubCategory("Giọng có sẵn · Vừa", "MMS fp32 (ít méo hơn) và Pocket TTS English Standard (tự nhiên nhất của Pocket)",
                    TtsCatalog.medium + TtsCatalog.pocketEnglish.last()))
                add(SubCategory("Giọng có sẵn · Pocket TTS · gói ngôn ngữ", "Pháp, Đức, Tây Ban Nha, Ý, Bồ Đào Nha, Hà Lan, Nhật, Hàn, Indonesia, Hindi, Thổ Nhĩ Kỳ, Ba Lan, Séc, Hy Lạp (chưa có tiếng Việt)",
                    TtsCatalog.pocketLanguages))
                add(SubCategory("Giọng có sẵn · Nặng", "Kokoro 82M (nhiều giọng Mỹ / Anh) và Chatterbox Turbo (có thẻ cảm xúc [laugh]…)",
                    listOf(TtsCatalog.kokoroInt8, TtsCatalog.chatterboxTurbo)))
                add(SubCategory("Giọng có sẵn · Rất nặng", "Kokoro bản fp32, chất lượng cao nhất, cần RAM lớn", listOf(TtsCatalog.kokoroFp32)))
                if (TtsCatalog.custom.isNotEmpty())
                    add(SubCategory("Gói ngôn ngữ của bạn", "Gói MMS thêm từ repo Hugging Face riêng", TtsCatalog.custom.toList()))
                add(SubCategory("Nhân bản giọng · Nhẹ", "\"Mô phỏng giọng\" có sẵn trong app (không cần tải): dùng một giọng có sẵn ở trên rồi chỉnh cao độ và âm sắc về gần giọng mẫu. Chỉ gần giống, không phải nhân bản thật",
                    emptyList()))
                add(SubCategory("Nhân bản giọng · Thần kinh", "Pocket TTS (nhẹ) và Chatterbox Turbo đã tải ở trên đều nhân bản được từ âm thanh mẫu. Dưới đây là Chatterbox gốc 500M",
                    TtsCatalog.cloneModels))
            },
        ),
    )

    val all: List<RemoteModel> get() = categories.flatMap { it.models }
}
