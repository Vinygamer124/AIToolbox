package com.aitoolbox.app

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("aitoolbox", Context.MODE_PRIVATE)
    private val cores = Runtime.getRuntime().availableProcessors()

    var modelId: String?
        get() = sp.getString("model", null)
        set(v) = sp.edit().putString("model", v).apply()

    /** Mặc định dùng ~nửa số nhân (nhân lớn) để máy không nóng quá. */
    var threads: Int
        get() = sp.getInt("threads", (cores / 2).coerceIn(2, 4)).coerceIn(1, cores)
        set(v) = sp.edit().putInt("threads", v).apply()

    var thermalThrottle: Boolean
        get() = sp.getBoolean("thermal", true)
        set(v) = sp.edit().putBoolean("thermal", v).apply()

    /** "vi" = ép tiếng Việt (nghe được cả từ tiếng Anh xen vào), "auto" = tự nhận diện. Chỉ áp dụng cho mô hình đa ngữ. */
    var lang: String
        get() = sp.getString("lang", "vi") ?: "vi"
        set(v) = sp.edit().putString("lang", v).apply()

    var maxLine: Int
        get() = sp.getInt("maxLine", 42)
        set(v) = sp.edit().putInt("maxLine", v).apply()

    var previewSize: Int
        get() = sp.getInt("previewSize", 18)
        set(v) = sp.edit().putInt("previewSize", v).apply()

    var lastVideoUri: String?
        get() = sp.getString("lastUri", null)
        set(v) = sp.edit().putString("lastUri", v).apply()

    var lastVideoName: String?
        get() = sp.getString("lastName", null)
        set(v) = sp.edit().putString("lastName", v).apply()

    // ---- Tách giọng / nhạc ----
    var sepModelId: String?
        get() = sp.getString("sepModel", null)
        set(v) = sp.edit().putString("sepModel", v).apply()

    /** "both" | "vocal" | "music" */
    var sepOutput: String
        get() = sp.getString("sepOutput", "both") ?: "both"
        set(v) = sp.edit().putString("sepOutput", v).apply()

    var sepDenoise: Boolean
        get() = sp.getBoolean("sepDenoise", false)
        set(v) = sp.edit().putBoolean("sepDenoise", v).apply()

    /** Lọc ồn cho video: giữ giọng rồi ghép lại thành video MP4 mới. */
    var sepMuxVideo: Boolean
        get() = sp.getBoolean("sepMuxVideo", false)
        set(v) = sp.edit().putBoolean("sepMuxVideo", v).apply()

    var sepUri: String?
        get() = sp.getString("sepUri", null)
        set(v) = sp.edit().putString("sepUri", v).apply()

    var sepName: String?
        get() = sp.getString("sepName", null)
        set(v) = sp.edit().putString("sepName", v).apply()

    // ---- OCR ----
    var ocrDetId: String?
        get() = sp.getString("ocrDet", null)
        set(v) = sp.edit().putString("ocrDet", v).apply()

    var ocrRecId: String?
        get() = sp.getString("ocrRec", null)
        set(v) = sp.edit().putString("ocrRec", v).apply()

    var ocrEmoji: Boolean
        get() = sp.getBoolean("ocrEmoji", true)
        set(v) = sp.edit().putBoolean("ocrEmoji", v).apply()

    var ocrEmojiThresh: Float
        get() = sp.getFloat("ocrEmojiThresh", 0.72f)
        set(v) = sp.edit().putFloat("ocrEmojiThresh", v).apply()

    /** Cạnh dài tối đa (px) khi đưa ảnh vào bộ tìm vùng chữ. */
    var ocrMaxSide: Int
        get() = sp.getInt("ocrMaxSide", 960)
        set(v) = sp.edit().putInt("ocrMaxSide", v).apply()

    var ocrStepMs: Long
        get() = sp.getLong("ocrStepMs", 500L)
        set(v) = sp.edit().putLong("ocrStepMs", v).apply()

    var ocrVideoUri: String?
        get() = sp.getString("ocrVideoUri", null)
        set(v) = sp.edit().putString("ocrVideoUri", v).apply()

    var ocrVideoName: String?
        get() = sp.getString("ocrVideoName", null)
        set(v) = sp.edit().putString("ocrVideoName", v).apply()

    var ocrRoi: String?
        get() = sp.getString("ocrRoi", null)
        set(v) = sp.edit().putString("ocrRoi", v).apply()

    // ---- Ảnh ----
    /** Mô hình đang chọn cho từng tác vụ ảnh (key = tên ImageTask). */
    fun imgSel(task: String): String? = sp.getString("imgSel_$task", null)
    fun setImgSel(task: String, id: String?) = sp.edit().putString("imgSel_$task", id).apply()

    /** Cạnh dài tối đa (px) của ảnh đưa vào mô hình ảnh; ảnh lớn hơn được thu nhỏ trước. */
    var imgMaxSide: Int
        get() = sp.getInt("imgMaxSide", 1024)
        set(v) = sp.edit().putInt("imgMaxSide", v).apply()

    // ---- Giọng đọc (TTS) ----
    /** Gói ngôn ngữ MMS người dùng tự thêm (mỗi dòng: tên \t repo \t file onnx \t mã). */
    var ttsCustom: String
        get() = sp.getString("ttsCustom", "") ?: ""
        set(v) = sp.edit().putString("ttsCustom", v).apply()

    var ttsText: String
        get() = sp.getString("ttsText", "") ?: ""
        set(v) = sp.edit().putString("ttsText", v).apply()

    /** "preset" | "clone" */
    var ttsMode: String
        get() = sp.getString("ttsMode", "preset") ?: "preset"
        set(v) = sp.edit().putString("ttsMode", v).apply()

    /** "lite" | "neural" */
    var ttsCloneMethod: String
        get() = sp.getString("ttsCloneMethod", "lite") ?: "lite"
        set(v) = sp.edit().putString("ttsCloneMethod", v).apply()

    var ttsPresetId: String?
        get() = sp.getString("ttsPreset", null)
        set(v) = sp.edit().putString("ttsPreset", v).apply()

    var ttsCloneId: String?
        get() = sp.getString("ttsClone", null)
        set(v) = sp.edit().putString("ttsClone", v).apply()

    fun ttsVoice(modelId: String): String? = sp.getString("ttsVoice_$modelId", null)
    fun setTtsVoice(modelId: String, v: String) = sp.edit().putString("ttsVoice_$modelId", v).apply()

    var ttsSpeed: Float
        get() = sp.getFloat("ttsSpeed", 1f)
        set(v) = sp.edit().putFloat("ttsSpeed", v).apply()

    var ttsStrength: Float
        get() = sp.getFloat("ttsStrength", 0.7f)
        set(v) = sp.edit().putFloat("ttsStrength", v).apply()

    var ttsExag: Float
        get() = sp.getFloat("ttsExag", 0.5f)
        set(v) = sp.edit().putFloat("ttsExag", v).apply()

    var ttsRefUri: String?
        get() = sp.getString("ttsRefUri", null)
        set(v) = sp.edit().putString("ttsRefUri", v).apply()

    var ttsRefName: String?
        get() = sp.getString("ttsRefName", null)
        set(v) = sp.edit().putString("ttsRefName", v).apply()

    val maxThreads get() = cores
}
