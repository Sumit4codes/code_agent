package com.koda.dev.core.agent

/**
 * One maximal changed range between an old and a new line list.
 *
 * Replacing oldLines[oldStart until oldStart + oldLines.size] of the old
 * lines with [newLines] is this hunk's edit; hunks never contain unchanged
 * lines, so consecutive hunks are always separated by at least one
 * unchanged line. For a pure insertion [oldLines] is empty and [oldStart]
 * is the line before which [newLines] are inserted; for a pure deletion
 * [newLines] is empty.
 *
 * There is deliberately no newStart field: a hunk's start line in the new
 * text is `oldStart + (sum over preceding hunks of newLines.size -
 * oldLines.size)`, which callers such as [PendingChangeCoalescer] compute
 * while mapping hunks to their own representation.
 */
internal data class EngineHunk(
    val oldStart: Int,
    val oldLines: List<String>,
    val newLines: List<String>
)

/**
 * Shared line-based diff engine behind [LineDiffApply] and
 * [PendingChangeCoalescer], operating purely on line lists. How text is
 * split into lines (empty content, CRLF handling) is each caller's own
 * concern and stays outside this engine.
 *
 * Canonical algorithm (formerly [PendingChangeCoalescer]'s, chosen so the
 * public [CoalescedHunk] values — including `newStartLine` — are unchanged
 * for every input): trim the common prefix/suffix lines, run an LCS
 * dynamic program over the differing middle slices, backtrack from the
 * end preferring a deletion on ties, and fold the edit script into
 * maximal hunks. If the middle slices' size product exceeds
 * [MAX_DP_CELLS], fall back to a single macro hunk spanning the whole
 * middle range instead of allocating the DP table.
 *
 * Note for [LineDiffApply]: its former forward-walk LCS preferred
 * deletions on ties while walking forward, which on repeated-line ties
 * can pick a different (still reconstruction-equivalent) script than the
 * backward backtrack here. Reconstruction always holds; only the choice
 * among equivalent minimal scripts differs.
 */
internal object LineDiffEngine {

    /**
     * Upper bound on the number of DP cells (middleOldLines x
     * middleNewLines) the LCS table may span. Above this, [diffHunks]
     * falls back to a single hunk spanning the whole differing middle
     * range, so pathological inputs cannot allocate unbounded memory.
     */
    internal const val MAX_DP_CELLS = 4_000_000L

    /**
     * Line-based diff of [oldLines] to [newLines] as maximal changed
     * ranges (see [EngineHunk]). Identical inputs yield an empty list.
     */
    fun diffHunks(oldLines: List<String>, newLines: List<String>): List<EngineHunk> {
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
                EngineHunk(
                    oldStart = prefix,
                    oldLines = oldMiddle.toList(),
                    newLines = newMiddle.toList()
                )
            )
        }

        val ops = lcsEditScript(oldMiddle, newMiddle)
        return opsToHunks(ops, prefix)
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
     * [prefix] in the old text) into maximal changed hunks: a run of
     * Delete/Insert ops becomes one hunk, and any Equal op closes it, so
     * hunks are separated by at least one unchanged line.
     */
    private fun opsToHunks(ops: List<EditOp>, prefix: Int): List<EngineHunk> {
        val hunks = ArrayList<EngineHunk>()
        var oldIndex = prefix
        var hunkOldStart = -1
        var hunkOldLines = ArrayList<String>()
        var hunkNewLines = ArrayList<String>()

        fun flush() {
            if (hunkOldStart >= 0) {
                hunks += EngineHunk(
                    oldStart = hunkOldStart,
                    oldLines = hunkOldLines.toList(),
                    newLines = hunkNewLines.toList()
                )
                hunkOldStart = -1
                hunkOldLines = ArrayList()
                hunkNewLines = ArrayList()
            }
        }

        for (op in ops) {
            when (op) {
                is EditOp.Equal -> {
                    flush()
                    oldIndex++
                }
                is EditOp.Delete -> {
                    if (hunkOldStart < 0) hunkOldStart = oldIndex
                    hunkOldLines += op.line
                    oldIndex++
                }
                is EditOp.Insert -> {
                    if (hunkOldStart < 0) hunkOldStart = oldIndex
                    hunkNewLines += op.line
                }
            }
        }
        flush()
        return hunks
    }
}
