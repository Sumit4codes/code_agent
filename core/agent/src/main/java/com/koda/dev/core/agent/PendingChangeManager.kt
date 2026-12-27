package com.koda.dev.core.agent

import android.net.Uri
import com.koda.dev.core.data.PendingChangeDao
import com.koda.dev.core.data.PendingChangeEntity
import com.koda.dev.core.files.ProjectFileSystem
import com.koda.dev.core.model.ChangeStatus
import com.koda.dev.core.model.ChangeType
import com.koda.dev.core.model.PendingChange
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

data class PendingChangeActionResult(
    val change: PendingChange,
    val result: Result<String>
)

/**
 * Typed conflict failure (F-05): the on-disk content diverged from what a
 * staged change expected, so the operation was refused without writing.
 * Extends [IllegalStateException] so existing message-based handling keeps
 * working.
 */
class PendingChangeConflictException(
    val filePath: String,
    val conflictingHunks: Int,
    val operation: String,
    message: String
) : IllegalStateException(message)

/**
 * UI-facing description of a [PendingChangeConflictException] failure.
 */
data class PendingChangeConflict(
    val change: PendingChange,
    val conflictingHunks: Int,
    val operation: String,
    val message: String
)

@Singleton
class PendingChangeManager @Inject constructor(
    private val pendingChangeDao: PendingChangeDao
) {
    private var fileSystem: ProjectFileSystem? = null
    private var projectRootUri: Uri? = null

    // Serializes approve/reject so a user tapping actions (or bulk + single
    // approvals racing) can never interleave half-applied chain updates.
    private val operationMutex = Mutex()

    /**
     * Builds a typed conflict failure and records it in metrics. Every
     * [PendingChangeConflictException] this manager returns must go through
     * here so the conflict counter stays accurate.
     */
    private fun conflictFailure(
        filePath: String,
        conflictingHunks: Int,
        operation: String,
        message: String
    ): PendingChangeConflictException {
        PendingChangeMetrics.recordConflict()
        return PendingChangeConflictException(filePath, conflictingHunks, operation, message)
    }

    private fun diskHashSuffix(content: String): String =
        ContentHash.sha256Hex(content)?.let { " (disk sha256:${it.take(8)})" } ?: ""

    fun bind(fileSystem: ProjectFileSystem, rootUri: Uri) {
        this.fileSystem = fileSystem
        this.projectRootUri = rootUri
    }

    fun unbind() {
        this.fileSystem = null
        this.projectRootUri = null
    }

    fun getPendingChanges(sessionId: String): Flow<List<PendingChange>> =
        pendingChangeDao.getPendingBySession(sessionId).map { entities ->
            entities.map { it.toModel() }
        }

    suspend fun addChange(change: PendingChange) {
        pendingChangeDao.upsert(change.toEntity())
    }

    suspend fun approve(change: PendingChange): Result<String> =
        operationMutex.withLock { approveInternal(change) }

    private suspend fun approveInternal(change: PendingChange): Result<String> {
        val fs = fileSystem
        val rootUri = projectRootUri
        if (fs == null || rootUri == null) {
            return Result.failure(IllegalStateException("No project is open"))
        }

        return try {
            var superseded = false
            var rebased = false
            when (change.changeType) {
                ChangeType.EDIT -> {
                    val fileUri = fs.resolveRelativeUri(rootUri, change.filePath)
                    if (fileUri == null || !fs.exists(fileUri)) {
                        // A later DELETE in the same session already removed the file;
                        // this edit is superseded, not missing. (Some file systems
                        // resolve a missing path to null rather than a dangling URI,
                        // so both shapes take this branch.)
                        if (!isSupersededByLaterChange(change, currentContent = null)) {
                            return Result.failure(IllegalArgumentException("File not found: ${change.filePath}"))
                        }
                        superseded = true
                    } else {
                        val current = fs.readTextFile(fileUri)
                            ?: return Result.failure(IllegalStateException("Cannot safely apply edit to ${change.filePath}: current contents are unreadable"))
                        val proposed = change.proposedContent ?: ""
                        when (current) {
                            proposed -> Unit // ToolExecutor already applied this change.
                            change.originalContent -> fs.writeTextFile(fileUri, proposed)
                            else -> {
                                // ToolExecutor also applies every later edit immediately, so when the
                                // agent edited the same file again, the file holds that later proposal
                                // rather than this one's. This change is already in effect as part of
                                // the chain; approving it must not clobber the later content.
                                if (isSupersededByLaterChange(change, currentContent = current)) {
                                    superseded = true
                                } else {
                                    // Not a chained edit: the file diverged some other way (user or
                                    // formatter). Try to rebase this edit's hunks onto the current
                                    // content — preserving the divergence outside the edited lines —
                                    // and only fail when the hunks themselves conflict.
                                    val original = change.originalContent
                                        ?: return Result.failure(IllegalStateException("Cannot safely apply edit to ${change.filePath}: original contents were not recorded"))
                                    val rebaseResult = LineDiffApply.applyDiff(current, from = original, to = proposed)
                                    if (!rebaseResult.success) {
                                        return Result.failure(
                                            conflictFailure(
                                                filePath = change.filePath,
                                                conflictingHunks = rebaseResult.conflictHunks.coerceAtLeast(1),
                                                operation = "approve",
                                                message = "Cannot safely apply edit to ${change.filePath}: file changed since the proposal and the edit no longer applies cleanly (${rebaseResult.conflictHunks} conflicting hunk(s))${diskHashSuffix(current)}"
                                            )
                                        )
                                    }
                                    fs.writeTextFile(fileUri, rebaseResult.content!!)
                                    rebased = true
                                }
                            }
                        }
                    }
                    pendingChangeDao.updateStatus(change.id, ChangeStatus.APPLIED.name)
                    if (superseded) PendingChangeMetrics.recordSuperseded()
                    if (rebased) PendingChangeMetrics.recordRebased()
                    PendingChangeMetrics.recordApproved()
                    Result.success("Applied edit to ${change.filePath}")
                }
                ChangeType.CREATE -> {
                    val fileName = change.filePath.substringAfterLast("/")
                    val existingUri = fs.resolveRelativeUri(rootUri, change.filePath)
                    if (existingUri != null && fs.exists(existingUri)) {
                        val current = fs.readTextFile(existingUri)
                            ?: return Result.failure(IllegalStateException("Cannot safely approve ${change.filePath}: existing contents are unreadable"))
                        // A later edit to the same file supersedes this create (see EDIT above).
                        if (current != change.proposedContent) {
                            if (!isSupersededByLaterChange(change, currentContent = current)) {
                                return Result.failure(IllegalStateException("Cannot safely approve ${change.filePath}: a different file exists at that path"))
                            }
                            superseded = true
                        }
                        // The agent wrote the proposed file immediately; do not overwrite a path here.
                    } else if (isSupersededByLaterChange(change, currentContent = null)) {
                        // A later DELETE in the same session already removed the created file;
                        // recreating it here would resurrect a file the chain deletes.
                        superseded = true
                    } else {
                        val parentUri = resolveOrCreateParent(fs, rootUri, change.filePath)
                            ?: return Result.failure(IllegalArgumentException("Cannot resolve or create parent directory for: ${change.filePath}"))
                        val targetUri = fs.createFile(parentUri, fileName, mimeTypeForFileName(fileName))
                            ?: return Result.failure(IllegalArgumentException("Failed to create file: ${change.filePath}"))
                        if (fs.resolveRelativeUri(rootUri, change.filePath) == null) {
                            return Result.failure(SecurityException("Target path escapes project root: ${change.filePath}"))
                        }
                        fs.writeTextFile(targetUri, change.proposedContent ?: "")
                    }
                    pendingChangeDao.updateStatus(change.id, ChangeStatus.APPLIED.name)
                    if (superseded) PendingChangeMetrics.recordSuperseded()
                    PendingChangeMetrics.recordApproved()
                    Result.success("Created ${change.filePath}")
                }
                ChangeType.DELETE -> {
                    val fileUri = fs.resolveRelativeUri(rootUri, change.filePath)
                    // ToolExecutor applies deletes immediately. A missing target means the desired
                    // state is already present; if it still exists, delete it and check the result.
                    if (fileUri != null && fs.exists(fileUri) && !fs.deleteFile(fileUri)) {
                        return Result.failure(IOException("Failed to delete ${change.filePath}"))
                    }
                    pendingChangeDao.updateStatus(change.id, ChangeStatus.APPLIED.name)
                    PendingChangeMetrics.recordApproved()
                    Result.success("Deleted ${change.filePath}")
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun reject(change: PendingChange): Result<String> =
        operationMutex.withLock { rejectInternal(change) }

    private suspend fun rejectInternal(change: PendingChange): Result<String> {
        val fs = fileSystem
        val rootUri = projectRootUri
        if (fs == null || rootUri == null) {
            return Result.failure(IllegalStateException("Cannot roll back ${change.filePath}: no project is open"))
        }

        return try {
            var rebased = false
            val orig = change.originalContent
            when (change.changeType) {
                ChangeType.CREATE -> {
                    val fileUri = fs.resolveRelativeUri(rootUri, change.filePath)
                    if (fileUri != null && fs.exists(fileUri)) {
                        val currentContent = fs.readTextFile(fileUri)
                            ?: return Result.failure(IllegalStateException("Cannot safely roll back ${change.filePath}: current contents are unreadable"))
                        if (currentContent == change.proposedContent) {
                            if (!fs.deleteFile(fileUri)) {
                                return Result.failure(IOException("Failed to remove created file ${change.filePath}"))
                            }
                        } else {
                            // The file moved on after creation — a later chained edit
                            // (still pending or already applied) or an external change.
                            // Undo only the created content via the inverse diff
                            // (proposed -> ""), preserving disjoint later work, then
                            // rebase any later PENDING edits onto the result. All or
                            // nothing: nothing is written unless every step applies.
                            val proposed = change.proposedContent
                                ?: return Result.failure(
                                    conflictFailure(
                                        filePath = change.filePath,
                                        conflictingHunks = 1,
                                        operation = "reject",
                                        message = "Cannot safely roll back ${change.filePath}: it changed after the agent created it"
                                    )
                                )
                            val inverse = LineDiffApply.applyDiff(currentContent, from = proposed, to = "")
                            if (!inverse.success) {
                                return Result.failure(
                                    conflictFailure(
                                        filePath = change.filePath,
                                        conflictingHunks = inverse.conflictHunks.coerceAtLeast(1),
                                        operation = "reject",
                                        message = "Cannot safely roll back ${change.filePath}: it changed after the agent created it (${inverse.conflictHunks} conflicting hunk(s))"
                                    )
                                )
                            }
                            val rebasedPendings = rebaseLaterPendingEdits(change, from = proposed, to = "")
                                .getOrElse { return Result.failure(it) }
                            val inverseContent = inverse.content ?: ""
                            if (inverseContent.isBlank()) {
                                if (!fs.deleteFile(fileUri)) {
                                    return Result.failure(IOException("Failed to remove created file ${change.filePath}"))
                                }
                            } else {
                                fs.writeTextFile(fileUri, inverseContent)
                            }
                            rebasedPendings.forEach { pendingChangeDao.upsert(it.toEntity()) }
                            rebased = true
                        }
                    }
                }
                ChangeType.EDIT -> {
                    val original = orig
                        ?: return Result.failure(IllegalStateException("Cannot restore ${change.filePath}: original contents were not recorded"))
                    val fileUri = fs.resolveRelativeUri(rootUri, change.filePath)
                    if (fileUri == null || !fs.exists(fileUri)) {
                        return Result.failure(IllegalStateException("Cannot restore ${change.filePath}: file is missing"))
                    }
                    val currentContent = fs.readTextFile(fileUri)
                        ?: return Result.failure(IllegalStateException("Cannot safely restore ${change.filePath}: current contents are unreadable"))
                    val proposed = change.proposedContent
                        ?: return Result.failure(IllegalStateException("Cannot restore ${change.filePath}: proposed contents were not recorded"))
                    when (currentContent) {
                        proposed -> fs.writeTextFile(fileUri, original)
                        original -> Unit // Already at the pre-edit content; nothing to restore.
                        else -> {
                            // The file moved on after this edit — a later chained edit (still
                            // pending or already applied) or an external change. Revert only
                            // this edit's hunks via inverse diff, preserving disjoint later
                            // work, then rebase any later PENDING edits onto the reverted
                            // content so their staged pairs stay truthful. All-or-nothing:
                            // nothing is written unless every step applies cleanly.
                            val inverse = LineDiffApply.applyDiff(currentContent, from = proposed, to = original)
                            if (!inverse.success) {
                                return Result.failure(
                                    conflictFailure(
                                        filePath = change.filePath,
                                        conflictingHunks = inverse.conflictHunks.coerceAtLeast(1),
                                        operation = "reject",
                                        message = "Cannot safely restore ${change.filePath}: it changed after the agent edited it and this edit can no longer be reverted cleanly (${inverse.conflictHunks} conflicting hunk(s))"
                                    )
                                )
                            }
                            // Rebase each later PENDING edit by applying this same inverse
                            // diff to both of its snapshots (see rebaseLaterPendingEdits).
                            val rebasedPendings = rebaseLaterPendingEdits(change, from = proposed, to = original)
                                .getOrElse { return Result.failure(it) }
                            fs.writeTextFile(fileUri, inverse.content!!)
                            rebasedPendings.forEach { pendingChangeDao.upsert(it.toEntity()) }
                            rebased = true
                        }
                    }
                }
                ChangeType.DELETE -> {
                    val original = orig
                        ?: return Result.failure(IllegalStateException("Cannot restore deleted ${change.filePath}: original contents were not recorded"))
                    val existingUri = fs.resolveRelativeUri(rootUri, change.filePath)
                    if (existingUri != null && fs.exists(existingUri)) {
                        return Result.failure(IllegalStateException("Cannot restore deleted ${change.filePath}: a file now exists at that path"))
                    }
                    val parentUri = resolveOrCreateParent(fs, rootUri, change.filePath)
                        ?: return Result.failure(IllegalStateException("Cannot resolve or create parent directory for ${change.filePath}"))
                    val fileName = change.filePath.substringAfterLast("/")
                    val targetUri = fs.createFile(parentUri, fileName, mimeTypeForFileName(fileName))
                        ?: return Result.failure(IOException("Failed to recreate deleted file ${change.filePath}"))
                    if (fs.resolveRelativeUri(rootUri, change.filePath) == null) {
                        return Result.failure(SecurityException("Target path escapes project root: ${change.filePath}"))
                    }
                    fs.writeTextFile(targetUri, original)
                }
            }
            pendingChangeDao.updateStatus(change.id, ChangeStatus.REJECTED.name)
            if (rebased) PendingChangeMetrics.recordRebased()
            PendingChangeMetrics.recordRejected()
            Result.success("Reverted change for ${change.filePath}")
        } catch (e: Exception) {
            // Preserve PENDING so the UI can tell the user that rollback did not complete and retry.
            Result.failure(e)
        }
    }

    /**
     * Rebases each later PENDING edit by applying the same [from] -> [to] diff
     * to both of its snapshots: the inverse already preserved its disjoint
     * hunks on disk, so its pair must be re-derived the same way to stay
     * truthful (newOriginal = diff(oldOriginal), newProposed = diff(oldProposed),
     * which keeps the chain contiguous). Any snapshot the diff cannot apply to
     * means the later edit overlaps this one — abort (typed conflict) before
     * anything is written.
     */
    private suspend fun rebaseLaterPendingEdits(
        change: PendingChange,
        from: String,
        to: String
    ): Result<List<PendingChange>> {
        val rebasedPendings = mutableListOf<PendingChange>()
        for (later in laterChanges(change).filter { it.status == ChangeStatus.PENDING }) {
            if (later.changeType != ChangeType.EDIT) {
                return Result.failure(
                    conflictFailure(
                        filePath = change.filePath,
                        conflictingHunks = 1,
                        operation = "reject",
                        message = "Cannot safely restore ${change.filePath}: a later ${later.changeType} change to the same file depends on this edit"
                    )
                )
            }
            val laterOriginal = later.originalContent
                ?: return Result.failure(
                    conflictFailure(
                        filePath = change.filePath,
                        conflictingHunks = 1,
                        operation = "reject",
                        message = "Cannot safely restore ${change.filePath}: a later change is missing its original contents"
                    )
                )
            val laterProposed = later.proposedContent
                ?: return Result.failure(
                    conflictFailure(
                        filePath = change.filePath,
                        conflictingHunks = 1,
                        operation = "reject",
                        message = "Cannot safely restore ${change.filePath}: a later change is missing its proposed contents"
                    )
                )
            val newOriginal = LineDiffApply.applyDiff(laterOriginal, from = from, to = to)
            val newProposed = LineDiffApply.applyDiff(laterProposed, from = from, to = to)
            if (!newOriginal.success || !newProposed.success) {
                val conflicts = newOriginal.conflictHunks + newProposed.conflictHunks
                return Result.failure(
                    conflictFailure(
                        filePath = change.filePath,
                        conflictingHunks = conflicts.coerceAtLeast(1),
                        operation = "reject",
                        message = "Cannot safely restore ${change.filePath}: a later edit to the same file depends on this one and cannot be rebased onto the reverted content"
                    )
                )
            }
            rebasedPendings.add(
                later.copy(originalContent = newOriginal.content, proposedContent = newProposed.content)
            )
        }
        return Result.success(rebasedPendings)
    }

    suspend fun approveGroup(changes: List<PendingChange>): Result<String> =
        operationMutex.withLock { approveGroupInternal(changes) }

    private suspend fun approveGroupInternal(changes: List<PendingChange>): Result<String> {
        if (changes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Cannot approve group: no changes provided"))
        }
        val filePath = changes.first().filePath
        if (changes.any { it.filePath != filePath }) {
            return Result.failure(IllegalArgumentException("Cannot approve group across different files"))
        }
        val ordered = PendingChangeCoalescer.coalesce(changes).first().changes
        for (change in ordered) {
            val result = approveInternal(change)
            if (result.isFailure) return result
        }
        return Result.success("Applied changes to $filePath")
    }

    suspend fun rejectGroup(changes: List<PendingChange>): Result<String> =
        operationMutex.withLock { rejectGroupInternal(changes) }

    private suspend fun rejectGroupInternal(changes: List<PendingChange>): Result<String> {
        if (changes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Cannot reject group: no changes provided"))
        }
        val filePath = changes.first().filePath
        if (changes.any { it.filePath != filePath }) {
            return Result.failure(IllegalArgumentException("Cannot reject group across different files"))
        }
        val ordered = PendingChangeCoalescer.coalesce(changes).first().changes
        for (change in ordered.asReversed()) {
            val result = rejectInternal(change)
            if (result.isFailure) return result
        }
        return Result.success("Reverted changes for $filePath")
    }

    suspend fun approveHunks(changes: List<PendingChange>, keepHunkIndices: Set<Int>): Result<String> =
        operationMutex.withLock { approveHunksInternal(changes, keepHunkIndices) }

    private suspend fun approveHunksInternal(
        changes: List<PendingChange>,
        keepHunkIndices: Set<Int>
    ): Result<String> {
        val fs = fileSystem
        val rootUri = projectRootUri
        if (fs == null || rootUri == null) {
            return Result.failure(IllegalStateException("No project is open"))
        }
        if (changes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Cannot approve hunks: no changes provided"))
        }
        val filePath = changes.first().filePath
        if (changes.any { it.filePath != filePath }) {
            return Result.failure(IllegalArgumentException("Cannot approve hunks for changes across different files"))
        }

        return try {
            val coalesced = PendingChangeCoalescer.coalesce(changes).first()
            val underlying = coalesced.changes
            val hunkCount = coalesced.hunks.size
            if (keepHunkIndices.any { it !in 0 until hunkCount }) {
                return Result.failure(
                    IllegalArgumentException(
                        "Hunk index out of range for $filePath: $keepHunkIndices (valid: 0 until $hunkCount)"
                    )
                )
            }

            if (keepHunkIndices.isEmpty()) {
                return rejectGroupInternal(underlying)
            }

            if (keepHunkIndices == (0 until hunkCount).toSet()) {
                return approveGroupInternal(underlying)
            }

            // Partial: apply only the selected hunks to the coalesced base, then
            // transform the result onto whatever is currently on disk (the chain
            // head, unless the file diverged or was deleted since).
            val baseContent = coalesced.baseContent
            val head = coalesced.currentProposedContent
            val baseLines = splitContentLines(baseContent ?: "").toMutableList()
            val selected = coalesced.hunks.filterIndexed { index, _ -> index in keepHunkIndices }
            // Hunks are maximal ranges in base coordinates; splice bottom-up so
            // earlier splices don't shift the ranges of later ones.
            for (hunk in selected.asReversed()) {
                val end = hunk.oldStartLine + hunk.oldLines.size
                baseLines.subList(hunk.oldStartLine, end).clear()
                baseLines.addAll(hunk.oldStartLine, hunk.newLines)
            }
            val eol = if (baseContent?.contains("\r\n") == true || head?.contains("\r\n") == true) "\r\n" else "\n"
            val desired = baseLines.joinToString(eol)

            val fileUri = fs.resolveRelativeUri(rootUri, filePath)
            var readSucceeded = false
            val currentText: String
            if (fileUri != null && fs.exists(fileUri)) {
                currentText = fs.readTextFile(fileUri)
                    ?: return Result.failure(
                        conflictFailure(
                            filePath = filePath,
                            conflictingHunks = 1,
                            operation = "approveHunks",
                            message = "Cannot safely apply edit to $filePath: current contents are unreadable"
                        )
                    )
                readSucceeded = true
            } else {
                // Deleted chain head (or a not-yet-created file): transform from empty.
                currentText = ""
            }

            val transformed = LineDiffApply.applyDiff(currentText, from = head ?: "", to = desired)
            if (!transformed.success) {
                val suffix = if (readSucceeded) diskHashSuffix(currentText) else ""
                return Result.failure(
                    conflictFailure(
                        filePath = filePath,
                        conflictingHunks = transformed.conflictHunks.coerceAtLeast(1),
                        operation = "approveHunks",
                        message = "Cannot safely apply edit to $filePath: file changed since the proposal and the selected hunks no longer apply cleanly (${transformed.conflictHunks} conflicting hunk(s))$suffix"
                    )
                )
            }
            val transformedContent = transformed.content ?: desired

            if (desired.isEmpty() && baseContent == null) {
                // CREATE chain with nothing kept: the file must not remain.
                if (fileUri != null && fs.exists(fileUri) && !fs.deleteFile(fileUri)) {
                    return Result.failure(IOException("Failed to delete $filePath"))
                }
            } else {
                writeFileContent(fs, rootUri, filePath, transformedContent)
                    .getOrElse { return Result.failure(it) }
            }

            underlying.forEach { pendingChangeDao.updateStatus(it.id, ChangeStatus.APPLIED.name) }
            PendingChangeMetrics.recordApproved()
            PendingChangeMetrics.recordRebased()
            Result.success("Applied selected hunks to $filePath")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun forceApprove(change: PendingChange): Result<String> =
        operationMutex.withLock { forceApproveInternal(change) }

    private suspend fun forceApproveInternal(change: PendingChange): Result<String> {
        val fs = fileSystem
        val rootUri = projectRootUri
        if (fs == null || rootUri == null) {
            return Result.failure(IllegalStateException("No project is open"))
        }
        return try {
            if (laterChanges(change).isNotEmpty()) {
                return Result.failure(
                    conflictFailure(
                        filePath = change.filePath,
                        conflictingHunks = 1,
                        operation = "forceApprove",
                        message = "Cannot force approve ${change.filePath}: later changes to the same file still exist"
                    )
                )
            }
            val successMessage: String
            when (change.changeType) {
                ChangeType.EDIT -> {
                    val proposed = change.proposedContent
                        ?: return Result.failure(IllegalStateException("Cannot safely apply edit to ${change.filePath}: proposed contents were not recorded"))
                    writeFileContent(fs, rootUri, change.filePath, proposed)
                        .getOrElse { return Result.failure(it) }
                    successMessage = "Applied edit to ${change.filePath}"
                }
                ChangeType.CREATE -> {
                    val proposed = change.proposedContent
                        ?: return Result.failure(IllegalStateException("Cannot safely approve ${change.filePath}: proposed contents were not recorded"))
                    writeFileContent(fs, rootUri, change.filePath, proposed)
                        .getOrElse { return Result.failure(it) }
                    successMessage = "Created ${change.filePath}"
                }
                ChangeType.DELETE -> {
                    val fileUri = fs.resolveRelativeUri(rootUri, change.filePath)
                    if (fileUri != null && fs.exists(fileUri) && !fs.deleteFile(fileUri)) {
                        return Result.failure(IOException("Failed to delete ${change.filePath}"))
                    }
                    successMessage = "Deleted ${change.filePath}"
                }
            }
            pendingChangeDao.updateStatus(change.id, ChangeStatus.APPLIED.name)
            PendingChangeMetrics.recordApproved()
            Result.success(successMessage)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun forceReject(change: PendingChange): Result<String> =
        operationMutex.withLock { forceRejectInternal(change) }

    private suspend fun forceRejectInternal(change: PendingChange): Result<String> {
        val fs = fileSystem
        val rootUri = projectRootUri
        if (fs == null || rootUri == null) {
            return Result.failure(IllegalStateException("Cannot roll back ${change.filePath}: no project is open"))
        }
        return try {
            if (laterChanges(change).isNotEmpty()) {
                return Result.failure(
                    conflictFailure(
                        filePath = change.filePath,
                        conflictingHunks = 1,
                        operation = "forceReject",
                        message = "Cannot force reject ${change.filePath}: later changes to the same file still exist"
                    )
                )
            }
            when (change.changeType) {
                ChangeType.EDIT -> {
                    val original = change.originalContent
                        ?: return Result.failure(IllegalStateException("Cannot restore ${change.filePath}: original contents were not recorded"))
                    writeFileContent(fs, rootUri, change.filePath, original)
                        .getOrElse { return Result.failure(it) }
                }
                ChangeType.CREATE -> {
                    val fileUri = fs.resolveRelativeUri(rootUri, change.filePath)
                    if (fileUri != null && fs.exists(fileUri) && !fs.deleteFile(fileUri)) {
                        return Result.failure(IOException("Failed to remove created file ${change.filePath}"))
                    }
                }
                ChangeType.DELETE -> {
                    val original = change.originalContent
                        ?: return Result.failure(IllegalStateException("Cannot restore deleted ${change.filePath}: original contents were not recorded"))
                    writeFileContent(fs, rootUri, change.filePath, original)
                        .getOrElse { return Result.failure(it) }
                }
            }
            pendingChangeDao.updateStatus(change.id, ChangeStatus.REJECTED.name)
            PendingChangeMetrics.recordRejected()
            Result.success("Reverted change for ${change.filePath}")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Writes [content] to [filePath], creating parent directories/file when the
     * target does not exist yet. Mirrors the approve-CREATE path: file systems
     * whose resolve returns null for missing paths (the fake in tests) need the
     * create-file step, while the real file system also accepts a direct write
     * to a resolved-but-missing URI — the create step covers both. The path is
     * re-resolved after creation to refuse targets escaping the project root.
     */
    private suspend fun writeFileContent(
        fs: ProjectFileSystem,
        rootUri: Uri,
        filePath: String,
        content: String
    ): Result<Unit> {
        val resolved = fs.resolveRelativeUri(rootUri, filePath)
        if (resolved != null && fs.exists(resolved)) {
            fs.writeTextFile(resolved, content)
            return Result.success(Unit)
        }
        val parentUri = resolveOrCreateParent(fs, rootUri, filePath)
            ?: return Result.failure(IllegalArgumentException("Cannot resolve or create parent directory for: $filePath"))
        val fileName = filePath.substringAfterLast("/")
        val targetUri = fs.createFile(parentUri, fileName, mimeTypeForFileName(fileName))
            ?: return Result.failure(IllegalArgumentException("Failed to create file: $filePath"))
        if (fs.resolveRelativeUri(rootUri, filePath) == null) {
            return Result.failure(SecurityException("Target path escapes project root: $filePath"))
        }
        fs.writeTextFile(targetUri, content)
        return Result.success(Unit)
    }

    private fun splitContentLines(content: String): List<String> =
        if (content.isEmpty()) {
            emptyList()
        } else {
            content.split('\n').map { line -> line.removeSuffix("\r") }
        }

    suspend fun approveAll(sessionId: String): List<PendingChangeActionResult> {
        val entities = pendingChangeDao.getPendingBySession(sessionId).first()
        val changes = entities.map { it.toModel() }
        return changes.map { change ->
            PendingChangeActionResult(change, approve(change))
        }
    }

    suspend fun rejectAll(sessionId: String): List<PendingChangeActionResult> {
        val entities = pendingChangeDao.getPendingBySession(sessionId).first()
        val changes = entities.map { it.toModel() }.reversed()
        return changes.map { change ->
            PendingChangeActionResult(change, reject(change))
        }
    }

    /**
     * True when a later change to the same file in this session accounts for the
     * current on-disk content: its proposed content is what ToolExecutor last
     * wrote (null for a DELETE, when the file is gone). Such a later change
     * supersedes [change] — the earlier change is already in effect within the
     * chain — whereas content matching no later change was changed outside the
     * agent's proposals (e.g. by the user) and must still block approval.
     *
     * "Later" is by position in the session's DAO ordering (createdAt ASC),
     * falling back to createdAt when [change] itself is not persisted. A later
     * change that was REJECTED never accounts for the file: rejecting it rolled
     * the file back to that change's original content.
     */
    private suspend fun isSupersededByLaterChange(change: PendingChange, currentContent: String?): Boolean {
        // Walk the later chain from this change: each step's original must be the
        // previous step's proposed, so current content matching a step's proposal
        // proves this edit's hunks survived into it (endpoint equality alone
        // could match a coincidental later rewrite that dropped them).
        var expectedOriginal = change.proposedContent
        for (later in laterChanges(change)) {
            if (later.originalContent != expectedOriginal) return false
            if (later.proposedContent == currentContent) return true
            expectedOriginal = later.proposedContent
        }
        return false
    }

    /**
     * Changes to the same file that come after [change] in the session's DAO
     * ordering (createdAt ASC; position-based so same-millisecond chains keep
     * insertion order), excluding REJECTED ones — a rejected change rolled the
     * file back, so it never accounts for current disk content. Falls back to
     * createdAt comparison when [change] itself is not persisted.
     */
    private suspend fun laterChanges(change: PendingChange): List<PendingChange> {
        if (change.sessionId.isBlank()) return emptyList()
        val all = pendingChangeDao.getAllBySession(change.sessionId).first()
        val ownIndex = all.indexOfFirst { it.id == change.id }
        return all.filterIndexed { index, entity ->
            entity.id != change.id &&
                entity.filePath == change.filePath &&
                entity.status != ChangeStatus.REJECTED.name &&
                if (ownIndex >= 0) index > ownIndex else entity.createdAt >= change.createdAt
        }.map { it.toModel() }
    }

    private fun PendingChange.toEntity() = PendingChangeEntity(
        id = id,
        sessionId = sessionId,
        filePath = filePath,
        changeType = changeType.name,
        originalContent = originalContent,
        proposedContent = proposedContent,
        createdAt = createdAt,
        status = status.name,
        // Always derived from the actual contents; any model-provided hashes are ignored.
        originalHash = ContentHash.sha256Hex(originalContent),
        proposedHash = ContentHash.sha256Hex(proposedContent)
    )
}

private fun PendingChangeEntity.toModel() = PendingChange(
    id = id,
    sessionId = sessionId,
    filePath = filePath,
    changeType = ChangeType.valueOf(changeType),
    originalContent = originalContent,
    proposedContent = proposedContent,
    createdAt = createdAt,
    status = ChangeStatus.valueOf(status),
    originalHash = originalHash,
    proposedHash = proposedHash
)
