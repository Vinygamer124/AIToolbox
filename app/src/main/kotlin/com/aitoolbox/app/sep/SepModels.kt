package com.aitoolbox.app.sep

import com.aitoolbox.app.asr.ModelFile
import com.aitoolbox.app.asr.RemoteModel

/**
 * Mô hình tách âm kiểu MDX-Net (UVR) dạng ONNX: nhận phổ STFT [1,4,dimF,dimT] (L re, L im, R re, R im)
 * và trả về phổ của "stem chính". Stem còn lại = bản trộn − stem chính.
 * Thông số (n_fft, dim_f, dim_t, compensate) lấy từ model_data.json của UVR đi kèm repo.
 */
data class SepModelSpec(
    override val id: String,
    override val name: String,
    override val desc: String,
    override val repo: String,
    val remoteFile: String,
    val nFft: Int,
    val dimF: Int,
    val dimT: Int,
    val compensate: Float,
    /** true: đầu ra của mô hình là GIỌNG; false: đầu ra là NHẠC (instrumental). */
    val primaryIsVocal: Boolean,
    override val sizeMb: Int,
    override val speedHint: String,
    val vocalLabel: String = "Giọng",
    val musicLabel: String = "Nhạc",
    /** false = thông số lấy theo mặc định của MDX-Net gốc, chưa đối chiếu với model_data của repo. */
    val verified: Boolean = true,
) : RemoteModel {
    override val files = listOf(ModelFile(remoteFile, "model.onnx"))
    override fun url(f: ModelFile) = "https://huggingface.co/$repo/resolve/main/${f.remote}"
}

object SepCatalog {
    val all: List<SepModelSpec> = listOf(
        SepModelSpec(
            id = "sep-voc-ft", name = "UVR-MDX-NET Voc FT",
            desc = "Tách GIỌNG sạch nhất trong bộ. Nặng: nên cắm sạc, máy RAM từ ~6 GB.",
            repo = "masszhou/mdxnet", remoteFile = "UVR-MDX-NET-Voc_FT.onnx",
            nFft = 7680, dimF = 3072, dimT = 256, compensate = 1.021f,
            primaryIsVocal = true, sizeMb = 67, speedHint = "⚡",
        ),
        SepModelSpec(
            id = "sep-inst-hq3", name = "UVR-MDX-NET Inst HQ 3",
            desc = "Lấy NHẠC NỀN sạch, ít sót giọng. Nặng ngang Voc FT.",
            repo = "masszhou/mdxnet", remoteFile = "UVR-MDX-NET-Inst_HQ_3.onnx",
            nFft = 6144, dimF = 3072, dimT = 256, compensate = 1.022f,
            primaryIsVocal = false, sizeMb = 67, speedHint = "⚡",
        ),
        SepModelSpec(
            id = "sep-kara2", name = "UVR-MDX-NET Karaoke 2",
            desc = "Bỏ giọng chính nhưng giữ giọng bè (kiểu karaoke). Nhẹ hơn hai mô hình trên.",
            repo = "masszhou/mdxnet", remoteFile = "UVR_MDXNET_KARA_2.onnx",
            nFft = 5120, dimF = 2048, dimT = 256, compensate = 1.035f,
            primaryIsVocal = false, sizeMb = 53, speedHint = "⚡⚡",
            vocalLabel = "Giọng chính", musicLabel = "Nhạc + giọng bè",
        ),
        SepModelSpec(
            id = "sep-kim-voc2", name = "Kim Vocal 2",
            desc = "Tách GIỌNG sạch, đối thủ của Voc FT, ít sót nhạc. Nặng (67 MB).",
            repo = "debugzxcv/uvr", remoteFile = "Kim_Vocal_2.onnx",
            nFft = 7680, dimF = 3072, dimT = 256, compensate = 1.009f,
            primaryIsVocal = true, sizeMb = 67, speedHint = "⚡",
            verified = false,
        ),
        SepModelSpec(
            id = "sep-kim-voc1", name = "Kim Vocal 1",
            desc = "Bản đời trước của Kim Vocal 2, tách giọng tốt, hơi sót nhạc hơn.",
            repo = "debugzxcv/uvr", remoteFile = "Kim_Vocal_1.onnx",
            nFft = 7680, dimF = 3072, dimT = 256, compensate = 1.009f,
            primaryIsVocal = true, sizeMb = 67, speedHint = "⚡",
            verified = false,
        ),
        SepModelSpec(
            id = "sep-kim-inst", name = "Kim Inst",
            desc = "Lấy NHẠC NỀN sạch, giữ nhiều chi tiết nhạc cụ. Nặng (67 MB).",
            repo = "debugzxcv/uvr", remoteFile = "Kim_Inst.onnx",
            nFft = 7680, dimF = 3072, dimT = 256, compensate = 1.009f,
            primaryIsVocal = false, sizeMb = 67, speedHint = "⚡",
            verified = false,
        ),
        SepModelSpec(
            id = "sep-inst-hq1", name = "UVR-MDX-NET Inst HQ 1",
            desc = "Lấy NHẠC NỀN (đời đầu của dòng HQ). Nặng (67 MB).",
            repo = "debugzxcv/uvr", remoteFile = "UVR-MDX-NET-Inst_HQ_1.onnx",
            nFft = 6144, dimF = 3072, dimT = 256, compensate = 1.022f,
            primaryIsVocal = false, sizeMb = 67, speedHint = "⚡",
            verified = false,
        ),
        SepModelSpec(
            id = "sep-inst-hq2", name = "UVR-MDX-NET Inst HQ 2",
            desc = "Lấy NHẠC NỀN, cân bằng giữa HQ 1 và HQ 3. Nặng (67 MB).",
            repo = "debugzxcv/uvr", remoteFile = "UVR-MDX-NET-Inst_HQ_2.onnx",
            nFft = 6144, dimF = 3072, dimT = 256, compensate = 1.022f,
            primaryIsVocal = false, sizeMb = 67, speedHint = "⚡",
            verified = false,
        ),
        SepModelSpec(
            id = "sep-kara1", name = "UVR-MDX-NET Karaoke (nhẹ)",
            desc = "Bản karaoke đời đầu, bỏ giọng chính, nhẹ hơn Karaoke 2 (30 MB).",
            repo = "debugzxcv/uvr", remoteFile = "UVR_MDXNET_KARA.onnx",
            nFft = 6144, dimF = 2048, dimT = 256, compensate = 1.035f,
            primaryIsVocal = false, sizeMb = 30, speedHint = "⚡⚡⚡",
            vocalLabel = "Giọng chính", musicLabel = "Nhạc + giọng bè",
            verified = false,
        ),
        SepModelSpec(
            id = "sep-reverb-hq", name = "Reverb HQ (FoxJoy) – Khử vang",
            desc = "Bỏ tiếng vang / echo khỏi giọng. Nên đưa vào GIỌNG đã tách sẵn. Cho ra giọng khô; phần vang = gốc − giọng khô.",
            repo = "debugzxcv/uvr", remoteFile = "Reverb_HQ_By_FoxJoy.onnx",
            nFft = 6144, dimF = 3072, dimT = 256, compensate = 1.022f,
            primaryIsVocal = true, sizeMb = 67, speedHint = "⚡",
            vocalLabel = "Giọng khô (bỏ vang)", musicLabel = "Phần vang",
            verified = false,
        ),
        SepModelSpec(
            id = "sep-mdx-1", name = "UVR-MDX-NET 1 (nhẹ)",
            desc = "Nhẹ nhất, hợp máy yếu và bản nhạc dài. Chất lượng thấp hơn các bản FT/HQ.",
            repo = "Brizm/audio-models", remoteFile = "UVR_MDXNET_1_9703.onnx",
            nFft = 6144, dimF = 2048, dimT = 256, compensate = 1.035f,
            primaryIsVocal = true, sizeMb = 30, speedHint = "⚡⚡⚡",
            verified = false,
        ),
    )

    fun byId(id: String?) = all.firstOrNull { it.id == id }
}
