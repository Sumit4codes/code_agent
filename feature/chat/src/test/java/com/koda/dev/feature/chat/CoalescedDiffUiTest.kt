package com.koda.dev.feature.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.koda.dev.core.model.ChangeType
import com.koda.dev.core.model.PendingChange
import com.koda.dev.feature.chat.components.InChatDiffBottomSheet
import com.koda.dev.feature.chat.components.PendingChangesBanner
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoalescedDiffUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createThenEdit(): List<PendingChange> = listOf(
        PendingChange(
            id = "c1",
            sessionId = "s1",
            filePath = "src/Foo.kt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "val x = 1",
            createdAt = 1000L
        ),
        PendingChange(
            id = "e1",
            sessionId = "s1",
            filePath = "src/Foo.kt",
            changeType = ChangeType.EDIT,
            originalContent = "val x = 1",
            proposedContent = "val x = 2",
            createdAt = 2000L
        )
    )

    @Test
    fun `PendingChangesBanner coalesces CREATE plus EDIT into single file row`() {
        val changes = createThenEdit()
        var approvedGroup: List<PendingChange>? = null

        composeRule.setContent {
            MaterialTheme {
                PendingChangesBanner(
                    changes = changes,
                    onApproveAll = {},
                    onRejectAll = {},
                    onApprove = {},
                    onReject = {},
                    onApproveGroup = { approvedGroup = it }
                )
            }
        }

        composeRule.onNodeWithText("1 file changed").assertIsDisplayed()
        composeRule.onNodeWithText("1 file changed").performClick()
        composeRule.onNodeWithText("CREATE ×2").assertIsDisplayed()
        composeRule.onNodeWithText("src/Foo.kt").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Apply").performClick()
        assertEquals(listOf("c1", "e1"), approvedGroup?.map { it.id })
    }

    @Test
    fun `InChatDiffBottomSheet coalesces CREATE plus EDIT into single NEW FILE net diff`() {
        val changes = createThenEdit()

        composeRule.setContent {
            MaterialTheme {
                InChatDiffBottomSheet(
                    pendingChanges = changes,
                    onApprove = {},
                    onReject = {},
                    onApproveAll = {},
                    onRejectAll = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithText("1 of 1").assertIsDisplayed()
        composeRule.onNodeWithText("NEW FILE ×2").assertIsDisplayed()
        composeRule.onNodeWithText("val x = 2").assertIsDisplayed()
    }
}
