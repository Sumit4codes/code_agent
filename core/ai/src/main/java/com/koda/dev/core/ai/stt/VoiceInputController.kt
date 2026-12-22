package com.koda.dev.core.ai.stt

import kotlinx.coroutines.flow.StateFlow

/**
 * UI-facing live state for chat voice dictation.
 */
sealed interface SttState {
    data object Idle : SttState
    data object LoadingModel : SttState
    data class Listening(
        val partialText: String = "",
        val rmsDb: Float = 0f,
        val elapsedSec: Int = 0
    ) : SttState
    data class Error(val message: String) : SttState
}

/**
 * On-demand download status for the optional offline Moonshine Tiny Streaming model.
 */
sealed interface MoonshineDownloadState {
    data object NotDownloaded : MoonshineDownloadState
    data class Downloading(
        val progress: Float,
        val currentFile: String = ""
    ) : MoonshineDownloadState
    data class Downloaded(val sizeBytes: Long) : MoonshineDownloadState
    data class Error(val message: String) : MoonshineDownloadState
}

/**
 * Common interface for pluggable speech-to-text backends (`SYSTEM` and `MOONSHINE_TINY`).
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
