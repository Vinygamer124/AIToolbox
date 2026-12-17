package com.subtitleai.app

import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.subtitleai.app.asr.Throttle

/** Theo dõi nhiệt độ / chế độ tiết kiệm pin và tạm nghỉ giữa các cửa sổ xử lý khi máy nóng. */
class PerfMonitor(ctx: Context, private val enabled: Boolean) : Throttle {
    private val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager

    fun thermalStatus(): Int =
        if (Build.VERSION.SDK_INT >= 29) pm.currentThermalStatus else 0

    fun thermalLabel(): String = when (thermalStatus()) {
        0 -> "Mát"
        1 -> "Ấm nhẹ"
        2 -> "Ấm"
        3 -> "Nóng – giảm tốc"
        4 -> "Rất nóng – tạm dừng"
        else -> "Nguy hiểm – tạm dừng"
    }

    val powerSaver get() = pm.isPowerSaveMode

    override fun waitIfNeeded(shouldStop: () -> Boolean) {
        if (!enabled) return
        val pause = when (thermalStatus()) {
            0, 1 -> 0L
            2 -> 400L
            3 -> 2500L
            else -> 8000L
        } + if (powerSaver) 300L else 0L
        var left = pause
        while (left > 0 && !shouldStop()) { Thread.sleep(100); left -= 100 }
        // nếu quá nóng thì chờ tới khi hạ xuống mức "nóng" trở xuống
        while (!shouldStop() && thermalStatus() >= 4) Thread.sleep(1000)
    }
}
