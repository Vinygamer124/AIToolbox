package com.subtitleai.app

import kotlinx.coroutines.flow.MutableStateFlow

enum class SepPhase { IDLE, DECODE, LOADING, RUNNING, DONE, ERROR }

/** kind = "vocal" | "music". */
data class SepOutput(val kind: String, val label: String, val path: String)

data class SepJob(
    val phase: SepPhase = SepPhase.IDLE,
    val progress: Float = 0f,
    val message: String = "",
    val speed: Float = 0f,        // x thời gian thực
    val etaSec: Long = -1,
    val thermal: String = "",
    val threads: Int = 0,
    val error: String? = null,
    val outputs: List<SepOutput> = emptyList(),
)

object SepState {
    val job = MutableStateFlow(SepJob())
    @Volatile var cancel = false
}
