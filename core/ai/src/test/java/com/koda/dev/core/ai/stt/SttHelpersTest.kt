package com.koda.dev.core.ai.stt

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class SttHelpersTest {

    @Test
    fun `mapRecognizerError returns user-friendly messages`() {
        assertTrue(AndroidSpeechTranscriber.mapRecognizerError(SpeechRecognizer.ERROR_NO_MATCH).contains("catch", ignoreCase = true))
        assertTrue(AndroidSpeechTranscriber.mapRecognizerError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS).contains("permission", ignoreCase = true))
        assertTrue(AndroidSpeechTranscriber.mapRecognizerError(SpeechRecognizer.ERROR_NETWORK).contains("network", ignoreCase = true))
        assertTrue(AndroidSpeechTranscriber.mapRecognizerError(99).contains("99"))
    }

    @Test
    fun `computeDirSizeBytes sums nested files and returns zero for missing dir`() {
        val tempDir = createTempDirectory("moonshine_test").toFile()
        try {
            File(tempDir, "nested").mkdirs()
            File(tempDir, "encoder.ort").writeBytes(ByteArray(128))
            File(tempDir, "nested/tokenizer.bin").writeBytes(ByteArray(64))
            assertEquals(192L, MoonshineModelManager.computeDirSizeBytes(tempDir))
            assertEquals(0L, MoonshineModelManager.computeDirSizeBytes(File(tempDir, "missing")))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
