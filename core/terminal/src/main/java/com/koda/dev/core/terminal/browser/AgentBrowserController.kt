package com.koda.dev.core.terminal.browser

import kotlinx.coroutines.flow.StateFlow

enum class BrowserSandboxMode {
    PUBLIC_INTERNET_AND_LOOPBACK,
    LOOPBACK_ONLY
}

enum class BrowserUserAgentMode {
    MOBILE_CLEAN,
    DESKTOP
}

enum class BrowserConsoleLevel {
    LOG,
    WARNING,
    ERROR
}

data class BrowserConsoleEntry(
    val id: Long,
    val level: BrowserConsoleLevel,
    val message: String,
    val source: String? = null,
    val line: Int = 0
)

data class BrowserSessionState(
    val currentUrl: String = "",
    val pageTitle: String = "",
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val sandboxMode: BrowserSandboxMode = BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK,
    val userAgentMode: BrowserUserAgentMode = BrowserUserAgentMode.MOBILE_CLEAN,
    val isAgentActive: Boolean = false,
    val lastAgentAction: String? = null,
    val consoleLogs: List<BrowserConsoleEntry> = emptyList(),
    val errorBanner: String? = null
)

data class BrowserNavigateResult(
    val success: Boolean,
    val finalUrl: String,
    val title: String,
    val consoleErrors: List<String> = emptyList(),
    val message: String
)

data class BrowserDomElement(
    val ref: String,
    val tag: String,
    val role: String = "",
    val type: String = "",
    val label: String = "",
    val value: String = "",
    val href: String = "",
    val disabled: Boolean = false,
    val inViewport: Boolean = true,
    val normX: Int = -1,
    val normY: Int = -1
)

data class BrowserSnapshotResult(
    val success: Boolean,
    val url: String,
    val title: String,
    val visibleText: String,
    val interactiveElements: List<BrowserDomElement> = emptyList(),
    val rawHtmlExcerpt: String? = null,
    val consoleErrors: List<String> = emptyList(),
    val hasAuthOrCaptchaChallenge: Boolean = false,
    val challengeReason: String = "",
    val message: String = ""
)

data class BrowserActionResult(
    val success: Boolean,
    val finalUrl: String,
    val title: String,
    val actionSummary: String,
    val consoleErrors: List<String> = emptyList(),
    val message: String = ""
)

data class BrowserScreenshotResult(
    val success: Boolean,
    val url: String,
    val mimeType: String = "image/jpeg",
    val base64Data: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val byteSize: Int = 0,
    val message: String = ""
)

interface AgentBrowserController {
    val state: StateFlow<BrowserSessionState>

    fun setSandboxMode(mode: BrowserSandboxMode)
    fun setUserAgentMode(mode: BrowserUserAgentMode)
    fun clearConsoleLogs()
    fun clearErrorBanner()
    fun setViewportSizePx(widthPx: Int, heightPx: Int)

    suspend fun navigate(url: String, fromAgent: Boolean = false): BrowserNavigateResult
    suspend fun goBack(): Boolean
    suspend fun goForward(): Boolean
    suspend fun reload(): Boolean
    suspend fun snapshot(includeHtml: Boolean = false): BrowserSnapshotResult
    suspend fun act(
        action: String,
        ref: String? = null,
        selector: String? = null,
        text: String? = null,
        direction: String? = null,
        key: String? = null,
        x: Int? = null,
        y: Int? = null,
        submit: Boolean = false,
        waitMs: Long? = null
    ): BrowserActionResult

    suspend fun captureScreenshot(): BrowserScreenshotResult
    suspend fun resetSandbox(): Boolean
}
