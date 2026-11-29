package com.koda.dev.feature.terminal

import android.content.Intent
import android.net.Uri
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TabletMac
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koda.dev.core.terminal.DevServerUrlDetector
import com.koda.dev.core.terminal.browser.BrowserConsoleEntry
import com.koda.dev.core.terminal.browser.BrowserConsoleLevel
import com.koda.dev.core.terminal.browser.BrowserSandboxMode
import com.koda.dev.core.terminal.browser.BrowserUserAgentMode
import com.koda.dev.core.ui.glass.GlassDesign
import com.koda.dev.core.ui.glass.springPressClickable

enum class PreviewViewportMode(val label: String, val maxWidthDp: Dp?) {
    FULL("Full", null),
    PHONE("Phone", 390.dp),
    TABLET("Tablet", 768.dp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebPreviewSheet(
    initialUrl: String? = null,
    projectId: String? = null,
    entryRelativePath: String? = null,
    onDismiss: () -> Unit,
    onSendLogsToChat: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: WebPreviewViewModel = hiltViewModel()
) {
    val targets by viewModel.availableTargets.collectAsStateWithLifecycle()
    val staticState by viewModel.staticPreviewState.collectAsStateWithLifecycle()
    val browserState by viewModel.browserState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val isKeyboardOpen = WindowInsets.isImeVisible

    var isFullScreen by remember { mutableStateOf(false) }
    var viewportMode by remember { mutableStateOf(PreviewViewportMode.FULL) }
    var showConsoleDrawer by remember { mutableStateOf(false) }
    var errorsOnlyFilter by remember { mutableStateOf(false) }

    val activeUrl = browserState.currentUrl
    var urlInput by remember { mutableStateOf(initialUrl.orEmpty().ifBlank { activeUrl }) }
    var appliedInitialUrl by remember { mutableStateOf<String?>(null) }
    var webViewHost by remember { mutableStateOf<FrameLayout?>(null) }

    LaunchedEffect(browserState.currentUrl) {
        if (browserState.currentUrl.isNotBlank()) {
            urlInput = browserState.currentUrl
        }
    }

    // Resolve initial target:
    // 1. Explicit initialUrl (navigate immediately once per distinct initialUrl)
    // 2. Existing live shared browser session (keep whatever agent or user already has open)
    // 3. Running dev server / embedded static preview fallback
    LaunchedEffect(initialUrl, projectId, entryRelativePath, targets) {
        if (!initialUrl.isNullOrBlank()) {
            if (appliedInitialUrl != initialUrl) {
                appliedInitialUrl = initialUrl
                viewModel.navigate(initialUrl)
            }
        } else if (browserState.currentUrl.isBlank() && !browserState.isLoading) {
            val runningTaskTarget = targets.firstOrNull { !it.isStatic }?.url
            val preferred = if (runningTaskTarget != null) {
                val cleanEntry = entryRelativePath?.trim()?.removePrefix("./")?.removePrefix("/")
                if (!cleanEntry.isNullOrBlank() && runningTaskTarget.endsWith("/")) {
                    runningTaskTarget + cleanEntry
                } else {
                    runningTaskTarget
                }
            } else {
                targets.firstOrNull()?.url
                    ?: if (!projectId.isNullOrBlank()) {
                        viewModel.ensureStaticPreview(projectId, entryRelativePath)
                    } else null
            }
            if (!preferred.isNullOrBlank()) {
                viewModel.navigate(preferred)
            }
        }
    }

    fun navigateToUrl(raw: String) {
        focusManager.clearFocus()
        keyboardController?.hide()
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        urlInput = trimmed
        viewModel.clearErrorBanner()
        viewModel.navigate(trimmed)
    }

    BackHandler {
        when {
            isKeyboardOpen -> keyboardController?.hide()
            browserState.canGoBack -> viewModel.goBack()
            else -> onDismiss()
        }
    }

    // Detach shared WebView when sheet closes WITHOUT destroying it so autonomous agent work persists offscreen.
    DisposableEffect(webViewHost) {
        val host = webViewHost
        onDispose {
            if (host != null) {
                viewModel.detachWebView(host)
            }
        }
    }

    var dragAccumulator by remember { mutableFloatStateOf(0f) }
    val draggableState = rememberDraggableState { delta ->
        dragAccumulator += delta
        if (dragAccumulator > 120f) {
            onDismiss()
        }
    }

    val isExpanded = isFullScreen || isKeyboardOpen
    val sheetHeightFraction = if (isExpanded) 1.0f else 0.78f
    val sheetShape = if (isExpanded) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

    val consoleLogs = browserState.consoleLogs
    val errorCount = consoleLogs.count { it.level == BrowserConsoleLevel.ERROR }
    val isInternetEnabled = browserState.sandboxMode == BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK

    val urlBadgeLabel = remember(activeUrl) {
        if (activeUrl.isBlank()) {
            ""
        } else if (DevServerUrlDetector.isLoopbackHttpUrl(activeUrl)) {
            DevServerUrlDetector.formatPortLabel(activeUrl)
        } else {
            runCatching { Uri.parse(activeUrl).host }.getOrNull() ?: "https"
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        contentAlignment = Alignment.BottomCenter
    ) {
        if (!isExpanded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(sheetHeightFraction)
                .shadow(
                    elevation = if (isExpanded) 0.dp else 24.dp,
                    shape = sheetShape,
                    ambientColor = Color(0x40000000),
                    spotColor = Color(0x800F172A)
                )
                .clip(sheetShape)
                .background(GlassDesign.liquidGlassBackground())
                .border(
                    width = if (isExpanded) 0.dp else 1.dp,
                    brush = GlassDesign.liquidGlassBorder(topSpecularAlpha = 0.70f, dispersionAlpha = 0.35f),
                    shape = sheetShape
                )
        ) {
            if (!isExpanded) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .background(GlassDesign.internalGlassSheen())
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (isExpanded) Modifier.statusBarsPadding() else Modifier)
                    .then(if (!isKeyboardOpen) Modifier.navigationBarsPadding() else Modifier)
            ) {
                // Drag Handle
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .draggable(
                            state = draggableState,
                            orientation = Orientation.Vertical,
                            onDragStopped = { dragAccumulator = 0f }
                        )
                        .padding(top = 8.dp, bottom = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .background(Color(0xFF8B949E).copy(alpha = 0.6f), CircleShape)
                    )
                }

                // Header Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(GlassDesign.microGlassBackground(topAlpha = 0.20f, bottomAlpha = 0.08f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(GlassDesign.microGlassBackground(topAlpha = 0.22f, bottomAlpha = 0.08f))
                                .border(0.75.dp, GlassDesign.microGlassBorder(topAlpha = 0.40f, bottomAlpha = 0.12f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (browserState.isAgentActive) Icons.Default.SmartToy else Icons.Default.Public,
                                contentDescription = null,
                                tint = if (browserState.isAgentActive) Color(0xFF58A6FF) else Color(0xFF3FB950),
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        Text(
                            text = if (browserState.isAgentActive) "Agent Browser" else "Web Preview",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color(0xFFF0F6FC),
                            maxLines = 1
                        )

                        if (urlBadgeLabel.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF152A1E),
                                border = BorderStroke(1.dp, Color(0xFF2EA043).copy(alpha = 0.45f)),
                                modifier = Modifier.height(18.dp)
                            ) {
                                Text(
                                    text = urlBadgeLabel,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFF56D364),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Sandbox Mode Toggle (Internet + Local vs Local Only)
                        PreviewIconPill(
                            icon = if (isInternetEnabled) Icons.Default.Public else Icons.Default.Lock,
                            label = if (isInternetEnabled) "Internet" else "Local",
                            tint = if (isInternetEnabled) Color(0xFF56D364) else Color(0xFFD29922),
                            highlighted = isInternetEnabled,
                            onClick = {
                                val nextMode = if (isInternetEnabled) {
                                    BrowserSandboxMode.LOOPBACK_ONLY
                                } else {
                                    BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK
                                }
                                viewModel.setSandboxMode(nextMode)
                            }
                        )

                        // Mobile / Desktop User-Agent Toggle
                        val isDesktopUa = browserState.userAgentMode == BrowserUserAgentMode.DESKTOP
                        PreviewIconPill(
                            icon = if (isDesktopUa) Icons.Default.DesktopWindows else Icons.Default.Smartphone,
                            label = if (isDesktopUa) "UA:Desk" else "UA:Mob",
                            tint = if (isDesktopUa) Color(0xFFD2A8FF) else Color(0xFF8B949E),
                            highlighted = isDesktopUa,
                            onClick = {
                                val nextUa = if (isDesktopUa) {
                                    BrowserUserAgentMode.MOBILE_CLEAN
                                } else {
                                    BrowserUserAgentMode.DESKTOP
                                }
                                viewModel.setUserAgentMode(nextUa)
                            }
                        )

                        // Viewport Mode Pill Cycle
                        PreviewIconPill(
                            icon = when (viewportMode) {
                                PreviewViewportMode.FULL -> Icons.Default.DesktopWindows
                                PreviewViewportMode.PHONE -> Icons.Default.Smartphone
                                PreviewViewportMode.TABLET -> Icons.Default.TabletMac
                            },
                            label = viewportMode.label,
                            tint = Color(0xFF79C0FF),
                            onClick = {
                                val all = PreviewViewportMode.entries
                                viewportMode = all[(viewportMode.ordinal + 1) % all.size]
                            }
                        )

                        // Console Drawer Toggle
                        PreviewIconPill(
                            icon = Icons.Default.BugReport,
                            label = if (errorCount > 0) "$errorCount" else "Logs",
                            tint = if (errorCount > 0) Color(0xFFFF7B72) else Color(0xFFC9D1D9),
                            highlighted = showConsoleDrawer,
                            onClick = { showConsoleDrawer = !showConsoleDrawer }
                        )

                        // Reset Sandbox (wipes isolated cookies/storage/history)
                        PreviewRoundIconButton(
                            icon = Icons.Default.RestartAlt,
                            contentDescription = "Reset Sandbox",
                            onClick = {
                                urlInput = ""
                                viewModel.resetSandbox()
                            }
                        )

                        PreviewRoundIconButton(
                            icon = if (isFullScreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            contentDescription = if (isFullScreen) "Exit Fullscreen" else "Fullscreen",
                            onClick = { isFullScreen = !isFullScreen }
                        )

                        PreviewRoundIconButton(
                            icon = Icons.Default.Close,
                            contentDescription = "Close Preview",
                            onClick = onDismiss
                        )
                    }
                }

                // Live Autonomous Agent Banner
                AnimatedVisibility(visible = browserState.isAgentActive) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF132238))
                            .border(0.5.dp, Color(0xFF58A6FF).copy(alpha = 0.4f))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF58A6FF))
                        )
                        Text(
                            text = browserState.lastAgentAction ?: "Agent controlling sandboxed browser...",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF79C0FF),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Active Server Switcher Chips (Static + Background Tasks)
                if (targets.isNotEmpty() || staticState != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        targets.forEach { target ->
                            val selected = activeUrl == target.url
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) Color(0x2858A6FF) else Color(0x16FFFFFF),
                                border = BorderStroke(
                                    0.75.dp,
                                    if (selected) Color(0xFF58A6FF) else Color(0x33FFFFFF)
                                ),
                                modifier = Modifier.springPressClickable { navigateToUrl(target.url) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        text = target.label,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = if (selected) Color(0xFF79C0FF) else Color(0xFFC9D1D9)
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Stop,
                                        contentDescription = "Stop ${target.label}",
                                        tint = Color(0xFFFF7B72),
                                        modifier = Modifier
                                            .size(13.dp)
                                            .clickable {
                                                viewModel.stopTarget(target)
                                            }
                                    )
                                }
                            }
                        }

                        if (staticState != null) {
                            val spaOn = staticState?.spaFallback == true
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (spaOn) Color(0x223FB950) else Color(0x14FFFFFF),
                                border = BorderStroke(
                                    0.75.dp,
                                    if (spaOn) Color(0xFF3FB950) else Color(0x28FFFFFF)
                                ),
                                modifier = Modifier.springPressClickable {
                                    viewModel.setSpaFallback(!spaOn)
                                    viewModel.reload()
                                }
                            ) {
                                Text(
                                    text = if (spaOn) "SPA: ON" else "SPA: OFF",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = if (spaOn) Color(0xFF56D364) else Color(0xFF8B949E),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                // Navigation & Address Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PreviewRoundIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        enabled = browserState.canGoBack,
                        onClick = { viewModel.goBack() }
                    )
                    PreviewRoundIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "Forward",
                        enabled = browserState.canGoForward,
                        onClick = { viewModel.goForward() }
                    )
                    PreviewRoundIconButton(
                        icon = Icons.Default.Refresh,
                        contentDescription = "Reload",
                        onClick = {
                            viewModel.clearErrorBanner()
                            if (activeUrl.isNotBlank()) {
                                viewModel.reload()
                            } else if (urlInput.isNotBlank()) {
                                navigateToUrl(urlInput)
                            }
                        }
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0D1117))
                            .border(0.75.dp, Color(0xFF30363D), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        BasicTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = Color(0xFFF0F6FC),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            ),
                            cursorBrush = SolidColor(Color(0xFF58A6FF)),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { navigateToUrl(urlInput) }),
                            modifier = Modifier.fillMaxWidth()
                        ) { innerTextField ->
                            if (urlInput.isEmpty()) {
                                Text(
                                    text = if (isInternetEnabled) {
                                        "https://example.com or http://127.0.0.1:5173/"
                                    } else {
                                        "http://127.0.0.1:5173/"
                                    },
                                    color = Color(0xFF6E7681),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            innerTextField()
                        }
                    }

                    PreviewRoundIconButton(
                        icon = Icons.Default.OpenInBrowser,
                        contentDescription = "Open in External Browser",
                        enabled = activeUrl.startsWith("http://") || activeUrl.startsWith("https://"),
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(activeUrl)))
                            }
                        }
                    )
                }

                if (browserState.isLoading) {
                    LinearProgressIndicator(
                        progress = { (browserState.progress.coerceIn(5, 100)) / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = Color(0xFF58A6FF),
                        trackColor = Color(0xFF161B22)
                    )
                } else {
                    HorizontalDivider(color = Color(0xFF30363D), thickness = 0.5.dp)
                }

                // Shared Sandboxed WebView Viewport (respecting Mobile / Tablet / Full presets)
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color(0xFF090D12)),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val constrainedWidth = viewportMode.maxWidthDp?.let { targetWidth ->
                        minOf(targetWidth, maxWidth)
                    }

                    val viewportModifier = if (constrainedWidth != null) {
                        Modifier
                            .width(constrainedWidth)
                            .fillMaxHeight()
                            .border(1.dp, Color(0xFF30363D))
                    } else {
                        Modifier.fillMaxSize()
                    }

                    Box(
                        modifier = viewportModifier.onGloballyPositioned { coords ->
                            viewModel.setViewportSizePx(coords.size.width, coords.size.height)
                        }
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                FrameLayout(ctx).also { frame ->
                                    webViewHost = frame
                                    viewModel.attachWebView(frame)
                                }
                            },
                            update = { frame ->
                                if (webViewHost !== frame) {
                                    webViewHost = frame
                                }
                            }
                        )

                        if (activeUrl.isBlank() && !browserState.isLoading && !browserState.isAgentActive) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0xFF090D12))
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "Sandboxed Agent Browser",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color(0xFFF0F6FC)
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = if (isInternetEnabled) {
                                        "Enter any https:// URL or localhost server above, or ask the agent to browse, click, type, or inspect visually."
                                    } else {
                                        "Local Only mode: enter a localhost URL above, run a dev server in Terminal/Chat, or open a static HTML project."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF8B949E)
                                )
                            }
                        }

                        browserState.errorBanner?.let { err ->
                            Surface(
                                color = Color(0xE6161B22),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0xFFF85149).copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(12.dp)
                                    .fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = err,
                                        color = Color(0xFFFF7B72),
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "Dismiss",
                                        color = Color(0xFF8B949E),
                                        fontSize = 12.sp,
                                        modifier = Modifier
                                            .padding(start = 10.dp)
                                            .clickable { viewModel.clearErrorBanner() }
                                    )
                                    if (activeUrl.isNotBlank()) {
                                        Text(
                                            text = "Retry",
                                            color = Color(0xFF58A6FF),
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.sp,
                                            modifier = Modifier
                                                .padding(start = 12.dp)
                                                .clickable {
                                                    viewModel.clearErrorBanner()
                                                    viewModel.reload()
                                                }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Collapsible JS Console & Network Error Drawer
                AnimatedVisibility(visible = showConsoleDrawer) {
                    val displayedLogs = if (errorsOnlyFilter) {
                        consoleLogs.filter { it.level == BrowserConsoleLevel.ERROR }
                    } else {
                        consoleLogs
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 220.dp)
                            .background(Color(0xFF0D1117))
                            .border(0.5.dp, Color(0xFF30363D))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF161B22))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Console (${displayedLogs.size})",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFF0F6FC)
                                )
                                FilterChipText(
                                    text = "All",
                                    selected = !errorsOnlyFilter,
                                    onClick = { errorsOnlyFilter = false }
                                )
                                FilterChipText(
                                    text = "Errors ($errorCount)",
                                    selected = errorsOnlyFilter,
                                    onClick = { errorsOnlyFilter = true }
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (onSendLogsToChat != null && consoleLogs.isNotEmpty()) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = Color(0x2258A6FF),
                                        border = BorderStroke(0.75.dp, Color(0xFF58A6FF).copy(alpha = 0.5f)),
                                        modifier = Modifier.springPressClickable {
                                            val formatted = buildConsoleReport(activeUrl, consoleLogs)
                                            onSendLogsToChat(formatted)
                                            onDismiss()
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.Send,
                                                contentDescription = "Send Errors to Chat",
                                                tint = Color(0xFF79C0FF),
                                                modifier = Modifier.size(11.dp)
                                            )
                                            Text(
                                                text = "Send to Chat",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = Color(0xFF79C0FF)
                                            )
                                        }
                                    }
                                }

                                PreviewRoundIconButton(
                                    icon = Icons.Default.ContentCopy,
                                    contentDescription = "Copy Console Logs",
                                    enabled = consoleLogs.isNotEmpty(),
                                    onClick = {
                                        clipboardManager.setText(
                                            AnnotatedString(buildConsoleReport(activeUrl, consoleLogs))
                                        )
                                    }
                                )
                                PreviewRoundIconButton(
                                    icon = Icons.Default.DeleteOutline,
                                    contentDescription = "Clear Console",
                                    enabled = consoleLogs.isNotEmpty(),
                                    onClick = { viewModel.clearConsoleLogs() }
                                )
                            }
                        }

                        if (displayedLogs.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "No console messages yet",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = Color(0xFF6E7681)
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(displayedLogs, key = { it.id }) { entry ->
                                    val color = when (entry.level) {
                                        BrowserConsoleLevel.ERROR -> Color(0xFFFF7B72)
                                        BrowserConsoleLevel.WARNING -> Color(0xFFD29922)
                                        BrowserConsoleLevel.LOG -> Color(0xFFC9D1D9)
                                    }
                                    val src = entry.source
                                    val loc = if (!src.isNullOrBlank() && entry.line > 0) {
                                        " (${src.substringAfterLast('/')}:${entry.line})"
                                    } else ""
                                    Text(
                                        text = "[${entry.level.name}] ${entry.message}$loc",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = color
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewRoundIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(GlassDesign.microGlassBackground(topAlpha = if (enabled) 0.16f else 0.06f, bottomAlpha = 0.05f))
            .border(0.75.dp, GlassDesign.microGlassBorder(topAlpha = if (enabled) 0.32f else 0.14f, bottomAlpha = 0.08f), CircleShape)
            .springPressClickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) Color(0xFFC9D1D9) else Color(0xFF484F58),
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun PreviewIconPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (highlighted) Color(0x2858A6FF) else Color(0x16FFFFFF),
        border = BorderStroke(
            0.75.dp,
            if (highlighted) Color(0xFF58A6FF) else Color(0x30FFFFFF)
        ),
        modifier = Modifier.springPressClickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = label,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = tint
            )
        }
    }
}

@Composable
private fun FilterChipText(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (selected) Color(0x2858A6FF) else Color.Transparent,
        border = BorderStroke(0.75.dp, if (selected) Color(0xFF58A6FF) else Color(0x30FFFFFF)),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            color = if (selected) Color(0xFF79C0FF) else Color(0xFF8B949E),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

private fun buildConsoleReport(url: String, logs: List<BrowserConsoleEntry>): String {
    val interesting = logs.filter { it.level == BrowserConsoleLevel.ERROR || it.level == BrowserConsoleLevel.WARNING }
        .ifEmpty { logs }
        .takeLast(25)
    return buildString {
        appendLine("Web Preview logs for ${url.ifBlank { "(session)" }}:")
        for (entry in interesting) {
            val src = entry.source
            val loc = if (!src.isNullOrBlank() && entry.line > 0) {
                " (${src.substringAfterLast('/')}:${entry.line})"
            } else ""
            appendLine("[${entry.level.name}] ${entry.message}$loc")
        }
    }.trimEnd()
}
