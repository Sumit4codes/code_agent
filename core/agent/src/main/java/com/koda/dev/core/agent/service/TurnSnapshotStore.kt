package com.koda.dev.core.agent.service

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory, latest-per-session store of workspace snapshots captured at the
 * start of each agent turn (F-02 turn-level undo).
 *
 * Limitation: snapshots live only in memory. They are lost on process death
 * (app restart / OS reclaim) and are not persisted to disk or Room, so
 * [com.koda.dev.core.agent.service.AgentWorkManager.undoLastTurn] can only
 * undo the most recent turn of the current process lifetime. Only the latest
 * snapshot per session is kept; capturing a new snapshot for a session
 * replaces the previous one.
 */
@Singleton
class TurnSnapshotStore @Inject constructor() {

    /**
     * A point-in-time copy of the workspace files (relative path -> text
     * content) captured before a turn ran.
     */
    data class TurnSnapshot(
        val sessionId: String,
        val files: Map<String, String>,
        val createdAt: Long,
        /**
         * Existing files the capture walk saw but did not store (size caps,
         * unreadable/binary). Undo must never delete these: they existed
         * before the turn, so treating them as turn-created would lose data
         * if they later shrink/become readable and enter the current walk.
         */
        val skippedPaths: Set<String> = emptySet()
    )

    private val snapshots = ConcurrentHashMap<String, TurnSnapshot>()

    /**
     * Records [files] as the latest snapshot for [sessionId], replacing any
     * previous snapshot for that session. A defensive copy is stored, so later
     * mutation of [files] by the caller does not affect the snapshot.
     */
    fun capture(
        sessionId: String,
        files: Map<String, String>,
        skippedPaths: Set<String> = emptySet()
    ) {
        snapshots[sessionId] = TurnSnapshot(
            sessionId = sessionId,
            files = files.toMap(),
            createdAt = System.currentTimeMillis(),
            skippedPaths = skippedPaths.toSet()
        )
    }

    /** Returns the latest snapshot's files for [sessionId], or null if none. */
    fun snapshotFor(sessionId: String): Map<String, String>? =
        snapshots[sessionId]?.files?.toMap()

    /** Existing-but-uncaptured paths for [sessionId] (see [TurnSnapshot.skippedPaths]). */
    fun skippedPathsFor(sessionId: String): Set<String> =
        snapshots[sessionId]?.skippedPaths?.toSet() ?: emptySet()

    /** Drops any snapshot for [sessionId]; a no-op if none exists. */
    fun clear(sessionId: String) {
        snapshots.remove(sessionId)
    }

    /**
     * Computes the restore plan that turns [current] back into [snapshot]:
     * - path in [snapshot] whose current content differs or is missing ->
     *   snapshot content (restore / recreate);
     * - path in [current] but not in [snapshot] -> null (delete);
     * - identical paths are omitted.
     *
     * Pure: no I/O, no mutation of either input.
     */
    fun planRestore(
        snapshot: Map<String, String>,
        current: Map<String, String>,
        protectedPaths: Set<String> = emptySet()
    ): Map<String, String?> = Companion.planRestore(snapshot, current, protectedPaths)

    companion object {
        /**
         * See [planRestore] on the store instance; exposed here as a pure
         * function usable without an instance.
         */
        fun planRestore(
            snapshot: Map<String, String>,
            current: Map<String, String>,
            protectedPaths: Set<String> = emptySet()
        ): Map<String, String?> {
            val plan = LinkedHashMap<String, String?>()
            for ((path, content) in snapshot) {
                if (current[path] != content) {
                    plan[path] = content
                }
            }
            for (path in current.keys) {
                // Paths in protectedPaths existed before the turn but were
                // skipped during capture (size caps/unreadable); never delete them.
                if (path !in snapshot && path !in protectedPaths) {
                    plan[path] = null
                }
            }
            return plan
        }
    }
}
