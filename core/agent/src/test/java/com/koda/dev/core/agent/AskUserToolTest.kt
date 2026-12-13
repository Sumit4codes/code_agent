package com.koda.dev.core.agent

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AskUserToolTest {

    private suspend fun awaitPending(store: PendingQuestionStore): PendingQuestionCall =
        withTimeout(2_000) {
            while (store.pending.value == null) delay(10)
            store.pending.value!!
        }

    @Test
    fun askUserSuspendsUntilOptionChosenAndReturnsChoiceJson() = runBlocking {
        val store = PendingQuestionStore()
        val executor = ToolExecutor(pendingQuestionStore = store)
        val args = """{"question":"Accept the Android SDK license?","options":[""" +
            """{"id":"accept","label":"Accept & continue","description":"Install platform 37.2"},""" +
            """{"id":"abort","label":"Abort install"}]}"""

        val deferred = async { executor.execute("ask_user", args) }
        val pending = awaitPending(store)
        assertEquals("Accept the Android SDK license?", pending.question)
        assertEquals(listOf("accept", "abort"), pending.options.map { it.id })
        assertEquals("Install platform 37.2", pending.options[0].description)
        assertTrue(pending.allowCustom)

        store.answer(pending.id, AskUserAnswer.OptionChosen("accept", "Accept & continue"))
        val result = deferred.await()
        assertTrue(result.success)
        assertTrue(result.output.contains("\"choice\":\"accept\""))
        assertTrue(result.output.contains("Accept & continue"))
    }

    @Test
    fun askUserReturnsCustomTextAndDismissed() = runBlocking {
        val store = PendingQuestionStore()
        val executor = ToolExecutor(pendingQuestionStore = store)
        val args = """{"question":"Where?","options":[{"label":"Use /opt/android-sdk"},{"label":"Use ~/Android/Sdk"}]}"""

        val customDeferred = async { executor.execute("ask_user", args) }
        val first = awaitPending(store)
        // Missing ids default from labels.
        assertEquals("use_opt_android_sdk", first.options[0].id)
        store.answer(first.id, AskUserAnswer.Custom("/data/local/sdk"))
        val customResult = customDeferred.await()
        assertTrue(customResult.success)
        assertTrue(customResult.output.contains("\"choice\":\"custom\""))
        assertTrue(customResult.output.contains("/data/local/sdk"))

        val dismissDeferred = async { executor.execute("ask_user", args) }
        val second = awaitPending(store)
        store.dismiss(second.id)
        val dismissResult = dismissDeferred.await()
        assertTrue(dismissResult.success)
        assertTrue(dismissResult.output.contains("\"choice\":\"dismissed\""))
    }

    @Test
    fun askUserValidatesQuestionAndOptions() = runBlocking {
        val executor = ToolExecutor(pendingQuestionStore = PendingQuestionStore())

        val missingQuestion = executor.execute("ask_user", """{"options":[{"label":"A"},{"label":"B"}]}""")
        assertTrue(!missingQuestion.success)

        val oneOption = executor.execute(
            "ask_user",
            """{"question":"Q?","options":[{"label":"Only one"}]}"""
        )
        assertTrue(!oneOption.success)

        val fiveOptions = executor.execute(
            "ask_user",
            """{"question":"Q?","options":[{"label":"A"},{"label":"B"},{"label":"C"},{"label":"D"},{"label":"E"}]}"""
        )
        assertTrue(!fiveOptions.success)
    }
}
