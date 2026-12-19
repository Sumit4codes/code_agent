package com.koda.dev.feature.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koda.dev.core.agent.CoalescedHunk
import com.koda.dev.core.agent.CoalescedPendingChange
import com.koda.dev.core.agent.PendingChangeCoalescer
import com.koda.dev.core.agent.PendingChangeConflict
import com.koda.dev.core.model.ChangeType
import com.koda.dev.core.model.DiffHunk
import com.koda.dev.core.model.DiffLineType
import com.koda.dev.core.model.PendingChange
import com.koda.dev.core.ui.material.FloatingSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DiffReviewScreen(
    pendingChanges: List<PendingChange>,
    onApprove: (PendingChange) -> Unit,
    onReject: (PendingChange) -> Unit,
    onApproveAll: () -> Unit,
    onRejectAll: () -> Unit,
    onNavigateBack: (() -> Unit)? = null,
    onRejectWithReason: ((PendingChange, String?) -> Unit)? = null,
    onRejectAllWithReason: ((String?) -> Unit)? = null,
    onApproveHunks: ((List<PendingChange>, Set<Int>) -> Unit)? = null,
    conflict: PendingChangeConflict? = null,
    onConflictKeepDisk: (() -> Unit)? = null,
    onConflictForceApprove: (() -> Unit)? = null,
    onConflictForceReject: (() -> Unit)? = null,
    onUndoLastTurn: (() -> Unit)? = null
) {
    val barShape = RoundedCornerShape(28.dp)
    var topBarHeightPx by remember { mutableFloatStateOf(0f) }
    // One review card per file showing the NET diff (first original -> latest
    // proposal), Zed-style, instead of one card per intermediate tool call.
    // F-10: coalescing runs a line diff that can be expensive on large files,
    // so it runs off the main thread. While it loads the list is briefly
    // empty even though pendingChanges is not (the empty-state branch keys
    // off pendingChanges.isEmpty()), and the top-bar count may briefly show 0.
    var coalesced by remember { mutableStateOf(emptyList<CoalescedPendingChange>()) }
    LaunchedEffect(pendingChanges) {
        coalesced = withContext(Dispatchers.Default) { PendingChangeCoalescer.coalesce(pendingChanges) }
    }
    var showBulkRejectDialog by remember { mutableStateOf(false) }
    var bulkRejectReason by remember { mutableStateOf("") }
    val density = LocalDensity.current
    val defaultTopInset = WindowInsets.safeDrawing.only(WindowInsetsSides.Top).asPaddingValues().calculateTopPadding() + 74.dp
    val topClearance = if (topBarHeightPx > 0f) with(density) { topBarHeightPx.toDp() } else defaultTopInset
    val navBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (pendingChanges.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topClearance, bottom = navBottomInset),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        modifier = Modifier.size(64.dp),
                        shape = CircleShape,
                        color = Color(0xFF238636).copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, Color(0xFF39D353).copy(alpha = 0.45f))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF39D353),
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                    Text(
                        "No pending changes",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "All suggested changes have been reviewed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 14.dp,
                    end = 14.dp,
                    top = topClearance + 8.dp,
                    bottom = 18.dp + navBottomInset
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (conflict != null) {
                    item(key = "conflict_banner") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "This change conflicts with newer edits",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    conflict.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    conflict.change.filePath,
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (onConflictKeepDisk != null) {
                                        OutlinedButton(
                                            onClick = onConflictKeepDisk,
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                        ) {
                                            Text("Keep disk version", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                    if (onConflictForceApprove != null) {
                                        Button(
                                            onClick = onConflictForceApprove,
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = Color(0xFF238636),
                                                contentColor = Color.White
                                            ),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                        ) {
                                            Text("Overwrite with proposed", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                    if (onConflictForceReject != null) {
                                        OutlinedButton(
                                            onClick = onConflictForceReject,
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                contentColor = MaterialTheme.colorScheme.error
                                            ),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                        ) {
                                            Text("Restore original", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (pendingChanges.size > 1 || onUndoLastTurn != null) {
                    item(key = "bulk_actions") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (onUndoLastTurn != null) {
                                OutlinedButton(
                                    onClick = onUndoLastTurn,
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Text("Undo last turn", style = MaterialTheme.typography.labelMedium)
                                }

                                if (pendingChanges.size > 1) {
                                    Spacer(Modifier.width(10.dp))
                                }
                            }

                            if (pendingChanges.size > 1) {
                                OutlinedButton(
                                    onClick = { showBulkRejectDialog = true },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error
                                    ),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Text("Reject All", style = MaterialTheme.typography.labelMedium)
                                }

                                Spacer(Modifier.width(10.dp))

                                Button(
                                    onClick = onApproveAll,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF238636),
                                        contentColor = Color.White
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Text("Apply All (${pendingChanges.size})", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }

                items(coalesced, key = { "group:" + it.filePath }, contentType = { "diff_change" }) { group ->
                    val displayType = when {
                        group.baseContent == null -> ChangeType.CREATE
                        group.currentProposedContent == null -> ChangeType.DELETE
                        else -> ChangeType.EDIT
                    }
                    val displayChange = PendingChange(
                        id = "coalesced:" + group.filePath,
                        sessionId = group.changes.first().sessionId,
                        filePath = group.filePath,
                        changeType = displayType,
                        originalContent = group.baseContent,
                        proposedContent = group.currentProposedContent,
                        createdAt = group.changes.first().createdAt
                    )
                    PendingChangeCard(
                        change = displayChange,
                        editCount = group.changes.size,
                        hunks = group.hunks,
                        onApprove = { selected ->
                            if (onApproveHunks != null && group.hunks.isNotEmpty()) {
                                onApproveHunks(group.changes, selected)
                            } else if (selected == group.hunks.indices.toSet() || group.hunks.isEmpty()) {
                                group.changes.forEach { onApprove(it) }
                            } else {
                                // Partial selection but no hunk-aware callback wired:
                                // there is no per-hunk approve path, so fall back to
                                // approving each underlying change as before.
                                group.changes.forEach { onApprove(it) }
                            }
                        },
                        onReject = { reason ->
                            // Reject in reverse (LIFO) order so each rollback sees the
                            // content its own change produced.
                            if (onRejectWithReason != null) {
                                group.changes.asReversed().forEach { onRejectWithReason(it, reason) }
                            } else {
                                group.changes.asReversed().forEach { onReject(it) }
                            }
                        }
                    )
                }
            }
        }

        if (showBulkRejectDialog) {
            AlertDialog(
                onDismissRequest = { showBulkRejectDialog = false },
                title = { Text("Reject all changes?") },
                text = {
                    Column {
                        Text("Optionally tell the agent why — it receives this as feedback on its next turn.")
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = bulkRejectReason,
                            onValueChange = { bulkRejectReason = it },
                            label = { Text("Reason (optional)") },
                            singleLine = false,
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val reason = bulkRejectReason.takeIf { it.isNotBlank() }
                            if (onRejectAllWithReason != null) onRejectAllWithReason(reason) else onRejectAll()
                            bulkRejectReason = ""
                            showBulkRejectDialog = false
                        }
                    ) { Text("Reject All") }
                },
                dismissButton = {
                    TextButton(onClick = { showBulkRejectDialog = false }) { Text("Cancel") }
                }
            )
        }

        // Floating Material 3 Top Bar
        FloatingSurface(
            shape = barShape,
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
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                navigationIcon = {
                    if (onNavigateBack != null) {
                        FilledTonalIconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier
                                .padding(start = 6.dp)
                                .size(40.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            )
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(34.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Difference,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Column {
                            Text(
                                text = "Pending Changes",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${coalesced.size} ${if (coalesced.size == 1) "file" else "files"} to review",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun PendingChangeCard(
    change: PendingChange,
    onApprove: (Set<Int>) -> Unit,
    onReject: (String?) -> Unit,
    editCount: Int = 1,
    hunks: List<CoalescedHunk>? = null
) {
    val cardShape = RoundedCornerShape(18.dp)
    var showRejectDialog by remember(change.id) { mutableStateOf(false) }
    var rejectReason by remember(change.id) { mutableStateOf("") }
    // F-01: hunk selection defaults to all hunks kept for this file.
    val hunkList = hunks.orEmpty()
    val hunkMode = hunkList.isNotEmpty()
    var selectedHunkIndices by remember(change.filePath) {
        mutableStateOf(hunks?.indices?.toSet().orEmpty())
    }
    val effectiveSelectedHunks = effectiveHunkSelection(selectedHunkIndices, hunks?.size ?: 0)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header: file path & change type badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = change.filePath,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val (baseLabel, labelColor, bgTint) = when (change.changeType) {
                    ChangeType.EDIT -> Triple("EDIT", Color(0xFF79C0FF), Color(0x252F81F7))
                    ChangeType.CREATE -> Triple("CREATE", Color(0xFF39D353), Color(0x25238636))
                    ChangeType.DELETE -> Triple("DELETE", Color(0xFFF85149), Color(0x25DA3633))
                }
                val label = if (editCount > 1) "$baseLabel ×$editCount" else baseLabel
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = bgTint,
                    border = BorderStroke(0.5.dp, labelColor.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = labelColor,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }

            // Diff container
            val codeShape = RoundedCornerShape(12.dp)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = codeShape,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            ) {
                Box(modifier = Modifier.padding(8.dp)) {
                    if (hunkMode) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            hunkList.forEachIndexed { index, hunk ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Checkbox(
                                        checked = index in effectiveSelectedHunks,
                                        onCheckedChange = { checked ->
                                            selectedHunkIndices = toggleHunkSelection(
                                                selectedHunkIndices, index, checked
                                            )
                                        }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            coalescedHunkHeader(index, hunk),
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp)
                                        )
                                        for (line in hunk.oldLines) {
                                            Text(
                                                "- $line",
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.5.sp
                                                ),
                                                color = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 0.5.dp)
                                            )
                                        }
                                        for (line in hunk.newLines) {
                                            Text(
                                                "+ $line",
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.5.sp
                                                ),
                                                color = Color(0xFF39D353),
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 0.5.dp)
                                            )
                                        }
                                    }
                                }
                                if (index < hunkList.lastIndex) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                    )
                                }
                            }
                        }
                    } else if (change.changeType == ChangeType.DELETE) {
                        Text(
                            "This file will be deleted.",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(4.dp)
                        )
                    } else if (change.changeType == ChangeType.CREATE) {
                        val lines = (change.proposedContent ?: "").lines()
                        Column(modifier = Modifier.fillMaxWidth()) {
                            for ((i, line) in lines.take(50).withIndex()) {
                                Text(
                                    buildAnnotatedString {
                                        withStyle(SpanStyle(color = Color(0xFF6E7681))) {
                                            append(String.format("%3d ", i + 1))
                                        }
                                        withStyle(SpanStyle(color = Color(0xFF39D353), fontFamily = FontFamily.Monospace)) {
                                            append("+ $line")
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 0.5.dp)
                                )
                            }
                            if (lines.size > 50) {
                                Text(
                                    text = "Showing first 50 of ${lines.size} lines",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                                )
                            }
                        }
                    } else {
                        val hunks = com.koda.dev.core.files.DiffEngine.computeDiff(
                            change.originalContent ?: "",
                            change.proposedContent ?: "",
                            change.filePath
                        )
                        if (hunks.isEmpty()) {
                            Text(
                                "No differences detected.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(4.dp)
                            )
                        } else {
                            DiffViewer(hunks = hunks, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            // Action buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { showRejectDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("Reject", style = MaterialTheme.typography.labelMedium)
                }

                Spacer(Modifier.width(10.dp))

                Button(
                    onClick = { onApprove(effectiveSelectedHunks) },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF238636),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text(
                        if (hunkMode) {
                            hunkApplyLabel(effectiveSelectedHunks.size, hunkList.size)
                        } else {
                            "Apply"
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }

            if (showRejectDialog) {
                AlertDialog(
                    onDismissRequest = { showRejectDialog = false },
                    title = { Text("Reject this change?") },
                    text = {
                        Column {
                            Text("Optionally tell the agent why — it receives this as feedback on its next turn.")
                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(
                                value = rejectReason,
                                onValueChange = { rejectReason = it },
                                label = { Text("Reason (optional)") },
                                singleLine = false,
                                maxLines = 3,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                onReject(rejectReason.takeIf { it.isNotBlank() })
                                rejectReason = ""
                                showRejectDialog = false
                            }
                        ) { Text("Reject") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showRejectDialog = false }) { Text("Cancel") }
                    }
                )
            }
        }
    }
}

/** 1-based "Hunk N (lines X-Y)" header for a 0-based [CoalescedHunk]. */
internal fun coalescedHunkHeader(index: Int, hunk: CoalescedHunk): String {
    val startLineZeroBased = if (hunk.oldLines.isNotEmpty()) hunk.oldStartLine else hunk.newStartLine
    val lineCount = if (hunk.oldLines.isNotEmpty()) hunk.oldLines.size else hunk.newLines.size
    val start = startLineZeroBased + 1
    val end = startLineZeroBased + maxOf(lineCount, 1)
    return "Hunk ${index + 1} (lines $start-$end)"
}

/** Returns [selected] with [index] added ([checked]) or removed. Pure; input unchanged. */
internal fun toggleHunkSelection(selected: Set<Int>, index: Int, checked: Boolean): Set<Int> =
    if (checked) selected + index else selected - index

/** Prunes [selected] to indices valid for a list of [totalHunks] hunks. */
internal fun effectiveHunkSelection(selected: Set<Int>, totalHunks: Int): Set<Int> =
    selected.filterTo(mutableSetOf()) { it in 0 until totalHunks }

/** Apply-button label in hunk-selection mode, e.g. "Apply selected (1/2)". */
internal fun hunkApplyLabel(selectedCount: Int, totalHunks: Int): String =
    "Apply selected ($selectedCount/$totalHunks)"

@Composable
fun DiffViewer(
    hunks: List<DiffHunk>,
    modifier: Modifier = Modifier
) {
    val additionColor = Color(0xFF238636).copy(alpha = 0.20f)
    val deletionColor = Color(0xFFDA3633).copy(alpha = 0.20f)

    Column(modifier = modifier) {
        for (hunk in hunks) {
            Text(
                "@@ -${hunk.oldStartLine},${hunk.oldLineCount} +${hunk.newStartLine},${hunk.newLineCount} @@",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                color = Color(0xFF79C0FF),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp)
            )
            for (line in hunk.lines) {
                val bg = when (line.type) {
                    DiffLineType.ADDITION -> additionColor
                    DiffLineType.DELETION -> deletionColor
                    DiffLineType.CONTEXT -> Color.Transparent
                }
                val prefix = when (line.type) {
                    DiffLineType.ADDITION -> "+"
                    DiffLineType.DELETION -> "-"
                    DiffLineType.CONTEXT -> " "
                }
                val textColor = when (line.type) {
                    DiffLineType.ADDITION -> Color(0xFF39D353)
                    DiffLineType.DELETION -> Color(0xFFF85149)
                    DiffLineType.CONTEXT -> Color(0xFFC9D1D9)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bg)
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(
                        prefix,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                        color = textColor,
                        modifier = Modifier.width(14.dp)
                    )
                    Text(
                        line.content,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                        color = textColor
                    )
                }
            }
        }
    }
}
