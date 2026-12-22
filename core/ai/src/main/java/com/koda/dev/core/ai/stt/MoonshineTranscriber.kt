package com.koda.dev.core.ai.stt

import ai.moonshine.voice.JNI
import ai.moonshine.voice.MicTranscriber
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Offline streaming speech-to-text engine backed by **Moonshine Tiny Streaming** via
 * `ai.moonshine:moonshine-voice`. Automatically releases native memory after 60 seconds
 * of idle time to protect RAM on low-end Android devices.
 */
@Singleton
class MoonshineTranscriber @Inject constructor(
    @ApplicationContext private val context: Context,
    private val modelManager: MoonshineModelManager
) : SpeechTranscriber {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var mic: MicTranscriber? = null
    private var idleUnloadJob: Job? = null
    private var timerJob: Job? = null
    private var cancelled = false

    private val completedLines = StringBuilder()
    private var activePartialText: String = ""
    private var activePartialCb: ((String) -> Unit)? = null
    private var activeFinalCb: ((String) -> Unit)? = null
    private var activeErrorCb: ((String) -> Unit)? = null

    private val _state = MutableStateFlow<SttState>(SttState.Idle)
    override val state: StateFlow<SttState> = _state.asStateFlow()

    override fun start(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        idleUnloadJob?.cancel()
        cancelled = false
        completedLines.clear()
        activePartialText = ""
        activePartialCb = onPartial
        activeFinalCb = onFinal
        activeErrorCb = onError

        if (!modelManager.isDownloaded()) {
            val msg = "Moonshine Tiny Streaming is not downloaded yet. Download it in Settings -> Voice Input."
            _state.value = SttState.Error(msg)
            onError(msg)
            return
        }

        _state.value = SttState.LoadingModel
        scope.launch {
            try {
                val instance = ensureTranscriber()
                if (cancelled) {
                    _state.value = SttState.Idle
                    scheduleIdleUnload()
                    return@launch
                }
                instance.load()
                if (cancelled) {
                    _state.value = SttState.Idle
                    scheduleIdleUnload()
                    return@launch
                }
                _state.value = SttState.Listening(partialText = "", elapsedSec = 0)
                startTimer()
                instance.start()
            } catch (e: Exception) {
                stopTimer()
                val msg = e.message ?: "Failed to start Moonshine Tiny Streaming."
                _state.value = SttState.Error(msg)
                activeErrorCb?.invoke(msg)
                scheduleIdleUnload()
            }
        }
    }

    override fun stop() {
        stopTimer()
        val instance = mic
        if (instance == null) {
            _state.value = SttState.Idle
            return
        }
        scope.launch {
            runCatching { instance.stop() }
            // Give native trailing flush a brief moment to emit final line text
            delay(250L)
            if (!cancelled) {
                val combined = buildCombinedTranscript()
                _state.value = SttState.Idle
                if (combined.isNotBlank()) {
                    activeFinalCb?.invoke(combined)
                }
            } else {
                _state.value = SttState.Idle
            }
            scheduleIdleUnload()
        }
    }

    override fun cancel() {
        cancelled = true
        stopTimer()
        completedLines.clear()
        activePartialText = ""
        scope.launch {
            runCatching { mic?.stop() }
            _state.value = SttState.Idle
            scheduleIdleUnload()
        }
    }

    override fun release() {
        cancelled = true
        stopTimer()
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        val old = mic
        mic = null
        activePartialCb = null
        activeFinalCb = null
        activeErrorCb = null
        if (old != null) {
            scope.launch {
                runCatching { old.close() }
            }
        }
        _state.value = SttState.Idle
    }

    @Synchronized
    private fun ensureTranscriber(): MicTranscriber {
        mic?.let { return it }
        val dir = modelManager.modelDirectory()
        return MicTranscriber(context)
            .language(MoonshineModelManager.LANGUAGE_EN)
            .modelArch(JNI.MOONSHINE_MODEL_ARCH_TINY_STREAMING)
            .modelsFrom(dir)
            .onText { text ->
                if (cancelled) return@onText
                activePartialText = text.trim()
                val combined = buildCombinedTranscript()
                val cur = _state.value
                if (cur is SttState.Listening) {
                    _state.value = cur.copy(partialText = combined)
                }
                activePartialCb?.invoke(combined)
            }
            .onLine { line ->
                if (cancelled) return@onLine
                val finalized = line.text?.trim().orEmpty()
                if (finalized.isNotEmpty()) {
                    if (completedLines.isNotEmpty()) completedLines.append(' ')
                    completedLines.append(finalized)
                }
                activePartialText = ""
                val combined = buildCombinedTranscript()
                val cur = _state.value
                if (cur is SttState.Listening) {
                    _state.value = cur.copy(partialText = combined)
                }
                activePartialCb?.invoke(combined)
            }
            .onError { err ->
                stopTimer()
                if (cancelled) return@onError
                val msg = err.message ?: "Moonshine transcription error."
                _state.value = SttState.Error(msg)
                activeErrorCb?.invoke(msg)
                scheduleIdleUnload()
            }
            .also { mic = it }
    }

    private fun buildCombinedTranscript(): String {
        val base = completedLines.toString().trim()
        val partial = activePartialText.trim()
        return when {
            base.isEmpty() -> partial
            partial.isEmpty() -> base
            else -> "$base $partial"
        }
    }

    private fun scheduleIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = scope.launch {
            delay(IDLE_UNLOAD_MS)
            if (_state.value !is SttState.Listening && _state.value !is SttState.LoadingModel) {
                val old = synchronized(this@MoonshineTranscriber) {
                    val ref = mic
                    mic = null
                    ref
                }
                runCatching { old?.close() }
            }
        }
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            var elapsed = 0
            while (isActive) {
                delay(1_000L)
                elapsed++
                val cur = _state.value
                if (cur is SttState.Listening) {
                    _state.value = cur.copy(elapsedSec = elapsed)
                } else {
                    break
                }
            }
        }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
    }

    companion object {
        const val IDLE_UNLOAD_MS = 60_000L
    }
}
