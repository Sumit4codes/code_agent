package com.koda.dev.core.agent

import java.util.concurrent.atomic.AtomicLong

/**
 * Counters for pending-change outcomes (F-12).
 *
 * Counts only — never contents, paths, or reasons — so the snapshot is safe
 * to log or surface in diagnostics.
 */
object PendingChangeMetrics {
    private val approved = AtomicLong(0)
    private val rejected = AtomicLong(0)
    private val superseded = AtomicLong(0)
    private val rebased = AtomicLong(0)
    private val conflicts = AtomicLong(0)

    fun recordApproved() {
        approved.incrementAndGet()
    }

    fun recordRejected() {
        rejected.incrementAndGet()
    }

    fun recordSuperseded() {
        superseded.incrementAndGet()
    }

    fun recordRebased() {
        rebased.incrementAndGet()
    }

    fun recordConflict() {
        conflicts.incrementAndGet()
    }

    fun snapshot(): Map<String, Long> = mapOf(
        "approved" to approved.get(),
        "rejected" to rejected.get(),
        "superseded" to superseded.get(),
        "rebased" to rebased.get(),
        "conflicts" to conflicts.get()
    )

    fun resetForTests() {
        approved.set(0)
        rejected.set(0)
        superseded.set(0)
        rebased.set(0)
        conflicts.set(0)
    }
}
