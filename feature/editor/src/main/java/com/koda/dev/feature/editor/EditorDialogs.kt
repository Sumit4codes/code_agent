package com.koda.dev.feature.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.koda.dev.core.files.FileNode

@Composable
private fun EditorModalContainer(
    icon: ImageVector,
    iconTint: Color,
    iconContainer: Color,
    title: String,
    subtitle: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f),
            shape = RoundedCornerShape(28.dp),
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
                            color = iconContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = iconTint,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Column {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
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
                            contentDescription = "Close",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                content()
            }
        }
    }
}

@Composable
fun CreateFileDialog(
    state: CreateFileDialogState,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    if (!state.isOpen) return
    var fileName by remember { mutableStateOf(state.initialName) }
    val extensions = listOf(".kt", ".py", ".js", ".ts", ".json", ".md", ".sh", ".c")
    val isValid = fileName.isNotBlank()

    EditorModalContainer(
        icon = Icons.AutoMirrored.Filled.NoteAdd,
        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
        iconContainer = MaterialTheme.colorScheme.primaryContainer,
        title = "Create New File",
        subtitle = "Enter file name with extension",
        onDismiss = onDismiss
    ) {
        OutlinedTextField(
            value = fileName,
            onValueChange = { fileName = it },
            label = { Text("File Name") },
            placeholder = { Text("e.g. Main.kt, utils.py") },
            singleLine = true,
            isError = state.error != null,
            supportingText = state.error?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            extensions.forEach { ext ->
                SuggestionChip(
                    onClick = {
                        val base = fileName.substringBeforeLast('.')
                        fileName = "$base$ext"
                    },
                    label = {
                        Text(
                            text = ext,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Cancel")
            }

            Button(
                onClick = { onCreate(fileName) },
                enabled = isValid,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Create", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun CreateFolderDialog(
    state: CreateFolderDialogState,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    if (!state.isOpen) return
    var folderName by remember { mutableStateOf(state.initialName) }
    val isValid = folderName.isNotBlank()

    EditorModalContainer(
        icon = Icons.Default.CreateNewFolder,
        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
        iconContainer = MaterialTheme.colorScheme.primaryContainer,
        title = "Create New Folder",
        subtitle = "Enter directory name",
        onDismiss = onDismiss
    ) {
        OutlinedTextField(
            value = folderName,
            onValueChange = { folderName = it },
            label = { Text("Folder Name") },
            placeholder = { Text("e.g. src, models, scripts") },
            singleLine = true,
            isError = state.error != null,
            supportingText = state.error?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Cancel")
            }

            Button(
                onClick = { onCreate(folderName) },
                enabled = isValid,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Create", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun RenameDialog(
    state: RenameDialogState,
    onDismiss: () -> Unit,
    onRename: (FileNode, String) -> Unit
) {
    val node = state.targetNode ?: return
    if (!state.isOpen) return
    var newName by remember { mutableStateOf(state.initialName) }
    val isValid = newName.isNotBlank() && newName != node.name

    EditorModalContainer(
        icon = Icons.Default.DriveFileRenameOutline,
        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
        iconContainer = MaterialTheme.colorScheme.primaryContainer,
        title = if (node.isDirectory) "Rename Folder" else "Rename File",
        subtitle = "Current: ${node.name}",
        onDismiss = onDismiss
    ) {
        OutlinedTextField(
            value = newName,
            onValueChange = { newName = it },
            label = { Text("New Name") },
            singleLine = true,
            isError = state.error != null,
            supportingText = state.error?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Cancel")
            }

            Button(
                onClick = { onRename(node, newName) },
                enabled = isValid,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Rename", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun DeleteConfirmationDialog(
    state: DeleteDialogState,
    onDismiss: () -> Unit,
    onConfirmDelete: (FileNode) -> Unit
) {
    val node = state.targetNode ?: return
    if (!state.isOpen) return

    EditorModalContainer(
        icon = Icons.Default.Delete,
        iconTint = MaterialTheme.colorScheme.onErrorContainer,
        iconContainer = MaterialTheme.colorScheme.errorContainer,
        title = if (node.isDirectory) "Delete Folder?" else "Delete File?",
        subtitle = "Action cannot be undone",
        onDismiss = onDismiss
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f))
        ) {
            Text(
                text = if (node.isDirectory) {
                    "Are you sure you want to permanently delete \"${node.name}\" and all of its contents?"
                } else {
                    "Are you sure you want to permanently delete \"${node.name}\"?"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 20.sp,
                modifier = Modifier.padding(14.dp)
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
                    .height(44.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Cancel")
            }

            Button(
                onClick = { onConfirmDelete(node) },
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(14.dp),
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

@Composable
fun UnsavedChangesDialog(
    state: UnsavedTabDialogState,
    onDismiss: () -> Unit,
    onDiscard: () -> Unit,
    onSaveAndClose: () -> Unit
) {
    val tab = state.tabToClose ?: return
    if (!state.isOpen) return

    EditorModalContainer(
        icon = Icons.Default.Warning,
        iconTint = Color(0xFFFF9800),
        iconContainer = Color(0x26E95420),
        title = "Unsaved Changes",
        subtitle = "Changes will be lost if not saved",
        onDismiss = onDismiss
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        ) {
            Text(
                text = "Do you want to save changes to \"${tab.name}\" before closing?",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 20.sp,
                modifier = Modifier.padding(14.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = onDiscard,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                    contentColor = MaterialTheme.colorScheme.error
                )
            ) {
                Text("Discard", fontWeight = FontWeight.SemiBold)
            }

            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Cancel")
            }

            Button(
                onClick = onSaveAndClose,
                modifier = Modifier
                    .weight(1.2f)
                    .height(44.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF238636),
                    contentColor = Color.White
                )
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        }
    }
}
