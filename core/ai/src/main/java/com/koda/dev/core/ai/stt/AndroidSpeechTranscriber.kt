package com.koda.dev.core.ai.stt

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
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
 * Default zero-download speech-to-text engine backed by Android's [SpeechRecognizer].
 * Prefers true on-device recognition on API 31+ when available, falling back seamlessly
 * to the platform default recognition service.
 */
@Singleton
class AndroidSpeechTranscriber @Inject constructor(
    @ApplicationContext private val context: Context
) : SpeechTranscriber {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var timerJob: Job? = null
    private var recognizer: SpeechRecognizer? = null
    private var activePartialCb: ((String) -> Unit)? = null
    private var activeFinalCb: ((String) -> Unit)? = null
    private var activeErrorCb: ((String) -> Unit)? = null
    private var latestPartialText: String = ""
    private var cancelled = false

    private val _state = MutableStateFlow<SttState>(SttState.Idle)
    override val state: StateFlow<SttState> = _state.asStateFlow()

    override fun start(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        mainHandler.post {
            cleanupRecognizerLocked()
            cancelled = false
            latestPartialText = ""
            activePartialCb = onPartial
            activeFinalCb = onFinal
            activeErrorCb = onError

            val created = runCatching { createPreferredRecognizer() }.getOrNull()
            if (created == null) {
                val msg = "No speech recognition service available on this device. Switch to Moonshine Tiny Streaming in Settings -> Voice Input."
                _state.value = SttState.Error(msg)
                onError(msg)
                return@post
            }

            recognizer = created
            created.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _state.value = SttState.Listening(partialText = "", elapsedSec = 0)
                    startTimer()
                }

                override fun onBeginningOfSpeech() = Unit

                override fun onRmsChanged(rmsdB: Float) {
                    val cur = _state.value
                    if (cur is SttState.Listening) {
                        _state.value = cur.copy(rmsDb = rmsdB)
                    }
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    stopTimer()
                }

                override fun onError(error: Int) {
                    stopTimer()
                    if (cancelled) {
                        _state.value = SttState.Idle
                        cleanupRecognizerLocked()
                        return
                    }
                    // If user already spoke partial text and hit silence/no-match, keep it
                    if ((error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
                        latestPartialText.isNotBlank()
                    ) {
                        val fallback = latestPartialText.trim()
                        _state.value = SttState.Idle
                        activeFinalCb?.invoke(fallback)
                        cleanupRecognizerLocked()
                        return
                    }
                    val message = mapRecognizerError(error)
                    _state.value = SttState.Error(message)
                    activeErrorCb?.invoke(message)
                    cleanupRecognizerLocked()
                }

                override fun onResults(results: Bundle?) {
                    stopTimer()
                    if (cancelled) {
                        _state.value = SttState.Idle
                        cleanupRecognizerLocked()
                        return
                    }
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                        .ifBlank { latestPartialText.trim() }
                    _state.value = SttState.Idle
                    if (text.isNotBlank()) {
                        activeFinalCb?.invoke(text)
                    }
                    cleanupRecognizerLocked()
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (cancelled) return
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        latestPartialText = partial
                        val cur = _state.value
                        if (cur is SttState.Listening) {
                            _state.value = cur.copy(partialText = partial)
                        }
                        activePartialCb?.invoke(partial)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            }

            _state.value = SttState.Listening(partialText = "", elapsedSec = 0)
            runCatching { created.startListening(intent) }.onFailure { err ->
                val msg = err.message ?: "Failed to start speech recognition."
                _state.value = SttState.Error(msg)
                onError(msg)
                cleanupRecognizerLocked()
            }
        }
    }

    override fun stop() {
        mainHandler.post {
            stopTimer()
            runCatching { recognizer?.stopListening() }
        }
    }

    override fun cancel() {
        mainHandler.post {
            cancelled = true
            stopTimer()
            runCatching { recognizer?.cancel() }
            _state.value = SttState.Idle
            cleanupRecognizerLocked()
        }
    }

    override fun release() {
        mainHandler.post {
            cancelled = true
            stopTimer()
            cleanupRecognizerLocked()
            _state.value = SttState.Idle
        }
    }

    private fun createPreferredRecognizer(): SpeechRecognizer? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        ) {
            return runCatching {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            }.getOrNull()
        }
        return if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context)
        } else null
    }

    private fun cleanupRecognizerLocked() {
        runCatching { recognizer?.destroy() }
        recognizer = null
        activePartialCb = null
        activeFinalCb = null
        activeErrorCb = null
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = timerScope.launch {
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
        internal fun mapRecognizerError(code: Int): String = when (code) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
            SpeechRecognizer.ERROR_CLIENT -> "Speech recognizer client error."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error during speech recognition."
            SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Try speaking again."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy. Try again."
            SpeechRecognizer.ERROR_SERVER -> "Speech recognition service error."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected."
            else -> "Speech recognition failed (code $code)."
        }
    }
}
