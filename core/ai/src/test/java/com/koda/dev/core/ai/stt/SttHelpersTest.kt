package com.koda.dev.core.ai.stt

import android.speech.SpeechRecognizer
import org.junit.Assert.assertTrue
import org.junit.Test

class SttHelpersTest {

    @Test
    fun `mapRecognizerError returns user-friendly messages`() {
        assertTrue(AndroidSpeechTranscriber.mapRecognizerError(SpeechRecognizer.ERROR_NO_MATCH).contains("catch", ignoreCase = true))
        assertTrue(AndroidSpeechTranscriber.mapRecognizerError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS).contains("permission", ignoreCase = true))
        assertTrue(AndroidSpeechTranscriber.mapRecognizerError(SpeechRecognizer.ERROR_NETWORK).contains("network", ignoreCase = true))
        assertTrue(AndroidSpeechTranscriber.mapRecognizerError(99).contains("99"))
    }
}
