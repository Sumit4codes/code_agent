package com.koda.dev.feature.editor

import com.koda.dev.core.agent.CoalescedHunk
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure-logic tests for the F-01 hunk-selection helpers in DiffReviewScreen.kt.
 *
 * A Robolectric Compose test (render, uncheck a hunk, click Apply) is blocked:
 * neither `robolectric` nor `androidx.compose.ui:ui-test-junit4` exists in
 * gradle/libs.versions.toml, feature/editor/build.gradle.kts has no such
 * testImplementation, and no module in the repo uses createComposeRule /
 * Robolectric. These tests cover the extracted selection/header/label logic
 * the card UI is built on without adding heavy new dependencies.
 */
class DiffReviewHunkSelectionTest {

    @Test
    fun `header uses 1-based line range of the replaced lines`() {
        val hunk = CoalescedHunk(oldStartLine = 1, oldLines = listOf("b"), newStartLine = 1, newLines = listOf("B"))
        assertEquals("Hunk 1 (lines 2-2)", coalescedHunkHeader(0, hunk))
    }

    @Test
    fun `header spans multiple lines and numbers hunks from 1`() {
        val hunk = CoalescedHunk(
            oldStartLine = 4, oldLines = listOf("e", "f", "g"),
            newStartLine = 4, newLines = listOf("E")
        )
        assertEquals("Hunk 2 (lines 5-7)", coalescedHunkHeader(1, hunk))
    }

    @Test
    fun `header for a pure insertion uses the new-side range`() {
        val hunk = CoalescedHunk(oldStartLine = 1, oldLines = emptyList(), newStartLine = 1, newLines = listOf("x", "y"))
        assertEquals("Hunk 1 (lines 2-3)", coalescedHunkHeader(0, hunk))
    }

    @Test
    fun `header for a pure deletion uses the old-side range`() {
        val hunk = CoalescedHunk(oldStartLine = 0, oldLines = listOf("a"), newStartLine = 0, newLines = emptyList())
        assertEquals("Hunk 3 (lines 1-1)", coalescedHunkHeader(2, hunk))
    }

    @Test
    fun `toggling adds and removes indices without mutating the input`() {
        val selected = setOf(0, 1)
        assertEquals(setOf(1), toggleHunkSelection(selected, 0, checked = false))
        assertEquals(setOf(0, 1), toggleHunkSelection(setOf(1), 0, checked = true))
        assertEquals(setOf(0, 1), selected)
    }

    @Test
    fun `unchecking one of two hunks changes the apply label`() {
        val selected = toggleHunkSelection(setOf(0, 1), 1, checked = false)
        assertEquals("Apply selected (1/2)", hunkApplyLabel(selected.size, totalHunks = 2))
        assertEquals("Apply selected (2/2)", hunkApplyLabel(2, totalHunks = 2))
    }

    @Test
    fun `effective selection prunes out-of-range indices`() {
        assertEquals(setOf(0, 2), effectiveHunkSelection(setOf(0, 2, 5, -1), totalHunks = 3))
        assertEquals(emptySet<Int>(), effectiveHunkSelection(setOf(0, 1), totalHunks = 0))
    }
}
