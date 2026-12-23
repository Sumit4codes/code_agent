package com.koda.dev.feature.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koda.dev.core.data.sync.SyncAccountInfo
import com.koda.dev.core.model.PopularProvider
import com.koda.dev.core.model.PopularProviders
import com.koda.dev.core.model.ProviderType
import com.koda.dev.core.model.WebSearchEngine
import com.koda.dev.core.ui.material.FloatingSurface
import com.koda.dev.core.ui.material.expressiveClickable
import com.koda.dev.core.ui.skills.SkillManagerDialog
import com.koda.dev.feature.settings.qr.QrScannerDialog
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var providerToDelete by remember { mutableStateOf<ProviderUiModel?>(null) }
    var activeSheet by remember { mutableStateOf<SettingsDetailSheet?>(null) }
    var showQrScanner by remember { mutableStateOf(false) }

    LaunchedEffect(state.userMessage) {
        val msg = state.userMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(
                message = msg,
                withDismissAction = true,
                duration = SnackbarDuration.Short
            )
            viewModel.dismissUserMessage()
        }
    }

    // Dynamic height of floating top bar
    var topBarHeightPx by remember { mutableFloatStateOf(0f) }


    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val layoutDirection = LocalLayoutDirection.current
        val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
        val navBarsBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

        // Scrolling Settings Content Stream
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 14.dp + safeInsets.calculateStartPadding(layoutDirection),
                    end = 14.dp + safeInsets.calculateEndPadding(layoutDirection),
                    top = if (topBarHeightPx > 0f) with(LocalDensity.current) { topBarHeightPx.toDp() } + 8.dp else 90.dp,
                    bottom = 86.dp + navBarsBottomInset // Dynamic clearance for floating bottom navigation bar
                ),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // 1. AI PROVIDERS (Unified section)
            ProvidersSection(
                providers = state.providers,
                activeProviderId = state.activeProvider?.id,
                onSelectActive = { viewModel.setActiveProvider(it) },
                onEdit = { viewModel.openEditProviderDialog(it) },
                onDelete = { providerToDelete = it },
                onAddProvider = { viewModel.openAddProviderDialog(PopularProviders.KILO_FREE) },
                onAddSpecificPreset = { preset -> viewModel.openAddProviderDialog(preset) },
                onScanQrCode = { showQrScanner = true }
            )

            // 2. PREFERENCES & SYNC (Grouped compact rows)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Preferences",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color(0xFFF0F6FC)
                )

                SettingsGroupCard(verticalSpacing = 2.dp) {
                    SettingsPreferenceRow(
                        icon = Icons.Default.Tune,
                        iconTint = Color(0xFF58A6FF),
                        title = "Agent",
                        value = "Temp ${String.format("%.1f", state.globalTemperature)} · ${state.globalMaxTokens.ifBlank { "4096" }} tokens",
                        onClick = { activeSheet = SettingsDetailSheet.AGENT }
                    )
                    HorizontalDivider(color = Color(0xFF30363D).copy(alpha = 0.45f))
                    SettingsPreferenceRow(
                        icon = Icons.Default.Terminal,
                        iconTint = Color(0xFF58A6FF),
                        title = "Terminal",
                        value = "Font size ${state.terminalFontSizeSp} sp",
                        onClick = { activeSheet = SettingsDetailSheet.TERMINAL }
                    )
                    HorizontalDivider(color = Color(0xFF30363D).copy(alpha = 0.45f))
                    SettingsPreferenceRow(
                        icon = Icons.Default.Public,
                        iconTint = Color(0xFF58A6FF),
                        title = "Web Search",
                        value = if (state.webSearchEnabled) state.webSearchEngine.displayName else "Disabled",
                        onClick = { activeSheet = SettingsDetailSheet.WEB_SEARCH }
                    )
                    HorizontalDivider(color = Color(0xFF30363D).copy(alpha = 0.45f))
                    SettingsPreferenceRow(
                        icon = Icons.Default.Mic,
                        iconTint = Color(0xFF3FB950),
                        title = "Voice Input",
                        value = state.sttEngine.displayName,
                        onClick = { activeSheet = SettingsDetailSheet.VOICE_INPUT }
                    )
                    HorizontalDivider(color = Color(0xFF30363D).copy(alpha = 0.45f))
                    SettingsPreferenceRow(
                        icon = Icons.Default.AccountTree,
                        iconTint = if (state.git.globalConfig.userName.isNotBlank() || state.git.sshKeyInfo != null) {
                            Color(0xFF3FB950)
                        } else {
                            Color(0xFF58A6FF)
                        },
                        title = "Git & Remotes",
                        value = when {
                            state.git.globalConfig.userName.isNotBlank() && state.git.sshKeyInfo != null ->
                                "${state.git.globalConfig.userName} · SSH ready"
                            state.git.globalConfig.userName.isNotBlank() ->
                                state.git.globalConfig.userName
                            state.git.credentials.isNotEmpty() ->
                                "${state.git.credentials.size} host token(s)"
                            state.git.sshKeyInfo != null ->
                                "${state.git.sshKeyInfo?.algorithm ?: "SSH"} key ready"
                            else -> "Not configured"
                        },
                        onClick = {
                            viewModel.refreshSelectedRepoStatus()
                            activeSheet = SettingsDetailSheet.GIT
                        }
                    )
                    HorizontalDivider(color = Color(0xFF30363D).copy(alpha = 0.45f))
                    val enabledGlobalCount = state.globalSkills.installedSkills.count { it.isEnabled }
                    SettingsPreferenceRow(
                        icon = Icons.Default.AutoAwesome,
                        iconTint = Color(0xFFD2A8FF),
                        title = "Global Skills",
                        value = when {
                            state.globalSkills.installedSkills.isEmpty() -> "Search GitHub or pick curated"
                            else -> "$enabledGlobalCount enabled · ${state.globalSkills.installedSkills.size} installed"
                        },
                        onClick = {
                            viewModel.refreshGlobalSkills()
                            activeSheet = SettingsDetailSheet.SKILLS
                        }
                    )
                    HorizontalDivider(color = Color(0xFF30363D).copy(alpha = 0.45f))
                    SettingsPreferenceRow(
                        icon = Icons.Default.CloudSync,
                        iconTint = if (state.syncAccount.isConnected) Color(0xFF3FB950) else Color(0xFF58A6FF),
                        title = "Cloud Sync & Backup",
                        value = if (state.syncAccount.isConnected) "@${state.syncAccount.username} · Connected" else "Not connected",
                        onClick = { activeSheet = SettingsDetailSheet.SYNC }
                    )
                    HorizontalDivider(color = Color(0xFF30363D).copy(alpha = 0.45f))
                    SettingsPreferenceRow(
                        icon = Icons.Default.Lock,
                        iconTint = Color(0xFF8B949E),
                        title = "Security & Storage",
                        value = "Encrypted local keys · On-device storage",
                        onClick = { activeSheet = SettingsDetailSheet.ABOUT }
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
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
                .onSizeChanged { size ->
                    topBarHeightPx = size.height.toFloat()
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
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(36.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }

                        Text(
                            text = "Settings",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                },
                actions = {
                    FilledTonalIconButton(
                        onClick = { activeSheet = SettingsDetailSheet.REPO_INFO },
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(40.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "Repository info",
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 90.dp)
        )
    }

    // DETAIL PREFERENCES DIALOGS
    when (activeSheet) {
        SettingsDetailSheet.AGENT -> {
            SettingsDetailDialog(
                icon = Icons.Default.Tune,
                iconTint = Color(0xFF58A6FF),
                title = "Agent Preferences",
                subtitle = "Sampling, token budget, and instructions",
                onDismiss = { activeSheet = null }
            ) {
                AgentPreferencesDialogContent(
                    temperature = state.globalTemperature,
                    onTemperatureChange = { viewModel.updateGlobalTemperature(it) },
                    maxTokens = state.globalMaxTokens,
                    onMaxTokensChange = { viewModel.updateGlobalMaxTokens(it) },
                    systemPrompt = state.globalSystemPrompt,
                    onSystemPromptChange = { viewModel.updateGlobalSystemPrompt(it) }
                )
            }
        }
        SettingsDetailSheet.TERMINAL -> {
            SettingsDetailDialog(
                icon = Icons.Default.Terminal,
                iconTint = Color(0xFF58A6FF),
                title = "Terminal Display",
                subtitle = "Font size and readability",
                onDismiss = { activeSheet = null }
            ) {
                TerminalPreferencesDialogContent(
                    fontSizeSp = state.terminalFontSizeSp,
                    onFontSizeChange = { viewModel.updateTerminalFontSize(it) }
                )
            }
        }
        SettingsDetailSheet.WEB_SEARCH -> {
            SettingsDetailDialog(
                icon = Icons.Default.Public,
                iconTint = Color(0xFF58A6FF),
                title = "Web Search & Live Docs",
                subtitle = "Search provider and API access",
                onDismiss = { activeSheet = null }
            ) {
                WebSearchPreferencesDialogContent(
                    enabled = state.webSearchEnabled,
                    onEnabledChange = { viewModel.updateWebSearchEnabled(it) },
                    currentEngine = state.webSearchEngine,
                    onEngineChange = { viewModel.updateWebSearchEngine(it) },
                    searxngUrl = state.searxngUrl,
                    onSearxngUrlChange = { viewModel.updateSearxngUrl(it) },
                    apiKey = state.searchApiKey,
                    onSaveApiKey = { engine, key -> viewModel.saveSearchApiKey(engine, key) }
                )
            }
        }
        SettingsDetailSheet.VOICE_INPUT -> {
            SettingsDetailDialog(
                icon = Icons.Default.Mic,
                iconTint = Color(0xFF3FB950),
                title = "Voice Input (Speech-to-Text)",
                subtitle = "On-device Google default or offline Moonshine",
                onDismiss = { activeSheet = null }
            ) {
                LaunchedEffect(Unit) {
                    viewModel.refreshMoonshineStatus()
                }
                VoiceInputPreferencesDialogContent(
                    selectedEngine = state.sttEngine,
                    downloadState = state.moonshineDownloadState,
                    onSelectEngine = { viewModel.selectSttEngine(it) },
                    onDownloadMoonshine = { viewModel.downloadMoonshineModel() },
                    onCancelDownload = { viewModel.cancelMoonshineDownload() },
                    onDeleteMoonshine = { viewModel.deleteMoonshineModel() }
                )
            }
        }
        SettingsDetailSheet.GIT -> {
            SettingsDetailDialog(
                icon = Icons.Default.AccountTree,
                iconTint = Color(0xFF58A6FF),
                title = "Git & Remotes",
                subtitle = "Identity, PATs, SSH keypair & repos",
                onDismiss = { activeSheet = null }
            ) {
                LaunchedEffect(Unit) {
                    viewModel.refreshSelectedRepoStatus()
                }
                GitConfigDialogContent(
                    gitState = state.git,
                    syncAccount = state.syncAccount,
                    onSaveGlobalConfig = { name, email, branch, rebase ->
                        viewModel.saveGitGlobalConfig(name, email, branch, rebase)
                    },
                    onFillFromCloudSync = { viewModel.fillGitIdentityFromCloudSync() },
                    onSaveHostCredential = { host, user, token ->
                        viewModel.saveGitHostCredential(host, user, token)
                    },
                    onRemoveHostCredential = { host ->
                        viewModel.removeGitHostCredential(host)
                    },
                    onGenerateSshKey = { viewModel.generateSshKeyPair() },
                    onRemoveSshKey = { viewModel.removeSshKeyPair() },
                    onInstallSshClient = { viewModel.installSshClient() },
                    onCopySshPublicKey = { publicKey ->
                        clipboardManager.setText(AnnotatedString(publicKey))
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar("Copied SSH public key")
                        }
                    },
                    onSelectProject = { projectId -> viewModel.selectGitProject(projectId) },
                    onRefreshProject = { viewModel.refreshSelectedRepoStatus() },
                    onInitProjectGit = { viewModel.initSelectedProjectGit() },
                    onSaveProjectOrigin = { url -> viewModel.saveSelectedProjectOrigin(url) },
                    onSaveProjectLocalIdentity = { name, email ->
                        viewModel.saveSelectedProjectLocalIdentity(name, email)
                    }
                )
            }
        }
        SettingsDetailSheet.SKILLS -> {
            SkillManagerDialog(
                state = state.globalSkills,
                onDismiss = { activeSheet = null },
                onSearchQueryChange = { viewModel.updateGlobalSkillSearchQuery(it) },
                onSearchGitHubRepos = { viewModel.searchGlobalSkillRepos() },
                onSelectSearchResultRepo = { viewModel.openGlobalSkillSearchRepo(it) },
                onSourceInputChange = { viewModel.updateGlobalSkillSourceInput(it) },
                onDiscoverFromSource = { viewModel.discoverGlobalSkillsFromSource() },
                onSelectCuratedSkill = { viewModel.selectCuratedGlobalSkill(it) },
                onToggleCandidateSelection = { viewModel.toggleGlobalSkillCandidate(it) },
                onInstallSelected = { viewModel.installSelectedGlobalSkills() },
                onClearDiscovered = { viewModel.clearDiscoveredGlobalSkills() },
                onToggleInstalledSkill = { slug, enabled ->
                    viewModel.toggleInstalledGlobalSkill(slug, enabled)
                },
                onUpdateInstalledSkill = { viewModel.updateInstalledGlobalSkill(it) },
                onRemoveInstalledSkill = { viewModel.removeInstalledGlobalSkill(it) },
                onReadSkillPreview = { viewModel.readGlobalSkillPreview(it) }
            )
        }
        SettingsDetailSheet.SYNC -> {
            SettingsDetailDialog(
                icon = Icons.Default.CloudSync,
                iconTint = if (state.syncAccount.isConnected) Color(0xFF3FB950) else Color(0xFF58A6FF),
                title = "Cloud Sync & Backup",
                subtitle = "Zero-knowledge encrypted vault",
                onDismiss = { activeSheet = null }
            ) {
                CloudSyncDialogContent(
                    syncAccount = state.syncAccount,
                    isSyncing = state.isSyncing,
                    onConnectClick = {
                        activeSheet = null
                        viewModel.openConnectSyncDialog()
                    },
                    onSyncClick = {
                        activeSheet = null
                        viewModel.triggerCloudSync()
                    },
                    onRestoreClick = {
                        activeSheet = null
                        viewModel.triggerCloudRestore()
                    },
                    onDisconnectClick = { viewModel.disconnectSync() },
                    onBackupClick = {
                        activeSheet = null
                        viewModel.openBackupDialog()
                    }
                )
            }
        }
        SettingsDetailSheet.ABOUT -> {
            SettingsDetailDialog(
                icon = Icons.Default.Lock,
                iconTint = Color(0xFF58A6FF),
                title = "Security & Storage",
                subtitle = "How credentials and files are stored",
                onDismiss = { activeSheet = null }
            ) {
                AboutPrivacyDialogContent()
            }
        }
        SettingsDetailSheet.REPO_INFO -> {
            SettingsDetailDialog(
                icon = Icons.Default.Code,
                iconTint = Color(0xFF58A6FF),
                title = "Source Repository",
                subtitle = "GitHub repository & build details",
                onDismiss = { activeSheet = null }
            ) {
                RepoInfoDialogContent(
                    onOpenUrl = { url ->
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        } catch (_: Exception) {
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar("Unable to open browser for $url")
                            }
                        }
                    },
                    onCopyUrl = { url ->
                        clipboardManager.setText(AnnotatedString(url))
                        activeSheet = null
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar("Copied repository URL")
                        }
                    }
                )
            }
        }
        null -> Unit
    }

    // CONNECT SYNC DIALOG
    if (state.isConnectDialogOpen) {
        ConnectSyncDialog(
            isSyncing = state.isSyncing,
            deviceAuthState = state.deviceAuthState,
            errorMessage = state.syncError,
            onDismiss = { viewModel.closeConnectSyncDialog() },
            onStartDeviceFlow = { passphrase, clientId -> viewModel.startGitHubDeviceFlow(passphrase, clientId) },
            onCheckDeviceFlowNow = { viewModel.checkGitHubDeviceAuthNow() },
            onCancelDeviceFlow = { viewModel.cancelGitHubDeviceFlow() },
            onManualConnect = { token, passphrase -> viewModel.connectSync(token, passphrase) }
        )
    }

    // PASSPHRASE PROMPT DIALOG
    val pendingAction = state.pendingSyncAction
    if (state.isPassphrasePromptOpen && pendingAction != null) {
        PassphrasePromptDialog(
            action = pendingAction,
            isSyncing = state.isSyncing,
            onDismiss = { viewModel.closePassphrasePrompt() },
            onSubmit = { passphrase -> viewModel.submitPassphrasePrompt(passphrase) }
        )
    }

    // OFFLINE BACKUP / RESTORE DIALOG
    if (state.isBackupDialogOpen) {
        BackupDialog(
            exportJsonText = state.backupExportText,
            errorMessage = state.syncError,
            onDismiss = { viewModel.closeBackupDialog() },
            onExport = { passphrase -> viewModel.exportEncryptedBackup(passphrase) },
            onImport = { json, passphrase -> viewModel.importEncryptedBackup(json, passphrase) }
        )
    }

    // ADD / EDIT PROVIDER DIALOG
    if (state.editorState.isOpen) {
        ProviderEditorDialog(
            editorState = state.editorState,
            isSaving = state.isSaving,
            onDismiss = { viewModel.closeEditor() },
            onSelectTemplate = { viewModel.selectPresetTemplate(it) },
            onNameChange = { viewModel.updateEditorName(it) },
            onBaseUrlChange = { viewModel.updateEditorBaseUrl(it) },
            onApiKeyChange = { viewModel.updateEditorApiKey(it) },
            onModelChange = { viewModel.updateEditorModel(it) },
            onProviderTypeChange = { viewModel.updateEditorProviderType(it) },
            onIsDefaultChange = { viewModel.updateEditorIsDefault(it) },
            onFetchModels = { viewModel.fetchModelsForEditor() },
            onSave = { viewModel.saveProviderFromEditor() },
            onScanQrCode = { showQrScanner = true }
        )
    }

    // QR SCANNER DIALOG
    if (showQrScanner) {
        QrScannerDialog(
            onDismiss = { showQrScanner = false },
            onQrCodeScanned = { rawCode ->
                showQrScanner = false
                viewModel.onQrCodeScanned(rawCode)
            }
        )
    }

    // DELETE CONFIRMATION DIALOG (Material 3 Expressive Modal)
    val deletingProvider = providerToDelete
    if (deletingProvider != null) {
        val deleteDialogShape = RoundedCornerShape(28.dp)
        Dialog(
            onDismissRequest = { providerToDelete = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.88f),
                shape = deleteDialogShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
                shadowElevation = 12.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(40.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Column {
                            Text(
                                text = "Delete Provider?",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "This action cannot be undone",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Text(
                        text = "Are you sure you want to delete '${deletingProvider.name}' and its stored API key?" +
                                if (deletingProvider.isDefault) " Another configured provider will automatically become active." else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { providerToDelete = null }) {
                            Text("Cancel")
                        }

                        Spacer(Modifier.width(10.dp))

                        Button(
                            onClick = {
                                viewModel.deleteProvider(deletingProvider.id)
                                providerToDelete = null
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Delete", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsGroupCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(20.dp),
    verticalSpacing: androidx.compose.ui.unit.Dp = 14.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            content = content
        )
    }
}

@Composable
private fun ProvidersSection(
    providers: List<ProviderUiModel>,
    activeProviderId: String?,
    onSelectActive: (String) -> Unit,
    onEdit: (ProviderUiModel) -> Unit,
    onDelete: (ProviderUiModel) -> Unit,
    onAddProvider: () -> Unit,
    onAddSpecificPreset: (PopularProvider) -> Unit,
    onScanQrCode: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "AI Providers",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalIconButton(
                    onClick = onScanQrCode,
                    modifier = Modifier.size(34.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.primary
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.QrCodeScanner,
                        contentDescription = "Scan Antiroute QR",
                        modifier = Modifier.size(16.dp)
                    )
                }

                FilledTonalButton(
                    onClick = onAddProvider,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold))
                }
            }
        }

        if (providers.isEmpty()) {
            SettingsGroupCard(verticalSpacing = 12.dp) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        modifier = Modifier.size(38.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.CloudQueue,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = "No provider configured",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Pick a preset below or scan a QR code",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PopularProviders.allPopular.filterNot { it.isCustom }.forEach { preset ->
                        SuggestionChip(
                            onClick = { onAddSpecificPreset(preset) },
                            label = {
                                Text(
                                    text = preset.name,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium)
                                )
                            }
                        )
                    }
                }
            }
        } else {
            providers.forEach { provider ->
                ProviderCard(
                    provider = provider,
                    isActive = provider.id == activeProviderId,
                    onSelect = { onSelectActive(provider.id) },
                    onEdit = { onEdit(provider) },
                    onDelete = { onDelete(provider) }
                )
            }
        }
    }
}

@Composable
private fun ProviderCard(
    provider: ProviderUiModel,
    isActive: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val cardShape = RoundedCornerShape(20.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .expressiveClickable(onClick = onSelect),
        shape = cardShape,
        color = if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isActive) 1.25.dp else 1.dp,
            color = if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.size(22.dp),
                shape = CircleShape,
                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                if (isActive) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Active",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }

            // Provider Info
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = provider.name,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color(0xFFF0F6FC),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isActive) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFF1F6FEB).copy(alpha = 0.25f),
                            border = BorderStroke(0.75.dp, Color(0xFF388BFD))
                        ) {
                            Text(
                                text = "ACTIVE",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color(0xFF79C0FF),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                // Model, Type & Endpoint
                val isKiloFree = provider.id.startsWith("kilo") || provider.id.startsWith("community") || provider.baseUrl.contains("kilo.ai")
                val isNvidiaNim = provider.providerType == ProviderType.NVIDIA_NIM || provider.id.startsWith("nvidia") || provider.baseUrl.contains("integrate.api.nvidia.com")
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (provider.providerType == ProviderType.ANTIROUTE || provider.id.startsWith("antiroute")) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFF238636).copy(alpha = 0.25f)
                        ) {
                            Text(
                                text = "ANTIROUTE",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color(0xFF3FB950),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    } else if (isNvidiaNim) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFF76B900).copy(alpha = 0.25f)
                        ) {
                            Text(
                                text = "NVIDIA NIM",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color(0xFF76B900),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    } else if (isKiloFree) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFF238636).copy(alpha = 0.25f)
                        ) {
                            Text(
                                text = "FREE",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color(0xFF3FB950),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0xFF21262D),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Text(
                            text = provider.model.ifBlank { "No model" },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFC9D1D9),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false
                        )
                    }

                    Text(
                        text = if (isKiloFree) "• Keyless Free" else if (provider.hasApiKey) "• Key set" else "• No key",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isKiloFree) Color(0xFF3FB950) else if (provider.hasApiKey) Color(0xFF8B949E) else Color(0xFFF85149),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // Actions
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FilledTonalIconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(34.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit provider",
                        modifier = Modifier.size(16.dp)
                    )
                }

                FilledTonalIconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(34.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete provider",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun NvidiaNimSettingsSection(
    editorState: ProviderEditorState,
    onReasoningToggle: (Boolean) -> Unit,
    onGetApiKeyClick: () -> Unit
) {
    val context = LocalContext.current
    var reasoningEnabled by remember { mutableStateOf(true) }

    // Check if current model supports reasoning
    val modelSupportsReasoning = editorState.model.lowercase().let { model ->
        model.contains("nemotron-3-ultra") ||
        model.contains("nemotron-3.5-super-vl") ||
        model.contains("nemotron-3.5-lightning") ||
        model.contains("nemotron-3-nano") ||
        model.contains("nemotron-3-super")
    }

    if (modelSupportsReasoning) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.15f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Psychology,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = "Reasoning Mode",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Enable step-by-step reasoning for complex tasks (Nemotron 3 Ultra, Super VL)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    androidx.compose.material3.Switch(
                        checked = reasoningEnabled,
                        onCheckedChange = { newValue ->
                            reasoningEnabled = newValue
                            onReasoningToggle(newValue)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.primary,
                            checkedTrackColor = MaterialTheme.colorScheme.primaryContainer,
                            uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        )
                    )
                }
            }
        }
    }

    // Connect NVIDIA Account button
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier.size(36.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF76B900).copy(alpha = 0.15f)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Cloud,
                            contentDescription = null,
                            tint = Color(0xFF76B900),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Connect NVIDIA NIM Account",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Get your free API key from build.nvidia.com to access Nemotron, Llama, and other models",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(
                    onClick = onGetApiKeyClick,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFF76B900)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = Color(0xFF76B900),
                        containerColor = Color(0xFF76B900).copy(alpha = 0.08f)
                    )
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open build.nvidia.com", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderEditorDialog(
    editorState: ProviderEditorState,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSelectTemplate: (PopularProvider) -> Unit,
    onNameChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onProviderTypeChange: (ProviderType) -> Unit,
    onIsDefaultChange: (Boolean) -> Unit,
    onFetchModels: () -> Unit,
    onSave: () -> Unit,
    onScanQrCode: () -> Unit = {}
) {
    var showApiKey by remember { mutableStateOf(false) }
    var showModelSelectorSheet by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val currentTemplate = PopularProviders.findById(editorState.selectedTemplateId)

    val dialogShape = RoundedCornerShape(28.dp)
    val textFieldShape = RoundedCornerShape(14.dp)
    val textFieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        focusedTextColor = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
        focusedLabelColor = MaterialTheme.colorScheme.primary,
        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
        unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
        focusedLeadingIconColor = MaterialTheme.colorScheme.primary,
        unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        focusedTrailingIconColor = MaterialTheme.colorScheme.primary,
        unfocusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.92f),
            shape = dialogShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(40.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (editorState.isEditing) Icons.Default.Tune else Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }

                        Column {
                            Text(
                                text = if (editorState.isEditing) "Edit AI Provider" else "Add AI Provider",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (editorState.isEditing) "Configure endpoint & credentials" else "Connect a new LLM provider",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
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
                            contentDescription = "Close dialog",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Choose Provider Preset",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PopularProviders.allPopular.forEach { preset ->
                            val isSelected = editorState.selectedTemplateId == preset.id
                            FilterChip(
                                selected = isSelected,
                                onClick = { onSelectTemplate(preset) },
                                leadingIcon = if (isSelected) {
                                    {
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                } else null,
                                label = {
                                    Text(
                                        text = preset.name,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                    }

                    if (editorState.selectedTemplateId == "antiroute" || editorState.providerType == ProviderType.ANTIROUTE) {
                        FilledTonalButton(
                            onClick = onScanQrCode,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Scan Antiroute Tunnel QR Code")
                        }
                    }

                    OutlinedTextField(
                        value = editorState.name,
                        onValueChange = onNameChange,
                        label = { Text("Provider Name") },
                        placeholder = { Text("e.g. OpenAI") },
                        singleLine = true,
                        shape = textFieldShape,
                        colors = textFieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = editorState.baseUrl,
                        onValueChange = onBaseUrlChange,
                        label = { Text("Base URL") },
                        placeholder = { Text("https://api.openai.com/v1") },
                        leadingIcon = { Icon(Icons.Default.Link, contentDescription = null) },
                        trailingIcon = {
                            IconButton(onClick = onScanQrCode) {
                                Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan QR Code")
                            }
                        },
                        singleLine = true,
                        shape = textFieldShape,
                        colors = textFieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (editorState.selectedTemplateId == "custom") {
                        Text(
                            text = "API Protocol",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                ProviderType.OPENAI_COMPATIBLE to "OpenAI Compatible",
                                ProviderType.ANTHROPIC to "Anthropic",
                                ProviderType.NVIDIA_NIM to "NVIDIA NIM"
                            ).forEach { (type, label) ->
                                val isSelected = editorState.providerType == type
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { onProviderTypeChange(type) },
                                    leadingIcon = if (isSelected) {
                                        {
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    } else null,
                                    label = { Text(text = label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(
                            value = editorState.apiKey,
                            onValueChange = onApiKeyChange,
                            label = { Text("API Key") },
                            placeholder = { Text(currentTemplate?.apiKeyPlaceholder ?: "API Key") },
                            leadingIcon = { Icon(Icons.Default.Key, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = { showApiKey = !showApiKey }) {
                                    Icon(
                                        imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (showApiKey) "Hide API key" else "Show API key"
                                    )
                                }
                            },
                            visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            singleLine = true,
                            shape = textFieldShape,
                            colors = textFieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )

                        val helpUrl = currentTemplate?.apiKeyHelpUrl
                        val isKiloFree = editorState.selectedTemplateId == "kilo_free" || editorState.selectedTemplateId == "community_free" || editorState.baseUrl.contains("kilo.ai")
                        if (isKiloFree) {
                            Text(
                                text = "No API key required. Connects directly to Kilo free models (~200 req/hr per IP).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else if (!helpUrl.isNullOrBlank()) {
                            TextButton(
                                onClick = {
                                    try {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(helpUrl))
                                        context.startActivity(intent)
                                    } catch (_: Exception) {}
                                },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Get API key from ${currentTemplate.name}", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    // DYNAMIC MODEL SELECTION & FETCH
                    val modelCardShape = RoundedCornerShape(16.dp)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = modelCardShape,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Model Selection",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                val fetchEnabled = !editorState.isFetchingModels && editorState.baseUrl.isNotBlank()
                                FilledTonalButton(
                                    onClick = onFetchModels,
                                    enabled = fetchEnabled,
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    if (editorState.isFetchingModels) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Fetching…", style = MaterialTheme.typography.labelSmall)
                                    } else {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Fetch Models", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = editorState.model,
                                onValueChange = onModelChange,
                                label = { Text("Selected Model") },
                                placeholder = { Text("e.g. gpt-4o") },
                                trailingIcon = {
                                    if (editorState.availableModels.isNotEmpty()) {
                                        IconButton(onClick = { showModelSelectorSheet = true }) {
                                            Icon(Icons.Default.ArrowDropDown, contentDescription = "Choose model")
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = textFieldShape,
                                colors = textFieldColors,
                                modifier = Modifier.fillMaxWidth()
                            )

                            if (editorState.availableModels.isNotEmpty()) {
                                Text(
                                    text = "Available Models (${editorState.availableModels.size}):",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    editorState.availableModels.take(8).forEach { modelName ->
                                        FilterChip(
                                            selected = editorState.model == modelName,
                                            onClick = { onModelChange(modelName) },
                                            label = {
                                                Text(
                                                    text = modelName,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
                                                )
                                            }
                                        )
                                    }
                                    if (editorState.availableModels.size > 8) {
                                        AssistChip(
                                            onClick = { showModelSelectorSheet = true },
                                            label = {
                                                Text(
                                                    text = "+${editorState.availableModels.size - 8} more",
                                                    style = MaterialTheme.typography.labelSmall
                                                )
                                            }
                                        )
                                    }
                                }
                            }

                            if (editorState.connectionTestMessage != null) {
                                val isSuccess = editorState.connectionTestSuccess == true
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isSuccess) Color(0xFF238636).copy(alpha = 0.18f) else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                                    border = BorderStroke(
                                        0.75.dp,
                                        if (isSuccess) Color(0xFF3FB950).copy(alpha = 0.45f) else MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isSuccess) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                            contentDescription = null,
                                            tint = if (isSuccess) Color(0xFF3FB950) else MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = editorState.connectionTestMessage,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isSuccess) Color(0xFF7EE787) else MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                }
                            }

                            // NVIDIA NIM Specific Settings
                            val isNvidiaNim = editorState.providerType == ProviderType.NVIDIA_NIM ||
                                editorState.selectedTemplateId == "nvidia" ||
                                editorState.baseUrl.contains("integrate.api.nvidia.com")
                            if (isNvidiaNim) {
                                NvidiaNimSettingsSection(
                                    editorState = editorState,
                                    onReasoningToggle = { enabled ->
                                        // Store reasoning preference in system prompt or metadata
                                        // For now we'll add it as a note in system prompt
                                    },
                                    onGetApiKeyClick = {
                                        try {
                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://build.nvidia.com/explore/discover"))
                                            context.startActivity(intent)
                                        } catch (_: Exception) {}
                                    }
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Set as active provider",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Switch(
                            checked = editorState.isDefault,
                            onCheckedChange = onIsDefaultChange
                        )
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }

                    Spacer(Modifier.width(10.dp))

                    val canSave = !isSaving && editorState.name.isNotBlank() && editorState.baseUrl.isNotBlank()
                    Button(
                        onClick = onSave,
                        enabled = canSave,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Saving…")
                        } else {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save Provider")
                        }
                    }
                }
            }
        }
    }

    // FULL MODEL SELECTOR DIALOG
    if (showModelSelectorSheet && editorState.availableModels.isNotEmpty()) {
        ModelSelectorDialog(
            models = editorState.availableModels,
            selectedModel = editorState.model,
            onSelect = {
                onModelChange(it)
                showModelSelectorSheet = false
            },
            onDismiss = { showModelSelectorSheet = false }
        )
    }
}

@Composable
private fun ModelSelectorDialog(
    models: List<String>,
    selectedModel: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val filteredModels = remember(searchQuery, models) {
        if (searchQuery.isBlank()) models
        else models.filter { it.contains(searchQuery.trim(), ignoreCase = true) }
    }

    val dialogShape = RoundedCornerShape(28.dp)
    val textFieldShape = RoundedCornerShape(12.dp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.85f),
            shape = dialogShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 16.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(38.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }

                        Column {
                            Text(
                                text = "Choose Model",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${filteredModels.size} of ${models.size} models available",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FilledTonalIconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close dialog",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Search Bar
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search models…") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Clear, contentDescription = "Clear search")
                            }
                        }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = textFieldShape
                )

                Spacer(Modifier.height(12.dp))

                // Model Items in LazyColumn
                val listShape = RoundedCornerShape(16.dp)
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    shape = listShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ) {
                    if (filteredModels.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "No models found matching '$searchQuery'",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(filteredModels, key = { it }, contentType = { "model" }) { modelName ->
                                val isSelected = modelName == selectedModel
                                val itemShape = RoundedCornerShape(10.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(itemShape)
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                                            else Color.Transparent
                                        )
                                        .then(
                                            if (isSelected) {
                                                Modifier.border(
                                                    width = 1.dp,
                                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                                    shape = itemShape
                                                )
                                            } else Modifier
                                        )
                                        .expressiveClickable { onSelect(modelName) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = modelName,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                            fontFamily = FontFamily.Monospace
                                        ),
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (isSelected) {
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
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
}

@Composable
private fun ConnectSyncDialog(
    isSyncing: Boolean,
    deviceAuthState: GitHubDeviceAuthState,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onStartDeviceFlow: (passphrase: String, clientId: String?) -> Unit,
    onCheckDeviceFlowNow: () -> Unit,
    onCancelDeviceFlow: () -> Unit,
    onManualConnect: (token: String, passphrase: String) -> Unit
) {
    var tabIndex by remember { mutableIntStateOf(0) }
    var passphrase by remember { mutableStateOf("") }
    var confirmPassphrase by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }
    var manualToken by remember { mutableStateOf("") }
    var showManualToken by remember { mutableStateOf(false) }
    var customClientId by remember { mutableStateOf("") }
    var showAdvancedOAuth by remember { mutableStateOf(false) }
    var localValidation by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    var codeCopied by remember { mutableStateOf(false) }

    // When a user code arrives from GitHub Device Flow, copy it to clipboard and open browser!
    LaunchedEffect(deviceAuthState.userCode) {
        val code = deviceAuthState.userCode
        if (!code.isNullOrBlank()) {
            clipboardManager.setText(AnnotatedString(code))
            codeCopied = true
            val uri = deviceAuthState.verificationUri ?: "https://github.com/login/device"
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                context.startActivity(intent)
            } catch (_: Exception) {
                // Ignore if browser cannot be launched automatically
            }
        }
    }

    val dialogShape = RoundedCornerShape(28.dp)

    Dialog(
        onDismissRequest = {
            if (deviceAuthState.isAuthorizing) {
                onCancelDeviceFlow()
            }
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f),
            shape = dialogShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 16.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(42.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.CloudSync,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Column {
                            Text(
                                text = "GitHub Cloud Sync",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Encrypted Vault Synchronization",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FilledTonalIconButton(
                        onClick = {
                            if (deviceAuthState.isAuthorizing) {
                                onCancelDeviceFlow()
                            }
                            onDismiss()
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                if (!deviceAuthState.isAuthorizing) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        listOf("1-Tap Browser Sign-In", "Personal Token").forEachIndexed { idx, label ->
                            SegmentedButton(
                                selected = tabIndex == idx,
                                onClick = { tabIndex = idx },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = 2),
                                label = {
                                    Text(
                                        text = label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }
                }

                if (deviceAuthState.isAuthorizing) {
                    // ACTIVE DEVICE FLOW IN PROGRESS
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Your GitHub Authorization Code",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            val code = deviceAuthState.userCode ?: "..."
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                            ) {
                                Text(
                                    text = code,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                                    style = MaterialTheme.typography.headlineMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 2.sp,
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            Text(
                                text = if (codeCopied) "Code copied to clipboard! Paste it on GitHub." else "Copy the code and enter it on GitHub.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        clipboardManager.setText(AnnotatedString(code))
                                        codeCopied = true
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Copy Code", style = MaterialTheme.typography.labelMedium)
                                }

                                Button(
                                    onClick = {
                                        val uri = deviceAuthState.verificationUri ?: "https://github.com/login/device"
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                                        context.startActivity(intent)
                                    },
                                    modifier = Modifier.weight(1.2f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Open GitHub", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
                                }
                            }

                            FilledTonalButton(
                                onClick = onCheckDeviceFlowNow,
                                enabled = !isSyncing,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("I've Approved on GitHub (Check Now)", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                            }

                            val activeErr = deviceAuthState.error ?: errorMessage
                            if (!activeErr.isNullOrBlank()) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                                        Text(text = activeErr, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }

                            if (deviceAuthState.isPolling && activeErr.isNullOrBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
                                    Text(
                                        text = "Waiting for authorization in browser...",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(
                            onClick = onCancelDeviceFlow,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Cancel")
                        }
                    }
                } else if (tabIndex == 0) {
                    // TAB 0: 1-TAP BROWSER SIGN-IN
                    Text(
                        text = "Sign in via GitHub in your browser with zero manual token generation. Set your encryption passphrase below to secure your API keys with AES-256-GCM.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // Sync Passphrase Field
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = {
                            passphrase = it
                            localValidation = null
                        },
                        label = { Text("Encryption Passphrase (min 6 chars)") },
                        placeholder = { Text("Secret passphrase for E2EE") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassphrase = !showPassphrase }) {
                                Icon(
                                    imageVector = if (showPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPassphrase) "Hide" else "Show"
                                )
                            }
                        }
                    )

                    // Confirm Passphrase Field
                    OutlinedTextField(
                        value = confirmPassphrase,
                        onValueChange = {
                            confirmPassphrase = it
                            localValidation = null
                        },
                        label = { Text("Confirm Encryption Passphrase") },
                        placeholder = { Text("Re-enter your secret passphrase") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation()
                    )

                    // Expandable Advanced OAuth Configuration
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .expressiveClickable { showAdvancedOAuth = !showAdvancedOAuth }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "OAuth App Client ID (Advanced)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Icon(
                                imageVector = if (showAdvancedOAuth) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    AnimatedVisibility(visible = showAdvancedOAuth) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "GitHub Device Flow requires a registered GitHub OAuth App with 'Enable Device Flow' checked. Enter your Client ID below, or create one for free.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            OutlinedTextField(
                                value = customClientId,
                                onValueChange = { customClientId = it },
                                label = { Text("Custom GitHub OAuth Client ID") },
                                placeholder = { Text(com.koda.dev.core.data.sync.GitHubGistSyncClient.DEFAULT_CLIENT_ID) },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )

                            OutlinedButton(
                                onClick = {
                                    val url = "https://github.com/settings/applications/new"
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                    context.startActivity(intent)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Register Free OAuth App on GitHub", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    val activeError = localValidation ?: errorMessage
                    if (!activeError.isNullOrBlank()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = activeError,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            enabled = !isSyncing,
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Cancel")
                        }

                        Button(
                            onClick = {
                                if (passphrase.length < 6) {
                                    localValidation = "Passphrase must be at least 6 characters"
                                    return@Button
                                }
                                if (passphrase != confirmPassphrase) {
                                    localValidation = "Passphrases do not match"
                                    return@Button
                                }
                                onStartDeviceFlow(passphrase, customClientId.trim().ifBlank { null })
                            },
                            enabled = !isSyncing,
                            modifier = Modifier
                                .weight(1.5f)
                                .height(44.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sign in with GitHub", fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    // TAB 1: MANUAL TOKEN
                    Text(
                        text = "Instant 10-second setup with 100% reliability! Paste an existing GitHub Personal Access Token (PAT) with 'gist' scope.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedButton(
                        onClick = {
                            val url = "https://github.com/settings/tokens/new?scopes=gist&description=KodaDev%20Sync"
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            context.startActivity(intent)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Create Token on GitHub (gist scope)", style = MaterialTheme.typography.labelSmall)
                    }

                    OutlinedTextField(
                        value = manualToken,
                        onValueChange = {
                            manualToken = it
                            localValidation = null
                        },
                        label = { Text("GitHub Personal Access Token") },
                        placeholder = { Text("ghp_xxxxxxxxxxxx") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        visualTransformation = if (showManualToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showManualToken = !showManualToken }) {
                                Icon(
                                    imageVector = if (showManualToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showManualToken) "Hide" else "Show"
                                )
                            }
                        }
                    )

                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = {
                            passphrase = it
                            localValidation = null
                        },
                        label = { Text("Encryption Passphrase (min 6 chars)") },
                        placeholder = { Text("Secret passphrase for E2EE") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassphrase = !showPassphrase }) {
                                Icon(
                                    imageVector = if (showPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPassphrase) "Hide" else "Show"
                                )
                            }
                        }
                    )

                    val activeError = localValidation ?: errorMessage
                    if (!activeError.isNullOrBlank()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = activeError,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            enabled = !isSyncing,
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Cancel")
                        }

                        Button(
                            onClick = {
                                if (manualToken.isBlank()) {
                                    localValidation = "Token cannot be empty"
                                    return@Button
                                }
                                if (passphrase.length < 6) {
                                    localValidation = "Passphrase must be at least 6 characters"
                                    return@Button
                                }
                                onManualConnect(manualToken, passphrase)
                            },
                            enabled = !isSyncing,
                            modifier = Modifier
                                .weight(1.5f)
                                .height(44.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Connect & Sync", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PassphrasePromptDialog(
    action: SyncAction,
    isSyncing: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var passphrase by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }
    val dialogShape = RoundedCornerShape(28.dp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f),
            shape = dialogShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 16.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(42.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (action == SyncAction.SYNC) Icons.Default.CloudSync else Icons.Default.LockReset,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Column {
                            Text(
                                text = if (action == SyncAction.SYNC) "Encrypt & Sync Vault" else "Decrypt & Restore Vault",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Zero-Knowledge AES-256-GCM",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FilledTonalIconButton(
                        onClick = onDismiss,
                        enabled = !isSyncing,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Text(
                    text = if (action == SyncAction.SYNC)
                        "Enter your sync passphrase to encrypt your provider keys before uploading to GitHub."
                    else
                        "Enter your sync passphrase to decrypt your providers from GitHub.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Passphrase") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassphrase = !showPassphrase }) {
                            Icon(
                                imageVector = if (showPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showPassphrase) "Hide" else "Show"
                            )
                        }
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isSyncing,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Cancel")
                    }

                    val canSubmit = passphrase.isNotBlank() && !isSyncing
                    Button(
                        onClick = { onSubmit(passphrase) },
                        enabled = canSubmit,
                        modifier = Modifier
                            .weight(1.3f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        } else {
                            Text(
                                text = if (action == SyncAction.SYNC) "Sync Vault" else "Restore Vault",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupDialog(
    exportJsonText: String?,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onExport: (passphrase: String) -> Unit,
    onImport: (json: String, passphrase: String) -> Unit
) {
    var tabIndex by remember { mutableIntStateOf(0) }
    var passphrase by remember { mutableStateOf("") }
    var importJson by remember { mutableStateOf("") }
    var showPassphrase by remember { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    val dialogShape = RoundedCornerShape(28.dp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f),
            shape = dialogShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 16.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(42.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Column {
                            Text(
                                text = "Encrypted Vault Backup",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Zero-Knowledge Local Export / Import",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FilledTonalIconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // Segmented Tabs: Export / Import
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    listOf("Export", "Import").forEachIndexed { idx, label ->
                        SegmentedButton(
                            selected = tabIndex == idx,
                            onClick = { tabIndex = idx },
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = 2),
                            label = { Text(label) }
                        )
                    }
                }

                if (tabIndex == 0) {
                    // EXPORT TAB
                    Text(
                        text = "Generate a zero-knowledge encrypted backup payload. You can transfer this text to another device offline.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Encryption Passphrase (min 6 chars)") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassphrase = !showPassphrase }) {
                                Icon(
                                    imageVector = if (showPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = null
                                )
                            }
                        }
                    )

                    val canExport = passphrase.length >= 6
                    Button(
                        onClick = { onExport(passphrase) },
                        enabled = canExport,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Generate Encrypted Payload", fontWeight = FontWeight.Bold)
                    }

                    if (!exportJsonText.isNullOrBlank()) {
                        OutlinedTextField(
                            value = exportJsonText,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Encrypted Payload JSON") },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                        )

                        FilledTonalButton(
                            onClick = {
                                clipboardManager.setText(AnnotatedString(exportJsonText))
                                copied = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (copied) "Copied to Clipboard!" else "Copy Encrypted Payload", fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
                    // IMPORT TAB
                    Text(
                        text = "Paste an encrypted backup payload from another device and provide the passphrase used to encrypt it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = importJson,
                        onValueChange = { importJson = it },
                        label = { Text("Encrypted Payload JSON") },
                        placeholder = { Text("Paste payload JSON here") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                    )

                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Decryption Passphrase") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassphrase = !showPassphrase }) {
                                Icon(
                                    imageVector = if (showPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = null
                                )
                            }
                        }
                    )

                    val canImport = importJson.isNotBlank() && passphrase.isNotBlank()
                    Button(
                        onClick = { onImport(importJson, passphrase) },
                        enabled = canImport,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        )
                    ) {
                        Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Decrypt & Restore Providers", fontWeight = FontWeight.Bold)
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = errorMessage,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Close")
                    }
                }
            }
        }
    }
}
