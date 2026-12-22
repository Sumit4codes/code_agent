package com.koda.dev.core.agent

import android.net.FakeUri
import com.koda.dev.core.ai.ChatStreamEvent
import com.koda.dev.core.ai.ImageAttachment
import com.koda.dev.core.ai.ToolCall
import com.koda.dev.core.model.AttachmentType
import com.koda.dev.core.model.ChatAttachment
import com.koda.dev.core.model.ToolNames
import com.koda.dev.core.terminal.browser.AgentBrowserController
import com.koda.dev.core.terminal.browser.BrowserActionResult
import com.koda.dev.core.terminal.browser.BrowserNavigateResult
import com.koda.dev.core.terminal.browser.BrowserSandboxMode
import com.koda.dev.core.terminal.browser.BrowserScreenshotResult
import com.koda.dev.core.terminal.browser.BrowserSessionState
import com.koda.dev.core.terminal.browser.BrowserSnapshotResult
import com.koda.dev.core.terminal.browser.BrowserUserAgentMode
import com.koda.dev.core.testing.FakeAiProvider
import com.koda.dev.core.testing.FakeProjectFileSystem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class StubScreenshotBrowserController : AgentBrowserController {
    override val state: StateFlow<BrowserSessionState> = MutableStateFlow(BrowserSessionState())
    override fun setSandboxMode(mode: BrowserSandboxMode) = Unit
    override fun setUserAgentMode(mode: BrowserUserAgentMode) = Unit
    override fun clearConsoleLogs() = Unit
    override fun clearErrorBanner() = Unit
    override fun setViewportSizePx(widthPx: Int, heightPx: Int) = Unit
    override suspend fun navigate(url: String, fromAgent: Boolean) =
        BrowserNavigateResult(true, url, "Title", message = "ok")
    override suspend fun goBack() = false
    override suspend fun goForward() = false
    override suspend fun reload() = false
    override suspend fun snapshot(includeHtml: Boolean) =
        BrowserSnapshotResult(true, "", "", "")
    override suspend fun act(
        action: String, ref: String?, selector: String?, text: String?,
        direction: String?, key: String?, x: Int?, y: Int?, submit: Boolean, waitMs: Long?
    ) = BrowserActionResult(true, "", "", "ok")
    override suspend fun captureScreenshot() = BrowserScreenshotResult(
        success = true,
        url = "https://example.com",
        mimeType = "image/jpeg",
        base64Data = "ZmFrZS1qcGVn",
        width = 100,
        height = 100,
        byteSize = 9,
        message = "Captured screenshot"
    )
    override suspend fun resetSandbox() = true
}

private class RecordingImageStore : AgentImageStore {
    val saved = mutableListOf<ChatAttachment>()
    override suspend fun saveBase64Image(
        base64Data: String,
        mimeType: String,
        name: String,
        caption: String?
    ): ChatAttachment {
        val att = ChatAttachment(
            id = "img-${saved.size + 1}",
            name = name,
            mimeType = mimeType,
            sizeBytes = 10L,
            type = AttachmentType.IMAGE,
            textContent = caption,
            localFilePath = "/tmp/$name"
        )
        saved.add(att)
        return att
    }
}

class AgentOrchestratorVisionGateTest {

    private fun buildOrchestrator(): Triple<FakeAiProvider, RecordingImageStore, AgentOrchestrator> {
        val ai = FakeAiProvider()
        val fs = FakeProjectFileSystem("content://test/root")
        fs.putBinaryFile("assets/logo.png", byteArrayOf(1, 2, 3, 4))
        val executor = ToolExecutor(browserController = StubScreenshotBrowserController())
        executor.bind(fs, FakeUri("content://test/root"))
        val imageStore = RecordingImageStore()
        val orchestrator = AgentOrchestrator(ai, executor, ToolRegistry, imageStore)
        return Triple(ai, imageStore, orchestrator)
    }

    @Test
    fun `text-only model strips userImages and browser_screenshot observation while persisting UI attachment`() = runTest {
        val (ai, imageStore, orchestrator) = buildOrchestrator()
        ai.enqueueResponse(
            listOf(
                ChatStreamEvent.ToolCallComplete(ToolCall("tc1", ToolNames.BROWSER_SCREENSHOT, "{}")),
                ChatStreamEvent.Done
            )
        )
        ai.enqueueResponse(listOf(ChatStreamEvent.TextDelta("Done"), ChatStreamEvent.Done))

        val events = mutableListOf<AgentEvent>()
        orchestrator.run(
            userMessage = "Check this image",
            context = AgentContext("s1", "p1", emptyList()),
            model = "deepseek-r1",
            userImages = listOf(ImageAttachment("image/png", "AAAA", "user.png")),
            onEvent = { events.add(it) }
        )

        assertTrue(ai.recordedRequests.all { req -> req.messages.all { it.images.isEmpty() } })
        val userMsg = ai.recordedRequests.first().messages.first { it.role == com.koda.dev.core.ai.ChatMessage.Role.USER }
        assertTrue(userMsg.content.contains("does not support vision input"))
        assertEquals(1, imageStore.saved.size)
        val complete = events.filterIsInstance<AgentEvent.ToolCallComplete>().single()
        assertEquals(1, complete.attachments.size)
    }

    @Test
    fun `vision model receives userImages and browser_screenshot observation`() = runTest {
        val (ai, imageStore, orchestrator) = buildOrchestrator()
        ai.enqueueResponse(
            listOf(
                ChatStreamEvent.ToolCallComplete(ToolCall("tc1", ToolNames.BROWSER_SCREENSHOT, "{}")),
                ChatStreamEvent.Done
            )
        )
        ai.enqueueResponse(listOf(ChatStreamEvent.TextDelta("Looks good"), ChatStreamEvent.Done))

        orchestrator.run(
            userMessage = "Check this image",
            context = AgentContext("s1", "p1", emptyList()),
            model = "gpt-4o",
            userImages = listOf(ImageAttachment("image/png", "AAAA", "user.png"))
        )

        val userMsg = ai.recordedRequests.first().messages.first { it.role == com.koda.dev.core.ai.ChatMessage.Role.USER }
        assertEquals(1, userMsg.images.size)
        assertTrue(ai.recordedRequests.last().messages.any {
            it.content.contains(ContextHygiene.SCREENSHOT_OBSERVATION_PREFIX) && it.images.size == 1
        })
        assertEquals(1, imageStore.saved.size)
    }

    @Test
    fun `show_image never sends image bytes back to LLM even on vision model`() = runTest {
        val (ai, imageStore, orchestrator) = buildOrchestrator()
        ai.enqueueResponse(
            listOf(
                ChatStreamEvent.ToolCallComplete(
                    ToolCall("tc1", ToolNames.SHOW_IMAGE, """{"path":"assets/logo.png","caption":"Logo"}""")
                ),
                ChatStreamEvent.Done
            )
        )
        ai.enqueueResponse(listOf(ChatStreamEvent.TextDelta("Shown!"), ChatStreamEvent.Done))

        val events = mutableListOf<AgentEvent>()
        orchestrator.run(
            userMessage = "Show the logo",
            context = AgentContext("s1", "p1", emptyList()),
            model = "gpt-4o",
            onEvent = { events.add(it) }
        )

        assertTrue(ai.recordedRequests.all { req -> req.messages.all { it.images.isEmpty() } })
        assertEquals(1, imageStore.saved.size)
        assertEquals("Logo", imageStore.saved.single().textContent)
        val complete = events.filterIsInstance<AgentEvent.ToolCallComplete>().single()
        assertEquals(1, complete.attachments.size)
    }
}
