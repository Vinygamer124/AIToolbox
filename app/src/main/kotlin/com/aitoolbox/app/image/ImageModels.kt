package com.aitoolbox.app.image

import com.aitoolbox.app.asr.ModelFile
import com.aitoolbox.app.asr.RemoteModel

/** Nhóm tác vụ ảnh. Mỗi nhóm có cách tiền xử lý / hậu xử lý riêng trong [ImageEngine]. */
enum class ImageTask(val title: String, val hint: String) {
    /** Ảnh vào → ảnh ra to hơn x2 / x4 (Real-ESRGAN, Swin2SR…). */
    UPSCALE("Phóng to", "Làm nét và phóng to ảnh x2 / x4"),
    /** Ảnh vào → ảnh PNG đã xoá nền (kênh alpha). */
    MATTE("Xoá nền", "Tách chủ thể, nền trong suốt"),
    /** Ảnh vào → bản đồ độ sâu (gần = sáng). */
    DEPTH("Độ sâu", "Ước lượng khoảng cách gần / xa"),
    /** Ảnh vào → ảnh ra cùng cỡ nhưng đổi phong cách (tranh, anime…). */
    STYLE("Đổi style", "Biến ảnh thành tranh / anime"),
    /** Mô hình cho ra "công thức" 21 tham số, app áp dụng lên ảnh gốc (xấp xỉ, chọn 1 trong 6 phong cách). */
    RETOUCH("Chỉnh màu", "Tự chỉnh màu theo nội dung ảnh, 6 phong cách"),
}

/** Mô hình xử lý ảnh, tải từ Hugging Face. */
data class ImageModelSpec(
    override val id: String,
    override val name: String,
    override val desc: String,
    override val repo: String,
    override val files: List<ModelFile>,
    override val sizeMb: Int,
    override val speedHint: String,
    val task: ImageTask = ImageTask.UPSCALE,
    /** UPSCALE: hệ số phóng đại. */
    val scale: Int = 4,
    /** UPSCALE: cạnh ô ghép (px đầu vào, chưa tính phần chồng). Nhỏ = ít RAM, chậm hơn một chút. */
    val tile: Int = 128,
    /** MATTE: cạnh vuông đưa vào mô hình. DEPTH: cạnh dài đưa vào mô hình. */
    val inSize: Int = 0,
    /** MATTE / DEPTH: giữ tỉ lệ ảnh (true) hay ép vuông inSize×inSize (false). */
    val keepAspect: Boolean = false,
    /** Bội số mà cạnh ảnh đưa vào phải chia hết. */
    val multiple: Int = 32,
    val mean: List<Float> = listOf(0f, 0f, 0f),
    val std: List<Float> = listOf(1f, 1f, 1f),
    /** MATTE / DEPTH: co giãn đầu ra về 0..1 theo min–max trước khi dùng. */
    val minMaxOut: Boolean = false,
    /** STYLE: điểm ảnh = giá trị đầu ra × outMul + outAdd (đã về thang 0..255). */
    val outMul: Float = 255f,
    val outAdd: Float = 0f,
) : RemoteModel {
    override fun url(f: ModelFile) = "https://huggingface.co/$repo/resolve/main/${f.remote}"

    val runnable: Boolean get() = true
}

object ImageCatalog {
    private const val UP = "baker76/upscale-models"

    private fun up(
        id: String, file: String, name: String, desc: String, mb: Int, speed: String,
        scale: Int, tile: Int = 128,
    ) = ImageModelSpec(
        "img-$id", name, desc, UP, listOf(ModelFile("$file.onnx", "model.onnx")), mb, speed,
        task = ImageTask.UPSCALE, scale = scale, tile = tile,
    )

    /** Fast Neural Style (ONNX Model Zoo): RGB 0..255, kích thước ảnh tuỳ ý, đầu ra cùng cỡ. */
    private fun style(key: String, name: String, desc: String) = ImageModelSpec(
        "img-style-$key", "Style · $name", "$desc Nhỏ, chạy nhanh.",
        "onnxmodelzoo/$key-9", listOf(ModelFile("$key-9.onnx", "model.onnx")), 7, "⚡⚡⚡⚡",
        task = ImageTask.STYLE, mean = listOf(0f, 0f, 0f), std = listOf(1f / 255f, 1f / 255f, 1f / 255f), outMul = 1f, outAdd = 0f,
    )

    val all: List<ImageModelSpec> = listOf(
        // ---------------- Phóng to x2 ----------------
        up("apisr-x2", "APISR_RRDB_x2", "APISR RRDB x2",
            "Phóng to x2 cho ảnh hoạt hình / anime, làm sạch nén JPEG và nhiễu. Nhẹ.", 19, "⚡⚡⚡", 2, 192),
        up("animesharp-mosr-soft-x2", "AnimeSharpV2_MoSR_Soft_x2", "AnimeSharp V2 MoSR Soft x2",
            "Anime x2, nét mềm tự nhiên, ít vệt răng cưa. Nhẹ, nhanh.", 18, "⚡⚡⚡", 2, 192),
        up("animesharp-mosr-sharp-x2", "AnimeSharpV2_MoSR_Sharp_x2", "AnimeSharp V2 MoSR Sharp x2",
            "Anime x2, nét sắc hơn bản Soft; có thể lộ nhiễu nếu ảnh gốc xấu.", 18, "⚡⚡⚡", 2, 192),
        up("animesharp-rplksr-soft-x2", "AnimeSharpV2_RPLKSR_Soft_x2", "AnimeSharp V2 RealPLKSR Soft x2",
            "Anime x2, kiến trúc RealPLKSR, chi tiết tốt hơn MoSR, hơi chậm hơn.", 31, "⚡⚡", 2, 160),
        up("animesharp-rplksr-sharp-x2", "AnimeSharpV2_RPLKSR_Sharp_x2", "AnimeSharp V2 RealPLKSR Sharp x2",
            "Anime x2, RealPLKSR bản sắc nét.", 31, "⚡⚡", 2, 160),
        up("realesrgan-x2", "RealESRGAN_x2", "Real-ESRGAN x2",
            "Ảnh chụp thật, phóng to x2 giữ chi tiết, khử nhiễu vừa phải. Nặng.", 70, "⚡", 2, 128),
        up("bsrgan-x2", "BSRGAN_x2", "BSRGAN x2",
            "Ảnh thật bị mờ / nén / nhiễu nặng, phóng to x2. Nặng.", 70, "⚡", 2, 128),
        up("animesharp-esrgan-soft-x2", "AnimeSharpV2_ESRGAN_Soft_x2", "AnimeSharp V2 ESRGAN Soft x2",
            "Anime x2 kiến trúc ESRGAN đầy đủ, nét mềm, chi tiết tốt. Nặng.", 70, "⚡", 2, 128),
        up("animesharp-v3-x2", "AnimeSharpV3_x2", "AnimeSharp V3 x2",
            "Anime x2 bản mới nhất của AnimeSharp (ESRGAN). Nặng.", 70, "⚡", 2, 128),
        up("swin2sr-classical-x2", "Swin2SR_Classical_x2", "Swin2SR Classical x2",
            "Transformer x2 cho ảnh sạch (không nén / không nhiễu), giữ chi tiết trung thực. Rất nặng.", 72, "🐢", 2, 96),
        // ---------------- Phóng to x4 ----------------
        up("realesrgan-x4", "RealESRGAN_x4", "Real-ESRGAN x4 (ai-forever)",
            "Real-ESRGAN x4 bản của ai-forever, ảnh chụp thật. Nặng.", 70, "⚡", 4, 128),
        up("swin2sr-classical-x4", "Swin2SR_Classical_x4", "Swin2SR Classical x4",
            "Transformer x4 cho ảnh sạch (không nén / không nhiễu). Rất nặng.", 73, "🐢", 4, 96),
        up("realesr-general-x4", "RealESR_General_x4", "Real-ESRGAN General x4 (nhẹ)",
            "Đa dụng x4 (ảnh thật, ảnh chụp màn hình, video). Rất nhẹ — nên thử đầu tiên trên điện thoại.", 5, "⚡⚡⚡⚡", 4, 256),
        up("realesrgan-anime-x4", "RealESRGAN_anime_x4", "Real-ESRGAN Anime 6B x4",
            "Chuyên anime / hoạt hình / tranh vẽ, x4, nhẹ hơn bản x4plus nhiều.", 19, "⚡⚡⚡", 4, 192),
        up("realesrgan-x4plus", "RealESRGAN_x4plus", "Real-ESRGAN x4plus",
            "Bản kinh điển cho ảnh chụp thật x4. Chất lượng cao, chậm và tốn RAM.", 70, "⚡", 4, 128),
        up("ultrasharp-x4", "UltraSharp_x4", "4x UltraSharp",
            "x4 rất nét cho ảnh thật và đồ hoạ; có thể hơi gắt. Nặng.", 70, "⚡", 4, 128),
        up("ultramix-smooth-x4", "UltraMix_Smooth_x4", "4x UltraMix Smooth",
            "x4 mượt, ít tạo vân giả hơn UltraSharp. Nặng.", 70, "⚡", 4, 128),
        up("swin2sr-real-x4", "Swin2SR_RealWorld_x4", "Swin2SR RealWorld x4",
            "Transformer x4 cho ảnh thật bị nén / mờ. Tự nhiên, rất nặng.", 72, "🐢", 4, 96),
        up("swinir-bsrgan-x4", "SwinIR_BSRGAN_x4", "SwinIR BSRGAN x4",
            "SwinIR-M x4 cho ảnh thật xuống cấp (kiểu BSRGAN). Rất nặng.", 55, "🐢", 4, 96),

        // ---------------- Xoá nền ----------------
        ImageModelSpec(
            "img-rmbg-14", "RMBG 1.4 (int8)",
            "Xoá nền đa dụng (người, đồ vật, sản phẩm), viền sạch. Giấy phép phi thương mại của Bria.",
            "briaai/RMBG-1.4", listOf(ModelFile("onnx/model_quantized.onnx", "model.onnx")), 45, "⚡⚡",
            task = ImageTask.MATTE, inSize = 1024, keepAspect = false,
            mean = listOf(0.5f, 0.5f, 0.5f), std = listOf(1f, 1f, 1f), minMaxOut = true,
        ),
        ImageModelSpec(
            "img-modnet", "MODNet (int8) – chân dung",
            "Xoá nền ảnh chân dung / người, tóc mịn. Rất nhẹ và nhanh, kém hơn với đồ vật.",
            "Xenova/modnet", listOf(ModelFile("onnx/model_quantized.onnx", "model.onnx")), 7, "⚡⚡⚡⚡",
            task = ImageTask.MATTE, inSize = 512, keepAspect = true, multiple = 32,
            mean = listOf(0.5f, 0.5f, 0.5f), std = listOf(0.5f, 0.5f, 0.5f), minMaxOut = false,
        ),

        // ---------------- Độ sâu ----------------
        ImageModelSpec(
            "img-depth-anything-v2-s", "Depth Anything V2 Small (int8)",
            "Ước lượng độ sâu từ một ảnh: vật gần sáng, vật xa tối. Hợp để làm hiệu ứng mờ nền hoặc 3D.",
            "onnx-community/depth-anything-v2-small", listOf(ModelFile("onnx/model_quantized.onnx", "model.onnx")), 28, "⚡⚡",
            task = ImageTask.DEPTH, inSize = 518, keepAspect = true, multiple = 14,
            mean = listOf(0.485f, 0.456f, 0.406f), std = listOf(0.229f, 0.224f, 0.225f), minMaxOut = true,
        ),

        ImageModelSpec(
            "img-depth-anything-v2-b", "Depth Anything V2 Base (int8)",
            "Độ sâu chi tiết hơn bản Small, viền vật thể rõ hơn. Nặng hơn khoảng 4 lần.",
            "onnx-community/depth-anything-v2-base", listOf(ModelFile("onnx/model_quantized.onnx", "model.onnx")), 102, "⚡",
            task = ImageTask.DEPTH, inSize = 518, keepAspect = true, multiple = 14,
            mean = listOf(0.485f, 0.456f, 0.406f), std = listOf(0.229f, 0.224f, 0.225f), minMaxOut = true,
        ),
        ImageModelSpec(
            "img-depth-anything-v2-l", "Depth Anything V2 Large (int8)",
            "Chính xác nhất trong bộ nhưng rất nặng (~347 MB), chậm. Cần máy RAM từ ~6 GB.",
            "onnx-community/depth-anything-v2-large", listOf(ModelFile("onnx/model_quantized.onnx", "model.onnx")), 347, "🐢",
            task = ImageTask.DEPTH, inSize = 518, keepAspect = true, multiple = 14,
            mean = listOf(0.485f, 0.456f, 0.406f), std = listOf(0.229f, 0.224f, 0.225f), minMaxOut = true,
        ),

        // ---------------- Đổi style ----------------
        style("mosaic", "Mosaic", "Tranh ghép mảnh (mosaic) nhiều màu."),
        style("candy", "Candy", "Màu kẹo rực rỡ, nét cọ dày."),
        style("rain-princess", "Rain Princess", "Tranh sơn dầu mưa xanh dịu, phong cách Afremov."),
        style("udnie", "Udnie", "Trừu tượng, mảng màu mạnh (Picabia)."),
        style("pointilism", "Pointilism", "Chấm màu li ti kiểu Seurat."),
        ImageModelSpec(
            "img-animegan-v2-facepaint", "AnimeGAN v2 – Face Paint 512",
            "Biến ảnh thành anime, mềm hợp chân dung. Định dạng tensor chưa kiểm chứng nên app tự nhận NCHW/NHWC; nếu ảnh ra lạ hãy thử mô hình khác.",
            "akhaliq/AnimeGANv2-ONNX", listOf(ModelFile("face_paint_512_v2_0.onnx", "model.onnx")), 9, "⚡⚡⚡",
            task = ImageTask.STYLE, mean = listOf(0.5f, 0.5f, 0.5f), std = listOf(0.5f, 0.5f, 0.5f), outMul = 127.5f, outAdd = 127.5f,
        ),
        ImageModelSpec(
            "img-animegan-v2-shinkai", "AnimeGAN v2 – Shinkai",
            "Phong cách phim Makoto Shinkai: trời xanh, màu trong. Tác giả yêu cầu liên hệ nếu dùng thương mại. Định dạng chưa kiểm chứng.",
            "vumichien/AnimeGANv2_Shinkai", listOf(ModelFile("AnimeGANv2_Shinkai.onnx", "model.onnx")), 9, "⚡⚡⚡",
            task = ImageTask.STYLE, mean = listOf(0.5f, 0.5f, 0.5f), std = listOf(0.5f, 0.5f, 0.5f), outMul = 127.5f, outAdd = 127.5f,
        ),

        // ---------------- Chỉnh màu (chưa chạy) ----------------
        ImageModelSpec(
            "img-adaptive-photo-6m", "AdaptivePhotoNet 6M",
            "Phân tích ảnh rồi cho ra \"công thức\" chỉnh màu 21 tham số (sáng, nhiệt độ màu, tương phản, đường cong, ám màu, bão hoà, vignette…), 6 phong cách. App tự áp công thức lên ảnh gốc theo cách xấp xỉ nên màu có thể khác bản demo của tác giả.",
            "Phitran21/AdaptivePhotoNet-6M-ONNX",
            listOf(ModelFile("adaptive_photo_mobile_int8_qdq.onnx", "adaptive_photo.onnx")),
            7, "⚡⚡⚡⚡",
            task = ImageTask.RETOUCH,
        ),
    )

    fun byId(id: String?) = all.firstOrNull { it.id == id }
    fun ofTask(t: ImageTask) = all.filter { it.task == t }
}
