package com.koda.dev.core.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** One tappable option presented to the user by an `ask_user` question. */
data class AskUserOption(
    val id: String,
    val label: String,
    val description: String? = null
)

/** The user's resolution of an [PendingQuestionCall]. */
sealed interface AskUserAnswer {
    data class OptionChosen(val id: String, val label: String) : AskUserAnswer
    data class Custom(val text: String) : AskUserAnswer
    data object Dismissed : AskUserAnswer
}

/**
 * A single in-flight `ask_user` question. [deferred] completes when the user
 * answers (option, custom text) or dismisses the sheet.
 */
class PendingQuestionCall(
    val id: String = UUID.randomUUID().toString(),
    val question: String,
    val options: List<AskUserOption>,
    val allowCustom: Boolean = true,
    val deferred: CompletableDeferred<AskUserAnswer> = CompletableDeferred()
)

/**
 * Single-pending-question store backing the `ask_user` tool (Phase 2 of
 * docs/BUILD_EXPERIENCE_IMPROVEMENT_PLAN.md).
 *
 * [ToolExecutor] suspends in [ask] while the chat UI observes [pending] and
 * presents the question; the UI completes it via [answer]. One question at a
 * time: a concurrent [ask] returns null immediately (the executor surfaces that
 * as a tool error telling the model to wait). In-memory only in v1 — if the
 * process dies mid-question, the run is interrupted and the model may re-ask.
 */
@Singleton
class PendingQuestionStore @Inject constructor() {

    private val _pending = MutableStateFlow<PendingQuestionCall?>(null)

    /** The currently pending question, or null. Observed by the chat UI. */
    val pending: StateFlow<PendingQuestionCall?> = _pending.asStateFlow()

    /**
     * Registers [call] as pending and suspends until answered/dismissed.
     * Returns null immediately if another question is already pending.
     */
    suspend fun ask(call: PendingQuestionCall): AskUserAnswer? {
        synchronized(this) {
            if (_pending.value != null) return null
            _pending.value = call
        }
        return try {
            call.deferred.await()
        } finally {
            synchronized(this) {
                if (_pending.value?.id == call.id) _pending.value = null
            }
        }
    }

    /** Completes the pending question with [answer]. False if stale/unknown id. */
    fun answer(callId: String, answer: AskUserAnswer): Boolean {
        val current = _pending.value ?: return false
        if (current.id != callId) return false
        return current.deferred.complete(answer)
    }

    /** Dismissal (sheet swipe/back) resolves as [AskUserAnswer.Dismissed]. */
    fun dismiss(callId: String): Boolean = answer(callId, AskUserAnswer.Dismissed)
}
