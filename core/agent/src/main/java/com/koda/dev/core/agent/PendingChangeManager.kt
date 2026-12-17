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

@Singleton
class PendingChangeManager @Inject constructor(
    private val pendingChangeDao: PendingChangeDao
) {
    private var fileSystem: ProjectFileSystem? = null
    private var projectRootUri: Uri? = null

    // Serializes approve/reject so a user tapping actions (or bulk + single
    // approvals racing) can never interleave half-applied chain updates.
    private val operationMutex = Mutex()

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
            when (change.changeType) {
                ChangeType.EDIT -> {
                    val fileUri = fs.resolveRelativeUri(rootUri, change.filePath)
                    if (fileUri == null) {
                        return Result.failure(IllegalArgumentException("File not found: ${change.filePath}"))
                    }
                    if (!fs.exists(fileUri)) {
                        // A later DELETE in the same session already removed the file;
                        // this edit is superseded, not missing.
                        if (!isSupersededByLaterChange(change, currentContent = null)) {
                            return Result.failure(IllegalArgumentException("File not found: ${change.filePath}"))
                        }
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
                                if (!isSupersededByLaterChange(change, currentContent = current)) {
                                    // Not a chained edit: the file diverged some other way (user or
                                    // formatter). Try to rebase this edit's hunks onto the current
                                    // content — preserving the divergence outside the edited lines —
                                    // and only fail when the hunks themselves conflict.
                                    val original = change.originalContent
                                        ?: return Result.failure(IllegalStateException("Cannot safely apply edit to ${change.filePath}: original contents were not recorded"))
                                    val rebased = LineDiffApply.applyDiff(current, from = original, to = proposed)
                                    if (!rebased.success) {
                                        return Result.failure(IllegalStateException("Cannot safely apply edit to ${change.filePath}: file changed since the proposal and the edit no longer applies cleanly (${rebased.conflictHunks} conflicting hunk(s))"))
                                    }
                                    fs.writeTextFile(fileUri, rebased.content!!)
                                }
                            }
                        }
                    }
                    pendingChangeDao.updateStatus(change.id, ChangeStatus.APPLIED.name)
                    Result.success("Applied edit to ${change.filePath}")
                }
                ChangeType.CREATE -> {
                    val fileName = change.filePath.substringAfterLast("/")
                    val existingUri = fs.resolveRelativeUri(rootUri, change.filePath)
                    if (existingUri != null && fs.exists(existingUri)) {
                        val current = fs.readTextFile(existingUri)
                            ?: return Result.failure(IllegalStateException("Cannot safely approve ${change.filePath}: existing contents are unreadable"))
                        // A later edit to the same file supersedes this create (see EDIT above).
                        if (current != change.proposedContent && !isSupersededByLaterChange(change, currentContent = current)) {
                            return Result.failure(IllegalStateException("Cannot safely approve ${change.filePath}: a different file exists at that path"))
                        }
                        // The agent wrote the proposed file immediately; do not overwrite a path here.
                    } else if (isSupersededByLaterChange(change, currentContent = null)) {
                        // A later DELETE in the same session already removed the created file;
                        // recreating it here would resurrect a file the chain deletes.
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
            val orig = change.originalContent
            when (change.changeType) {
                ChangeType.CREATE -> {
                    val fileUri = fs.resolveRelativeUri(rootUri, change.filePath)
                    if (fileUri != null && fs.exists(fileUri)) {
                        val currentContent = fs.readTextFile(fileUri)
                            ?: return Result.failure(IllegalStateException("Cannot safely roll back ${change.filePath}: current contents are unreadable"))
                        if (currentContent != change.proposedContent) {
                            return Result.failure(IllegalStateException("Cannot safely roll back ${change.filePath}: it changed after the agent created it"))
                        }
                        if (!fs.deleteFile(fileUri)) {
                            return Result.failure(IOException("Failed to remove created file ${change.filePath}"))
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
                                return Result.failure(IllegalStateException("Cannot safely restore ${change.filePath}: it changed after the agent edited it and this edit can no longer be reverted cleanly (${inverse.conflictHunks} conflicting hunk(s))"))
                            }
                            // Rebase each later PENDING edit by applying this same inverse
                            // diff to both of its snapshots: the inverse already preserved
                            // its disjoint hunks on disk, so its pair must be re-derived the
                            // same way to stay truthful (newOriginal = inverse(oldOriginal),
                            // newProposed = inverse(oldProposed), which keeps the chain
                            // contiguous). Any snapshot the inverse cannot apply to means the
                            // later edit overlaps this one — abort before writing anything.
                            val rebasedPendings = mutableListOf<PendingChange>()
                            for (later in laterChanges(change).filter { it.status == ChangeStatus.PENDING }) {
                                if (later.changeType != ChangeType.EDIT) {
                                    return Result.failure(IllegalStateException("Cannot safely restore ${change.filePath}: a later ${later.changeType} change to the same file depends on this edit"))
                                }
                                val laterOriginal = later.originalContent
                                    ?: return Result.failure(IllegalStateException("Cannot safely restore ${change.filePath}: a later change is missing its original contents"))
                                val laterProposed = later.proposedContent
                                    ?: return Result.failure(IllegalStateException("Cannot safely restore ${change.filePath}: a later change is missing its proposed contents"))
                                val newOriginal = LineDiffApply.applyDiff(laterOriginal, from = proposed, to = original)
                                val newProposed = LineDiffApply.applyDiff(laterProposed, from = proposed, to = original)
                                if (!newOriginal.success || !newProposed.success) {
                                    return Result.failure(IllegalStateException("Cannot safely restore ${change.filePath}: a later edit to the same file depends on this one and cannot be rebased onto the reverted content"))
                                }
                                rebasedPendings.add(
                                    later.copy(originalContent = newOriginal.content, proposedContent = newProposed.content)
                                )
                            }
                            fs.writeTextFile(fileUri, inverse.content!!)
                            rebasedPendings.forEach { pendingChangeDao.upsert(it.toEntity()) }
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
            Result.success("Reverted change for ${change.filePath}")
        } catch (e: Exception) {
            // Preserve PENDING so the UI can tell the user that rollback did not complete and retry.
            Result.failure(e)
        }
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
        status = status.name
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
    status = ChangeStatus.valueOf(status)
)
