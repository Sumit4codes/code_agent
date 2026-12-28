package com.koda.dev.feature.projects

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koda.dev.core.common.compactStoragePath
import com.koda.dev.core.common.formatRelativeTime
import com.koda.dev.core.common.middleEllipsizedPath
import com.koda.dev.core.model.Project
import com.koda.dev.core.model.QuickChatWorkspace
import com.koda.dev.core.ui.material.LocalFloatingNavBarClearance
import com.koda.dev.core.ui.material.FloatingSurface
import com.koda.dev.core.ui.material.expressiveClickable
import com.koda.dev.core.ui.theme.KodaDevTheme
import com.koda.dev.core.ui.theme.TerminalWarning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

fun hasFullStoragePermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        true
    }
}

fun requestFullStoragePermission(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        try {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            context.startActivity(intent)
        }
    } else {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        context.startActivity(intent)
    }
}

private enum class ProjectsSection(val label: String) {
    PROJECTS("Projects"),
    QUICK_CHATS("Quick Chats")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(
    viewModel: ProjectsViewModel = hiltViewModel(),
    onProjectSelected: ((Project) -> Unit)? = null,
    onChatWithProject: ((Project) -> Unit)? = null
) {
    val context = LocalContext.current
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val quickChats by viewModel.quickChats.collectAsStateWithLifecycle()

    var hasPermission by rememberSaveable { mutableStateOf(hasFullStoragePermission(context)) }
    var selectedSection by rememberSaveable { mutableStateOf(ProjectsSection.PROJECTS) }
    var showFolderDialog by rememberSaveable { mutableStateOf(false) }
    var projectToDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val projectToDelete = (projects + quickChats).firstOrNull { it.id == projectToDeleteId }


    LifecycleResumeEffect(Unit) {
        hasPermission = hasFullStoragePermission(context)
        onPauseOrDispose { }
    }

    val layoutDirection = LocalLayoutDirection.current
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val navBarsBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val floatingNavClearance = LocalFloatingNavBarClearance.current
    val openFolderAction: () -> Unit = {
        if (!hasPermission) {
            requestFullStoragePermission(context)
        } else {
            showFolderDialog = true
        }
    }
    val startQuickChatAction: () -> Unit = {
        viewModel.startQuickChat { workspace ->
            onChatWithProject?.invoke(workspace) ?: onProjectSelected?.invoke(workspace)
        }
    }
    val activeItemsEmpty = when (selectedSection) {
        ProjectsSection.PROJECTS -> projects.isEmpty()
        ProjectsSection.QUICK_CHATS -> quickChats.isEmpty()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
        // Floating Material 3 Top Bar
        val topBarShape = MaterialTheme.shapes.extraLarge
        FloatingSurface(
            shape = topBarShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            shadowElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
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
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Image(
                                    painter = painterResource(id = com.koda.dev.app.core.ui.R.drawable.ic_koda_logo),
                                    contentDescription = "Koda Dev Logo",
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }

                        Text(
                            text = "Koda Dev",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
            )
        }
        },
        floatingActionButton = {
            if (!activeItemsEmpty) {
                ExtendedFloatingActionButton(
                    onClick = if (selectedSection == ProjectsSection.PROJECTS) openFolderAction else startQuickChatAction,
                    shape = MaterialTheme.shapes.medium,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .padding(
                            bottom = (if (floatingNavClearance > 0.dp) floatingNavClearance else 82.dp) + navBarsBottomInset
                        ),
                    icon = {
                        Icon(
                            imageVector = if (selectedSection == ProjectsSection.PROJECTS) {
                                Icons.Default.Add
                            } else {
                                Icons.Default.Bolt
                            },
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    text = {
                        Text(
                            text = if (selectedSection == ProjectsSection.PROJECTS) {
                                "Open folder"
                            } else {
                                "New quick chat"
                            },
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                )
            }
        }
    ) { scaffoldPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
        // Scrolling Project Content Stream
        LazyColumn(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxHeight()
                .widthIn(max = 840.dp),
            contentPadding = PaddingValues(
                start = 14.dp + safeInsets.calculateStartPadding(layoutDirection),
                end = 14.dp + safeInsets.calculateEndPadding(layoutDirection),
                top = scaffoldPadding.calculateTopPadding() + 8.dp,
                bottom = scaffoldPadding.calculateBottomPadding() +
                    (if (floatingNavClearance > 0.dp) floatingNavClearance else 82.dp) +
                    (if (!activeItemsEmpty) 80.dp else 12.dp) +
                    navBarsBottomInset
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Segmented toggle separating Regular Projects and Quick Chats
            item(key = "section_toggle") {
                WorkspaceSegmentedToggle(
                    selected = selectedSection,
                    projectsCount = projects.size,
                    quickChatsCount = quickChats.size,
                    onSelect = { selectedSection = it }
                )
            }

            when (selectedSection) {
                ProjectsSection.PROJECTS -> {
                    // Permission Alert Banner (suppressed when empty — the empty state CTA handles it)
                    if (!hasPermission && projects.isNotEmpty()) {
                        item(key = "permission_banner") {
                            StorageAccessBanner(
                                onRequestPermission = { requestFullStoragePermission(context) }
                            )
                        }
                    }

                    if (projects.isEmpty()) {
                        item(key = "empty_projects") {
                            EmptyProjectsState(
                                hasPermission = hasPermission,
                                onOpenFolderClick = openFolderAction
                            )
                        }
                    } else {
                        items(projects, key = { it.id }, contentType = { "project" }) { project ->
                            ProjectCard(
                                project = project,
                                isQuickChat = false,
                                onBrowse = {
                                    viewModel.markProjectOpened(project)
                                    onProjectSelected?.invoke(project)
                                },
                                onChat = {
                                    viewModel.markProjectOpened(project)
                                    onChatWithProject?.invoke(project) ?: onProjectSelected?.invoke(project)
                                },
                                onDelete = { projectToDeleteId = project.id }
                            )
                        }
                    }
                }
                ProjectsSection.QUICK_CHATS -> {
                    if (quickChats.isEmpty()) {
                        item(key = "empty_quick_chats") {
                            EmptyQuickChatsState(
                                onStartQuickChatClick = startQuickChatAction
                            )
                        }
                    } else {
                        items(quickChats, key = { it.id }, contentType = { "quick_chat" }) { chat ->
                            ProjectCard(
                                project = chat,
                                isQuickChat = true,
                                onBrowse = {
                                    viewModel.markProjectOpened(chat)
                                    onProjectSelected?.invoke(chat)
                                },
                                onChat = {
                                    viewModel.markProjectOpened(chat)
                                    onChatWithProject?.invoke(chat) ?: onProjectSelected?.invoke(chat)
                                },
                                onDelete = { projectToDeleteId = chat.id }
                            )
                        }
                    }
                }
            }
        }

        }
    }

    if (showFolderDialog) {
        DirectoryPickerDialog(
            onDismiss = { showFolderDialog = false },
            onFolderSelected = { selectedDir ->
                showFolderDialog = false
                viewModel.addProject(selectedDir.absolutePath, selectedDir.name)
            }
        )
    }

    projectToDelete?.let { project ->
        val isQuickChat = QuickChatWorkspace.isQuickChat(project)
        DeleteProjectConfirmationDialog(
            project = project,
            isQuickChat = isQuickChat,
            onDismiss = { projectToDeleteId = null },
            onConfirm = {
                if (isQuickChat) {
                    viewModel.removeQuickChat(project)
                } else {
                    viewModel.removeProject(project)
                }
                projectToDeleteId = null
            }
        )
    }
}

@Composable
private fun WorkspaceSegmentedToggle(
    selected: ProjectsSection,
    projectsCount: Int,
    quickChatsCount: Int,
    onSelect: (ProjectsSection) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ProjectsSection.entries.forEach { section ->
                val isSelected = selected == section
                val count = if (section == ProjectsSection.PROJECTS) projectsCount else quickChatsCount
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(CircleShape)
                        .expressiveClickable { onSelect(section) },
                    shape = CircleShape,
                    color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (count > 0) "${section.label} ($count)" else section.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/** Formats a project's URI/path into a compact display path, abbreviating primary external storage and omitting redundant trailing folder name when it matches [projectName]. */
internal fun compactProjectPath(
    treeUri: String,
    projectName: String = "",
    maxChars: Int = 34
): String {
    val rawPath = treeUri.removePrefix("file://").trimEnd('/').ifEmpty { "/" }
    val displayPath = if (projectName.isNotBlank() && rawPath != "/") {
        val lastSlash = rawPath.lastIndexOf('/')
        val baseName = if (lastSlash >= 0) rawPath.substring(lastSlash + 1) else rawPath
        if (baseName == projectName && lastSlash > 0) {
            rawPath.substring(0, lastSlash)
        } else {
            rawPath
        }
    } else {
        rawPath
    }
    return middleEllipsizedPath(compactStoragePath(displayPath), maxChars)
}

/**
 * Material 3 Delete Project Confirmation Dialog.
 * Prompts user to confirm deletion before removing the workspace from the app.
 */
@Composable
private fun DeleteProjectConfirmationDialog(
    project: Project,
    isQuickChat: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val dialogShape = MaterialTheme.shapes.extraLarge

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(0.92f),
            shape = dialogShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(40.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.20f)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Text(
                            text = if (isQuickChat) "Delete Quick Chat?" else "Delete Project?",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                        Text(
                            text = if (isQuickChat) {
                                "Are you sure you want to delete \"${project.name}\"?"
                            } else {
                                "Are you sure you want to remove \"${project.name}\" from Koda Dev?"
                            },
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = 20.sp
                        )
                        if (!isQuickChat) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = middleEllipsizedPath(project.treeUri.removePrefix("file://")),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (isQuickChat) {
                                "This will permanently delete this chat history and its private scratch files."
                            } else {
                                "Your files on disk will not be deleted."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isQuickChat) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text("Cancel")
                    }

                    Button(
                        onClick = onConfirm,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) {
                        Text("Delete", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/**
 * Material 3 Expressive Project Card with elevated tonal surface, leading AI Chat indicator,
 * compact path/recency context, direct file browser action, and muted remove button.
 */
@Composable
private fun ProjectCard(
    project: Project,
    isQuickChat: Boolean = false,
    onBrowse: () -> Unit,
    onChat: () -> Unit,
    onDelete: () -> Unit
) {
    val cardShape = MaterialTheme.shapes.medium
    val displayPath = remember(project.treeUri, project.name, isQuickChat) {
        if (isQuickChat) "Private scratch folder" else compactProjectPath(project.treeUri, project.name)
    }
    val relativeTime = remember(project.lastOpened) { formatRelativeTime(project.lastOpened) }

    Card(
        onClick = onChat,
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.size(42.dp),
                shape = CircleShape,
                color = if (isQuickChat) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                },
                border = BorderStroke(
                    1.dp,
                    if (isQuickChat) {
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                    }
                )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isQuickChat) Icons.Default.Bolt else Icons.AutoMirrored.Filled.Chat,
                        contentDescription = "Open AI chat for ${project.name}",
                        modifier = Modifier.size(19.dp),
                        tint = if (isQuickChat) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        }
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = displayPath,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (relativeTime.isNotEmpty()) {
                        Text(
                            text = "· $relativeTime",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            maxLines = 1
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalIconButton(
                    onClick = onBrowse,
                    modifier = Modifier.size(48.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = "Browse files in ${project.name}",
                        modifier = Modifier.size(19.dp)
                    )
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete project ${project.name}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}

/**
 * Material 3 Storage Permission Warning Banner.
 */
@Composable
private fun StorageAccessBanner(
    onRequestPermission: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = TerminalWarning.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, TerminalWarning.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = TerminalWarning,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Full Storage Access Required",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Koda Dev needs All Files Access so AI coding agents, terminal tools, and git can read and edit your projects.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(
                    containerColor = TerminalWarning,
                    contentColor = Color.Black
                ),
                shape = MaterialTheme.shapes.small
            ) {
                Text(
                    "Grant All Files Access",
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/**
 * Material 3 Empty Workspace State card.
 */
@Composable
private fun EmptyProjectsState(
    hasPermission: Boolean = true,
    onOpenFolderClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.size(64.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            Text(
                text = "No projects yet",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = if (hasPermission) {
                    "Open a folder on your device to chat with AI, edit files, and run terminal commands."
                } else {
                    "Grant All Files Access to open local folders."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = onOpenFolderClick,
                shape = MaterialTheme.shapes.small
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (hasPermission) "Open Folder" else "Grant Storage Access")
            }
        }
    }
}

@Composable
private fun EmptyQuickChatsState(
    onStartQuickChatClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.size(64.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }

            Text(
                text = "No quick chats yet",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = "Start a chat instantly with its own private scratch folder. Files stay inside Koda Dev and work with Editor and Terminal.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = onStartQuickChatClick,
                shape = MaterialTheme.shapes.small
            ) {
                Icon(
                    imageVector = Icons.Default.Bolt,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Start Quick Chat")
            }
        }
    }
}

@Composable
fun DirectoryPickerDialog(
    onDismiss: () -> Unit,
    onFolderSelected: (File) -> Unit
) {
    val defaultDir = remember {
        val ext = Environment.getExternalStorageDirectory()
        if (ext != null && ext.exists()) ext else File("/storage/emulated/0")
    }

    val fileSaver = remember {
        Saver<File, String>(save = { it.absolutePath }, restore = { File(it) })
    }
    var currentDir by rememberSaveable(stateSaver = fileSaver) { mutableStateOf(defaultDir) }
    var pathInput by rememberSaveable { mutableStateOf(defaultDir.absolutePath) }
    var pathError by rememberSaveable { mutableStateOf(false) }
    val pickerScope = rememberCoroutineScope()

    // Directory listing off the main thread; null while loading.
    val subdirectories by produceState<List<File>?>(initialValue = null, currentDir) {
        value = withContext(Dispatchers.IO) {
            try {
                currentDir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }
                    ?.sortedBy { it.name.lowercase() }
            } catch (_: Exception) {
                null
            }
        }
    }

    val dialogShape = MaterialTheme.shapes.extraLarge

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(0.92f),
            shape = dialogShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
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
                            modifier = Modifier.size(40.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }

                        Column {
                            Text(
                                text = "Open Project",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Browse to a folder and select it",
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
                            contentDescription = "Close dialog",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // Direct Path Input — validated on IME Done, not on every keystroke
                OutlinedTextField(
                    value = pathInput,
                    onValueChange = {
                        pathInput = it
                        pathError = false
                    },
                    label = { Text("Folder Path") },
                    singleLine = true,
                    isError = pathError,
                    supportingText = if (pathError) {
                        { Text("Folder does not exist") }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            pickerScope.launch {
                                val f = File(pathInput)
                                val valid = withContext(Dispatchers.IO) { f.exists() && f.isDirectory }
                                if (valid) {
                                    currentDir = f
                                    pathError = false
                                } else {
                                    pathError = true
                                }
                            }
                        }
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )

                // Quick jump shortcuts
                val shortcutDirs by produceState<List<Pair<String, File>>>(emptyList()) {
                    value = withContext(Dispatchers.IO) {
                        val ext = Environment.getExternalStorageDirectory()
                        listOf(
                            "Storage" to ext,
                            "Download" to File(ext, "Download"),
                            "Documents" to File(ext, "Documents")
                        ).filter { it.second != null && it.second.exists() && it.second.canRead() }
                    }
                }

                if (shortcutDirs.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        shortcutDirs.forEach { (label, dir) ->
                            FilterChip(
                                selected = currentDir.absolutePath == dir.absolutePath,
                                onClick = {
                                    currentDir = dir
                                    pathInput = dir.absolutePath
                                    pathError = false
                                },
                                label = {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium)
                                    )
                                }
                            )
                        }
                    }
                }

                // Subdirectories listing card
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                ) {
                    LazyColumn(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                        val parentDir = currentDir.parentFile
                        if (parentDir != null && parentDir.canRead()) {
                            item(key = "..") {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .expressiveClickable {
                                            currentDir = parentDir
                                            pathInput = parentDir.absolutePath
                                            pathError = false
                                        }
                                        .heightIn(min = 48.dp)
                                        .padding(horizontal = 10.dp, vertical = 12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowUpward,
                                        contentDescription = "Parent folder",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = ".. (${parentDir.name.ifEmpty { "/" }})",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        val dirs = subdirectories
                        if (dirs == null || dirs.isEmpty()) {
                            item {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        if (dirs == null) "Loading…" else "No subdirectories found",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            items(dirs, key = { it.absolutePath }, contentType = { "subdir" }) { dir ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .expressiveClickable {
                                            currentDir = dir
                                            pathInput = dir.absolutePath
                                            pathError = false
                                        }
                                        .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 12.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = dir.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // Footer action buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss, shape = MaterialTheme.shapes.small) {
                        Text("Cancel")
                    }

                    Spacer(Modifier.width(10.dp))

                    Button(
                        onClick = {
                            pickerScope.launch {
                                val target = File(pathInput.trim())
                                val isValidTarget = withContext(Dispatchers.IO) {
                                    target.exists() && target.isDirectory
                                }
                                if (isValidTarget) {
                                    onFolderSelected(target)
                                } else {
                                    pathError = true
                                }
                            }
                        },
                        shape = MaterialTheme.shapes.small
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Select Folder")
                    }
                }
            }
        }
    }
}

@Preview(name = "Project card", showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun ProjectCardPreview() {
    KodaDevTheme {
        ProjectCard(
            project = Project(
                id = "1",
                name = "code_agent",
                treeUri = "file:///storage/emulated/0/Downloads/code_agent",
                lastOpened = 0L
            ),
            onBrowse = {},
            onChat = {},
            onDelete = {}
        )
    }
}

@Preview(name = "Empty state", showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun EmptyProjectsStatePreview() {
    KodaDevTheme {
        EmptyProjectsState(onOpenFolderClick = {})
    }
}

@Preview(name = "Storage banner", showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun StorageAccessBannerPreview() {
    KodaDevTheme {
        StorageAccessBanner(onRequestPermission = {})
    }
}
