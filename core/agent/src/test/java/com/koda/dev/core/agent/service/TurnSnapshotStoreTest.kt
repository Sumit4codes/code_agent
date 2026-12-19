package com.koda.dev.core.agent.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TurnSnapshotStoreTest {

    private lateinit var store: TurnSnapshotStore

    @Before
    fun setUp() {
        store = TurnSnapshotStore()
    }

    @Test
    fun `capture replaces previous snapshot for same session only`() {
        store.capture("s1", mapOf("a.txt" to "v1"))
        store.capture("s1", mapOf("a.txt" to "v2", "b.txt" to "new"))
        store.capture("s2", mapOf("a.txt" to "other session"))

        assertEquals(mapOf("a.txt" to "v2", "b.txt" to "new"), store.snapshotFor("s1"))
        assertEquals(mapOf("a.txt" to "other session"), store.snapshotFor("s2"))
    }

    @Test
    fun `snapshotFor returns null for unknown session`() {
        assertNull(store.snapshotFor("missing"))
    }

    @Test
    fun `clear removes snapshot and is a no-op for unknown sessions`() {
        store.capture("s1", mapOf("a.txt" to "v1"))
        store.clear("s1")
        assertNull(store.snapshotFor("s1"))

        store.clear("s1")
        store.clear("never-existed")
        assertNull(store.snapshotFor("s1"))
    }

    @Test
    fun `capture stores a defensive copy`() {
        val files = mutableMapOf("a.txt" to "v1")
        store.capture("s1", files)
        files["a.txt"] = "mutated"
        files["b.txt"] = "added"

        assertEquals(mapOf("a.txt" to "v1"), store.snapshotFor("s1"))
    }

    @Test
    fun `planRestore omits unchanged paths`() {
        val snapshot = mapOf("a.txt" to "same", "b.txt" to "also same")
        val current = mapOf("a.txt" to "same", "b.txt" to "also same")

        assertTrue(store.planRestore(snapshot, current).isEmpty())
    }

    @Test
    fun `planRestore restores modified and missing files from snapshot`() {
        val snapshot = mapOf("modified.txt" to "original", "deleted.txt" to "was here")
        val current = mapOf("modified.txt" to "changed")

        val plan = store.planRestore(snapshot, current)

        assertEquals(mapOf<String, String?>("modified.txt" to "original", "deleted.txt" to "was here"), plan)
    }

    @Test
    fun `planRestore deletes files present now but absent from snapshot`() {
        val snapshot = mapOf("kept.txt" to "same")
        val current = mapOf("kept.txt" to "same", "created.txt" to "turn-made")

        val plan = store.planRestore(snapshot, current)

        assertEquals(mapOf<String, String?>("created.txt" to null), plan)
    }

    @Test
    fun `planRestore combines restore, recreate, and delete`() {
        val snapshot = mapOf(
            "unchanged.txt" to "u",
            "modified.txt" to "before",
            "missing.txt" to "restore me"
        )
        val current = mapOf(
            "unchanged.txt" to "u",
            "modified.txt" to "after",
            "extra.txt" to "delete me"
        )

        val plan = store.planRestore(snapshot, current)

        assertEquals(
            mapOf<String, String?>(
                "modified.txt" to "before",
                "missing.txt" to "restore me",
                "extra.txt" to null
            ),
            plan
        )
    }

    @Test
    fun `planRestore of two empty maps is empty`() {
        assertTrue(store.planRestore(emptyMap(), emptyMap()).isEmpty())
    }

    @Test
    fun `planRestore with empty snapshot deletes everything current`() {
        val plan = store.planRestore(emptyMap(), mapOf("a.txt" to "1", "dir/b.txt" to "2"))

        assertEquals(mapOf<String, String?>("a.txt" to null, "dir/b.txt" to null), plan)
    }

    @Test
    fun `planRestore with empty current restores everything in snapshot`() {
        val plan = store.planRestore(mapOf("a.txt" to "1"), emptyMap())

        assertEquals(mapOf<String, String?>("a.txt" to "1"), plan)
    }

    @Test
    fun `companion planRestore matches instance planRestore and does not mutate inputs`() {
        val snapshot = mutableMapOf("a.txt" to "before")
        val current = mutableMapOf("a.txt" to "after", "b.txt" to "extra")

        val viaCompanion = TurnSnapshotStore.planRestore(snapshot, current)
        val viaInstance = store.planRestore(snapshot, current)

        assertEquals(viaInstance, viaCompanion)
        assertEquals(mapOf("a.txt" to "before"), snapshot)
        assertEquals(mapOf("a.txt" to "after", "b.txt" to "extra"), current)
    }

    @Test
    fun `planRestore never deletes protected skipped paths`() {
        // big.txt existed before the turn but was skipped at capture (size cap);
        // it must not be treated as turn-created even though it is absent from
        // the snapshot and present (now small/readable) in current.
        val plan = store.planRestore(
            snapshot = mapOf("a.txt" to "before"),
            current = mapOf("a.txt" to "after", "big.txt" to "now readable", "new.txt" to "created"),
            protectedPaths = setOf("big.txt")
        )

        assertEquals(mapOf<String, String?>("a.txt" to "before", "new.txt" to null), plan)
    }

    @Test
    fun `capture records skipped paths and exposes them`() {
        store.capture("s1", mapOf("a.txt" to "1"), skippedPaths = setOf("big.txt"))

        assertEquals(setOf("big.txt"), store.skippedPathsFor("s1"))
        assertEquals(emptySet<String>(), store.skippedPathsFor("unknown"))
    }
}
