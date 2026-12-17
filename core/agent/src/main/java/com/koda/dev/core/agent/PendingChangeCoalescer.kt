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
)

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
     * Upper bound on the number of DP cells (middleOldLines x middleNewLines)
     * the LCS table may span. Above this, [diffHunks] falls back to a single
     * hunk spanning the whole differing middle range instead of computing an
     * exact diff, so pathological inputs cannot allocate unbounded memory.
     */
    private const val MAX_DP_CELLS = 4_000_000L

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
     * The diff trims the common prefix/suffix lines and runs an LCS dynamic
     * program over the differing middle slices only. If the middle slices'
     * size product exceeds [MAX_DP_CELLS], it falls back to a single hunk
     * spanning that middle range. Runs of edits separated by zero unchanged
     * lines are a single hunk; one or more unchanged lines start a new hunk.
     * Identical contents yield an empty list. No external dependencies.
     */
    fun diffHunks(oldContent: String?, newContent: String?): List<CoalescedHunk> {
        val oldLines = splitLines(oldContent)
        val newLines = splitLines(newContent)
        if (oldLines == newLines) return emptyList()

        var prefix = 0
        val maxPrefix = minOf(oldLines.size, newLines.size)
        while (prefix < maxPrefix && oldLines[prefix] == newLines[prefix]) {
            prefix++
        }

        var suffix = 0
        val maxSuffix = maxPrefix - prefix
        while (
            suffix < maxSuffix &&
            oldLines[oldLines.size - 1 - suffix] == newLines[newLines.size - 1 - suffix]
        ) {
            suffix++
        }

        val oldMiddle = oldLines.subList(prefix, oldLines.size - suffix)
        val newMiddle = newLines.subList(prefix, newLines.size - suffix)
        if (oldMiddle.isEmpty() && newMiddle.isEmpty()) return emptyList()

        val cellCount = oldMiddle.size.toLong() * newMiddle.size.toLong()
        if (cellCount > MAX_DP_CELLS) {
            return listOf(
                CoalescedHunk(
                    oldStartLine = prefix,
                    oldLines = oldMiddle.toList(),
                    newStartLine = prefix,
                    newLines = newMiddle.toList()
                )
            )
        }

        val ops = lcsEditScript(oldMiddle, newMiddle)
        return opsToHunks(ops, prefix)
    }

    private fun splitLines(content: String?): List<String> {
        if (content.isNullOrEmpty()) return emptyList()
        return content.split('\n').map { line -> line.removeSuffix("\r") }
    }

    /** One step of the edit script aligning the middle slices. */
    private sealed interface EditOp {
        val line: String

        data class Equal(override val line: String) : EditOp
        data class Delete(override val line: String) : EditOp
        data class Insert(override val line: String) : EditOp
    }

    /**
     * Classic LCS-table edit script for the middle slices: an Equal op per
     * matched line, a Delete per old-only line and an Insert per new-only
     * line, in forward order.
     */
    private fun lcsEditScript(oldLines: List<String>, newLines: List<String>): List<EditOp> {
        val oldSize = oldLines.size
        val newSize = newLines.size
        // dp[i][j] = LCS length of oldLines[0 until i] and newLines[0 until j].
        val dp = Array(oldSize + 1) { IntArray(newSize + 1) }
        for (i in 1..oldSize) {
            for (j in 1..newSize) {
                dp[i][j] = if (oldLines[i - 1] == newLines[j - 1]) {
                    dp[i - 1][j - 1] + 1
                } else {
                    maxOf(dp[i - 1][j], dp[i][j - 1])
                }
            }
        }

        // Backtrack from the end, preferring a deletion on ties.
        val reversed = ArrayList<EditOp>(oldSize + newSize)
        var i = oldSize
        var j = newSize
        while (i > 0 || j > 0) {
            when {
                i > 0 && j > 0 && oldLines[i - 1] == newLines[j - 1] -> {
                    reversed += EditOp.Equal(oldLines[i - 1])
                    i--
                    j--
                }
                j > 0 && (i == 0 || dp[i][j - 1] > dp[i - 1][j]) -> {
                    reversed += EditOp.Insert(newLines[j - 1])
                    j--
                }
                else -> {
                    // i > 0 here: either j == 0, or dp[i - 1][j] >= dp[i][j - 1].
                    reversed += EditOp.Delete(oldLines[i - 1])
                    i--
                }
            }
        }
        reversed.reverse()
        return reversed
    }

    /**
     * Folds an edit script over the middle slices (which start at line
     * [prefix] in both texts) into maximal changed hunks: a run of
     * Delete/Insert ops becomes one hunk, and any Equal op closes it, so
     * hunks are separated by at least one unchanged line.
     */
    private fun opsToHunks(ops: List<EditOp>, prefix: Int): List<CoalescedHunk> {
        val hunks = ArrayList<CoalescedHunk>()
        var oldIndex = prefix
        var newIndex = prefix
        var hunkOldStart = -1
        var hunkNewStart = -1
        var hunkOldLines = ArrayList<String>()
        var hunkNewLines = ArrayList<String>()

        fun flush() {
            if (hunkOldStart >= 0) {
                hunks += CoalescedHunk(
                    oldStartLine = hunkOldStart,
                    oldLines = hunkOldLines.toList(),
                    newStartLine = hunkNewStart,
                    newLines = hunkNewLines.toList()
                )
                hunkOldStart = -1
                hunkNewStart = -1
                hunkOldLines = ArrayList()
                hunkNewLines = ArrayList()
            }
        }

        for (op in ops) {
            when (op) {
                is EditOp.Equal -> {
                    flush()
                    oldIndex++
                    newIndex++
                }
                is EditOp.Delete -> {
                    if (hunkOldStart < 0) {
                        hunkOldStart = oldIndex
                        hunkNewStart = newIndex
                    }
                    hunkOldLines += op.line
                    oldIndex++
                }
                is EditOp.Insert -> {
                    if (hunkOldStart < 0) {
                        hunkOldStart = oldIndex
                        hunkNewStart = newIndex
                    }
                    hunkNewLines += op.line
                    newIndex++
                }
            }
        }
        flush()
        return hunks
    }
}
