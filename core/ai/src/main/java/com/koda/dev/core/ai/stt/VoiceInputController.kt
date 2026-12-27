package com.koda.dev.core.ai.stt

import kotlinx.coroutines.flow.StateFlow

/**
 * UI-facing live state for chat voice dictation.
 */
sealed interface SttState {
    data object Idle : SttState
    data class Listening(
        val partialText: String = "",
        val rmsDb: Float = 0f,
        val elapsedSec: Int = 0
    ) : SttState
    data class Error(val message: String) : SttState
}

/**
 * Common interface for speech-to-text transcription.
 */
interface SpeechTranscriber {
    val state: StateFlow<SttState>
    fun start(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit
    )
    fun stop()
    fun cancel()
    fun release()
}
