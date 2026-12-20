package com.koda.dev.core.terminal.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared, singleton sandboxed Android [WebView] controller usable both headlessly by the coding
 * agent (even when the UI sheet is closed) and interactively inside `WebPreviewSheet`.
 */
@Singleton
class SandboxedWebViewBrowser @Inject constructor(
    @ApplicationContext private val context: Context
) : AgentBrowserController {

    private val _state = MutableStateFlow(BrowserSessionState())
    override val state: StateFlow<BrowserSessionState> = _state.asStateFlow()

    private val opMutex = Mutex()
    private val nextConsoleId = AtomicLong(1L)
    private val webViewContextWrapper = MutableContextWrapper(context)
    private var webView: WebView? = null
    private var activeLoadDeferred: CompletableDeferred<Unit>? = null
    private var viewportWidthPx: Int = DEFAULT_VIEWPORT_WIDTH_PX
    private var viewportHeightPx: Int = DEFAULT_VIEWPORT_HEIGHT_PX
    private val cleanMobileUserAgent: String by lazy {
        runCatching {
            WebSettings.getDefaultUserAgent(context)
                .replace("; wv)", ")")
                .replace("; wv", "")
        }.getOrElse { FALLBACK_MOBILE_USER_AGENT }
    }

    override fun setSandboxMode(mode: BrowserSandboxMode) {
        _state.update { it.copy(sandboxMode = mode) }
    }

    override fun setUserAgentMode(mode: BrowserUserAgentMode) {
        _state.update { it.copy(userAgentMode = mode) }
        Handler(Looper.getMainLooper()).post {
            val wv = webView ?: return@post
            applyUserAgentSettings(wv, mode)
            if (!wv.url.isNullOrBlank() && wv.url != "about:blank") {
                wv.reload()
            }
        }
    }

    override fun clearConsoleLogs() {
        _state.update { it.copy(consoleLogs = emptyList()) }
    }

    override fun clearErrorBanner() {
        _state.update { it.copy(errorBanner = null) }
    }

    override fun setViewportSizePx(widthPx: Int, heightPx: Int) {
        if (widthPx > 0 && heightPx > 0) {
            viewportWidthPx = widthPx
            viewportHeightPx = heightPx
        }
    }

    /**
     * Attaches the shared live [WebView] to a Compose [ViewGroup] host (`WebPreviewSheet`) while
     * preserving running session state, cookies, and agent interactions.
     */
    @MainThreadOnly
    fun attachToHost(host: ViewGroup): WebView {
        webViewContextWrapper.baseContext = host.context
        val wv = ensureWebViewMain()
        val existingParent = wv.parent as? ViewGroup
        if (existingParent !== host) {
            existingParent?.removeView(wv)
            host.removeAllViews()
            host.addView(
                wv,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            // Ensure a WebView originally created/loaded offscreen resumes rendering when
            // attached to a live Activity window inside Compose AndroidView.
            wv.visibility = View.VISIBLE
            wv.onResume()
            wv.resumeTimers()
            wv.requestLayout()
            wv.invalidate()
        }
        return wv
    }

    fun detachFromHost(host: ViewGroup) {
        val wv = webView ?: return
        if (wv.parent === host) {
            host.removeView(wv)
            webViewContextWrapper.baseContext = context
        }
    }

    override suspend fun navigate(url: String, fromAgent: Boolean): BrowserNavigateResult {
        val check = withContext(Dispatchers.IO) {
            BrowserSecurityPolicy.validateNavigationUrlWithDns(url, _state.value.sandboxMode)
        }
        if (check is BrowserSecurityPolicy.UrlCheckResult.Blocked) {
            appendConsole(BrowserConsoleLevel.ERROR, check.reason, null, 0)
            _state.update { it.copy(errorBanner = check.reason) }
            return BrowserNavigateResult(
                success = false,
                finalUrl = _state.value.currentUrl,
                title = _state.value.pageTitle,
                consoleErrors = recentErrors(),
                message = check.reason
            )
        }

        val normalizedUrl = (check as BrowserSecurityPolicy.UrlCheckResult.Allowed).normalizedUrl
        return opMutex.withLock {
            if (fromAgent) {
                _state.update { it.copy(isAgentActive = true, lastAgentAction = "Opening $normalizedUrl", errorBanner = null) }
            } else {
                _state.update { it.copy(errorBanner = null) }
            }

            val deferred = CompletableDeferred<Unit>()
            activeLoadDeferred = deferred

            withContext(Dispatchers.Main) {
                val wv = ensureWebViewMain()
                layoutOffscreenIfDetached(wv)
                wv.loadUrl(normalizedUrl)
            }

            withTimeoutOrNull(PAGE_LOAD_TIMEOUT_MS) {
                deferred.await()
            }
            activeLoadDeferred = null
            // Wait for SPA React/Polymer DOM settling rather than blind fixed sleep
            waitForDomSettle(maxWaitMs = DEFAULT_SETTLE_MAX_MS)

            val snapState = withContext(Dispatchers.Main) {
                val wv = webView
                listOf(
                    wv?.url ?: normalizedUrl,
                    wv?.title ?: "",
                    wv?.canGoBack() == true,
                    wv?.canGoForward() == true
                )
            }
            val loadedUrl = snapState[0] as String
            val loadedTitle = snapState[1] as String
            val back = snapState[2] as Boolean
            val forward = snapState[3] as Boolean
            _state.update {
                it.copy(
                    currentUrl = loadedUrl,
                    pageTitle = loadedTitle,
                    isLoading = false,
                    isAgentActive = false,
                    canGoBack = back,
                    canGoForward = forward
                )
            }

            val errors = recentErrors()
            val bannerErr = _state.value.errorBanner
            BrowserNavigateResult(
                success = bannerErr == null,
                finalUrl = loadedUrl,
                title = loadedTitle,
                consoleErrors = errors,
                message = bannerErr ?: "Loaded $loadedUrl (${loadedTitle.ifBlank { "Untitled" }})"
            )
        }
    }

    override suspend fun goBack(): Boolean = withContext(Dispatchers.Main) {
        val wv = webView ?: return@withContext false
        if (wv.canGoBack()) {
            wv.goBack()
            true
        } else false
    }

    override suspend fun goForward(): Boolean = withContext(Dispatchers.Main) {
        val wv = webView ?: return@withContext false
        if (wv.canGoForward()) {
            wv.goForward()
            true
        } else false
    }

    override suspend fun reload(): Boolean {
        val targetUrl = _state.value.currentUrl
        val reloadedExisting = withContext(Dispatchers.Main) {
            val wv = webView ?: return@withContext false
            _state.update { it.copy(errorBanner = null) }
            wv.reload()
            true
        }
        if (reloadedExisting) return true
        if (targetUrl.isNotBlank() && targetUrl != "about:blank") {
            return navigate(targetUrl, fromAgent = false).success
        }
        return false
    }

    override suspend fun snapshot(includeHtml: Boolean): BrowserSnapshotResult = opMutex.withLock {
        _state.update { it.copy(isAgentActive = true, lastAgentAction = "Inspecting page DOM") }
        try {
            val rawResult = withContext(Dispatchers.Main) {
                val wv = ensureWebViewMain()
                if (wv.url.isNullOrBlank() || wv.url == "about:blank") {
                    return@withContext null
                }
                layoutOffscreenIfDetached(wv)
                evaluateJsMain(wv, DomSnapshotScript.buildSnapshotJs(includeHtml))
            } ?: return@withLock BrowserSnapshotResult(
                success = false,
                url = "",
                title = "",
                visibleText = "",
                consoleErrors = recentErrors(),
                message = "No page loaded. Call browser_navigate first."
            )

            parseSnapshotResponse(rawResult)
        } finally {
            _state.update { it.copy(isAgentActive = false) }
        }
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
    ): BrowserActionResult = opMutex.withLock {
        val cleanAction = action.lowercase().trim()
        val labelSuffix = ref ?: selector ?: key ?: direction ?: x?.let { "($it,$y)" }.orEmpty()
        _state.update { it.copy(isAgentActive = true, lastAgentAction = "Browser $cleanAction $labelSuffix".trim()) }
        try {
            if (cleanAction == "back" || cleanAction == "forward" || cleanAction == "reload") {
                val moved = when (cleanAction) {
                    "back" -> goBack()
                    "forward" -> goForward()
                    else -> reload()
                }
                if (moved) {
                    waitForDomSettle(maxWaitMs = DEFAULT_SETTLE_MAX_MS)
                }
                val info = withContext(Dispatchers.Main) {
                    Pair(webView?.url.orEmpty(), webView?.title.orEmpty())
                }
                _state.update { it.copy(currentUrl = info.first.ifBlank { it.currentUrl }, pageTitle = info.second.ifBlank { it.pageTitle }) }
                return@withLock BrowserActionResult(
                    success = moved,
                    finalUrl = info.first,
                    title = info.second,
                    actionSummary = if (moved) "Executed $cleanAction" else "Cannot $cleanAction right now",
                    consoleErrors = recentErrors()
                )
            }

            if (cleanAction == "wait") {
                val targetDelay = (waitMs ?: 1_500L).coerceIn(100L, MAX_EXPLICIT_WAIT_MS)
                delay(targetDelay)
                waitForDomSettle(maxWaitMs = 2_000L)
                val info = withContext(Dispatchers.Main) {
                    Pair(webView?.url.orEmpty(), webView?.title.orEmpty())
                }
                _state.update { it.copy(currentUrl = info.first.ifBlank { it.currentUrl }, pageTitle = info.second.ifBlank { it.pageTitle }) }
                return@withLock BrowserActionResult(
                    success = true,
                    finalUrl = info.first,
                    title = info.second,
                    actionSummary = "Waited ${targetDelay}ms and settled DOM",
                    consoleErrors = recentErrors()
                )
            }

            if (cleanAction == "press_key") {
                val rawKey = key ?: text ?: return@withLock BrowserActionResult(
                    success = false,
                    finalUrl = _state.value.currentUrl,
                    title = _state.value.pageTitle,
                    actionSummary = "",
                    consoleErrors = recentErrors(),
                    message = "Missing 'key' parameter for press_key action."
                )
                val dispatched = dispatchNativeKey(rawKey)
                if (!dispatched) {
                    return@withLock BrowserActionResult(
                        success = false,
                        finalUrl = _state.value.currentUrl,
                        title = _state.value.pageTitle,
                        actionSummary = "",
                        consoleErrors = recentErrors(),
                        message = "Unsupported key '$rawKey'. Supported: Enter, Escape, Tab, Backspace, ArrowDown, ArrowUp, ArrowLeft, ArrowRight, Space."
                    )
                }
                waitForDomSettle(maxWaitMs = DEFAULT_SETTLE_MAX_MS)
                activeLoadDeferred?.let { deferred ->
                    withTimeoutOrNull(4_000) { deferred.await() }
                }
                val info = withContext(Dispatchers.Main) {
                    Pair(webView?.url.orEmpty(), webView?.title.orEmpty())
                }
                _state.update { it.copy(currentUrl = info.first.ifBlank { it.currentUrl }, pageTitle = info.second.ifBlank { it.pageTitle }) }
                return@withLock BrowserActionResult(
                    success = true,
                    finalUrl = info.first,
                    title = info.second,
                    actionSummary = "Pressed key '$rawKey'",
                    consoleErrors = recentErrors()
                )
            }

            if (cleanAction == "tap_at") {
                if (x == null || y == null) {
                    return@withLock BrowserActionResult(
                        success = false,
                        finalUrl = _state.value.currentUrl,
                        title = _state.value.pageTitle,
                        actionSummary = "",
                        consoleErrors = recentErrors(),
                        message = "Missing normalized viewport coordinates 'x' and 'y' (0..1000) for tap_at."
                    )
                }
                val tapped = dispatchNativeTap(x, y)
                if (!tapped) {
                    return@withLock BrowserActionResult(
                        success = false,
                        finalUrl = _state.value.currentUrl,
                        title = _state.value.pageTitle,
                        actionSummary = "",
                        consoleErrors = recentErrors(),
                        message = "No page loaded. Call browser_navigate first."
                    )
                }
                waitForDomSettle(maxWaitMs = DEFAULT_SETTLE_MAX_MS)
                activeLoadDeferred?.let { deferred ->
                    withTimeoutOrNull(4_000) { deferred.await() }
                }
                val info = withContext(Dispatchers.Main) {
                    Pair(webView?.url.orEmpty(), webView?.title.orEmpty())
                }
                _state.update { it.copy(currentUrl = info.first.ifBlank { it.currentUrl }, pageTitle = info.second.ifBlank { it.pageTitle }) }
                return@withLock BrowserActionResult(
                    success = true,
                    finalUrl = info.first,
                    title = info.second,
                    actionSummary = "Tapped viewport coordinates @($x,$y)",
                    consoleErrors = recentErrors()
                )
            }

            val rawResult = withContext(Dispatchers.Main) {
                val wv = ensureWebViewMain()
                if (wv.url.isNullOrBlank() || wv.url == "about:blank") {
                    return@withContext null
                }
                layoutOffscreenIfDetached(wv)
                evaluateJsMain(wv, DomSnapshotScript.buildActJs(cleanAction, ref, selector, text, direction))
            } ?: return@withLock BrowserActionResult(
                success = false,
                finalUrl = "",
                title = "",
                actionSummary = "",
                consoleErrors = recentErrors(),
                message = "No page loaded. Call browser_navigate first."
            )

            var parsed = parseActResponse(rawResult)
            if (parsed.success && cleanAction == "type" && submit) {
                delay(60)
                if (dispatchNativeKey("Enter")) {
                    parsed = parsed.copy(actionSummary = "${parsed.actionSummary} + Enter")
                }
            }

            waitForDomSettle(maxWaitMs = DEFAULT_SETTLE_MAX_MS)
            activeLoadDeferred?.let { deferred ->
                withTimeoutOrNull(4_000) { deferred.await() }
            }

            val latestInfo = withContext(Dispatchers.Main) {
                Pair(webView?.url.orEmpty(), webView?.title.orEmpty())
            }
            if (latestInfo.first.isNotBlank()) {
                _state.update { it.copy(currentUrl = latestInfo.first, pageTitle = latestInfo.second.ifBlank { it.pageTitle }) }
                if (parsed.success) {
                    parsed = parsed.copy(finalUrl = latestInfo.first, title = latestInfo.second.ifBlank { parsed.title })
                }
            }
            parsed
        } finally {
            _state.update { it.copy(isAgentActive = false) }
        }
    }

    override suspend fun captureScreenshot(): BrowserScreenshotResult = opMutex.withLock {
        _state.update { it.copy(isAgentActive = true, lastAgentAction = "Capturing screenshot") }
        try {
            val rendered = withContext(Dispatchers.Main) {
                val wv = ensureWebViewMain()
                val curUrl = wv.url.orEmpty()
                if (curUrl.isBlank() || curUrl == "about:blank") {
                    return@withContext null
                }
                layoutOffscreenIfDetached(wv)
                val w = wv.width.coerceAtLeast(viewportWidthPx).coerceAtLeast(360)
                val h = wv.height.coerceAtLeast(viewportHeightPx).coerceAtLeast(640)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                canvas.drawColor(Color.WHITE)
                wv.draw(canvas)
                Pair(curUrl, bmp)
            } ?: return@withLock BrowserScreenshotResult(
                success = false,
                url = "",
                message = "No page loaded. Call browser_navigate first."
            )

            val rawUrl = rendered.first
            val rawBmp = rendered.second
            val scaled = scaleBitmapIfNeeded(rawBmp, MAX_SCREENSHOT_DIMENSION_PX)
            if (scaled !== rawBmp) rawBmp.recycle()

            val (bytes, w, h) = try {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                Triple(out.toByteArray(), scaled.width, scaled.height)
            } finally {
                scaled.recycle()
            }

            BrowserScreenshotResult(
                success = true,
                url = rawUrl,
                mimeType = "image/jpeg",
                base64Data = Base64.getEncoder().encodeToString(bytes),
                width = w,
                height = h,
                byteSize = bytes.size,
                message = "Captured ${w}x${h} JPEG (${bytes.size / 1024} KB) of $rawUrl"
            )
        } catch (e: Exception) {
            BrowserScreenshotResult(
                success = false,
                url = _state.value.currentUrl,
                message = "Failed to capture browser screenshot: ${e.message}"
            )
        } finally {
            _state.update { it.copy(isAgentActive = false) }
        }
    }

    override suspend fun resetSandbox(): Boolean = opMutex.withLock {
        withContext(Dispatchers.Main) {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }
            runCatching {
                WebStorage.getInstance().deleteAllData()
            }
            webView?.let { wv ->
                wv.stopLoading()
                wv.clearCache(true)
                wv.clearFormData()
                wv.clearHistory()
                wv.loadUrl("about:blank")
            }
            _state.update { current ->
                BrowserSessionState(
                    sandboxMode = current.sandboxMode,
                    userAgentMode = current.userAgentMode
                )
            }
            true
        }
    }

    private fun ensureWebViewMain(): WebView {
        webView?.let { return it }
        val wv = WebView(webViewContextWrapper).apply {
            setBackgroundColor(Color.WHITE)
            applySandboxSettings(this)
            applyUserAgentSettings(this, _state.value.userAgentMode)
            configureWebViewCompatBridge(this)

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    _state.update {
                        it.copy(
                            currentUrl = view?.url ?: it.currentUrl,
                            pageTitle = view?.title ?: it.pageTitle,
                            isLoading = newProgress < 100,
                            progress = newProgress,
                            canGoBack = view?.canGoBack() == true,
                            canGoForward = view?.canGoForward() == true
                        )
                    }
                }

                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    val popupShim = WebView(webViewContextWrapper)
                    // Hardening parity: the shim must carry the exact same WebSettings as the
                    // main view (see applySandboxSettings). Without this, API 26–29 defaults
                    // (e.g. allowFileAccess = true) would apply to popup content.
                    applySandboxSettings(popupShim)
                    popupShim.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            shimView: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val popupUrl = request?.url?.toString()
                            if (!popupUrl.isNullOrBlank()) {
                                when (val res = BrowserSecurityPolicy.validateNavigationUrl(popupUrl, _state.value.sandboxMode)) {
                                    is BrowserSecurityPolicy.UrlCheckResult.Allowed -> view?.loadUrl(res.normalizedUrl)
                                    is BrowserSecurityPolicy.UrlCheckResult.Blocked -> {
                                        appendConsole(BrowserConsoleLevel.ERROR, res.reason, popupUrl, 0)
                                        _state.update { it.copy(errorBanner = res.reason) }
                                    }
                                }
                            }
                            popupShim.destroy()
                            return true
                        }
                    }
                    transport.webView = popupShim
                    resultMsg.sendToTarget()
                    return true
                }

                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    consoleMessage ?: return false
                    val level = when (consoleMessage.messageLevel()) {
                        ConsoleMessage.MessageLevel.ERROR -> BrowserConsoleLevel.ERROR
                        ConsoleMessage.MessageLevel.WARNING -> BrowserConsoleLevel.WARNING
                        else -> BrowserConsoleLevel.LOG
                    }
                    appendConsole(
                        level = level,
                        message = consoleMessage.message() ?: "",
                        source = consoleMessage.sourceId(),
                        line = consoleMessage.lineNumber()
                    )
                    return true
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val targetUrl = request?.url?.toString() ?: return false
                    if (targetUrl == "about:blank") return false
                    return when (val res = BrowserSecurityPolicy.validateNavigationUrl(targetUrl, _state.value.sandboxMode)) {
                        is BrowserSecurityPolicy.UrlCheckResult.Allowed -> {
                            if (res.normalizedUrl != targetUrl) {
                                view?.loadUrl(res.normalizedUrl)
                                true
                            } else {
                                false
                            }
                        }
                        is BrowserSecurityPolicy.UrlCheckResult.Blocked -> {
                            appendConsole(BrowserConsoleLevel.ERROR, res.reason, targetUrl, 0)
                            _state.update { it.copy(errorBanner = res.reason) }
                            true
                        }
                    }
                }

                /**
                 * Main-frame and subresource SSRF gate.
                 *
                 * Residual DNS-rebinding TOCTOU (documented, not fixed): for main-frame requests,
                 * [BrowserSecurityPolicy.validateNavigationUrlWithDns] resolves DNS at check time,
                 * while the WebView re-resolves the hostname when it connects. An attacker who
                 * controls a domain's authoritative DNS could flip the record between the two
                 * lookups and land the main frame on a private IP. The risk is bounded — it
                 * requires attacker-controlled authoritative DNS plus precise timing, and the
                 * main-frame policy still blocks non-DNS private schemes/hosts outright — but
                 * fully closing it would require proxying all WebView traffic through the
                 * validating HTTP client (architectural change, out of scope). By contrast,
                 * `fetch_web_page` (DefaultWebPageFetcher) is rebinding-safe: it pins the
                 * validated IP at connect time via OkHttp's `Dns` hook.
                 */
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val targetUrl = request?.url?.toString() ?: return null
                    if (request.isForMainFrame) {
                        val navCheck = BrowserSecurityPolicy.validateNavigationUrlWithDns(targetUrl, _state.value.sandboxMode)
                        if (navCheck is BrowserSecurityPolicy.UrlCheckResult.Blocked) {
                            appendConsole(BrowserConsoleLevel.ERROR, navCheck.reason, targetUrl, 0)
                            _state.update { it.copy(errorBanner = navCheck.reason) }
                            return WebResourceResponse(
                                "text/plain",
                                "utf-8",
                                403,
                                "Forbidden",
                                emptyMap(),
                                ByteArrayInputStream(ByteArray(0))
                            )
                        }
                        return null
                    }
                    if (!BrowserSecurityPolicy.isSubresourceAllowed(
                            rawUrl = targetUrl,
                            mode = _state.value.sandboxMode,
                            currentPageUrl = _state.value.currentUrl,
                            resolveDns = true
                        )
                    ) {
                        appendConsole(BrowserConsoleLevel.ERROR, "Blocked subresource by sandbox SSRF policy: $targetUrl", null, 0)
                        return WebResourceResponse(
                            "text/plain",
                            "utf-8",
                            403,
                            "Forbidden",
                            emptyMap(),
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }
                    return null
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    _state.update {
                        it.copy(
                            currentUrl = url ?: it.currentUrl,
                            isLoading = true,
                            progress = 10,
                            errorBanner = null,
                            canGoBack = view?.canGoBack() == true,
                            canGoForward = view?.canGoForward() == true
                        )
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    view?.evaluateJavascript(DomSnapshotScript.DOCUMENT_START_SPA_HOOK_JS, null)
                    _state.update {
                        it.copy(
                            currentUrl = url ?: it.currentUrl,
                            pageTitle = view?.title ?: it.pageTitle,
                            isLoading = false,
                            progress = 100,
                            canGoBack = view?.canGoBack() == true,
                            canGoForward = view?.canGoForward() == true
                        )
                    }
                    activeLoadDeferred?.complete(Unit)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    val target = request?.url?.toString() ?: "resource"
                    val desc = error?.description?.toString() ?: "Load error"
                    appendConsole(BrowserConsoleLevel.ERROR, "$desc ($target)", null, 0)
                    if (request?.isForMainFrame == true) {
                        _state.update { it.copy(errorBanner = "Could not reach $target ($desc)", isLoading = false) }
                        activeLoadDeferred?.complete(Unit)
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    val code = errorResponse?.statusCode ?: return
                    if (code >= 400) {
                        val target = request?.url?.toString() ?: "resource"
                        appendConsole(
                            BrowserConsoleLevel.ERROR,
                            "HTTP $code ${errorResponse.reasonPhrase.orEmpty()} — $target".trim(),
                            null,
                            0
                        )
                    }
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    val reason = if (detail?.didCrash() == true) "crashed" else "was killed by the system"
                    appendConsole(
                        BrowserConsoleLevel.ERROR,
                        "Browser renderer process $reason. Reload to recreate the browser view.",
                        null,
                        0
                    )
                    _state.update {
                        it.copy(
                            isLoading = false,
                            errorBanner = "Browser renderer $reason. Tap Retry or reload to recover."
                        )
                    }
                    activeLoadDeferred?.complete(Unit)
                    activeLoadDeferred = null
                    if (webView === view) {
                        webView = null
                    }
                    runCatching {
                        (view?.parent as? ViewGroup)?.removeView(view)
                        view?.destroy()
                    }
                    return true
                }
            }
        }
        webView = wv
        return wv
    }

    /**
     * Applies the full security-hardening [WebSettings] block to a [WebView].
     *
     * SECURITY PARITY REQUIREMENT: every WebView this controller creates — the main view and
     * any `window.open` popup shim — MUST be hardened through this single function. An
     * unhardened WebView on API 26–29 defaults `allowFileAccess = true` (among other unsafe
     * defaults), which would silently reintroduce file-scheme exposure through popup windows.
     *
     * Verification note: WebView settings cannot be unit-tested in this repo's JVM test setup
     * (no Robolectric in `core:terminal`); verify on-device that popups opened via `window.open`
     * inherit the same settings as the main view.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun applySandboxSettings(wv: WebView) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // Web SQL is deprecated and unused by the agent's snapshot/act tooling (see
            // DomSnapshotScript — no openDatabase/IndexedDB persistence), so disable it.
            databaseEnabled = false
            // The agent browser never needs autoplaying media; require a user gesture.
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(true)
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            saveFormData = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
        }
    }

    private fun applyUserAgentSettings(wv: WebView, mode: BrowserUserAgentMode) {
        wv.settings.apply {
            userAgentString = when (mode) {
                BrowserUserAgentMode.MOBILE_CLEAN -> cleanMobileUserAgent
                BrowserUserAgentMode.DESKTOP -> DESKTOP_USER_AGENT
            }
            useWideViewPort = true
            loadWithOverviewMode = true
        }
    }

    private fun configureWebViewCompatBridge(wv: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            runCatching {
                WebViewCompat.addWebMessageListener(
                    wv,
                    "kodaBrowserBridge",
                    setOf("*")
                ) { _, message, sourceOrigin, isMainFrame, _ ->
                    if (!isMainFrame) return@addWebMessageListener
                    val payload = message.data ?: return@addWebMessageListener
                    val activePageUrl = runCatching { wv.url }.getOrNull() ?: _state.value.currentUrl
                    runCatching {
                        val obj = jsonParser.parseToJsonElement(payload).jsonObject
                        if (obj["type"]?.jsonPrimitive?.content == "koda_spa_nav") {
                            val newUrl = obj["url"]?.jsonPrimitive?.content.orEmpty()
                            val newTitle = obj["title"]?.jsonPrimitive?.content
                                .orEmpty()
                                .filterNot { it.isISOControl() }
                                .trim()
                                .take(200)
                            if (isAllowedSpaNavUpdate(activePageUrl, sourceOrigin.toString(), newUrl)) {
                                _state.update { cur ->
                                    cur.copy(
                                        currentUrl = newUrl,
                                        pageTitle = newTitle.ifBlank { cur.pageTitle }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    wv,
                    DomSnapshotScript.DOCUMENT_START_SPA_HOOK_JS,
                    setOf("*")
                )
            }
        }
    }

    private suspend fun waitForDomSettle(maxWaitMs: Long = DEFAULT_SETTLE_MAX_MS) {
        val token = UUID.randomUUID().toString()
        val started = withContext(Dispatchers.Main) {
            val wv = webView ?: return@withContext false
            if (wv.url.isNullOrBlank() || wv.url == "about:blank") return@withContext false
            evaluateJsMain(wv, DomSnapshotScript.buildStartSettleObserverJs(token, quietMs = 300L, maxWaitMs = maxWaitMs))
            true
        }
        if (!started) {
            delay(200)
            return
        }
        val deadline = SystemClock.uptimeMillis() + maxWaitMs + 150L
        while (SystemClock.uptimeMillis() < deadline) {
            delay(100)
            val status = withContext(Dispatchers.Main) {
                val wv = webView ?: return@withContext "\"done\""
                evaluateJsMain(wv, DomSnapshotScript.buildPollSettleJs(token))
            }.trim().trim('"')
            if (status == "done" || status == "err") break
        }
    }

    private suspend fun dispatchNativeKey(keyName: String): Boolean {
        val keyCode = when (keyName.lowercase().trim()) {
            "enter", "return" -> KeyEvent.KEYCODE_ENTER
            "escape", "esc" -> KeyEvent.KEYCODE_ESCAPE
            "tab" -> KeyEvent.KEYCODE_TAB
            "backspace", "delete", "del" -> KeyEvent.KEYCODE_DEL
            "arrowdown", "down" -> KeyEvent.KEYCODE_DPAD_DOWN
            "arrowup", "up" -> KeyEvent.KEYCODE_DPAD_UP
            "arrowleft", "left" -> KeyEvent.KEYCODE_DPAD_LEFT
            "arrowright", "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
            "space", " " -> KeyEvent.KEYCODE_SPACE
            else -> return false
        }
        return withContext(Dispatchers.Main) {
            val wv = webView ?: return@withContext false
            if (!wv.hasFocus()) wv.requestFocus()
            val downTime = SystemClock.uptimeMillis()
            val down = KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, keyCode, 0)
            val up = KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, 0)
            wv.dispatchKeyEvent(down)
            wv.dispatchKeyEvent(up)
            true
        }
    }

    private suspend fun dispatchNativeTap(normX: Int, normY: Int): Boolean {
        val downResult = withContext(Dispatchers.Main) {
            val wv = ensureWebViewMain()
            if (wv.url.isNullOrBlank() || wv.url == "about:blank") {
                return@withContext null
            }
            layoutOffscreenIfDetached(wv)
            val w = wv.width.coerceAtLeast(viewportWidthPx).coerceAtLeast(360)
            val h = wv.height.coerceAtLeast(viewportHeightPx).coerceAtLeast(640)
            val px = (normX.coerceIn(1, 999) / 1000f) * w
            val py = (normY.coerceIn(1, 999) / 1000f) * h
            val downTime = SystemClock.uptimeMillis()
            val downEvent = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, px, py, 0)
            wv.dispatchTouchEvent(downEvent)
            downEvent.recycle()
            Triple(downTime, px, py)
        } ?: return false

        delay(55)
        withContext(Dispatchers.Main) {
            val wv = webView ?: return@withContext
            val upEvent = MotionEvent.obtain(
                downResult.first,
                SystemClock.uptimeMillis(),
                MotionEvent.ACTION_UP,
                downResult.second,
                downResult.third,
                0
            )
            wv.dispatchTouchEvent(upEvent)
            upEvent.recycle()
        }
        return true
    }

    private fun layoutOffscreenIfDetached(wv: WebView) {
        if (wv.parent == null || wv.width <= 0 || wv.height <= 0) {
            val w = viewportWidthPx.coerceAtLeast(360)
            val h = viewportHeightPx.coerceAtLeast(640)
            val wSpec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
            val hSpec = View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
            wv.measure(wSpec, hSpec)
            wv.layout(0, 0, w, h)
        }
    }

    private suspend fun evaluateJsMain(wv: WebView, script: String): String {
        val resultDeferred = CompletableDeferred<String>()
        wv.evaluateJavascript(script) { value ->
            resultDeferred.complete(value ?: "null")
        }
        return withTimeoutOrNull(8_000) { resultDeferred.await() }
            ?: """{"ok":false,"error":"JavaScript evaluation timed out"}"""
    }

    private fun decodeEvalJson(raw: String): kotlinx.serialization.json.JsonObject? {
        return try {
            val parsed = jsonParser.parseToJsonElement(raw)
            // evaluateJavascript double-encodes JSON strings as a JSON string primitive
            val inner = if (parsed is kotlinx.serialization.json.JsonPrimitive && parsed.isString) {
                jsonParser.parseToJsonElement(parsed.content)
            } else {
                parsed
            }
            inner.jsonObject
        } catch (_: Exception) {
            null
        }
    }

    private fun parseSnapshotResponse(raw: String): BrowserSnapshotResult {
        val obj = decodeEvalJson(raw) ?: return BrowserSnapshotResult(
            success = false,
            url = _state.value.currentUrl,
            title = _state.value.pageTitle,
            visibleText = "",
            consoleErrors = recentErrors(),
            message = "Failed to parse DOM snapshot."
        )
        val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
        if (!ok) {
            return BrowserSnapshotResult(
                success = false,
                url = _state.value.currentUrl,
                title = _state.value.pageTitle,
                visibleText = "",
                consoleErrors = recentErrors(),
                message = obj["error"]?.jsonPrimitive?.content ?: "DOM snapshot error"
            )
        }
        val url = obj["url"]?.jsonPrimitive?.content.orEmpty()
        val title = obj["title"]?.jsonPrimitive?.content.orEmpty()
        val text = obj["text"]?.jsonPrimitive?.content.orEmpty()
        val html = obj["html"]?.let { el ->
            (el as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        }
        val challengeReason = obj["challenge"]?.jsonPrimitive?.content.orEmpty()
        val elements = obj["elements"]?.jsonArray?.mapNotNull { item ->
            val el = item.jsonObject
            val ref = el["ref"]?.jsonPrimitive?.content ?: return@mapNotNull null
            BrowserDomElement(
                ref = ref,
                tag = el["tag"]?.jsonPrimitive?.content.orEmpty(),
                role = el["role"]?.jsonPrimitive?.content.orEmpty(),
                type = el["type"]?.jsonPrimitive?.content.orEmpty(),
                label = el["label"]?.jsonPrimitive?.content.orEmpty(),
                value = el["value"]?.jsonPrimitive?.content.orEmpty(),
                href = el["href"]?.jsonPrimitive?.content.orEmpty(),
                disabled = el["disabled"]?.jsonPrimitive?.booleanOrNull == true,
                inViewport = el["inViewport"]?.jsonPrimitive?.booleanOrNull != false,
                normX = el["normX"]?.jsonPrimitive?.intOrNull ?: -1,
                normY = el["normY"]?.jsonPrimitive?.intOrNull ?: -1
            )
        } ?: emptyList()

        _state.update { it.copy(currentUrl = url.ifBlank { it.currentUrl }, pageTitle = title.ifBlank { it.pageTitle }) }
        return BrowserSnapshotResult(
            success = true,
            url = url,
            title = title,
            visibleText = text,
            interactiveElements = elements,
            rawHtmlExcerpt = html,
            consoleErrors = recentErrors(),
            hasAuthOrCaptchaChallenge = challengeReason.isNotBlank(),
            challengeReason = challengeReason
        )
    }

    private fun parseActResponse(raw: String): BrowserActionResult {
        val obj = decodeEvalJson(raw) ?: return BrowserActionResult(
            success = false,
            finalUrl = _state.value.currentUrl,
            title = _state.value.pageTitle,
            actionSummary = "",
            consoleErrors = recentErrors(),
            message = "Failed to parse browser action result."
        )
        val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
        val url = obj["url"]?.jsonPrimitive?.content ?: _state.value.currentUrl
        val title = obj["title"]?.jsonPrimitive?.content ?: _state.value.pageTitle
        return if (ok) {
            _state.update { it.copy(currentUrl = url, pageTitle = title) }
            BrowserActionResult(
                success = true,
                finalUrl = url,
                title = title,
                actionSummary = obj["summary"]?.jsonPrimitive?.content ?: "Action completed",
                consoleErrors = recentErrors()
            )
        } else {
            BrowserActionResult(
                success = false,
                finalUrl = url,
                title = title,
                actionSummary = "",
                consoleErrors = recentErrors(),
                message = obj["error"]?.jsonPrimitive?.content ?: "Browser action failed"
            )
        }
    }

    private fun appendConsole(level: BrowserConsoleLevel, message: String, source: String?, line: Int) {
        val entry = BrowserConsoleEntry(
            id = nextConsoleId.getAndIncrement(),
            level = level,
            message = message,
            source = source,
            line = line
        )
        _state.update { current ->
            val trimmed = if (current.consoleLogs.size >= MAX_CONSOLE_LOGS) {
                current.consoleLogs.drop(1)
            } else {
                current.consoleLogs
            }
            current.copy(consoleLogs = trimmed + entry)
        }
    }

    private fun recentErrors(limit: Int = 10): List<String> {
        return _state.value.consoleLogs
            .filter { it.level == BrowserConsoleLevel.ERROR }
            .takeLast(limit)
            .map { entry ->
                val loc = if (!entry.source.isNullOrBlank() && entry.line > 0) {
                    " (${entry.source.substringAfterLast('/')}:${entry.line})"
                } else ""
                "${entry.message}$loc"
            }
    }

    private fun scaleBitmapIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= maxDim) return bitmap
        val scale = maxDim.toFloat() / maxSide.toFloat()
        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    @Target(AnnotationTarget.FUNCTION)
    private annotation class MainThreadOnly

    companion object {
        private const val MAX_CONSOLE_LOGS = 200
        private const val PAGE_LOAD_TIMEOUT_MS = 15_000L
        private const val DEFAULT_SETTLE_MAX_MS = 3_500L
        private const val MAX_EXPLICIT_WAIT_MS = 10_000L
        private const val DEFAULT_VIEWPORT_WIDTH_PX = 1080
        private const val DEFAULT_VIEWPORT_HEIGHT_PX = 1920
        private const val MAX_SCREENSHOT_DIMENSION_PX = 1024
        private const val FALLBACK_MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val jsonParser = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        internal fun isAllowedSpaNavUpdate(
            currentPageUrl: String?,
            sourceOrigin: String?,
            reportedUrl: String
        ): Boolean {
            if (reportedUrl.isBlank() || currentPageUrl.isNullOrBlank()) return false
            if (sourceOrigin.isNullOrBlank() || sourceOrigin.equals("null", ignoreCase = true)) return false
            return runCatching {
                val reportedUri = java.net.URI(reportedUrl.trim())
                val originUri = java.net.URI(sourceOrigin.trim())
                val pageUri = java.net.URI(currentPageUrl.trim())
                val scheme = reportedUri.scheme?.lowercase() ?: return false
                if (scheme != "http" && scheme != "https") return false
                sameOrigin(reportedUri, originUri) && sameOrigin(reportedUri, pageUri)
            }.getOrDefault(false)
        }

        private fun sameOrigin(a: java.net.URI, b: java.net.URI): Boolean {
            val schemeA = a.scheme?.lowercase() ?: return false
            val schemeB = b.scheme?.lowercase() ?: return false
            val hostA = a.host?.lowercase()?.removeSurrounding("[", "]") ?: return false
            val hostB = b.host?.lowercase()?.removeSurrounding("[", "]") ?: return false
            if (schemeA != schemeB || hostA != hostB) return false
            return effectivePort(schemeA, a.port) == effectivePort(schemeB, b.port)
        }

        private fun effectivePort(scheme: String, port: Int): Int {
            if (port > 0) return port
            return if (scheme == "https") 443 else 80
        }
    }
}
