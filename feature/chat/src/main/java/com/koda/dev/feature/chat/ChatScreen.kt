package com.koda.dev.feature.chat

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.runtime.CompositionLocalProvider
import com.koda.dev.core.terminal.DevServerUrlDetector
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Terminal
import com.koda.dev.core.ui.skills.SkillManagerDialog
import com.koda.dev.feature.terminal.WebPreviewSheet
import com.koda.dev.feature.terminal.WorkspaceTerminalSheet
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koda.dev.core.model.MessageRole
import com.koda.dev.core.model.PendingChange
import com.koda.dev.core.ui.material.FloatingSurface
import com.koda.dev.core.ui.material.expressiveClickable
import com.koda.dev.core.ui.theme.LocalKodaSemanticColors
import com.koda.dev.feature.chat.components.ActiveTasksStrip
import com.koda.dev.core.model.LmkRisk
import com.koda.dev.core.ui.components.DeviceHealthSheet
import com.koda.dev.feature.chat.components.AskUserSheet
import com.koda.dev.feature.chat.components.ChatInputBar
import com.koda.dev.feature.chat.components.ContextUsageDialog
import com.koda.dev.feature.chat.components.EmptyChatState
import com.koda.dev.feature.chat.components.InChatDiffBottomSheet
import com.koda.dev.feature.chat.components.MessageItem
import com.koda.dev.feature.chat.components.PendingChangesBanner
import com.koda.dev.feature.chat.components.SessionHistorySheet
import com.koda.dev.feature.chat.components.StreamingBubble
import com.koda.dev.feature.chat.components.groupMessagesIntoTurnItems
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    projectId: String = "",
    viewModel: ChatViewModel = hiltViewModel(),
    onReviewDiffs: (() -> Unit)? = null,
    onOpenEditor: (() -> Unit)? = null,
    onNavigateBack: (() -> Unit)? = null,
    onCreateNewQuickChat: ((String) -> Unit)? = null
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pendingQuestion by viewModel.pendingQuestion.collectAsStateWithLifecycle()
    val deviceMetrics by viewModel.deviceMetrics.collectAsStateWithLifecycle()
    val deviceMetricsHistory by viewModel.deviceMetricsHistory.collectAsStateWithLifecycle()
    val sttState by viewModel.sttState.collectAsStateWithLifecycle()
    var showHealthSheet by remember { mutableStateOf(false) }
    val context = LocalContext.current

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    var inputText by remember { mutableStateOf("") }

    val appendTranscript: (String) -> Unit = { spoken ->
        val trimmed = spoken.trim()
        if (trimmed.isNotEmpty()) {
            inputText = if (inputText.isBlank()) trimmed else "${inputText.trimEnd()} $trimmed"
        }
    }

    val recordAudioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startVoiceInput(onFinalText = appendTranscript)
        }
    }

    val attachFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.attachUris(uris)
        }
    }

    val attachImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 5)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.attachUris(uris)
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPermission) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    var showHistorySheet by remember { mutableStateOf(false) }
    var showDiffBottomSheet by remember { mutableStateOf(false) }
    var showTerminalSheet by remember { mutableStateOf(false) }
    var showSkillsSheet by remember { mutableStateOf(false) }
    var showWebPreviewSheet by remember { mutableStateOf(false) }
    var webPreviewInitialUrl by remember { mutableStateOf<String?>(null) }
    var showContextDialog by remember { mutableStateOf(false) }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    var selectedDiffChange by remember { mutableStateOf<PendingChange?>(null) }
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val scaffoldState = rememberTopAppBarState()
    var inputBarHeightPx by remember { mutableFloatStateOf(0f) }
    var topBarHeightPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val defaultTopClearance = WindowInsets.safeDrawing.only(WindowInsetsSides.Top).asPaddingValues().calculateTopPadding() + 74.dp
    val defaultBottomClearance = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 92.dp
    val topClearance = if (topBarHeightPx > 0f) with(density) { topBarHeightPx.toDp() } + 4.dp else defaultTopClearance
    val bottomClearance = if (inputBarHeightPx > 0f) with(density) { inputBarHeightPx.toDp() } + 12.dp else defaultBottomClearance

    LaunchedEffect(projectId) {
        if (projectId.isNotBlank() && projectId != "none" && state.projectId != projectId) {
            viewModel.openProjectById(projectId)
        }
    }

    val displayMessages = remember(state.messages) {
        groupMessagesIntoTurnItems(state.messages)
    }

    // Total item count in LazyColumn
    val totalItemsCount = displayMessages.size + if (state.isStreaming) 1 else 0

    // Track whether the user has manually scrolled up away from bottom
    var userScrolledUp by remember { mutableStateOf(false) }

    // When manual scrolling finishes, check whether the user is positioned away from bottom
    LaunchedEffect(listState.isScrollInProgress) {
        if (!listState.isScrollInProgress) {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()
            if (lastVisible != null && totalItemsCount > 0) {
                // If the last item is visible in the viewport, the user is looking at the latest message
                if (lastVisible.index == totalItemsCount - 1) {
                    userScrolledUp = false
                } else if (lastVisible.index < totalItemsCount - 1) {
                    userScrolledUp = true
                }
            }
        }
    }

    // Determine if user has scrolled up away from bottom. Driven directly by
    // canScrollForward (not the manual-scroll tracker above) so the
    // scroll-to-bottom FAB also appears for restored mid-list positions,
    // where no manual scroll ever fires the tracker.
    // Trivial boolean derivation from a fast-changing scroll state: computedStateOf
    // (Compose 1.13+) avoids derivedStateOf's cache-invalidation cost on every tick.
    val isScrolledUp by remember {
        computedStateOf {
            listState.canScrollForward
        }
    }

    // Smoothly scroll when a new message turn is added
    LaunchedEffect(displayMessages.size) {
        if (totalItemsCount > 0 && !userScrolledUp) {
            listState.animateScrollToItem(totalItemsCount - 1)
        }
    }

    // When streaming finishes (state.isStreaming transitions true -> false):
    // Reset userScrolledUp since user was following the run, and keep the view anchored
    // to the latest completed message through the accordion collapse animation.
    LaunchedEffect(state.isStreaming) {
        if (!state.isStreaming && totalItemsCount > 0) {
            userScrolledUp = false
            listState.animateScrollToItem(totalItemsCount - 1)
            // Wait for tool accordion collapse animation (150ms) to settle
            delay(180)
            if (totalItemsCount > 0 && !userScrolledUp) {
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()
                if (lastVisible != null && lastVisible.index == totalItemsCount - 1) {
                    val overflow = (lastVisible.offset + lastVisible.size + listState.layoutInfo.afterContentPadding) - listState.layoutInfo.viewportEndOffset
                    if (overflow > 0) {
                        listState.scrollBy(overflow.toFloat())
                    }
                } else if (lastVisible != null && lastVisible.index < totalItemsCount - 1) {
                    listState.scrollToItem(totalItemsCount - 1)
                }
            }
        }
    }

    // While streaming text or updating active tool, gently keep viewport pinned to bottom without locking scroll mutex
    LaunchedEffect(state.streamingThinking, state.streamingText, state.activeTool?.output) {
        if (state.isStreaming && !userScrolledUp && !listState.isScrollInProgress && totalItemsCount > 0) {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()
            if (lastVisible != null && lastVisible.index == totalItemsCount - 1) {
                val overflow = (lastVisible.offset + lastVisible.size + listState.layoutInfo.afterContentPadding) - listState.layoutInfo.viewportEndOffset
                if (overflow > 0) {
                    listState.scrollBy(overflow.toFloat())
                }
            } else if (lastVisible != null && lastVisible.index < totalItemsCount - 1) {
                listState.scrollToItem(totalItemsCount - 1)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {},
            bottomBar = {}
        ) { padding ->
            Box(
                modifier = Modifier.fillMaxSize()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                ) {
                    // Pending changes banner
                    if (state.pendingChanges.isNotEmpty()) {
                        PendingChangesBanner(
                            changes = state.pendingChanges,
                            onApproveAll = { viewModel.approveAllChanges() },
                            onRejectAll = { viewModel.rejectAllChanges() },
                            onApprove = { viewModel.approveChange(it) },
                            onReject = { viewModel.rejectChange(it) },
                            onRejectWithReason = { change, reason -> viewModel.rejectChange(change, reason) },
                            onRejectAllWithReason = { reason -> viewModel.rejectAllChanges(reason) },
                            onApproveGroup = { group -> viewModel.approveFileChanges(group) },
                            onRejectGroupWithReason = { group, reason -> viewModel.rejectFileChanges(group, reason) },
                            onReviewDiffs = {
                                selectedDiffChange = state.pendingChanges.firstOrNull()
                                showDiffBottomSheet = true
                            },
                            modifier = Modifier
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                                .padding(top = topClearance)
                        )
                    }

                    // Error notification banner
                    if (state.error != null) {
                        ErrorBanner(
                            error = state.error ?: "",
                            onDismiss = { viewModel.clearError() },
                            modifier = Modifier
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                                .padding(top = if (state.pendingChanges.isEmpty()) topClearance else 0.dp)
                        )
                    }

                    // Messages area or Empty State
                    if (displayMessages.isEmpty() && !state.isStreaming) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                                .padding(
                                    top = topClearance + 4.dp,
                                    bottom = bottomClearance
                                )
                        ) {
                            EmptyChatState(
                                hasProject = state.projectUri != null,
                                projectName = state.projectName,
                                modelName = state.model,
                                isQuickChat = com.koda.dev.core.model.QuickChatWorkspace.isQuickChat(state.projectId),
                                onSuggestionClick = { suggestionPrompt ->
                                    viewModel.sendMessage(suggestionPrompt)
                                }
                            )
                        }
                    } else {
                        val layoutDirection = LocalLayoutDirection.current
                        val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
                        val systemUriHandler = LocalUriHandler.current
                        val chatUriHandler = remember(systemUriHandler) {
                            object : UriHandler {
                                override fun openUri(uri: String) {
                                    val loopback = DevServerUrlDetector.normalizeLoopbackUrl(uri)
                                    if (loopback != null) {
                                        webPreviewInitialUrl = loopback
                                        showWebPreviewSheet = true
                                    } else {
                                        systemUriHandler.openUri(uri)
                                    }
                                }
                            }
                        }
                        CompositionLocalProvider(LocalUriHandler provides chatUriHandler) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(
                                start = 16.dp + safeInsets.calculateStartPadding(layoutDirection),
                                end = 16.dp + safeInsets.calculateEndPadding(layoutDirection),
                                top = topClearance + 4.dp,
                                bottom = bottomClearance
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                        items(
                            items = displayMessages,
                            key = { it.message.id },
                            contentType = { it.message.role.name }
                        ) { grouped ->
                            val message = grouped.message
                            val isLastItem = message.id == displayMessages.lastOrNull()?.message?.id
                            val isLive = state.isStreaming && isLastItem

                            MessageItem(
                                message = message,
                                isLive = isLive,
                                timelineEntries = grouped.timelineEntries,
                                pendingChanges = state.pendingChanges,
                                onApproveChange = { viewModel.approveChange(it) },
                                onRejectChange = { viewModel.rejectChange(it) },
                                onRejectWithReason = { change, reason -> viewModel.rejectChange(change, reason) },
                                onOpenFullReview = { change ->
                                    selectedDiffChange = change ?: state.pendingChanges.firstOrNull()
                                    showDiffBottomSheet = true
                                }
                            )
                        }

                        if (state.isStreaming) {
                            item(key = "streaming_bubble", contentType = "streaming") {
                                StreamingBubble(
                                    streamingText = state.streamingText,
                                    streamingThinking = state.streamingThinking,
                                    activeTool = state.activeTool,
                                    modelName = state.model
                                )
                            }
                        }
                    }
                        }
                }
            }

            // Gradient scrims behind the floating chrome: scrolling text fades
            // out approaching the top pill / bottom composer instead of being
            // hard-clipped mid-line at their edges (or peeking above the pill).
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(with(density) { topBarHeightPx.toDp() } + 28.dp)
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0f to MaterialTheme.colorScheme.background,
                                0.65f to MaterialTheme.colorScheme.background,
                                1f to Color.Transparent
                            )
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(with(density) { inputBarHeightPx.toDp() } + 28.dp)
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0f to Color.Transparent,
                                0.35f to MaterialTheme.colorScheme.background,
                                1f to MaterialTheme.colorScheme.background
                            )
                        )
                    )
            )

            // Floating Top Bar (Material 3 Expressive tonal capsule)
            val topBarShape = RoundedCornerShape(24.dp)
            FloatingSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .onSizeChanged { size ->
                        topBarHeightPx = size.height.toFloat()
                    }
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                shape = topBarShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 8.dp
            ) {
                TopAppBar(
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    navigationIcon = {
                        if (onNavigateBack != null) {
                            FilledTonalIconButton(
                                onClick = onNavigateBack,
                                modifier = Modifier.size(48.dp),
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    modifier = Modifier.size(20.dp)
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
                                    // Trivial greeting titles ("hi") carry no information;
                                    // fall back to the generic label until a substantive
                                    // message auto-titles the session (ChatViewModel).
                                    text = state.sessionTitle.takeIf { it.trim().length >= 4 } ?: "New Chat",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (state.isGoalMode) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = MaterialTheme.colorScheme.tertiaryContainer
                                    ) {
                                        Text(
                                            text = if (state.activeStepCount > 0) "GOAL · Step ${state.activeStepCount}" else "GOAL MODE",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                val subtitleText = when {
                                    state.isStreaming && state.isGoalMode -> "Autonomous Goal running…"
                                    state.isStreaming -> "Working…"
                                    else -> state.model
                                }
                                if (state.isStreaming) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(10.dp),
                                        strokeWidth = 1.5.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                } else if (state.projectName.isNotBlank()) {
                                    Icon(
                                        imageVector = Icons.Default.Folder,
                                        contentDescription = null,
                                        modifier = Modifier.size(12.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                if (state.projectName.isNotBlank()) {
                                    Text(
                                        text = state.projectName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (subtitleText.isNotBlank()) {
                                        Text(
                                            text = "·",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                                        )
                                    }
                                }
                                if (subtitleText.isNotBlank()) {
                                    Text(
                                        text = subtitleText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (state.isStreaming) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                                        maxLines = 1,
                                        // Middle-elide long model ids (nvidia/nemotron-…:free)
                                        // so both ends stay visible instead of a blind tail cut.
                                        overflow = TextOverflow.MiddleEllipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        val semanticColors = LocalKodaSemanticColors.current
                        val activePreviewUrl = state.activeBackgroundTasks
                            .firstOrNull { it.detectedUrls.isNotEmpty() }
                            ?.detectedUrls
                            ?.firstOrNull()
                        val browserState = state.browserState
                        val isBrowserLive = browserState.isAgentActive ||
                            browserState.currentUrl.isNotBlank() ||
                            activePreviewUrl != null

                        Row(
                            modifier = Modifier.padding(end = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilledTonalIconButton(
                                onClick = {
                                    if (com.koda.dev.core.model.QuickChatWorkspace.isQuickChat(state.projectId) && onCreateNewQuickChat != null) {
                                        viewModel.createFreshQuickChat(onCreateNewQuickChat)
                                    } else {
                                        viewModel.startNewSession()
                                    }
                                },
                                enabled = !state.isStreaming,
                                modifier = Modifier.size(48.dp),
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "New Chat",
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            Box {
                                FilledTonalIconButton(
                                    onClick = { moreMenuExpanded = true },
                                    modifier = Modifier.size(48.dp),
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = if (moreMenuExpanded || browserState.isAgentActive) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHighest
                                        },
                                        contentColor = if (moreMenuExpanded || browserState.isAgentActive) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.MoreVert,
                                            contentDescription = "Workspace & Chat Menu",
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                if (isBrowserLive) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (browserState.isAgentActive) MaterialTheme.colorScheme.primary else semanticColors.diffAdded
                                            )
                                    )
                                }

                                DropdownMenu(
                                    expanded = moreMenuExpanded,
                                    onDismissRequest = { moreMenuExpanded = false },
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                                ) {
                                    if (state.projectUri != null && onOpenEditor != null) {
                                        DropdownMenuItem(
                                            text = { Text("Code Editor") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.Code,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                moreMenuExpanded = false
                                                onOpenEditor()
                                            }
                                        )
                                    }

                                    if (state.projectUri != null) {
                                        DropdownMenuItem(
                                            text = {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text("Web Preview")
                                                    if (isBrowserLive) {
                                                        Surface(
                                                            shape = RoundedCornerShape(6.dp),
                                                            color = if (browserState.isAgentActive) MaterialTheme.colorScheme.primaryContainer else semanticColors.diffAddedBackground
                                                        ) {
                                                            Text(
                                                                text = if (browserState.isAgentActive) "Agent" else "Live",
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = if (browserState.isAgentActive) MaterialTheme.colorScheme.onPrimaryContainer else semanticColors.diffAdded,
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.Public,
                                                    contentDescription = null,
                                                    tint = when {
                                                        browserState.isAgentActive -> MaterialTheme.colorScheme.primary
                                                        isBrowserLive -> semanticColors.diffAdded
                                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                moreMenuExpanded = false
                                                webPreviewInitialUrl = if (browserState.currentUrl.isBlank()) activePreviewUrl else null
                                                showWebPreviewSheet = true
                                            }
                                        )

                                        DropdownMenuItem(
                                            text = { Text("Project Terminal") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.Terminal,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                moreMenuExpanded = false
                                                showTerminalSheet = true
                                            }
                                        )

                                        DropdownMenuItem(
                                            text = {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text("Workspace Skills")
                                                    if (state.skills.installedSkills.isNotEmpty()) {
                                                        Surface(
                                                            shape = RoundedCornerShape(6.dp),
                                                            color = MaterialTheme.colorScheme.primaryContainer
                                                        ) {
                                                            Text(
                                                                text = "${state.skills.installedSkills.size}",
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.AutoAwesome,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                moreMenuExpanded = false
                                                viewModel.refreshSkills()
                                                showSkillsSheet = true
                                            }
                                        )

                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                            modifier = Modifier.padding(vertical = 4.dp)
                                        )
                                    }

                                    DropdownMenuItem(
                                        text = { Text("Chat History") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.History,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        onClick = {
                                            moreMenuExpanded = false
                                            showHistorySheet = true
                                        }
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent
                    )
                )
            }

            // Floating Input Deck (Material 3 Expressive tonal capsule)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .onSizeChanged { size ->
                        inputBarHeightPx = size.height.toFloat()
                    }
            ) {
                if (state.activeBackgroundTasks.isNotEmpty() || state.browserState.isAgentActive) {
                    ActiveTasksStrip(
                        tasks = state.activeBackgroundTasks,
                        onKillTask = { viewModel.killBackgroundTask(it) },
                        onSendInput = { taskId, input -> viewModel.sendInputToBackgroundTask(taskId, input) },
                        onGetTaskDetails = { taskId -> viewModel.getTaskStatus(taskId) },
                        onOpenPreview = { url ->
                            webPreviewInitialUrl = url
                            showWebPreviewSheet = true
                        },
                        browserActive = state.browserState.isAgentActive,
                        processMemoryByTask = deviceMetrics?.topProcesses
                            ?.mapNotNull { entry -> entry.taskId?.let { it to entry.rssBytes } }
                            ?.toMap() ?: emptyMap(),
                        browserActionLabel = state.browserState.lastAgentAction,
                        onWatchBrowser = {
                            webPreviewInitialUrl = null
                            showWebPreviewSheet = true
                        }
                    )
                }
                ChatInputBar(
                    inputText = inputText,
                    onInputChange = { inputText = it },
                    onSend = {
                        if (inputText.isNotBlank() || state.pendingAttachments.isNotEmpty()) {
                            val textToSend = inputText
                            inputText = ""
                            userScrolledUp = false
                            viewModel.sendMessage(textToSend)
                        }
                    },
                    onCancel = { viewModel.cancelGeneration() },
                    onSteer = {
                        if (inputText.isNotBlank()) {
                            val steerText = inputText
                            inputText = ""
                            userScrolledUp = false
                            viewModel.steerCurrentTask(steerText)
                        }
                    },
                    isStreaming = state.isStreaming,
                    hasProject = state.projectUri != null,
                    projectName = state.projectName,
                    modelName = state.model,
                    availableProviders = state.availableProviders,
                    activeProvider = state.activeProvider,
                    onSelectProvider = { providerId -> viewModel.selectProvider(providerId) },
                    pendingAttachments = state.pendingAttachments,
                    onRemoveAttachment = { viewModel.removePendingAttachment(it) },
                    onAttachFile = {
                        attachFileLauncher.launch(arrayOf("*/*"))
                    },
                    onAttachImage = {
                        attachImageLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    contextUsage = state.contextUsage,
                    onCompact = { viewModel.compactHistory() },
                    onOpenDetails = { showContextDialog = true },
                    ramFreePercent = deviceMetrics?.ramFreePercent,
                    ramRisk = deviceMetrics?.lmkRisk ?: LmkRisk.LOW,
                    onRamClick = { showHealthSheet = true },
                    sttState = sttState,
                    onStartVoice = {
                        val hasAudio = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasAudio) {
                            viewModel.startVoiceInput(onFinalText = appendTranscript)
                        } else {
                            recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onStopVoice = { viewModel.stopVoiceInput() },
                    onCancelVoice = { viewModel.cancelVoiceInput() },
                    onSelectGoal = {
                        val current = inputText.trim()
                        val newText = if (current.startsWith("/goal", ignoreCase = true)) {
                            inputText
                        } else if (current.isBlank()) {
                            "/goal "
                        } else {
                            "/goal $current"
                        }
                        inputText = newText
                    },
                )
            }

            // Scroll to bottom floating button (centered above input bar)
            AnimatedVisibility(
                visible = isScrolledUp,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(bottom = with(LocalDensity.current) { inputBarHeightPx.toDp() } + 10.dp)
            ) {
                SmallFloatingActionButton(
                    onClick = {
                        userScrolledUp = false
                        coroutineScope.launch {
                            if (totalItemsCount > 0) {
                                listState.animateScrollToItem(totalItemsCount - 1)
                            }
                        }
                    },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Scroll to bottom",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }

    if (showHistorySheet) {
        SessionHistorySheet(
            sessions = state.sessions,
            currentSessionId = state.sessionId,
            projectName = state.projectName,
            onDismiss = { showHistorySheet = false },
            onSelectSession = { session ->
                viewModel.switchSession(session.id)
            },
            onNewSession = {
                if (com.koda.dev.core.model.QuickChatWorkspace.isQuickChat(state.projectId) && onCreateNewQuickChat != null) {
                    viewModel.createFreshQuickChat(onCreateNewQuickChat)
                } else {
                    viewModel.startNewSession()
                }
            },
            onRenameSession = { sessionId, newTitle ->
                viewModel.renameSession(sessionId, newTitle)
            },
            onDeleteSession = { sessionId ->
                viewModel.deleteSession(sessionId)
            }
        )
    }

    pendingQuestion?.let { call ->
        AskUserSheet(
            call = call,
            onAnswer = { answer -> viewModel.answerPendingQuestion(call.id, answer) },
            onDismiss = { viewModel.dismissPendingQuestion(call.id) }
        )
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

    if (showDiffBottomSheet && state.pendingChanges.isNotEmpty()) {
        InChatDiffBottomSheet(
            pendingChanges = state.pendingChanges,
            initialSelectedChange = selectedDiffChange,
            onApprove = { viewModel.approveChange(it) },
            onReject = { viewModel.rejectChange(it) },
            onApproveAll = { viewModel.approveAllChanges() },
            onRejectAll = { viewModel.rejectAllChanges() },
            onRejectWithReason = { change, reason -> viewModel.rejectChange(change, reason) },
            onRejectAllWithReason = { reason -> viewModel.rejectAllChanges(reason) },
            onApproveGroup = { group -> viewModel.approveFileChanges(group) },
            onRejectGroupWithReason = { group, reason -> viewModel.rejectFileChanges(group, reason) },
            onDismiss = {
                showDiffBottomSheet = false
                selectedDiffChange = null
            }
        )
    }

    if (showTerminalSheet) {
        val effectiveProjectId = if (state.projectId.isNotBlank()) state.projectId else projectId
        WorkspaceTerminalSheet(
            projectId = effectiveProjectId.ifBlank { null },
            projectName = state.projectName.ifBlank { null },
            onDismiss = { showTerminalSheet = false }
        )
    }

    if (showSkillsSheet) {
        SkillManagerDialog(
            state = state.skills,
            onDismiss = { showSkillsSheet = false },
            onSearchQueryChange = { viewModel.updateSkillSearchQuery(it) },
            onSearchGitHubRepos = { viewModel.searchSkillRepos() },
            onSelectSearchResultRepo = { viewModel.openSkillSearchRepo(it) },
            onSourceInputChange = { viewModel.updateSkillSourceInput(it) },
            onDiscoverFromSource = { viewModel.discoverSkillsFromSource() },
            onSelectCuratedSkill = { viewModel.selectCuratedSkill(it) },
            onToggleCandidateSelection = { viewModel.toggleSkillCandidate(it) },
            onInstallSelected = { viewModel.installSelectedSkills() },
            onClearDiscovered = { viewModel.clearDiscoveredSkills() },
            onToggleInstalledSkill = { slug, enabled -> viewModel.toggleInstalledSkill(slug, enabled) },
            onUpdateInstalledSkill = { viewModel.updateInstalledSkill(it) },
            onRemoveInstalledSkill = { viewModel.removeInstalledSkill(it) },
            onReadSkillPreview = { viewModel.readInstalledSkillPreview(it) }
        )
    }

    if (showWebPreviewSheet) {
        val effectiveProjectId = if (state.projectId.isNotBlank()) state.projectId else projectId
        WebPreviewSheet(
            initialUrl = webPreviewInitialUrl,
            projectId = effectiveProjectId.ifBlank { null },
            onDismiss = {
                showWebPreviewSheet = false
                webPreviewInitialUrl = null
            },
            onSendLogsToChat = { logs ->
                inputText = if (inputText.isBlank()) logs else "$inputText\n\n$logs"
            }
        )
    }

    if (showContextDialog) {
        ContextUsageDialog(
            contextUsage = state.contextUsage,
            modelName = state.model,
            onDismiss = { showContextDialog = false },
            onCompact = {
                showContextDialog = false
                viewModel.compactHistory()
            }
        )
    }
    }
}

@Composable
private fun ErrorBanner(
    error: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .expressiveClickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Dismiss error",
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
