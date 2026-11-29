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
import com.koda.dev.core.terminal.browser.BrowserUserAgentMode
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
    var lastActParams: List<Any?> = emptyList()
    var resetCalled = false
    var challengeToEmit: String = ""

    override fun setSandboxMode(mode: BrowserSandboxMode) {}
    override fun setUserAgentMode(mode: BrowserUserAgentMode) {}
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
                BrowserDomElement(
                    ref = "e1",
                    tag = "a",
                    role = "link",
                    label = "More info",
                    href = "https://iana.org/",
                    inViewport = true,
                    normX = 420,
                    normY = 310
                )
            ),
            rawHtmlExcerpt = if (includeHtml) "<html><body><h1>Example Domain</h1></body></html>" else null,
            hasAuthOrCaptchaChallenge = challengeToEmit.isNotBlank(),
            challengeReason = challengeToEmit
        )
    }

    override suspend fun act(
        action: String,
        ref: String?,
        selector: String?,
        text: String?,
        direction: String?,
        key: String?,
        x: Int?,
        y: Int?,
        submit: Boolean,
        waitMs: Long?
    ): BrowserActionResult {
        lastActParams = listOf(action, ref, selector, text, direction, key, x, y, submit, waitMs)
        return BrowserActionResult(
            success = true,
            finalUrl = "https://example.com/submitted",
            title = "Submitted",
            actionSummary = "Executed $action on ${ref ?: selector ?: key ?: "page"}"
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
        assertTrue(snap.output.contains("role=link"))
        assertTrue(snap.output.contains("@(420,310)"))
        assertTrue(snap.output.contains("Example Domain"))

        val act = executor.execute(
            ToolNames.BROWSER_ACT,
            """{"action":"type","ref":"e1","text":"search query","submit":true}"""
        )
        assertTrue(act.success)
        assertEquals(
            listOf("type", "e1", null, "search query", null, null, null, null, true, null),
            controller.lastActParams
        )

        val press = executor.execute(
            ToolNames.BROWSER_ACT,
            """{"action":"press_key","key":"Enter"}"""
        )
        assertTrue(press.success)
        assertEquals("press_key", controller.lastActParams[0])
        assertEquals("Enter", controller.lastActParams[5])

        val tap = executor.execute(
            ToolNames.BROWSER_ACT,
            """{"action":"tap_at","x":500,"y":720}"""
        )
        assertTrue(tap.success)
        assertEquals("tap_at", controller.lastActParams[0])
        assertEquals(500, controller.lastActParams[6])
        assertEquals(720, controller.lastActParams[7])

        val wait = executor.execute(
            ToolNames.BROWSER_ACT,
            """{"action":"wait","wait_ms":2000}"""
        )
        assertTrue(wait.success)
        assertEquals(2000L, controller.lastActParams[9])

        controller.challengeToEmit = "Cloudflare verification required"
        val challengeSnap = executor.execute(ToolNames.BROWSER_SNAPSHOT, "{}")
        assertTrue(challengeSnap.output.contains("[ACTION REQUIRED] Cloudflare verification required"))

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
