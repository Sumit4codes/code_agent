package com.koda.dev.core.agent

import com.koda.dev.core.model.ToolNames
import com.koda.dev.core.terminal.browser.AgentBrowserController
import com.koda.dev.core.terminal.browser.BrowserActionResult
import com.koda.dev.core.terminal.browser.BrowserDomElement
import com.koda.dev.core.terminal.browser.BrowserNavigateResult
import com.koda.dev.core.terminal.browser.BrowserSandboxMode
import com.koda.dev.core.terminal.browser.BrowserScreenshotResult
import com.koda.dev.core.terminal.browser.BrowserSessionState
import com.koda.dev.core.terminal.browser.BrowserSnapshotResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class RecordingBrowserController : AgentBrowserController {
    override val state: StateFlow<BrowserSessionState> = MutableStateFlow(BrowserSessionState())

    var lastNavigatedUrl: String? = null
    var lastNavFromAgent: Boolean? = null
    var lastSnapshotIncludeHtml: Boolean? = null
    var lastActParams: List<String?> = emptyList()
    var resetCalled = false

    override fun setSandboxMode(mode: BrowserSandboxMode) {}
    override fun clearConsoleLogs() {}
    override fun clearErrorBanner() {}
    override fun setViewportSizePx(widthPx: Int, heightPx: Int) {}

    override suspend fun navigate(url: String, fromAgent: Boolean): BrowserNavigateResult {
        lastNavigatedUrl = url
        lastNavFromAgent = fromAgent
        return BrowserNavigateResult(
            success = true,
            finalUrl = url,
            title = "Example Domain",
            consoleErrors = listOf("Minor deprecation notice"),
            message = "Loaded $url"
        )
    }

    override suspend fun goBack(): Boolean = false
    override suspend fun goForward(): Boolean = false
    override suspend fun reload(): Boolean = false

    override suspend fun snapshot(includeHtml: Boolean): BrowserSnapshotResult {
        lastSnapshotIncludeHtml = includeHtml
        return BrowserSnapshotResult(
            success = true,
            url = "https://example.com/",
            title = "Example Domain",
            visibleText = "Example Domain welcome text",
            interactiveElements = listOf(
                BrowserDomElement(ref = "e1", tag = "a", label = "More info", href = "https://iana.org/")
            ),
            rawHtmlExcerpt = if (includeHtml) "<html><body><h1>Example Domain</h1></body></html>" else null
        )
    }

    override suspend fun act(
        action: String,
        ref: String?,
        selector: String?,
        text: String?,
        direction: String?
    ): BrowserActionResult {
        lastActParams = listOf(action, ref, selector, text, direction)
        return BrowserActionResult(
            success = true,
            finalUrl = "https://example.com/submitted",
            title = "Submitted",
            actionSummary = "Executed $action on ${ref ?: selector ?: "page"}"
        )
    }

    override suspend fun captureScreenshot(): BrowserScreenshotResult {
        return BrowserScreenshotResult(
            success = true,
            url = "https://example.com/submitted",
            mimeType = "image/jpeg",
            base64Data = "ZmFrZS1qcGVn",
            width = 1024,
            height = 768,
            byteSize = 9
        )
    }

    override suspend fun resetSandbox(): Boolean {
        resetCalled = true
        return true
    }
}

class ToolExecutorBrowserTest {

    @Test
    fun `executes all five sandboxed browser tools without requiring open project`() = runTest {
        val controller = RecordingBrowserController()
        val executor = ToolExecutor(browserController = controller)

        val nav = executor.execute(ToolNames.BROWSER_NAVIGATE, """{"url":"https://example.com/"}""")
        assertTrue(nav.success)
        assertEquals("https://example.com/", controller.lastNavigatedUrl)
        assertEquals(true, controller.lastNavFromAgent)
        assertTrue(nav.output.contains("Example Domain"))

        val snap = executor.execute(ToolNames.BROWSER_SNAPSHOT, """{"include_html":true}""")
        assertTrue(snap.success)
        assertEquals(true, controller.lastSnapshotIncludeHtml)
        assertTrue(snap.output.contains("[e1]"))
        assertTrue(snap.output.contains("Example Domain"))

        val act = executor.execute(
            ToolNames.BROWSER_ACT,
            """{"action":"click","ref":"e1"}"""
        )
        assertTrue(act.success)
        assertEquals(listOf("click", "e1", null, null, null), controller.lastActParams)
        assertTrue(act.output.contains("Executed click"))

        val shot = executor.execute(ToolNames.BROWSER_SCREENSHOT, "{}")
        assertTrue(shot.success)
        assertEquals(1, shot.attachedImages.size)
        assertEquals("image/jpeg", shot.attachedImages.single().mimeType)
        assertEquals("ZmFrZS1qcGVn", shot.attachedImages.single().base64Data)

        val reset = executor.execute(ToolNames.BROWSER_RESET, "{}")
        assertTrue(reset.success)
        assertTrue(controller.resetCalled)
        assertFalse(reset.output.isBlank())
    }
}
