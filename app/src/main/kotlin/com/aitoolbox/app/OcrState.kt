package com.aitoolbox.app

import com.aitoolbox.app.asr.Cue
import kotlinx.coroutines.flow.MutableStateFlow

enum class OcrPhase { IDLE, LOADING, RUNNING, DONE, ERROR }

data class OcrJob(
    val phase: OcrPhase = OcrPhase.IDLE,
    val progress: Float = 0f,
    val message: String = "",
    val cues: List<Cue> = emptyList(),
    val frames: Int = 0,
    val etaSec: Long = -1,
    val thermal: String = "",
    val error: String? = null,
)

/** Trạng thái quét chữ trong video (chạy ở OcrService). */
object OcrState {
    val job = MutableStateFlow(OcrJob())
    @Volatile var cancel = false
}
