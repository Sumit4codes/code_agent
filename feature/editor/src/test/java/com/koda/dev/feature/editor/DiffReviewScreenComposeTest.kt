package com.koda.dev.feature.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.koda.dev.core.agent.PendingChangeConflict
import com.koda.dev.core.model.ChangeType
import com.koda.dev.core.model.PendingChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiffReviewScreenComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun edit(id: String, original: String, proposed: String, createdAt: Long) = PendingChange(
        id = id,
        sessionId = "s1",
        filePath = "Main.kt",
        changeType = ChangeType.EDIT,
        originalContent = original,
        proposedContent = proposed,
        createdAt = createdAt
    )

    private fun awaitNodeWithText(text: String) {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `coalesced card shows one card per file and applies selected hunks`() {
        val first = edit("e1", "a\nb\nc\nd\ne", "a\nB\nc\nd\ne", 1L)
        val second = edit("e2", "a\nB\nc\nd\ne", "a\nB\nc\nD\ne", 2L)
        var capturedChanges: List<PendingChange>? = null
        var capturedKeep: Set<Int>? = null

        composeRule.setContent {
            MaterialTheme {
                DiffReviewScreen(
                    pendingChanges = listOf(first, second),
                    onApprove = {},
                    onReject = {},
                    onApproveAll = {},
                    onRejectAll = {},
                    onApproveHunks = { changes, keep ->
                        capturedChanges = changes
                        capturedKeep = keep
                    }
                )
            }
        }

        awaitNodeWithText("Apply selected (2/2)")
        composeRule.onNodeWithText("Main.kt").assertIsDisplayed()
        composeRule.onNodeWithText("EDIT ×2").assertIsDisplayed()

        // Uncheck the first hunk (b -> B), keep only the second (d -> D).
        composeRule.onAllNodes(isToggleable())[0].performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Apply selected (1/2)").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Apply selected (1/2)").performClick()

        assertEquals(listOf("e1", "e2"), capturedChanges?.map { it.id })
        assertEquals(setOf(1), capturedKeep)
    }

    @Test
    fun `conflict banner and undo last turn invoke their callbacks`() {
        val change = edit("e1", "a\nb", "a\nB", 1L)
        var keptDisk = false
        var undone = false

        composeRule.setContent {
            MaterialTheme {
                DiffReviewScreen(
                    pendingChanges = listOf(change),
                    onApprove = {},
                    onReject = {},
                    onApproveAll = {},
                    onRejectAll = {},
                    conflict = PendingChangeConflict(
                        change = change,
                        conflictingHunks = 1,
                        operation = "approve",
                        message = "conflict details"
                    ),
                    onConflictKeepDisk = { keptDisk = true },
                    onUndoLastTurn = { undone = true }
                )
            }
        }

        awaitNodeWithText("This change conflicts with newer edits")
        composeRule.onNodeWithText("conflict details").assertIsDisplayed()

        composeRule.onNodeWithText("Keep disk version").performClick()
        composeRule.onNodeWithText("Undo last turn").performClick()

        assertTrue(keptDisk)
        assertTrue(undone)
    }
}
