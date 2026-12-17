package com.subtitleai.app

import com.subtitleai.app.asr.Cue
import kotlinx.coroutines.flow.MutableStateFlow

enum class Phase { IDLE, EXTRACT, LOADING, RUNNING, DONE, ERROR }

data class Job(
    val phase: Phase = Phase.IDLE,
    val progress: Float = 0f,
    val message: String = "",
    val cues: List<Cue> = emptyList(),
    val speed: Float = 0f,        // x thời gian thực
    val etaSec: Long = -1,
    val thermal: String = "",
    val threads: Int = 0,
    val error: String? = null,
)

object JobState {
    val job = MutableStateFlow(Job())
    @Volatile var cancel = false
}
