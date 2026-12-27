package com.koda.dev.core.agent

import com.koda.dev.core.model.ChangeType
import com.koda.dev.core.model.PendingChange

/**
 * All pending changes to a single file, collapsed into one review unit.
 *
 * [baseContent] is the content before the first change in the chain (null
 * when the chain starts with a CREATE, i.e. the file did not exist before)
 * and [currentProposedContent] is the content after the last change in the
 * chain (null when the chain ends with a DELETE). [hunks] is the net diff
 * from [baseContent] to [currentProposedContent]; applying it to the base
 * lines yields the current proposed lines.
 */
data class CoalescedPendingChange(
    val filePath: String,
    val changes: List<PendingChange>,
    val baseContent: String?,
    val currentProposedContent: String?,
    val hunks: List<CoalescedHunk>
) {
    /** Net change kind for the coalesced file review unit. */
    val displayChangeType: ChangeType
        get() = when {
            baseContent == null && currentProposedContent == null -> ChangeType.DELETE
            baseContent == null -> ChangeType.CREATE
            currentProposedContent == null -> ChangeType.DELETE
            else -> ChangeType.EDIT
        }

    /** Net added lines across [hunks]. */
    val addedLineCount: Int
        get() = hunks.sumOf { it.newLines.size }

    /** Net deleted lines across [hunks]. */
    val deletedLineCount: Int
        get() = hunks.sumOf { it.oldLines.size }

    /** Synthetic [PendingChange] representing the net diff from [baseContent] to [currentProposedContent]. */
    fun toDisplayChange(): PendingChange {
        val first = changes.first()
        return PendingChange(
            id = "coalesced:$filePath",
            sessionId = first.sessionId,
            filePath = filePath,
            changeType = displayChangeType,
            originalContent = baseContent,
            proposedContent = currentProposedContent,
            createdAt = first.createdAt
        )
    }
}

/**
 * One maximal changed range between an old and a new text.
 *
 * Line indices are 0-based. Replacing
 * oldLines[oldStartLine until oldStartLine + oldLines.size] of the old text
 * with [newLines] is this hunk's edit; hunks never contain unchanged lines,
 * so consecutive hunks are always separated by at least one unchanged line.
 * For a pure insertion [oldLines] is empty and [oldStartLine] is the line
 * before which [newLines] are inserted; for a pure deletion [newLines] is
 * empty.
 */
data class CoalescedHunk(
    val oldStartLine: Int,
    val oldLines: List<String>,
    val newStartLine: Int,
    val newLines: List<String>
)

/**
 * Coalesces the per-tool-call [PendingChange]s staged by the agent into a
 * single change per file, Zed-style.
 *
 * ToolExecutor applies every edit immediately and records one pending change
 * per tool call, so a file the agent touched several times in one run shows
 * up as a chain (edit1: A->B, edit2: B->C, ...). Presenting each link of
 * that chain for approval forces the user to review intermediate states
 * they never asked about, and approving/rejecting them one by one can
 * clobber later content. Zed's agent panel instead groups all edits to one
 * file into a single diff: the net change from the content before the first
 * edit to the content after the last one. [PendingChangeCoalescer] performs
 * exactly that grouping and diffing, purely as a presentation/computation
 * utility — it does not change how individual changes are approved or
 * rejected.
 *
 * Chains are coalesced even when they are not perfectly contiguous (a
 * change whose original content does not match the previous change's
 * proposed content): the base is always the first change's "before" content
 * and the head is always the last change's proposed content, so the net
 * diff stays well defined regardless.
 */
object PendingChangeCoalescer {

    /**
     * Groups [changes] by file path into one [CoalescedPendingChange] per
     * file.
     *
     * Files appear in the order they first appear in [changes]; within a
     * file, changes are ordered by [PendingChange.createdAt] (stable sort,
     * so equal timestamps keep their input order). The coalesced base is
     * taken from the first change of each chain (null for CREATE, otherwise
     * its originalContent) and the head from the last change (its
     * proposedContent, null for a DELETE-headed chain).
     */
    fun coalesce(changes: List<PendingChange>): List<CoalescedPendingChange> {
        // LinkedHashMap via groupBy preserves first-appearance order of keys.
        return changes.groupBy { it.filePath }.values.map { fileChanges ->
            val ordered = fileChanges.sortedBy { it.createdAt }
            val first = ordered.first()
            val last = ordered.last()
            val baseContent = if (first.changeType == ChangeType.CREATE) {
                null
            } else {
                first.originalContent
            }
            val currentProposedContent = if (last.changeType == ChangeType.DELETE) {
                null
            } else {
                last.proposedContent
            }
            CoalescedPendingChange(
                filePath = first.filePath,
                changes = ordered,
                baseContent = baseContent,
                currentProposedContent = currentProposedContent,
                hunks = diffHunks(baseContent, currentProposedContent)
            )
        }
    }

    /**
     * Line-based diff of [oldContent] to [newContent] as maximal changed
     * ranges (see [CoalescedHunk]). Null content is treated as empty, content
     * is split on '\n' with a trailing '\r' stripped from each line (so CRLF
     * and LF inputs diff identically), and empty content has zero lines.
     *
     * The diff itself is delegated to the shared [LineDiffEngine] (common
     * prefix/suffix trim, LCS over the differing middle slices only, and a
     * single macro hunk when the middle slices exceed its DP-cell cap).
     * Runs of edits separated by zero unchanged lines are a single hunk;
     * one or more unchanged lines start a new hunk. Identical contents
     * yield an empty list. No external dependencies.
     */
    fun diffHunks(oldContent: String?, newContent: String?): List<CoalescedHunk> {
        val oldLines = splitLines(oldContent)
        val newLines = splitLines(newContent)
        if (oldLines == newLines) return emptyList()

        // Engine hunks carry only old-side positions; a hunk's newStartLine
        // is its oldStartLine plus the cumulative size delta of all
        // preceding hunks (unchanged lines before it are equal in both
        // texts, so they contribute nothing to the delta).
        val hunks = ArrayList<CoalescedHunk>()
        var delta = 0
        for (hunk in LineDiffEngine.diffHunks(oldLines, newLines)) {
            hunks += CoalescedHunk(
                oldStartLine = hunk.oldStart,
                oldLines = hunk.oldLines,
                newStartLine = hunk.oldStart + delta,
                newLines = hunk.newLines
            )
            delta += hunk.newLines.size - hunk.oldLines.size
        }
        return hunks
    }

    private fun splitLines(content: String?): List<String> {
        if (content.isNullOrEmpty()) return emptyList()
        return content.split('\n').map { line -> line.removeSuffix("\r") }
    }
}
