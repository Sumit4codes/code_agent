package com.koda.dev.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.koda.dev.core.data.sync.SyncAccountInfo
import com.koda.dev.core.model.GitHostPreset
import com.koda.dev.core.model.WebSearchEngine
import com.koda.dev.core.ai.stt.MoonshineDownloadState
import com.koda.dev.core.model.SttEngine
import com.koda.dev.core.terminal.GitEnvironmentManager
import com.koda.dev.core.ui.material.expressiveClickable
import com.koda.dev.core.ui.theme.CyberCyanDim
import com.koda.dev.core.ui.theme.TerminalEmerald
import com.koda.dev.core.ui.theme.TerminalError
import com.koda.dev.core.ui.theme.TerminalWarning
import com.koda.dev.core.ui.theme.ContentTertiary
import com.koda.dev.core.ui.theme.ObsidianSurface
import com.koda.dev.core.ui.theme.MutedContent
import com.koda.dev.core.ui.theme.ProviderBlueAccent
import com.koda.dev.core.ui.theme.AntirouteGreen
import com.koda.dev.core.ui.theme.WarningAmberLight
import com.koda.dev.core.ui.theme.SuccessTextLight
import com.koda.dev.core.ui.theme.ErrorTextLight

internal enum class SettingsDetailSheet {
    AGENT,
    SKILLS,
    TERMINAL,
    WEB_SEARCH,
    VOICE_INPUT,
    GIT,
    SYNC,
    ABOUT,
    REPO_INFO
}

@Composable
internal fun SettingsPreferenceRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    value: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.small)
            .semantics(mergeDescendants = true) {}
            .expressiveClickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            modifier = Modifier.size(36.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
internal fun SettingsDetailDialog(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val dialogShape = MaterialTheme.shapes.extraLarge
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 600.dp).fillMaxWidth(0.92f)
                .heightIn(max = 680.dp),
            shape = dialogShape,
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
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            modifier = Modifier.size(40.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = iconTint,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        Column {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FilledTonalIconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    content = content
                )
            }
        }
    }
}

@Composable
internal fun AgentPreferencesDialogContent(
    temperature: Float,
    onTemperatureChange: (Float) -> Unit,
    maxTokens: String,
    onMaxTokensChange: (String) -> Unit,
    systemPrompt: String,
    onSystemPromptChange: (String) -> Unit
) {
    val textFieldColors = darkSettingsFieldColors()

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Temperature",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Box(
                modifier = Modifier
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(CyberCyanDim.copy(alpha = 0.20f))
                    .border(0.75.dp, ProviderBlueAccent.copy(alpha = 0.40f), MaterialTheme.shapes.extraSmall)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = String.format("%.2f", temperature),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Slider(
            value = temperature,
            onValueChange = onTemperatureChange,
            valueRange = 0.0f..1.0f,
            steps = 19
        )
        Text(
            text = "0.0 = Deterministic code · 1.0 = Creative reasoning",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = maxTokens,
            onValueChange = onMaxTokensChange,
            label = { Text("Max Output Tokens") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            colors = textFieldColors,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("2048", "4096", "8192", "16384").forEach { tokens ->
                SuggestionChip(
                    onClick = { onMaxTokensChange(tokens) },
                    label = { Text(tokens, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = systemPrompt,
            onValueChange = onSystemPromptChange,
            label = { Text("Global System Instructions (optional)") },
            placeholder = { Text("e.g. Always write idiomatic Kotlin. Keep diffs concise.") },
            minLines = 3,
            maxLines = 5,
            shape = MaterialTheme.shapes.small,
            colors = textFieldColors,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SuggestionChip(
                onClick = {
                    val add = "Follow modern Android architecture with Kotlin, Jetpack Compose, Coroutines, and Hilt."
                    onSystemPromptChange(if (systemPrompt.isBlank()) add else "$systemPrompt\n$add")
                },
                label = { Text("+ Android Expert", style = MaterialTheme.typography.labelSmall) }
            )
            SuggestionChip(
                onClick = {
                    val add = "Be concise and accurate. Do not modify comments or delete unchanged code."
                    onSystemPromptChange(if (systemPrompt.isBlank()) add else "$systemPrompt\n$add")
                },
                label = { Text("+ Concise & Safe", style = MaterialTheme.typography.labelSmall) }
            )
        }
    }
}

@Composable
internal fun TerminalPreferencesDialogContent(
    fontSizeSp: Int,
    onFontSizeChange: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Font Size",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            val label = when {
                fontSizeSp <= 11 -> "Compact"
                fontSizeSp == 14 -> "Default"
                fontSizeSp in 15..17 -> "Medium"
                fontSizeSp in 18..21 -> "Large"
                else -> "Extra Large"
            }
            Box(
                modifier = Modifier
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(CyberCyanDim.copy(alpha = 0.20f))
                    .border(0.75.dp, ProviderBlueAccent.copy(alpha = 0.40f), MaterialTheme.shapes.extraSmall)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "$fontSizeSp sp · $label",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalIconButton(
                onClick = { if (fontSizeSp > 9) onFontSizeChange(fontSizeSp - 1) },
                enabled = fontSizeSp > 9,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    Icons.Default.Remove,
                    contentDescription = "Decrease font size",
                    modifier = Modifier.size(16.dp)
                )
            }

            Slider(
                value = fontSizeSp.toFloat(),
                onValueChange = { onFontSizeChange(it.toInt()) },
                valueRange = 9f..28f,
                steps = 18,
                modifier = Modifier.weight(1f)
            )

            FilledTonalIconButton(
                onClick = { if (fontSizeSp < 28) onFontSizeChange(fontSizeSp + 1) },
                enabled = fontSizeSp < 28,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Increase font size",
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                11 to "Compact",
                14 to "Default",
                16 to "Medium",
                18 to "Large",
                22 to "Huge"
            ).forEach { (size, presetLabel) ->
                FilterChip(
                    selected = fontSizeSp == size,
                    onClick = { onFontSizeChange(size) },
                    label = {
                        Text(
                            text = "$size sp ($presetLabel)",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Preview",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Surface(
            color = Color.Black,
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "koda:~/workspace$ ",
                        color = TerminalEmerald,
                        fontFamily = FontFamily.Monospace,
                        fontSize = fontSizeSp.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "ls -la",
                        color = Color.White,
                        fontFamily = FontFamily.Monospace,
                        fontSize = fontSizeSp.sp
                    )
                }
                Text(
                    text = "drwxr-xr-x 4 user user 4096 src/\n-rw-r--r-- 1 user user 1820 main.py",
                    color = MutedContent,
                    fontFamily = FontFamily.Monospace,
                    fontSize = fontSizeSp.sp
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WebSearchPreferencesDialogContent(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    currentEngine: WebSearchEngine,
    onEngineChange: (WebSearchEngine) -> Unit,
    searxngUrl: String,
    onSearxngUrlChange: (String) -> Unit,
    apiKey: String,
    onSaveApiKey: (WebSearchEngine, String) -> Unit
) {
    var keyInput by remember(apiKey, currentEngine) { mutableStateOf(apiKey) }
    var showPassword by remember { mutableStateOf(false) }
    val textFieldColors = darkSettingsFieldColors()

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Enable Web Access",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Allow agent to search online docs and fetch web pages",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = onEnabledChange
        )
    }

    if (enabled) {
        Text(
            text = "Search Engine",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            WebSearchEngine.entries.forEach { engine ->
                FilterChip(
                    selected = currentEngine == engine,
                    onClick = { onEngineChange(engine) },
                    label = { Text(engine.displayName) },
                    leadingIcon = if (currentEngine == engine) {
                        { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else null
                )
            }
        }

        when (currentEngine) {
            WebSearchEngine.DUCKDUCKGO -> {
                Surface(
                    color = ObsidianSurface,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text(
                        text = "DuckDuckGo is free and works without an API key.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            WebSearchEngine.TAVILY, WebSearchEngine.BRAVE -> {
                OutlinedTextField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    label = { Text("${currentEngine.displayName} API Key") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    colors = textFieldColors,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showPassword) "Hide key" else "Show key"
                            )
                        }
                    }
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(
                        onClick = { onSaveApiKey(currentEngine, keyInput) },
                        enabled = keyInput.isNotBlank()
                    ) {
                        Text("Save Key")
                    }
                }
            }
            WebSearchEngine.SEARXNG -> {
                OutlinedTextField(
                    value = searxngUrl,
                    onValueChange = onSearxngUrlChange,
                    label = { Text("SearXNG Instance URL") },
                    placeholder = { Text("https://searx.example.com") },
                    shape = MaterialTheme.shapes.small,
                    colors = textFieldColors,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }
        }
    }
}

@Composable
internal fun CloudSyncDialogContent(
    syncAccount: SyncAccountInfo,
    isSyncing: Boolean,
    onConnectClick: () -> Unit,
    onSyncClick: () -> Unit,
    onRestoreClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onBackupClick: () -> Unit
) {
    if (syncAccount.isConnected) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = ObsidianSurface,
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AccountCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(34.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "@${syncAccount.username}",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val lastSyncTime = syncAccount.lastSyncedAt
                    val lastSyncText = if (lastSyncTime != null) {
                        val diff = System.currentTimeMillis() - lastSyncTime
                        when {
                            diff < 60_000 -> "Just now"
                            diff < 3600_000 -> "${diff / 60_000}m ago"
                            else -> "${diff / 3600_000}h ago"
                        }
                    } else {
                        "Never"
                    }
                    Text(
                        text = "Last synced: $lastSyncText",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(onClick = onDisconnectClick) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Logout,
                        contentDescription = "Disconnect",
                        tint = TerminalError
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onSyncClick,
                enabled = !isSyncing,
                modifier = Modifier.weight(1f)
            ) {
                if (isSyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Sync Now", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                }
            }

            OutlinedButton(
                onClick = onRestoreClick,
                enabled = !isSyncing,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Restore", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
            }
        }
    } else {
        Text(
            text = "Sync AI providers and encrypted API keys across devices using a private GitHub Gist (AES-256-GCM).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Button(
            onClick = onConnectClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Connect GitHub Sync")
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        TextButton(onClick = onBackupClick) {
            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Offline Encrypted Backup", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
internal fun AboutPrivacyDialogContent() {
    Text(
        text = "• API keys are encrypted via Android EncryptedSharedPreferences (Hardware Keystore).\n" +
            "• Each provider maintains its own separate API key and endpoint configuration.\n" +
            "• Projects, code, and chat history remain strictly local on device.",
        style = MaterialTheme.typography.bodySmall,
        color = MutedContent,
        lineHeight = 20.sp
    )
}

internal const val KODA_REPO_SLUG = "Sumit4codes/code_agent"
internal const val KODA_REPO_URL = "https://github.com/Sumit4codes/code_agent"
internal const val KODA_RELEASES_URL = "https://github.com/Sumit4codes/code_agent/releases/latest"

@Composable
internal fun RepoInfoDialogContent(
    onOpenUrl: (String) -> Unit,
    onCopyUrl: (String) -> Unit
) {
    val cardShape = MaterialTheme.shapes.small

    Text(
        text = "Android-native self-hosting AI coding agent and on-device Linux development environment.",
        style = MaterialTheme.typography.bodySmall,
        color = MutedContent,
        lineHeight = 19.sp
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(Color.Black.copy(alpha = 0.85f))
            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, cardShape)
            .padding(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = KODA_REPO_SLUG,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = KODA_REPO_URL,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalIconButton(
                    onClick = { onCopyUrl(KODA_REPO_URL) },
                    modifier = Modifier.size(48.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy repository URL",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("v1.1.1", "GPL-3.0", "Android 8.0+", "Kotlin & Compose").forEach { badge ->
                    Box(
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(CyberCyanDim.copy(alpha = 0.16f))
                            .border(0.75.dp, ProviderBlueAccent.copy(alpha = 0.35f), MaterialTheme.shapes.extraSmall)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedButton(
            onClick = { onOpenUrl(KODA_RELEASES_URL) },
            modifier = Modifier.weight(1f),
            shape = MaterialTheme.shapes.small
        ) {
            Icon(Icons.Default.NewReleases, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Releases", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
        }

        Button(
            onClick = { onOpenUrl(KODA_REPO_URL) },
            modifier = Modifier.weight(1f),
            shape = MaterialTheme.shapes.small,
            colors = ButtonDefaults.buttonColors(
                containerColor = CyberCyanDim,
                contentColor = Color.White
            )
        ) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("GitHub", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun darkSettingsFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.secondary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
    focusedContainerColor = Color.Black.copy(alpha = 0.90f),
    unfocusedContainerColor = Color.Black.copy(alpha = 0.75f),
    focusedTextColor = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
    focusedLabelColor = MaterialTheme.colorScheme.secondary,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedPlaceholderColor = ContentTertiary,
    unfocusedPlaceholderColor = ContentTertiary,
    focusedTrailingIconColor = MaterialTheme.colorScheme.secondary,
    unfocusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant
)

@Composable
internal fun GitConfigDialogContent(
    gitState: GitSettingsUiState,
    syncAccount: SyncAccountInfo,
    onSaveGlobalConfig: (userName: String, userEmail: String, defaultBranch: String, pullRebase: Boolean) -> Unit,
    onFillFromCloudSync: () -> Unit,
    onSaveHostCredential: (host: String, username: String, token: String) -> Unit,
    onRemoveHostCredential: (host: String) -> Unit,
    onGenerateSshKey: () -> Unit,
    onRemoveSshKey: () -> Unit,
    onInstallSshClient: () -> Unit,
    onCopySshPublicKey: (String) -> Unit,
    onSelectProject: (String) -> Unit,
    onRefreshProject: () -> Unit,
    onInitProjectGit: () -> Unit,
    onSaveProjectOrigin: (String) -> Unit,
    onSaveProjectLocalIdentity: (name: String, email: String) -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        GitSegmentedTabBar(
            selectedTab = selectedTab,
            projectCount = gitState.projects.size,
            onSelectTab = { selectedTab = it }
        )

        if (gitState.isBusy) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(MaterialTheme.shapes.extraSmall),
                color = MaterialTheme.colorScheme.secondary,
                trackColor = MaterialTheme.colorScheme.outlineVariant
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (selectedTab == 0) {
                GitGlobalTabContent(
                    gitState = gitState,
                    syncAccount = syncAccount,
                    onSaveGlobalConfig = onSaveGlobalConfig,
                    onFillFromCloudSync = onFillFromCloudSync,
                    onSaveHostCredential = onSaveHostCredential,
                    onRemoveHostCredential = onRemoveHostCredential,
                    onGenerateSshKey = onGenerateSshKey,
                    onRemoveSshKey = onRemoveSshKey,
                    onInstallSshClient = onInstallSshClient,
                    onCopySshPublicKey = onCopySshPublicKey
                )
            } else {
                GitProjectsTabContent(
                    gitState = gitState,
                    onSelectProject = onSelectProject,
                    onRefreshProject = onRefreshProject,
                    onInitProjectGit = onInitProjectGit,
                    onSaveProjectOrigin = onSaveProjectOrigin,
                    onSaveProjectLocalIdentity = onSaveProjectLocalIdentity
                )
            }
        }
    }
}

@Composable
private fun GitSegmentedTabBar(
    selectedTab: Int,
    projectCount: Int,
    onSelectTab: (Int) -> Unit
) {
    val tabs = listOf(
        "Global" to Icons.Default.Public,
        "Projects ($projectCount)" to Icons.Default.FolderOpen
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(Color.Black.copy(alpha = 0.72f))
            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        tabs.forEachIndexed { index, (label, icon) ->
            val selected = selectedTab == index
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(MaterialTheme.shapes.small)
                    .background(
                        if (selected) CyberCyanDim.copy(alpha = 0.25f) else Color.Transparent
                    )
                    .border(
                        width = if (selected) 0.75.dp else 0.dp,
                        color = if (selected) MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f) else Color.Transparent,
                        shape = MaterialTheme.shapes.small
                    )
                    .expressiveClickable { onSelectTab(index) }
                    .padding(vertical = 8.dp, horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun GitGlobalTabContent(
    gitState: GitSettingsUiState,
    syncAccount: SyncAccountInfo,
    onSaveGlobalConfig: (String, String, String, Boolean) -> Unit,
    onFillFromCloudSync: () -> Unit,
    onSaveHostCredential: (String, String, String) -> Unit,
    onRemoveHostCredential: (String) -> Unit,
    onGenerateSshKey: () -> Unit,
    onRemoveSshKey: () -> Unit,
    onInstallSshClient: () -> Unit,
    onCopySshPublicKey: (String) -> Unit
) {
    val cfg = gitState.globalConfig
    var userName by remember(cfg.userName) { mutableStateOf(cfg.userName) }
    var userEmail by remember(cfg.userEmail) { mutableStateOf(cfg.userEmail) }
    var defaultBranch by remember(cfg.defaultBranch) { mutableStateOf(cfg.defaultBranch.ifBlank { "main" }) }
    var pullRebase by remember(cfg.pullRebase) { mutableStateOf(cfg.pullRebase) }

    // 1. Identity & Defaults
    Surface(
        shape = MaterialTheme.shapes.small,
        color = Color.Black.copy(alpha = 0.55f),
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Global Author & Defaults",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (syncAccount.isConnected && (!syncAccount.username.isNullOrBlank() || !syncAccount.email.isNullOrBlank())) {
                    Box(
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(AntirouteGreen.copy(alpha = 0.18f))
                            .border(0.75.dp, TerminalEmerald.copy(alpha = 0.45f), MaterialTheme.shapes.extraSmall)
                            .expressiveClickable { onFillFromCloudSync() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "Use @${syncAccount.username ?: "Sync"}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = SuccessTextLight,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            OutlinedTextField(
                value = userName,
                onValueChange = { userName = it },
                label = { Text("Author Name (user.name)") },
                placeholder = { Text("Jane Developer") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = darkSettingsFieldColors()
            )

            OutlinedTextField(
                value = userEmail,
                onValueChange = { userEmail = it },
                label = { Text("Author Email (user.email)") },
                placeholder = { Text("jane@example.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
                colors = darkSettingsFieldColors()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = defaultBranch,
                    onValueChange = { defaultBranch = it },
                    label = { Text("Default Branch") },
                    placeholder = { Text("main") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = darkSettingsFieldColors()
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Rebase",
                        style = MaterialTheme.typography.labelMedium,
                        color = MutedContent,
                        maxLines = 1,
                        softWrap = false
                    )
                    Switch(
                        checked = pullRebase,
                        onCheckedChange = { pullRebase = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = AntirouteGreen,
                            uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    )
                }
            }

            Button(
                onClick = { onSaveGlobalConfig(userName, userEmail, defaultBranch, pullRebase) },
                enabled = !gitState.isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AntirouteGreen,
                    contentColor = Color.White
                )
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save Global Identity", maxLines = 1, softWrap = false)
            }
        }
    }

    // 2. HTTPS Access Tokens (PATs)
    var selectedPreset by rememberSaveable { mutableStateOf(GitHostPreset.GITHUB) }
    var hostInput by rememberSaveable { mutableStateOf(GitHostPreset.GITHUB.host) }
    var credUserInput by rememberSaveable { mutableStateOf("") }
    var credTokenInput by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }

    Surface(
        shape = MaterialTheme.shapes.small,
        color = Color.Black.copy(alpha = 0.55f),
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "HTTPS Personal Access Tokens",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Enables HTTPS git clone/push without repeated password prompts.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GitHostPreset.entries.forEach { preset ->
                    val isSelected = selectedPreset == preset
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            selectedPreset = preset
                            hostInput = if (preset == GitHostPreset.CUSTOM) "" else preset.host
                        },
                        label = {
                            Text(
                                text = preset.displayName,
                                maxLines = 1,
                                softWrap = false
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = CyberCyanDim.copy(alpha = 0.28f),
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            containerColor = ObsidianSurface,
                            labelColor = MutedContent
                        )
                    )
                }
            }

            if (selectedPreset == GitHostPreset.CUSTOM) {
                OutlinedTextField(
                    value = hostInput,
                    onValueChange = { hostInput = it },
                    label = { Text("Git Host Domain") },
                    placeholder = { Text("git.company.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = darkSettingsFieldColors()
                )
            }

            OutlinedTextField(
                value = credUserInput,
                onValueChange = { credUserInput = it },
                label = { Text("Username") },
                placeholder = { Text(if (selectedPreset == GitHostPreset.GITLAB) "oauth2 or username" else "octocat") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = darkSettingsFieldColors()
            )

            OutlinedTextField(
                value = credTokenInput,
                onValueChange = { credTokenInput = it },
                label = { Text("Access Token / PAT") },
                placeholder = { Text("ghp_...") },
                singleLine = true,
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showToken = !showToken }) {
                        Icon(
                            imageVector = if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (showToken) "Hide token" else "Show token"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = darkSettingsFieldColors()
            )

            OutlinedButton(
                onClick = {
                    val targetHost = if (selectedPreset == GitHostPreset.CUSTOM) hostInput else selectedPreset.host
                    onSaveHostCredential(targetHost, credUserInput, credTokenInput)
                    if (credUserInput.isNotBlank() && credTokenInput.isNotBlank() && targetHost.isNotBlank()) {
                        credTokenInput = ""
                    }
                },
                enabled = !gitState.isBusy && hostInput.isNotBlank() && credUserInput.isNotBlank() && credTokenInput.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small
            ) {
                Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save Host Token", maxLines = 1, softWrap = false)
            }

            if (gitState.credentials.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    gitState.credentials.forEach { cred ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .background(ObsidianSurface.copy(alpha = 0.85f))
                                .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cred.host,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "User: ${cred.username}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onRemoveHostCredential(cred.host) },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "Remove ${cred.host}",
                                    tint = TerminalError,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 3. SSH Keypair
    Surface(
        shape = MaterialTheme.shapes.small,
        color = Color.Black.copy(alpha = 0.55f),
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "SSH Keypair",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                gitState.sshKeyInfo?.let { info ->
                    Box(
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(CyberCyanDim.copy(alpha = 0.2f))
                            .border(0.75.dp, ProviderBlueAccent.copy(alpha = 0.4f), MaterialTheme.shapes.extraSmall)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = info.algorithm.ifBlank { "SSH" },
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            val sshKeyInfo = gitState.sshKeyInfo
            if (sshKeyInfo == null) {
                Text(
                    text = "Generate an SSH key on-device to clone & push via git@github.com or other SSH remotes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onGenerateSshKey,
                    enabled = !gitState.isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyberCyanDim,
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Default.VpnKey, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Generate SSH Key", maxLines = 1, softWrap = false)
                }
            } else {
                if (sshKeyInfo.fingerprint.isNotBlank()) {
                    Text(
                        text = sshKeyInfo.fingerprint,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.75f))
                        .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                        .padding(10.dp)
                ) {
                    Text(
                        text = sshKeyInfo.publicKey,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        ),
                        color = MutedContent,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onCopySshPublicKey(sshKeyInfo.publicKey) },
                        modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyberCyanDim,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Public Key", maxLines = 1, softWrap = false)
                    }

                    OutlinedButton(
                        onClick = onGenerateSshKey,
                        enabled = !gitState.isBusy,
                        shape = MaterialTheme.shapes.small,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Regenerate SSH Key", modifier = Modifier.size(16.dp))
                    }

                    OutlinedButton(
                        onClick = onRemoveSshKey,
                        enabled = !gitState.isBusy,
                        shape = MaterialTheme.shapes.small,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TerminalError)
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete SSH Key", modifier = Modifier.size(16.dp))
                    }
                }
            }

            if (!gitState.isSshClientInstalled) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(TerminalWarning.copy(alpha = 0.14f))
                        .border(0.75.dp, TerminalWarning.copy(alpha = 0.45f), MaterialTheme.shapes.small)
                        .padding(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "OpenSSH client (ssh) is not installed in your Linux terminal yet. Install it to clone and push via git@ SSH remotes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = WarningAmberLight
                        )
                        if (gitState.isInstallingSshClient) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .clip(MaterialTheme.shapes.extraSmall),
                                color = WarningAmberLight,
                                trackColor = MaterialTheme.colorScheme.outlineVariant
                            )
                            gitState.sshInstallStatus?.takeIf { it.isNotBlank() }?.let { statusLine ->
                                Text(
                                    text = statusLine,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MutedContent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else {
                            Button(
                                onClick = onInstallSshClient,
                                enabled = !gitState.isBusy,
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.small,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = TerminalWarning,
                                    contentColor = Color.Black
                                )
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Install OpenSSH Client", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GitProjectsTabContent(
    gitState: GitSettingsUiState,
    onSelectProject: (String) -> Unit,
    onRefreshProject: () -> Unit,
    onInitProjectGit: () -> Unit,
    onSaveProjectOrigin: (String) -> Unit,
    onSaveProjectLocalIdentity: (String, String) -> Unit
) {
    if (gitState.projects.isEmpty()) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = Color.Black.copy(alpha = 0.55f),
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FolderOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = "No Projects Found",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Create or import a workspace project first to configure per-project Git remotes and identity.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        gitState.projects.forEach { project ->
            val selected = project.id == gitState.selectedProjectId
            FilterChip(
                selected = selected,
                onClick = { onSelectProject(project.id) },
                label = {
                    Text(
                        text = project.name,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = CyberCyanDim.copy(alpha = 0.28f),
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    containerColor = ObsidianSurface,
                    labelColor = MutedContent
                )
            )
        }
    }

    val status = gitState.selectedRepoStatus
    if (status != null) {
        var originUrl by remember(status.projectId, status.originUrl) { mutableStateOf(status.originUrl) }
        var localName by remember(status.projectId, status.localUserName) { mutableStateOf(status.localUserName) }
        var localEmail by remember(status.projectId, status.localUserEmail) { mutableStateOf(status.localUserEmail) }

        Surface(
            shape = MaterialTheme.shapes.small,
            color = Color.Black.copy(alpha = 0.55f),
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = status.projectName,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = status.projectPath,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onRefreshProject,
                        enabled = !gitState.isBusy,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh repository status",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(
                            if (status.isGitRepo) AntirouteGreen.copy(alpha = 0.18f)
                            else TerminalWarning.copy(alpha = 0.18f)
                        )
                        .border(
                            0.75.dp,
                            if (status.isGitRepo) TerminalEmerald.copy(alpha = 0.45f)
                            else TerminalWarning.copy(alpha = 0.45f),
                            MaterialTheme.shapes.extraSmall
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (status.isGitRepo) {
                            "Git initialized · branch ${status.currentBranch.ifBlank { "main" }}"
                        } else {
                            "Not a Git repository"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = if (status.isGitRepo) SuccessTextLight else WarningAmberLight,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!status.isGitRepo) {
                    Button(
                        onClick = onInitProjectGit,
                        enabled = !gitState.isBusy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AntirouteGreen,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Initialize Git Repository", maxLines = 1, softWrap = false)
                    }
                } else {
                    OutlinedTextField(
                        value = originUrl,
                        onValueChange = { originUrl = it },
                        label = { Text("Remote Origin URL") },
                        placeholder = { Text("https://github.com/user/repo.git") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = darkSettingsFieldColors()
                    )

                    Button(
                        onClick = { onSaveProjectOrigin(originUrl) },
                        enabled = !gitState.isBusy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyberCyanDim,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save Origin Remote", maxLines = 1, softWrap = false)
                    }

                    val sshRemoteCandidate = remember(status.originUrl, gitState.sshKeyInfo) {
                        if (gitState.sshKeyInfo != null) {
                            GitEnvironmentManager.convertHttpsRemoteToSsh(status.originUrl)
                        } else {
                            null
                        }
                    }
                    if (sshRemoteCandidate != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .background(CyberCyanDim.copy(alpha = 0.12f))
                                .border(0.75.dp, ProviderBlueAccent.copy(alpha = 0.35f), MaterialTheme.shapes.small)
                                .padding(10.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Origin currently uses HTTPS, so Git will use HTTPS/PAT instead of your SSH key.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedContent
                                )
                                OutlinedButton(
                                    onClick = {
                                        originUrl = sshRemoteCandidate
                                        onSaveProjectOrigin(sshRemoteCandidate)
                                    },
                                    enabled = !gitState.isBusy,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Icon(Icons.Default.VpnKey, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Switch Origin to SSH ($sshRemoteCandidate)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                    Text(
                        text = "Per-Project Author Override (Optional)",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = MutedContent
                    )

                    OutlinedTextField(
                        value = localName,
                        onValueChange = { localName = it },
                        label = { Text("Local user.name") },
                        placeholder = { Text("Inherit global config") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = darkSettingsFieldColors()
                    )

                    OutlinedTextField(
                        value = localEmail,
                        onValueChange = { localEmail = it },
                        label = { Text("Local user.email") },
                        placeholder = { Text("Inherit global config") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth(),
                        colors = darkSettingsFieldColors()
                    )

                    OutlinedButton(
                        onClick = { onSaveProjectLocalIdentity(localName, localEmail) },
                        enabled = !gitState.isBusy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text("Save Project Author", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
internal fun VoiceInputPreferencesDialogContent(
    selectedEngine: SttEngine,
    downloadState: MoonshineDownloadState,
    onSelectEngine: (SttEngine) -> Unit,
    onDownloadMoonshine: () -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteMoonshine: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SttEngine.entries.forEach { engine ->
            val isSelected = selectedEngine == engine
            val isMoonshine = engine == SttEngine.MOONSHINE_TINY
            val isMoonshineReady = downloadState is MoonshineDownloadState.Downloaded

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .expressiveClickable {
                        if (!isMoonshine || isMoonshineReady) {
                            onSelectEngine(engine)
                        }
                    },
                shape = MaterialTheme.shapes.small,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                } else {
                    Color.Black
                },
                border = BorderStroke(
                    1.dp,
                    if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = {
                                if (!isMoonshine || isMoonshineReady) {
                                    onSelectEngine(engine)
                                }
                            },
                            enabled = !isMoonshine || isMoonshineReady
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = engine.displayName,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = engine.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (isMoonshine) {
                        when (downloadState) {
                            MoonshineDownloadState.NotDownloaded -> {
                                Button(
                                    onClick = onDownloadMoonshine,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Download Model (~35 MB)")
                                }
                            }
                            is MoonshineDownloadState.Downloading -> {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    LinearProgressIndicator(
                                        progress = { downloadState.progress.coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Downloading ${downloadState.currentFile} (${(downloadState.progress * 100).toInt()}%)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(onClick = onCancelDownload) {
                                            Text("Cancel")
                                        }
                                    }
                                }
                            }
                            is MoonshineDownloadState.Downloaded -> {
                                val sizeMb = downloadState.sizeBytes / (1024.0 * 1024.0)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Downloaded · ${"%.1f".format(sizeMb)} MB (auto-unloads after 60s idle)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TerminalEmerald,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = onDeleteMoonshine) {
                                        Text("Delete", color = ErrorTextLight)
                                    }
                                }
                            }
                            is MoonshineDownloadState.Error -> {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = downloadState.message,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ErrorTextLight
                                    )
                                    OutlinedButton(
                                        onClick = onDownloadMoonshine,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = MaterialTheme.shapes.small
                                    ) {
                                        Text("Retry Download")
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
