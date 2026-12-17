package com.koda.dev.core.agent

/**
 * Line-based diff application used to rebase/revert a staged edit onto content
 * that has since diverged (a later chained edit, a formatter pass, or a user
 * edit elsewhere in the file).
 *
 * This is the "3-way lite" the popular harnesses avoid needing — they gate
 * before writing — but a write-first/stage-later design needs it: instead of
 * demanding the file still equal an exact staged string, apply the staged
 * diff's hunks onto the current content by exact content search (with
 * progressively weaker context, like GNU patch fuzz tiers), and report a
 * conflict rather than guessing when a hunk's lines are gone or ambiguous.
 */
object LineDiffApply {

    data class ApplyResult(
        val success: Boolean,
        val content: String? = null,
        val conflictHunks: Int = 0,
        val appliedHunks: Int = 0
    )

    private data class Hunk(
        val oldStart: Int,
        val oldLines: List<String>,
        val newLines: List<String>
    )

    /**
     * Returns [to] patched onto [current]: computes diff(from -> to) and applies
     * its hunks to [current] by content search. On any conflicting hunk, fails
     * atomically (no partial content is produced).
     */
    fun applyDiff(current: String, from: String, to: String): ApplyResult {
        if (from == to) return ApplyResult(success = true, content = current)
        val fromLines = splitLines(from)
        val toLines = splitLines(to)
        val hunks = diffHunks(fromLines, toLines)
        if (hunks.isEmpty()) return ApplyResult(success = true, content = current)

        val result = splitLines(current).toMutableList()
        var conflicts = 0
        var applied = 0
        // Bottom-up so applied hunks don't shift the expected positions of earlier ones.
        for (hunk in hunks.asReversed()) {
            if (applyHunk(result, fromLines, hunk)) applied++ else conflicts++
        }
        if (conflicts > 0) {
            return ApplyResult(success = false, conflictHunks = conflicts, appliedHunks = applied)
        }
        val eol = if (current.contains("\r\n") || (current.isEmpty() && from.contains("\r\n"))) "\r\n" else "\n"
        val joined = result.joinToString("\n")
        return ApplyResult(
            success = true,
            content = if (eol == "\r\n") joined.replace("\n", "\r\n") else joined,
            appliedHunks = applied
        )
    }

    private fun applyHunk(lines: MutableList<String>, fromLines: List<String>, hunk: Hunk): Boolean {
        val before: List<String> = if (hunk.oldStart > 0) listOf(fromLines[hunk.oldStart - 1]) else emptyList()
        val afterIndex = hunk.oldStart + hunk.oldLines.size
        val after: List<String> = if (afterIndex < fromLines.size) listOf(fromLines[afterIndex]) else emptyList()

        val variants = listOf(
            (before + hunk.oldLines + after) to (before + hunk.newLines + after),
            (hunk.oldLines + after) to (hunk.newLines + after),
            (before + hunk.oldLines) to (before + hunk.newLines),
            hunk.oldLines to hunk.newLines
        ).distinctBy { it.first }

        val expected = (hunk.oldStart + (lines.size - fromLines.size)).coerceIn(0, lines.size)
        for ((pattern, replacement) in variants) {
            if (pattern.isEmpty()) {
                // Pure insertion with no anchor lines at all (empty `from`): only
                // unambiguous when the target is empty too.
                if (lines.isEmpty()) {
                    lines.addAll(0, replacement)
                    return true
                }
                continue
            }
            val occurrences = occurrencesOf(lines, pattern)
            if (occurrences.isEmpty()) continue
            val chosen = if (occurrences.size == 1) {
                occurrences.single()
            } else {
                val best = occurrences.minOf { kotlin.math.abs(it - expected) }
                val nearest = occurrences.filter { kotlin.math.abs(it - expected) == best }
                if (nearest.size != 1) return false // ambiguous: refuse to guess
                nearest.single()
            }
            lines.subList(chosen, chosen + pattern.size).clear()
            lines.addAll(chosen, replacement)
            return true
        }
        return false
    }

    private fun occurrencesOf(lines: List<String>, pattern: List<String>): List<Int> {
        if (pattern.isEmpty() || pattern.size > lines.size) return emptyList()
        val found = mutableListOf<Int>()
        for (i in 0..lines.size - pattern.size) {
            var match = true
            for (j in pattern.indices) {
                if (lines[i + j] != pattern[j]) {
                    match = false
                    break
                }
            }
            if (match) found.add(i)
        }
        return found
    }

    private fun diffHunks(oldLines: List<String>, newLines: List<String>): List<Hunk> {
        var prefix = 0
        while (prefix < oldLines.size && prefix < newLines.size && oldLines[prefix] == newLines[prefix]) prefix++
        var suffix = 0
        while (suffix < oldLines.size - prefix && suffix < newLines.size - prefix &&
            oldLines[oldLines.size - 1 - suffix] == newLines[newLines.size - 1 - suffix]
        ) suffix++

        val oldMid = oldLines.subList(prefix, oldLines.size - suffix)
        val newMid = newLines.subList(prefix, newLines.size - suffix)
        if (oldMid.isEmpty() && newMid.isEmpty()) return emptyList()
        if (oldMid.isEmpty()) return listOf(Hunk(prefix, emptyList(), newMid.toList()))
        if (newMid.isEmpty()) return listOf(Hunk(prefix, oldMid.toList(), emptyList()))

        // Cap the DP table; a full-file rewrite falls back to one macro hunk,
        // which then applies only if that whole block is still present verbatim.
        if (oldMid.size.toLong() * newMid.size.toLong() > MAX_DP_CELLS) {
            return listOf(Hunk(prefix, oldMid.toList(), newMid.toList()))
        }

        val lcs = Array(oldMid.size + 1) { IntArray(newMid.size + 1) }
        for (i in oldMid.size - 1 downTo 0) {
            for (j in newMid.size - 1 downTo 0) {
                lcs[i][j] = if (oldMid[i] == newMid[j]) lcs[i + 1][j + 1] + 1
                else maxOf(lcs[i + 1][j], lcs[i][j + 1])
            }
        }

        val hunks = mutableListOf<Hunk>()
        var i = 0
        var j = 0
        var curOldStart = -1
        val curOld = mutableListOf<String>()
        val curNew = mutableListOf<String>()
        fun flush() {
            if (curOldStart >= 0 && (curOld.isNotEmpty() || curNew.isNotEmpty())) {
                hunks.add(Hunk(curOldStart, curOld.toList(), curNew.toList()))
            }
            curOldStart = -1
            curOld.clear()
            curNew.clear()
        }
        while (i < oldMid.size || j < newMid.size) {
            when {
                i < oldMid.size && j < newMid.size && oldMid[i] == newMid[j] -> {
                    flush()
                    i++
                    j++
                }
                j < newMid.size && (i >= oldMid.size || lcs[i][j + 1] > lcs[i + 1][j]) -> {
                    if (curOldStart < 0) curOldStart = prefix + i
                    curNew.add(newMid[j])
                    j++
                }
                else -> {
                    if (curOldStart < 0) curOldStart = prefix + i
                    curOld.add(oldMid[i])
                    i++
                }
            }
        }
        flush()
        return hunks
    }

    private fun splitLines(content: String): List<String> =
        content.replace("\r\n", "\n").split("\n")

    private const val MAX_DP_CELLS = 4_000_000L
}
