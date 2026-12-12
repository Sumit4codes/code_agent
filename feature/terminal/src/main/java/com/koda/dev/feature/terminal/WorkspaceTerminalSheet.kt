package com.koda.dev.feature.terminal

import android.content.Context
import android.graphics.Typeface
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import com.koda.dev.core.ui.material.expressiveClickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.termux.view.TerminalView

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WorkspaceTerminalSheet(
    projectId: String? = null,
    projectName: String? = null,
    initialCommand: String? = null,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TerminalViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var terminalViewInstance by remember { mutableStateOf<TerminalView?>(null) }
    var showFontSizeDialog by remember { mutableStateOf(false) }
    var isFullScreen by remember { mutableStateOf(false) }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    val isKeyboardOpen = WindowInsets.isImeVisible

    val keyboardController = LocalSoftwareKeyboardController.current

    // Back handler: if keyboard is open, close keyboard first; otherwise dismiss the sheet
    BackHandler {
        if (isKeyboardOpen) {
            keyboardController?.hide()
        } else {
            onDismiss()
        }
    }

    LaunchedEffect(projectId) {
        if (!projectId.isNullOrBlank()) {
            viewModel.openProject(projectId)
        }
    }

    LaunchedEffect(initialCommand) {
        if (!initialCommand.isNullOrBlank()) {
            // Give session brief moment to bind if just opening, then execute
            kotlinx.coroutines.delay(200)
            viewModel.sendCommandToSession(initialCommand)
        }
    }

    // Drag down to dismiss on handle / header
    var dragAccumulator by remember { mutableFloatStateOf(0f) }
    val draggableState = rememberDraggableState { delta ->
        dragAccumulator += delta
        if (dragAccumulator > 120f) {
            onDismiss()
        }
    }

    val isExpanded = isFullScreen || isKeyboardOpen
    val sheetHeightFraction = if (isExpanded) 1.0f else 0.58f

    Box(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        contentAlignment = Alignment.BottomCenter
    ) {
        // Scrim above sheet when in half-height mode and keyboard is closed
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

        // Terminal Material 3 Sheet Panel
        val sheetShape = if (isExpanded) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(sheetHeightFraction),
            shape = sheetShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = if (isExpanded) 0.dp else 6.dp,
            shadowElevation = if (isExpanded) 0.dp else 12.dp,
            border = if (isExpanded) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (isExpanded) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)) else Modifier)
                    .then(if (!isKeyboardOpen) Modifier.navigationBarsPadding() else Modifier)
            ) {
                // Drag Handle (clickable to toggle half/full height, draggable to dismiss)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .draggable(
                            state = draggableState,
                            orientation = Orientation.Vertical,
                            onDragStopped = { dragAccumulator = 0f }
                        )
                        .padding(top = 10.dp, bottom = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f), CircleShape)
                    )
                }

                // Terminal Sheet Header
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                    // Left: Title + Environment Status Chip + Path
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Terminal",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color(0xFFF0F6FC)
                            )

                            // Environment status badge (only shown during bootstrap or Alpine fallback)
                            val isAlpine = !uiState.isUbuntuReady && uiState.isAlpineReady
                            if (uiState.isBootstrapping || isAlpine) {
                                val isInstalling = uiState.isBootstrapping
                                val chipBg = if (isInstalling) Color(0xFF2E170C) else Color(0xFF152A1E)
                                val chipBorder = if (isInstalling) Color(0xFFE95420).copy(alpha = 0.45f) else Color(0xFF2EA043).copy(alpha = 0.45f)
                                val chipLabel = if (isInstalling) "Installing..." else "Alpine"

                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = chipBg,
                                    border = BorderStroke(1.dp, chipBorder),
                                    modifier = Modifier.height(18.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(5.dp)
                                                .background(
                                                    color = if (isInstalling) Color(0xFFE95420) else Color(0xFF3FB950),
                                                    shape = RoundedCornerShape(2.5.dp)
                                                )
                                        )
                                        Text(
                                            text = chipLabel,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isInstalling) Color(0xFFFF8A50) else Color(0xFF56D364)
                                        )
                                    }
                                }
                            }
                        }

                        // Subtitle: CWD or Project Name
                        val displayPath = when {
                            uiState.workingDirectory.isNotBlank() && uiState.workingDirectory != "/" -> uiState.workingDirectory
                            !projectName.isNullOrBlank() -> projectName
                            else -> uiState.projectName
                        }
                        Text(
                            text = displayPath,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF8B949E),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Right: Streamlined Actions (Keyboard, More Menu, Close)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalIconButton(
                            onClick = {
                                if (isKeyboardOpen) {
                                    keyboardController?.hide()
                                } else {
                                    val view = terminalViewInstance
                                    if (view != null) {
                                        view.isFocusable = true
                                        view.isFocusableInTouchMode = true
                                        view.requestFocus()
                                    }
                                    keyboardController?.show()
                                }
                            },
                            modifier = Modifier.size(34.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = if (isKeyboardOpen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = if (isKeyboardOpen) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Keyboard,
                                contentDescription = "Toggle Keyboard",
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        Box {
                            FilledTonalIconButton(
                                onClick = { moreMenuExpanded = true },
                                modifier = Modifier.size(34.dp),
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = if (moreMenuExpanded) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = if (moreMenuExpanded) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "Terminal options",
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                            DropdownMenu(
                                expanded = moreMenuExpanded,
                                onDismissRequest = { moreMenuExpanded = false },
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                DropdownMenuItem(
                                    text = { Text(if (isFullScreen) "Half Screen" else "Fullscreen") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (isFullScreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        isFullScreen = !isFullScreen
                                    }
                                )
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

                        FilledTonalIconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(34.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close Terminal",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), thickness = 0.5.dp)

                // Optional banner when Linux environment is not ready
                if (!uiState.isUbuntuReady && !uiState.isAlpineReady && !uiState.isRunning && !uiState.isBootstrapping) {
                    Surface(
                        color = Color(0xFF1E1712),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Ubuntu environment setup required",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFE95420),
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = { viewModel.installUbuntuEnvironment() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFFE95420),
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.height(26.dp)
                            ) {
                                Text("Setup", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // Active Ubuntu bootstrap progress banner
                if (uiState.isBootstrapping) {
                    Surface(
                        color = Color(0xFF1E1712),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Bootstrapping Ubuntu 24.04...",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = Color(0xFFE95420)
                                )
                                if (uiState.bootstrapProgress >= 0f) {
                                    Text(
                                        text = "${(uiState.bootstrapProgress * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFE95420)
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { if (uiState.bootstrapProgress >= 0f) uiState.bootstrapProgress else 0f },
                                modifier = Modifier.fillMaxWidth().height(3.dp),
                                color = Color(0xFFE95420),
                                trackColor = Color(0xFF3B1F0E)
                            )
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
                        }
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
                            android.util.Log.e("WorkspaceTerminalSheet", "Error updating TerminalView session", e)
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )

                // Quick Accessory Key Bar
                AccessoryKeyboardBar(
                    onKeyPress = {
                        viewModel.sendAccessoryKey(it)
                        terminalViewInstance?.requestFocus()
                    },
                    isControlActive = viewModel.viewClient.isControlKeyPressed
                )
            }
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
