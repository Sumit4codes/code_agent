package com.koda.dev.core.terminal.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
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
    private var webView: WebView? = null
    private var activeLoadDeferred: CompletableDeferred<Unit>? = null
    private var viewportWidthPx: Int = DEFAULT_VIEWPORT_WIDTH_PX
    private var viewportHeightPx: Int = DEFAULT_VIEWPORT_HEIGHT_PX

    override fun setSandboxMode(mode: BrowserSandboxMode) {
        _state.update { it.copy(sandboxMode = mode) }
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
        }
        return wv
    }

    fun detachFromHost(host: ViewGroup) {
        val wv = webView ?: return
        if (wv.parent === host) {
            host.removeView(wv)
        }
    }

    override suspend fun navigate(url: String, fromAgent: Boolean): BrowserNavigateResult {
        val check = BrowserSecurityPolicy.validateNavigationUrl(url, _state.value.sandboxMode)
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
            // Brief settle for SPA JS hydration / initial fetches
            delay(350)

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

    override suspend fun reload(): Boolean = withContext(Dispatchers.Main) {
        val wv = webView ?: return@withContext false
        _state.update { it.copy(errorBanner = null) }
        wv.reload()
        true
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
        direction: String?
    ): BrowserActionResult = opMutex.withLock {
        val cleanAction = action.lowercase().trim()
        _state.update { it.copy(isAgentActive = true, lastAgentAction = "Browser $cleanAction ${ref ?: selector ?: direction.orEmpty()}".trim()) }
        try {
            if (cleanAction == "back" || cleanAction == "forward" || cleanAction == "reload") {
                val moved = when (cleanAction) {
                    "back" -> goBack()
                    "forward" -> goForward()
                    else -> reload()
                }
                delay(400)
                val info = withContext(Dispatchers.Main) {
                    Pair(webView?.url.orEmpty(), webView?.title.orEmpty())
                }
                return@withLock BrowserActionResult(
                    success = moved,
                    finalUrl = info.first,
                    title = info.second,
                    actionSummary = if (moved) "Executed $cleanAction" else "Cannot $cleanAction right now",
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

            // Wait briefly for SPA state updates or triggered route navigation
            delay(350)
            activeLoadDeferred?.let { deferred ->
                withTimeoutOrNull(4_000) { deferred.await() }
            }

            parseActResponse(rawResult)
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
                BrowserSessionState(sandboxMode = current.sandboxMode)
            }
            true
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebViewMain(): WebView {
        webView?.let { return it }
        val wv = WebView(context).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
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

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val targetUrl = request?.url?.toString() ?: return null
                    if (!BrowserSecurityPolicy.isSubresourceAllowed(targetUrl, _state.value.sandboxMode)) {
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
            }
        }
        webView = wv
        return wv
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
        val elements = obj["elements"]?.jsonArray?.mapNotNull { item ->
            val el = item.jsonObject
            val ref = el["ref"]?.jsonPrimitive?.content ?: return@mapNotNull null
            BrowserDomElement(
                ref = ref,
                tag = el["tag"]?.jsonPrimitive?.content.orEmpty(),
                type = el["type"]?.jsonPrimitive?.content.orEmpty(),
                label = el["label"]?.jsonPrimitive?.content.orEmpty(),
                value = el["value"]?.jsonPrimitive?.content.orEmpty(),
                href = el["href"]?.jsonPrimitive?.content.orEmpty(),
                disabled = el["disabled"]?.jsonPrimitive?.booleanOrNull == true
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
            consoleErrors = recentErrors()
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
        private const val DEFAULT_VIEWPORT_WIDTH_PX = 1080
        private const val DEFAULT_VIEWPORT_HEIGHT_PX = 1920
        private const val MAX_SCREENSHOT_DIMENSION_PX = 1024
        private val jsonParser = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    }
}
