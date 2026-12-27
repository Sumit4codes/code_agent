package com.koda.dev.feature.chat.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koda.dev.core.agent.CoalescedPendingChange
import com.koda.dev.core.agent.PendingChangeCoalescer
import com.koda.dev.core.files.DiffEngine
import com.koda.dev.core.model.ChangeStatus
import com.koda.dev.core.model.ChangeType
import com.koda.dev.core.model.DiffLineType
import com.koda.dev.core.model.PendingChange
import com.koda.dev.core.ui.material.expressiveClickable
import com.koda.dev.core.ui.theme.LocalKodaSemanticColors

@Composable
fun PendingChangesBanner(
    changes: List<PendingChange>,
    onApproveAll: () -> Unit,
    onRejectAll: () -> Unit,
    onApprove: (PendingChange) -> Unit,
    onReject: (PendingChange) -> Unit,
    onRejectWithReason: ((PendingChange, String?) -> Unit)? = null,
    onRejectAllWithReason: ((String?) -> Unit)? = null,
    onApproveGroup: ((List<PendingChange>) -> Unit)? = null,
    onRejectGroupWithReason: ((List<PendingChange>, String?) -> Unit)? = null,
    onReviewDiffs: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val semanticColors = LocalKodaSemanticColors.current
    val coalesced = remember(changes) { PendingChangeCoalescer.coalesce(changes) }
    var expanded by remember { mutableStateOf(false) }
    var filePathToReject by remember { mutableStateOf<String?>(null) }
    var showRejectAllDialog by remember { mutableStateOf(false) }

    val bannerShape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = bannerShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            // Compact single-row header with inline quick actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { expanded = !expanded }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(semanticColors.diffModified)
                    )
                    Text(
                        text = "${coalesced.size} file${if (coalesced.size != 1) "s" else ""} changed",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (expanded) "Collapse" else "Expand",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (onReviewDiffs != null) {
                        Surface(
                            modifier = Modifier.expressiveClickable(onClick = onReviewDiffs),
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = "Review",
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }

                    Surface(
                        modifier = Modifier.expressiveClickable(onClick = onApproveAll),
                        shape = RoundedCornerShape(8.dp),
                        color = semanticColors.diffAddedBackground,
                        border = BorderStroke(1.dp, semanticColors.diffAdded.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "Apply",
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = semanticColors.diffAdded
                        )
                    }

                    Surface(
                        modifier = Modifier
                            .size(26.dp)
                            .expressiveClickable(onClick = { showRejectAllDialog = true }),
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Reject All",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            // Expandable file changes list
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    for (group in coalesced) {
                        PendingChangeItem(
                            group = group,
                            onApprove = {
                                if (onApproveGroup != null) {
                                    onApproveGroup(group.changes)
                                } else {
                                    group.changes.forEach { onApprove(it) }
                                }
                            },
                            // Item taps only select the file; the banner shows the reason dialog.
                            onReject = { filePathToReject = group.filePath }
                        )
                    }
                }
            }
        }
    }

    val targetFilePath = filePathToReject
    if (targetFilePath != null) {
        RejectReasonDialog(
            title = "Reject change?",
            onDismiss = { filePathToReject = null },
            onConfirm = { reason ->
                filePathToReject = null
                // Re-read the latest list: the group may have been resolved while the dialog was open.
                val targetGroup = coalesced.find { it.filePath == targetFilePath }
                val pendingInGroup = targetGroup?.changes?.filter { it.status == ChangeStatus.PENDING }.orEmpty()
                if (pendingInGroup.isNotEmpty()) {
                    when {
                        onRejectGroupWithReason != null -> onRejectGroupWithReason(pendingInGroup, reason)
                        onRejectWithReason != null -> pendingInGroup.asReversed().forEach { onRejectWithReason(it, reason) }
                        else -> pendingInGroup.asReversed().forEach { onReject(it) }
                    }
                }
            }
        )
    }

    if (showRejectAllDialog) {
        RejectReasonDialog(
            title = "Reject all changes?",
            onDismiss = { showRejectAllDialog = false },
            onConfirm = { reason ->
                showRejectAllDialog = false
                if (onRejectAllWithReason != null) {
                    onRejectAllWithReason(reason)
                } else {
                    // Legacy callback has no reason channel, so the reason is dropped here.
                    onRejectAll()
                }
            }
        )
    }
}

@Composable
private fun PendingChangeItem(
    group: CoalescedPendingChange,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    var showDiff by remember { mutableStateOf(false) }
    val change = remember(group) { group.toDisplayChange() }

    val (baseLabel, badgeColor) = when (change.changeType) {
        ChangeType.EDIT -> "EDIT" to MaterialTheme.colorScheme.tertiary
        ChangeType.CREATE -> "CREATE" to MaterialTheme.colorScheme.primary
        ChangeType.DELETE -> "DELETE" to MaterialTheme.colorScheme.error
    }
    val label = if (group.changes.size > 1) "$baseLabel ×${group.changes.size}" else baseLabel

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(8.dp)
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showDiff = !showDiff },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = badgeColor.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = label,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = badgeColor
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = change.filePath,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.weight(1f),
                    maxLines = 1
                )
                IconButton(
                    onClick = onApprove,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = "Apply",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(
                    onClick = onReject,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Reject",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            if (showDiff) {
                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Spacer(Modifier.height(6.dp))

                when (change.changeType) {
                    ChangeType.DELETE -> {
                        Text(
                            "This file will be deleted.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    ChangeType.CREATE -> {
                        val lines = (change.proposedContent ?: "").lines().take(25)
                        Column {
                            for ((i, line) in lines.withIndex()) {
                                Text(
                                    "${i + 1} + $line",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp
                                    ),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    ChangeType.EDIT -> {
                        val hunks = DiffEngine.computeDiff(
                            change.originalContent ?: "",
                            change.proposedContent ?: "",
                            change.filePath
                        )
                        Column {
                            for (hunk in hunks.take(3)) {
                                Text(
                                    "@@ -${hunk.oldStartLine},${hunk.oldLineCount} +${hunk.newStartLine},${hunk.newLineCount} @@",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp
                                    ),
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                                for (line in hunk.lines.take(20)) {
                                    val prefix = when (line.type) {
                                        DiffLineType.ADDITION -> "+"
                                        DiffLineType.DELETION -> "-"
                                        DiffLineType.CONTEXT -> " "
                                    }
                                    val textColor = when (line.type) {
                                        DiffLineType.ADDITION -> MaterialTheme.colorScheme.primary
                                        DiffLineType.DELETION -> MaterialTheme.colorScheme.error
                                        DiffLineType.CONTEXT -> MaterialTheme.colorScheme.onSurface
                                    }
                                    Text(
                                        "$prefix ${line.content}",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp
                                        ),
                                        color = textColor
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
