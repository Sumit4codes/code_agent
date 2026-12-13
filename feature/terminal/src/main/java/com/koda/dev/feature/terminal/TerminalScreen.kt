package com.koda.dev.feature.terminal

import android.content.Context
import android.graphics.Typeface
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koda.dev.core.model.LmkRisk
import com.koda.dev.core.ui.material.LocalFloatingNavBarClearance
import com.koda.dev.core.ui.material.FloatingSurface
import com.koda.dev.core.ui.material.expressiveClickable
import com.koda.dev.core.ui.components.DeviceHealthSheet
import com.koda.dev.core.ui.components.deviceMetricsStatusLine
import com.termux.view.TerminalView

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TerminalScreen(
    projectId: String? = null,
    onNavigateBack: (() -> Unit)? = null,
    viewModel: TerminalViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val deviceMetrics by viewModel.deviceMetrics.collectAsStateWithLifecycle()
    val deviceMetricsHistory by viewModel.deviceMetricsHistory.collectAsStateWithLifecycle()
    var showHealthSheet by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var terminalViewInstance by remember { mutableStateOf<TerminalView?>(null) }
    var showFontSizeDialog by remember { mutableStateOf(false) }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    val keyboardController = LocalSoftwareKeyboardController.current
    val isKeyboardOpen = WindowInsets.isImeVisible

    // Floating capsule heights
    var topBarHeightPx by remember { mutableFloatStateOf(0f) }
    var bottomDockHeightPx by remember { mutableFloatStateOf(0f) }

    val floatingNavClearance = LocalFloatingNavBarClearance.current
    val navBarsBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val defaultTopInset = WindowInsets.safeDrawing.only(WindowInsetsSides.Top).asPaddingValues().calculateTopPadding() + 74.dp

    LaunchedEffect(projectId) {
        if (!projectId.isNullOrBlank()) {
            viewModel.openProject(projectId)
        }
    }

    LaunchedEffect(Unit) {
        keyboardController?.hide()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TerminalBg)
    ) {
        // Terminal Content Canvas
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    terminalViewInstance?.requestFocus()
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    terminalViewInstance?.let { imm?.showSoftInput(it, 0) }
                }
        ) {
            // Dynamic top spacing so terminal output clears the floating top bar
            Spacer(
                modifier = Modifier.height(
                    if (topBarHeightPx > 0f) with(LocalDensity.current) { topBarHeightPx.toDp() } + 4.dp else defaultTopInset
                )
            )

            // Optional banner when Linux environment is not yet installed
            if (!uiState.isUbuntuReady && !uiState.isAlpineReady && !uiState.isRunning && !uiState.isBootstrapping) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ubuntu 24.04 LTS (glibc)",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Enable apt for GCC, Python 3, OpenJDK 21, Node.js, Rust, Go, and build tools.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { viewModel.installUbuntuEnvironment() },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Setup Ubuntu", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Active Ubuntu bootstrap progress banner
            if (uiState.isBootstrapping) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Bootstrapping Ubuntu 24.04 LTS...",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (uiState.bootstrapProgress >= 0f) {
                                Text(
                                    text = "${(uiState.bootstrapProgress * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { if (uiState.bootstrapProgress >= 0f) uiState.bootstrapProgress else 0.5f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                        )
                        if (uiState.bootstrapMessage.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = uiState.bootstrapMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Terminal Session Tab Bar
            if (uiState.sessions.isNotEmpty()) {
                TerminalSessionTabBar(
                    sessions = uiState.sessions,
                    activeSessionId = uiState.activeSessionId,
                    onTabClick = { sessionId ->
                        viewModel.switchSession(sessionId)
                        terminalViewInstance?.requestFocus()
                    },
                    onCloseClick = { sessionId ->
                        viewModel.closeSession(sessionId)
                        terminalViewInstance?.requestFocus()
                    },
                    onAddSession = {
                        viewModel.addNewSession()
                        terminalViewInstance?.requestFocus()
                    },
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
                )
            }

            // Real Linux Terminal Emulator Canvas (Termux TerminalView)
            AndroidView(
                factory = { ctx ->
                    TerminalView(ctx, null).apply {
                        isFocusable = true
                        isFocusableInTouchMode = true
                        val density = ctx.resources.displayMetrics.scaledDensity
                        val initialPx = (uiState.fontSizeSp * density).toInt().coerceAtLeast(16)
                        setTextSize(initialPx)
                        tag = initialPx
                        setTypeface(Typeface.MONOSPACE)
                        setBackgroundColor(android.graphics.Color.parseColor("#0D1117"))
                        viewModel.registerTerminalView(this)
                        terminalViewInstance = this
                        setOnTouchListener { v, event ->
                            if (event.action == android.view.MotionEvent.ACTION_UP) {
                                v.isFocusable = true
                                v.isFocusableInTouchMode = true
                                v.requestFocus()
                                val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                imm?.showSoftInput(v, 0)
                            }
                            false
                        }
                    }
                },
                update = { view ->
                    try {
                        val density = view.context.resources.displayMetrics.scaledDensity
                        val targetPx = (uiState.fontSizeSp * density).toInt().coerceAtLeast(16)
                        val currentPx = (view.tag as? Int) ?: -1
                        if (currentPx != targetPx) {
                            view.setTextSize(targetPx)
                            view.tag = targetPx
                        }

                        val session = viewModel.terminalSession
                        if (session != null) {
                            if (view.currentSession != session) {
                                view.attachSession(session)
                            } else if (view.mEmulator == null && view.width > 0 && view.height > 0) {
                                view.updateSize()
                            }
                        }
                    } catch (e: Throwable) {
                        android.util.Log.e("TerminalScreen", "Error updating TerminalView session", e)
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
            )

            // Dynamic bottom spacing so terminal output clears the floating accessory dock and bottom nav bar
            val defaultDockHeight = 46.dp + navBarsBottomInset + when {
                isKeyboardOpen -> 6.dp
                floatingNavClearance > 0.dp -> floatingNavClearance
                else -> 10.dp
            }
            Spacer(
                modifier = Modifier.height(
                    if (bottomDockHeightPx > 0f) {
                        with(LocalDensity.current) { bottomDockHeightPx.toDp() } + 2.dp
                    } else {
                        defaultDockHeight
                    }
                )
            )
        }

        // Floating Material 3 Top Bar
        val topBarShape = RoundedCornerShape(28.dp)
        FloatingSurface(
            shape = topBarShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            shadowElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .onGloballyPositioned { coords ->
                    topBarHeightPx = coords.size.height.toFloat()
                }
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent
                ),
                navigationIcon = {
                    if (onNavigateBack != null) {
                        IconButton(onClick = onNavigateBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                },
                title = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = uiState.projectName.ifBlank { "Terminal" },
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )

                            // Environment status badge (only shown during bootstrap or Alpine fallback)
                            val isAlpine = !uiState.isUbuntuReady && uiState.isAlpineReady
                            if (uiState.isBootstrapping || isAlpine) {
                                val isInstalling = uiState.isBootstrapping
                                val chipDot = if (isInstalling) MaterialTheme.colorScheme.primary else TerminalPrompt
                                val chipLabel = if (isInstalling) "Installing..." else "Alpine"

                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        if (isInstalling) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(8.dp),
                                                strokeWidth = 1.5.dp,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(chipDot)
                                            )
                                        }
                                        Text(
                                            text = chipLabel,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isInstalling) MaterialTheme.colorScheme.primary else TerminalPrompt
                                        )
                                    }
                                }
                            }
                        }

                        val displayPath = when {
                            uiState.projectId != null -> uiState.workingDirectory
                            uiState.workingDirectory.isNotBlank() && uiState.workingDirectory != "/" -> uiState.workingDirectory
                            else -> null
                        }
                        if (displayPath != null) {
                            Text(
                                text = displayPath,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                actions = {
                    Row(
                        modifier = Modifier.padding(end = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        deviceMetrics?.let { metrics ->
                            val (chipBg, chipFg) = when (metrics.lmkRisk) {
                                LmkRisk.HIGH -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
                                LmkRisk.MODERATE -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
                                LmkRisk.LOW -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Surface(
                                modifier = Modifier.expressiveClickable { showHealthSheet = true },
                                shape = RoundedCornerShape(10.dp),
                                color = chipBg,
                                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(chipFg)
                                    )
                                    Text(
                                        text = "RAM ${metrics.ramFreePercent ?: "—"}%",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = chipFg
                                    )
                                }
                            }
                        }

                        FilledTonalIconButton(
                            onClick = {
                                val view = terminalViewInstance
                                if (view != null) {
                                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                    if (isKeyboardOpen) {
                                        imm?.hideSoftInputFromWindow(view.windowToken, 0)
                                    } else {
                                        view.isFocusable = true
                                        view.isFocusableInTouchMode = true
                                        view.requestFocus()
                                        imm?.showSoftInput(view, 0)
                                    }
                                }
                            },
                            modifier = Modifier.size(36.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = if (isKeyboardOpen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = if (isKeyboardOpen) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Keyboard,
                                contentDescription = "Toggle Keyboard",
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        Box {
                            FilledTonalIconButton(
                                onClick = { moreMenuExpanded = true },
                                modifier = Modifier.size(36.dp),
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = if (moreMenuExpanded) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = if (moreMenuExpanded) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "Terminal options",
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            DropdownMenu(
                                expanded = moreMenuExpanded,
                                onDismissRequest = { moreMenuExpanded = false },
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Font Size") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.FormatSize,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        showFontSizeDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Restart Session") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        viewModel.restartSession()
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }

        // Floating Material 3 Accessory Dock
        val bottomDockShape = RoundedCornerShape(20.dp)
        FloatingSurface(
            shape = bottomDockShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            shadowElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .onGloballyPositioned { coords ->
                    bottomDockHeightPx = coords.size.height.toFloat()
                }
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .imePadding()
                .padding(
                    start = 12.dp,
                    end = 12.dp,
                    top = 2.dp,
                    bottom = when {
                        isKeyboardOpen -> 6.dp
                        floatingNavClearance > 0.dp -> floatingNavClearance
                        else -> 10.dp
                    }
                )
        ) {
            Column {
                deviceMetrics?.let { metrics ->
                    Text(
                        text = deviceMetricsStatusLine(metrics),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(top = 6.dp, bottom = 2.dp)
                    )
                }
                AccessoryKeyboardBar(
                    onKeyPress = {
                        viewModel.sendAccessoryKey(it)
                        terminalViewInstance?.requestFocus()
                    },
                    isControlActive = viewModel.viewClient.isControlKeyPressed,
                    modifier = Modifier.background(Color.Transparent)
                )
            }
        }
    }

    if (showHealthSheet) {
        deviceMetrics?.let { metrics ->
            DeviceHealthSheet(
                snapshot = metrics,
                history = deviceMetricsHistory,
                onDismiss = { showHealthSheet = false }
            )
        }
    }

    if (showFontSizeDialog) {
        TerminalFontSizeDialog(
            currentFontSizeSp = uiState.fontSizeSp,
            onFontSizeChange = { viewModel.setFontSize(it) },
            onDismiss = { showFontSizeDialog = false }
        )
    }
}

@Composable
fun TerminalSessionTabBar(
    sessions: List<TerminalSessionTab>,
    activeSessionId: String?,
    onTabClick: (String) -> Unit,
    onCloseClick: (String) -> Unit,
    onAddSession: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .focusProperties { canFocus = false },
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            sessions.forEach { tab ->
                val isSelected = tab.id == activeSessionId
                val tabShape = RoundedCornerShape(10.dp)

                Surface(
                    modifier = Modifier
                        .height(30.dp)
                        .clip(tabShape)
                        .expressiveClickable { onTabClick(tab.id) },
                    shape = tabShape,
                    color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        width = 0.75.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (tab.isRunning) TerminalPrompt else MaterialTheme.colorScheme.onSurfaceVariant)
                        )

                        Text(
                            text = tab.title,
                            color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .expressiveClickable { onCloseClick(tab.id) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close ${tab.title}",
                                tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }

            FilledTonalIconButton(
                onClick = onAddSession,
                modifier = Modifier.size(28.dp),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "New Terminal Session",
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
