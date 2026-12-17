package com.subtitleai.app

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("subtitleai", Context.MODE_PRIVATE)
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

    var sepUri: String?
        get() = sp.getString("sepUri", null)
        set(v) = sp.edit().putString("sepUri", v).apply()

    var sepName: String?
        get() = sp.getString("sepName", null)
        set(v) = sp.edit().putString("sepName", v).apply()

    val maxThreads get() = cores
}
