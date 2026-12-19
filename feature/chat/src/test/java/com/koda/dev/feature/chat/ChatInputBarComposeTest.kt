package com.koda.dev.feature.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.koda.dev.core.agent.ContextUsageState
import com.koda.dev.core.model.LmkRisk
import com.koda.dev.feature.chat.components.ChatInputBar
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatInputBarComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `ram chip does not push send button off screen`() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    ChatInputBar(
                        inputText = "hello",
                        onInputChange = {},
                        onSend = {},
                        onCancel = {},
                        isStreaming = false,
                        hasProject = true,
                        projectName = "Proj",
                        // Deliberately long model name: the left side must ellipsize
                        // rather than squeeze the right-hand group out of the capsule.
                        modelName = "a-very-long-provider-model-name-for-testing-overflow-behavior",
                        contextUsage = ContextUsageState(
                            usedTokens = 120_000,
                            maxTokens = 200_000
                        ),
                        ramFreePercent = 8,
                        ramRisk = LmkRisk.HIGH
                    )
                }
            }
        }

        composeRule.onNodeWithText("RAM 8%").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Send message").assertIsDisplayed()
    }

    @Test
    fun `ram chip does not hide stop button while streaming`() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    ChatInputBar(
                        inputText = "",
                        onInputChange = {},
                        onSend = {},
                        onCancel = {},
                        isStreaming = true,
                        hasProject = true,
                        projectName = "Proj",
                        modelName = "a-very-long-provider-model-name-for-testing-overflow-behavior",
                        contextUsage = ContextUsageState(
                            usedTokens = 120_000,
                            maxTokens = 200_000
                        ),
                        ramFreePercent = 5,
                        ramRisk = LmkRisk.HIGH
                    )
                }
            }
        }

        composeRule.onNodeWithText("RAM 5%").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Stop generation").assertIsDisplayed()
    }
}
