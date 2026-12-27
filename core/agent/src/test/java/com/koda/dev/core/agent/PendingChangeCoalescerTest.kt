package com.koda.dev.core.agent

import com.koda.dev.core.model.ChangeType
import com.koda.dev.core.model.PendingChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingChangeCoalescerTest {

    private fun change(
        id: String,
        filePath: String,
        changeType: ChangeType,
        originalContent: String?,
        proposedContent: String?,
        createdAt: Long
    ) = PendingChange(
        id = id,
        sessionId = "s1",
        filePath = filePath,
        changeType = changeType,
        originalContent = originalContent,
        proposedContent = proposedContent,
        createdAt = createdAt
    )

    private fun edit(id: String, filePath: String, from: String, to: String, createdAt: Long) =
        change(id, filePath, ChangeType.EDIT, from, to, createdAt)

    // Mirrors the line splitting documented on PendingChangeCoalescer.diffHunks:
    // null/empty content has zero lines, lines are split on '\n' with '\r' stripped.
    private fun linesOf(content: String?): List<String> =
        if (content.isNullOrEmpty()) {
            emptyList()
        } else {
            content.split('\n').map { it.removeSuffix("\r") }
        }

    /**
     * Applies [hunks] to [oldContent] and returns the reconstructed text,
     * asserting each hunk's oldLines match the old text at oldStartLine.
     */
    private fun applyHunks(oldContent: String?, hunks: List<CoalescedHunk>): String {
        val oldLines = linesOf(oldContent)
        val result = ArrayList<String>()
        var cursor = 0
        for (hunk in hunks) {
            assertTrue(
                "hunk oldStartLine must not rewind",
                hunk.oldStartLine >= cursor
            )
            result.addAll(oldLines.subList(cursor, hunk.oldStartLine))
            assertEquals(
                "hunk oldLines must match old text at oldStartLine",
                hunk.oldLines,
                oldLines.subList(
                    hunk.oldStartLine,
                    hunk.oldStartLine + hunk.oldLines.size
                )
            )
            result.addAll(hunk.newLines)
            cursor = hunk.oldStartLine + hunk.oldLines.size
        }
        result.addAll(oldLines.subList(cursor, oldLines.size))
        return result.joinToString("\n")
    }

    @Test
    fun `two chained edits to same file coalesce to one entry with net base and head`() {
        val first = edit("edit1", "Main.kt", "a\nb\nc", "a\nB\nc", createdAt = 1000L)
        val second = edit("edit2", "Main.kt", "a\nB\nc", "a\nB\nC", createdAt = 2000L)

        val coalesced = PendingChangeCoalescer.coalesce(listOf(first, second))

        assertEquals(1, coalesced.size)
        val entry = coalesced.single()
        assertEquals("Main.kt", entry.filePath)
        assertEquals(listOf("edit1", "edit2"), entry.changes.map { it.id })
        assertEquals("a\nb\nc", entry.baseContent)
        assertEquals("a\nB\nC", entry.currentProposedContent)
        // Net diff only: the intermediate "a\nB\nc" state never appears.
        assertEquals(
            listOf(
                CoalescedHunk(
                    oldStartLine = 1,
                    oldLines = listOf("b", "c"),
                    newStartLine = 1,
                    newLines = listOf("B", "C")
                )
            ),
            entry.hunks
        )
        assertEquals(entry.currentProposedContent, applyHunks(entry.baseContent, entry.hunks))
    }

    @Test
    fun `interleaved files preserve first-appearance file order and per-file order`() {
        val a1 = edit("a1", "A.kt", "a1", "a2", createdAt = 1000L)
        val b1 = edit("b1", "B.kt", "b1", "b2", createdAt = 2000L)
        val a2 = edit("a2", "A.kt", "a2", "a3", createdAt = 3000L)
        val b2 = edit("b2", "B.kt", "b2", "b3", createdAt = 4000L)

        val coalesced = PendingChangeCoalescer.coalesce(listOf(a1, b1, a2, b2))

        assertEquals(listOf("A.kt", "B.kt"), coalesced.map { it.filePath })
        assertEquals(listOf("a1", "a2"), coalesced[0].changes.map { it.id })
        assertEquals(listOf("b1", "b2"), coalesced[1].changes.map { it.id })
        assertEquals("a1", coalesced[0].baseContent)
        assertEquals("a3", coalesced[0].currentProposedContent)
        assertEquals("b1", coalesced[1].baseContent)
        assertEquals("b3", coalesced[1].currentProposedContent)
    }

    @Test
    fun `changes within a file are ordered by createdAt`() {
        val second = edit("edit2", "Main.kt", "b", "c", createdAt = 2000L)
        val first = edit("edit1", "Main.kt", "a", "b", createdAt = 1000L)

        val coalesced = PendingChangeCoalescer.coalesce(listOf(second, first))

        assertEquals(1, coalesced.size)
        assertEquals(listOf("edit1", "edit2"), coalesced.single().changes.map { it.id })
        assertEquals("a", coalesced.single().baseContent)
        assertEquals("c", coalesced.single().currentProposedContent)
    }

    @Test
    fun `create then edit chain has null base and edit head`() {
        val create = change(
            id = "create1",
            filePath = "New.kt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "created",
            createdAt = 1000L
        )
        val edit = edit("edit1", "New.kt", "created", "edited", createdAt = 2000L)

        val coalesced = PendingChangeCoalescer.coalesce(listOf(create, edit))

        assertEquals(1, coalesced.size)
        val entry = coalesced.single()
        assertEquals(listOf("create1", "edit1"), entry.changes.map { it.id })
        assertNull(entry.baseContent)
        assertEquals("edited", entry.currentProposedContent)
        assertEquals(
            listOf(CoalescedHunk(0, emptyList(), 0, listOf("edited"))),
            entry.hunks
        )
        assertEquals("edited", applyHunks(entry.baseContent, entry.hunks))
    }

    @Test
    fun `edit then delete chain has null head`() {
        val edit = edit("edit1", "Old.kt", "original", "modified", createdAt = 1000L)
        val delete = change(
            id = "delete1",
            filePath = "Old.kt",
            changeType = ChangeType.DELETE,
            originalContent = "modified",
            proposedContent = null,
            createdAt = 2000L
        )

        val coalesced = PendingChangeCoalescer.coalesce(listOf(edit, delete))

        assertEquals(1, coalesced.size)
        val entry = coalesced.single()
        assertEquals(listOf("edit1", "delete1"), entry.changes.map { it.id })
        assertEquals("original", entry.baseContent)
        assertNull(entry.currentProposedContent)
        assertEquals(
            listOf(CoalescedHunk(0, listOf("original"), 0, emptyList())),
            entry.hunks
        )
        assertEquals("", applyHunks(entry.baseContent, entry.hunks))
    }

    @Test
    fun `empty input coalesces to empty output`() {
        assertTrue(PendingChangeCoalescer.coalesce(emptyList()).isEmpty())
    }

    @Test
    fun `diffHunks single-line change is one hunk`() {
        val hunks = PendingChangeCoalescer.diffHunks("a\nb\nc", "a\nB\nc")

        assertEquals(
            listOf(CoalescedHunk(1, listOf("b"), 1, listOf("B"))),
            hunks
        )
        assertEquals("a\nB\nc", applyHunks("a\nb\nc", hunks))
    }

    @Test
    fun `diffHunks change with unchanged lines between yields two hunks`() {
        val old = "a\nb\nc\nd\ne"
        val new = "A\nb\nc\nd\nE"

        val hunks = PendingChangeCoalescer.diffHunks(old, new)

        assertEquals(
            listOf(
                CoalescedHunk(0, listOf("a"), 0, listOf("A")),
                CoalescedHunk(4, listOf("e"), 4, listOf("E"))
            ),
            hunks
        )
        assertEquals(new, applyHunks(old, hunks))
    }

    @Test
    fun `diffHunks pure insertion has empty oldLines`() {
        val hunks = PendingChangeCoalescer.diffHunks("a\nc", "a\nb\nc")

        assertEquals(
            listOf(CoalescedHunk(1, emptyList(), 1, listOf("b"))),
            hunks
        )
        assertEquals("a\nb\nc", applyHunks("a\nc", hunks))
    }

    @Test
    fun `diffHunks pure deletion has empty newLines`() {
        val hunks = PendingChangeCoalescer.diffHunks("a\nb\nc", "a\nc")

        assertEquals(
            listOf(CoalescedHunk(1, listOf("b"), 1, emptyList())),
            hunks
        )
        assertEquals("a\nc", applyHunks("a\nb\nc", hunks))
    }

    @Test
    fun `diffHunks identical content has no hunks`() {
        assertTrue(PendingChangeCoalescer.diffHunks("a\nb", "a\nb").isEmpty())
        assertTrue(PendingChangeCoalescer.diffHunks(null, null).isEmpty())
        assertTrue(PendingChangeCoalescer.diffHunks("", "").isEmpty())
        assertTrue(PendingChangeCoalescer.diffHunks(null, "").isEmpty())
    }

    @Test
    fun `diffHunks null to content is one insertion hunk`() {
        val hunks = PendingChangeCoalescer.diffHunks(null, "x\ny")

        assertEquals(
            listOf(CoalescedHunk(0, emptyList(), 0, listOf("x", "y"))),
            hunks
        )
        assertEquals("x\ny", applyHunks(null, hunks))
    }

    @Test
    fun `diffHunks content to null is one deletion hunk`() {
        val hunks = PendingChangeCoalescer.diffHunks("x\ny", null)

        assertEquals(
            listOf(CoalescedHunk(0, listOf("x", "y"), 0, emptyList())),
            hunks
        )
        assertEquals("", applyHunks("x\ny", hunks))
    }

    @Test
    fun `diffHunks handles CRLF line endings`() {
        val hunks = PendingChangeCoalescer.diffHunks("a\r\nb", "a\r\nc")

        assertEquals(
            listOf(CoalescedHunk(1, listOf("b"), 1, listOf("c"))),
            hunks
        )
        assertEquals("a\nc", applyHunks("a\r\nb", hunks))
    }

    @Test
    fun `diffHunks applying hunks reconstructs new content across mixed edits`() {
        val old = "one\ntwo\nthree\nfour\nfive"
        val new = "one\n2\nthree\nfour\ninserted\nFIVE"

        val hunks = PendingChangeCoalescer.diffHunks(old, new)

        assertEquals(new, applyHunks(old, hunks))
    }

    @Test
    fun `coalesce 2000-line content with edits at start middle and end reconstructs`() {
        // Edits on the first/last lines leave a 2000x2000 middle slice —
        // exactly at (not over) the DP-cell cap, so the LCS path still runs.
        val oldLines = (1..2000).map { "line-$it" }
        val old = oldLines.joinToString("\n")
        val new = oldLines.toMutableList().apply {
            this[0] = "START"
            this[1000] = "MIDDLE"
            this[1999] = "END"
        }.joinToString("\n")

        val entry = PendingChangeCoalescer.coalesce(
            listOf(edit("big1", "Big.kt", old, new, createdAt = 1000L))
        ).single()

        assertEquals(old, entry.baseContent)
        assertEquals(new, entry.currentProposedContent)
        assertEquals(
            listOf(
                CoalescedHunk(0, listOf("line-1"), 0, listOf("START")),
                CoalescedHunk(1000, listOf("line-1001"), 1000, listOf("MIDDLE")),
                CoalescedHunk(1999, listOf("line-2000"), 1999, listOf("END"))
            ),
            entry.hunks
        )
        assertEquals(new, applyHunks(old, entry.hunks))
    }

    @Test
    fun `full rewrite over DP cap is single macro hunk that reconstructs`() {
        // 3000x3000 middle slice exceeds the DP-cell cap, so the diff
        // falls back to one macro hunk spanning the whole content.
        val oldLines = (1..3000).map { "old-$it" }
        val newLines = (1..3000).map { "new-$it" }
        val old = oldLines.joinToString("\n")
        val new = newLines.joinToString("\n")

        val hunks = PendingChangeCoalescer.diffHunks(old, new)

        assertEquals(1, hunks.size)
        val hunk = hunks.single()
        assertEquals(0, hunk.oldStartLine)
        assertEquals(0, hunk.newStartLine)
        assertEquals(oldLines, hunk.oldLines)
        assertEquals(newLines, hunk.newLines)
        assertEquals(new, applyHunks(old, hunks))
    }

    @Test
    fun `toDisplayChange and line counts reflect net CREATE plus EDIT and CREATE plus DELETE`() {
        val createThenEdit = PendingChangeCoalescer.coalesce(
            listOf(
                change("c1", "App.kt", ChangeType.CREATE, null, "line1\nline2", 1000L),
                edit("e1", "App.kt", "line1\nline2", "line1\nline2_fixed\nline3", 2000L)
            )
        ).single()

        val displayCreate = createThenEdit.toDisplayChange()
        assertEquals(ChangeType.CREATE, displayCreate.changeType)
        assertNull(displayCreate.originalContent)
        assertEquals("line1\nline2_fixed\nline3", displayCreate.proposedContent)
        assertEquals(3, createThenEdit.addedLineCount)
        assertEquals(0, createThenEdit.deletedLineCount)

        val createThenDelete = PendingChangeCoalescer.coalesce(
            listOf(
                change("c2", "Temp.kt", ChangeType.CREATE, null, "temp", 1000L),
                change("d1", "Temp.kt", ChangeType.DELETE, "temp", null, 2000L)
            )
        ).single()

        assertEquals(ChangeType.DELETE, createThenDelete.displayChangeType)
        assertEquals(0, createThenDelete.addedLineCount)
        assertEquals(0, createThenDelete.deletedLineCount)
    }
}
