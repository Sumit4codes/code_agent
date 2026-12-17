package com.koda.dev.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LineDiffApplyTest {

    @Test
    fun `applies single hunk onto current content`() {
        val result = LineDiffApply.applyDiff(
            current = "a\nb\nc",
            from = "a\nb\nc",
            to = "a\nB\nc"
        )
        assertTrue(result.success)
        assertEquals("a\nB\nc", result.content)
    }

    @Test
    fun `preserves unrelated later changes outside the hunks`() {
        val result = LineDiffApply.applyDiff(
            current = "a\nb\nc\nuser appended",
            from = "a\nb\nc",
            to = "a\nB\nc"
        )
        assertTrue(result.success)
        assertEquals("a\nB\nc\nuser appended", result.content)
    }

    @Test
    fun `inverse revert preserves disjoint later edit`() {
        // Reverting b->B while a later edit changed c must keep the later edit.
        val result = LineDiffApply.applyDiff(
            current = "a\nB\nC!",
            from = "a\nB\nc",
            to = "a\nb\nc"
        )
        assertTrue(result.success)
        assertEquals("a\nb\nC!", result.content)
    }

    @Test
    fun `conflicts when edited lines were overwritten`() {
        val result = LineDiffApply.applyDiff(
            current = "a\nUSER\nc",
            from = "a\nb\nc",
            to = "a\nB\nc"
        )
        assertFalse(result.success)
        assertEquals(1, result.conflictHunks)
        assertEquals(null, result.content)
    }

    @Test
    fun `applies multiple hunks`() {
        val result = LineDiffApply.applyDiff(
            current = "1\n2\n3\n4\n5",
            from = "1\n2\n3\n4\n5",
            to = "ONE\n2\n3\n4\nFIVE"
        )
        assertTrue(result.success)
        assertEquals("ONE\n2\n3\n4\nFIVE", result.content)
    }

    @Test
    fun `handles pure insertion and pure deletion`() {
        val inserted = LineDiffApply.applyDiff(
            current = "a\nc",
            from = "a\nc",
            to = "a\nb\nc"
        )
        assertTrue(inserted.success)
        assertEquals("a\nb\nc", inserted.content)

        val deleted = LineDiffApply.applyDiff(
            current = "a\nb\nc",
            from = "a\nb\nc",
            to = "a\nc"
        )
        assertTrue(deleted.success)
        assertEquals("a\nc", deleted.content)
    }

    @Test
    fun `identical from and to is a no-op success`() {
        val result = LineDiffApply.applyDiff(
            current = "anything",
            from = "same",
            to = "same"
        )
        assertTrue(result.success)
        assertEquals("anything", result.content)
        assertEquals(0, result.appliedHunks)
    }

    @Test
    fun `preserves CRLF line endings`() {
        val result = LineDiffApply.applyDiff(
            current = "a\r\nb\r\nc",
            from = "a\r\nb\r\nc",
            to = "a\r\nB\r\nc"
        )
        assertTrue(result.success)
        assertEquals("a\r\nB\r\nc", result.content)
    }

    @Test
    fun `ambiguous hunk occurrence picks nearest to expected position`() {
        // Hunk context is identical around both candidates; the changed line
        // sits after the second unchanged block in `from`, so nearest wins.
        val result = LineDiffApply.applyDiff(
            current = "x\nsame\nx\nsame\ntarget",
            from = "x\nsame\nx\nsame\ntarget",
            to = "x\nsame\nx\nsame\nCHANGED"
        )
        assertTrue(result.success)
        assertEquals("x\nsame\nx\nsame\nCHANGED", result.content)
    }
}
