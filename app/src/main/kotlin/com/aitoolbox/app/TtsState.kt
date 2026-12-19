package com.aitoolbox.app

import kotlinx.coroutines.flow.MutableStateFlow

enum class TtsPhase { IDLE, LOADING, RUNNING, DONE, ERROR }

data class TtsJob(
    val phase: TtsPhase = TtsPhase.IDLE,
    val progress: Float = 0f,
    val message: String = "",
    val error: String? = null,
    val resultPath: String? = null,
    val info: String = "",
)

object TtsState {
    val job = MutableStateFlow(TtsJob())
    @Volatile var cancel = false
}
