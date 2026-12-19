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

    // The shared engine caps its DP table and falls back to one macro hunk
    // for a full-file rewrite, which then applies only if that whole block
    // is still present verbatim.
    private fun diffHunks(oldLines: List<String>, newLines: List<String>): List<Hunk> =
        LineDiffEngine.diffHunks(oldLines, newLines).map { engineHunk ->
            Hunk(engineHunk.oldStart, engineHunk.oldLines, engineHunk.newLines)
        }

    private fun splitLines(content: String): List<String> =
        content.replace("\r\n", "\n").split("\n")
}
