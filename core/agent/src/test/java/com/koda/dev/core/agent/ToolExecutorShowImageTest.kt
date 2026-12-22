package com.koda.dev.core.agent

import android.net.FakeUri
import com.koda.dev.core.model.ToolNames
import com.koda.dev.core.testing.FakeProjectFileSystem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ToolExecutorShowImageTest {

    private fun newExecutor(): Pair<ToolExecutor, FakeProjectFileSystem> {
        val fs = FakeProjectFileSystem()
        val executor = ToolExecutor()
        executor.bind(fs, FakeUri("content://test/root"))
        return executor to fs
    }

    @Test
    fun `show_image returns attached image for valid workspace png`() = runBlocking {
        val (executor, fs) = newExecutor()
        val sampleBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        fs.putBinaryFile("assets/chart.png", sampleBytes)

        val result = executor.execute(
            ToolNames.SHOW_IMAGE,
            """{"path":"assets/chart.png","caption":"Latency chart"}"""
        )

        assertTrue(result.success)
        assertTrue(result.output.contains("chart.png"))
        assertTrue(result.output.contains("Latency chart"))
        assertEquals(1, result.attachedImages.size)
        val img = result.attachedImages.single()
        assertEquals("image/png", img.mimeType)
        assertEquals("chart.png", img.name)
        assertTrue(sampleBytes.contentEquals(Base64.getDecoder().decode(img.base64Data)))
    }

    @Test
    fun `show_image rejects path traversal`() = runBlocking {
        val (executor, _) = newExecutor()
        val result = executor.execute(
            ToolNames.SHOW_IMAGE,
            """{"path":"../secret.png"}"""
        )
        assertFalse(result.success)
        assertTrue(result.output.contains("Invalid or unsafe", ignoreCase = true))
    }

    @Test
    fun `show_image rejects unsupported extensions like svg`() = runBlocking {
        val (executor, fs) = newExecutor()
        fs.putFile("icons/logo.svg", "<svg></svg>")

        val result = executor.execute(
            ToolNames.SHOW_IMAGE,
            """{"path":"icons/logo.svg"}"""
        )
        assertFalse(result.success)
        assertTrue(result.output.contains("Unsupported image format", ignoreCase = true))
    }

    @Test
    fun `show_image fails cleanly for missing file`() = runBlocking {
        val (executor, _) = newExecutor()
        val result = executor.execute(
            ToolNames.SHOW_IMAGE,
            """{"path":"missing/image.jpg"}"""
        )
        assertFalse(result.success)
        assertTrue(result.output.contains("not found", ignoreCase = true))
    }

    @Test
    fun `extractJsonStringArg extracts caption safely`() {
        assertEquals(
            "Hello world",
            extractJsonStringArg("""{"path":"a.png","caption":"  Hello world  "}""", "caption")
        )
        assertEquals(null, extractJsonStringArg("""{"path":"a.png"}""", "caption"))
        assertEquals(null, extractJsonStringArg("""{"caption":"   "}""", "caption"))
        assertEquals(null, extractJsonStringArg("not json", "caption"))
    }
}
