package com.koda.dev.feature.terminal

import android.content.Context
import android.graphics.Typeface
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.*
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koda.dev.core.common.compactStoragePath
import com.koda.dev.core.common.middleEllipsizedPath
import com.koda.dev.core.model.LmkRisk
import com.koda.dev.core.ui.material.LocalFloatingNavBarClearance
import com.koda.dev.core.ui.material.FloatingSurface
import com.koda.dev.core.ui.material.expressiveClickable
import com.koda.dev.core.ui.components.DeviceHealthSheet
import com.koda.dev.core.ui.theme.KodaDevTheme
import com.termux.view.TerminalView

/** Formats a working directory path for the narrow terminal top bar so the trailing folder stays visible. */
internal fun formatTerminalDisplayPath(path: String, maxChars: Int = 16): String =
    middleEllipsizedPath(compactStoragePath(path), maxChars)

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
    var showHealthSheet by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var terminalViewInstance by remember { mutableStateOf<TerminalView?>(null) }
    var showFontSizeDialog by rememberSaveable { mutableStateOf(false) }
    var moreMenuExpanded by rememberSaveable { mutableStateOf(false) }
    val keyboardController = LocalSoftwareKeyboardController.current
    val isKeyboardOpen = WindowInsets.isImeVisible

    // Back press hides the keyboard first; only navigates away when it's closed
    BackHandler(enabled = isKeyboardOpen) {
        keyboardController?.hide()
    }

    val floatingNavClearance = LocalFloatingNavBarClearance.current

    LaunchedEffect(projectId) {
        if (!projectId.isNullOrBlank()) {
            viewModel.openProject(projectId)
        }
    }

    LaunchedEffect(Unit) {
        keyboardController?.hide()
    }

    Scaffold(
        containerColor = TerminalBg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
        // Floating Material 3 Top Bar
        val topBarShape = MaterialTheme.shapes.extraLarge
        FloatingSurface(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 14.dp, vertical = 6.dp),
            shape = topBarShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 6.dp,
            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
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
                                    shape = MaterialTheme.shapes.small,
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
                            val formattedPath = remember(displayPath) { formatTerminalDisplayPath(displayPath) }
                            Text(
                                text = formattedPath,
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
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(CircleShape)
                                    .expressiveClickable { showHealthSheet = true }
                                    .semantics(mergeDescendants = true) {
                                        role = Role.Button
                                        contentDescription = "Device health, RAM ${metrics.ramFreePercent ?: "—"}% free. Open details"
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = chipBg,
                                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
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
                            modifier = Modifier.size(48.dp),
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
                                modifier = Modifier.size(48.dp),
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
                                shape = MaterialTheme.shapes.medium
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
        },
        bottomBar = {
        // Floating Material 3 Accessory Dock
        val bottomDockShape = MaterialTheme.shapes.large
        FloatingSurface(
            shape = bottomDockShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            shadowElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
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
    ) { scaffoldPadding ->
        // Terminal Content Canvas
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        ) {

            // Optional banner when Linux environment is not yet installed
            if (!uiState.isUbuntuReady && !uiState.isAlpineReady && !uiState.isRunning && !uiState.isBootstrapping) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .widthIn(max = 840.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    shape = MaterialTheme.shapes.medium,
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
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.height(48.dp)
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
                        .align(Alignment.CenterHorizontally)
                        .widthIn(max = 840.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    shape = MaterialTheme.shapes.medium,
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
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .widthIn(max = 840.dp)
                        .padding(horizontal = 14.dp, vertical = 2.dp)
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
                        setBackgroundColor(android.graphics.Color.parseColor("#000000"))
                        viewModel.registerTerminalView(this)
                        terminalViewInstance = this
                        setOnTouchListener(createTerminalTapListener(ctx))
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
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .clip(MaterialTheme.shapes.extraSmall)
            )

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
    val showCloseButton = sessions.size > 1
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(sessions, key = { it.id }) { tab ->
                val isSelected = tab.id == activeSessionId
                val tabShape = CircleShape

                Surface(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(tabShape)
                        .semantics { selected = isSelected }
                        .expressiveClickable { onTabClick(tab.id) },
                    shape = tabShape,
                    color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        width = 0.75.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(
                            start = 10.dp,
                            end = if (showCloseButton) 4.dp else 10.dp
                        ),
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

                        if (showCloseButton) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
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
            }

            item {
                FilledTonalIconButton(
                    onClick = onAddSession,
                    modifier = Modifier.size(34.dp),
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
}

@Preview(name = "Session tab bar", showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun TerminalSessionTabBarPreview() {
    KodaDevTheme {
        TerminalSessionTabBar(
            sessions = listOf(
                TerminalSessionTab(id = "1", title = "bash", isRunning = true),
                TerminalSessionTab(id = "2", title = "vim", isRunning = false)
            ),
            activeSessionId = "1",
            onTabClick = {},
            onCloseClick = {},
            onAddSession = {}
        )
    }
}
