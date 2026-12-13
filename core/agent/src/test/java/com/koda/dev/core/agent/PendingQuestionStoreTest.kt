package com.koda.dev.core.agent

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingQuestionStoreTest {

    private fun call(question: String = "Accept the SDK license?") = PendingQuestionCall(
        question = question,
        options = listOf(
            AskUserOption("accept", "Accept & continue", "Install platform 37.2"),
            AskUserOption("abort", "Abort install")
        )
    )

    private suspend fun awaitPending(store: PendingQuestionStore): PendingQuestionCall =
        withTimeout(2_000) {
            while (store.pending.value == null) delay(10)
            store.pending.value!!
        }

    @Test
    fun answerWithOptionCompletesAskAndClearsPending() = runBlocking {
        val store = PendingQuestionStore()
        val question = call()
        val deferred = async { store.ask(question) }

        // ask() registers synchronously-ish; wait until visible to the UI.
        val pending = awaitPending(store)
        assertEquals(question.id, pending.id)
        assertEquals(2, pending.options.size)
        assertTrue(pending.allowCustom)

        assertTrue(store.answer(question.id, AskUserAnswer.OptionChosen("accept", "Accept & continue")))
        val answer = deferred.await()
        assertEquals(AskUserAnswer.OptionChosen("accept", "Accept & continue"), answer)
        assertNull(store.pending.value)
    }

    @Test
    fun customAndDismissedAnswersCompleteAsk() = runBlocking {
        val store = PendingQuestionStore()

        val custom = call("Where should the SDK live?")
        val customDeferred = async { store.ask(custom) }
        awaitPending(store)
        store.answer(custom.id, AskUserAnswer.Custom("/data/local/toolchain-sdk"))
        assertEquals(AskUserAnswer.Custom("/data/local/toolchain-sdk"), customDeferred.await())

        val dismissable = call("Remove untracked files?")
        val dismissDeferred = async { store.ask(dismissable) }
        awaitPending(store)
        assertTrue(store.dismiss(dismissable.id))
        assertEquals(AskUserAnswer.Dismissed, dismissDeferred.await())
        assertNull(store.pending.value)
    }

    @Test
    fun secondConcurrentAskIsRejectedWhileFirstPending(): Unit = runBlocking {
        val store = PendingQuestionStore()
        val first = call("First?")
        val firstDeferred = async { store.ask(first) }
        awaitPending(store)

        val secondResult = withTimeout(1_000) { store.ask(call("Second?")) }
        assertNull(secondResult)

        store.answer(first.id, AskUserAnswer.Dismissed)
        firstDeferred.await()
    }

    @Test
    fun staleAnswerIdsAreIgnored(): Unit = runBlocking {
        val store = PendingQuestionStore()
        assertFalse(store.answer("no-such-id", AskUserAnswer.Dismissed))

        val question = call()
        val deferred = async { store.ask(question) }
        awaitPending(store)
        assertFalse(store.answer("wrong-id", AskUserAnswer.Dismissed))
        assertNotNull(store.pending.value)

        store.dismiss(question.id)
        deferred.await()
    }
}
