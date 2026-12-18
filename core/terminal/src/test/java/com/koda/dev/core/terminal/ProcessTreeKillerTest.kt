package com.koda.dev.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Exercises the ProcessTreeKiller traversal with an injectable /proc reader and killer,
 * so the descendant walk is verified on the JVM without Android or real processes.
 */
class ProcessTreeKillerTest {

    /** Minimal Process whose pid() and destroyForcibly() are recorded by the test. */
    private class FakeProcess(
        private val fakePid: Long,
        private val onDestroForcibly: () -> Unit
    ) : Process() {
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun getOutputStream(): OutputStream = object : OutputStream() {
            override fun write(b: Int) {}
        }
        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = 0
        override fun destroy() {}
        override fun pid(): Long = fakePid
        override fun destroyForcibly(): Process {
            onDestroForcibly()
            return this
        }
    }

    @Test
    fun killsEveryDescendantDeepestFirstBeforeTheRootIsDestroyed() {
        // Guest tree: 100 (proot child) -> [200, 300]; 200 -> [400]; 300, 400 leaf.
        val children = mapOf(100 to listOf(200, 300), 200 to listOf(400))
        val events = mutableListOf<String>()
        val process = FakeProcess(100) { events.add("destroy") }

        ProcessTreeKiller.killProcessTree(
            process,
            readChildren = { pid -> children[pid] ?: emptyList() },
            killPid = { pid -> events.add("kill:$pid") }
        )
        // Production wiring: the caller destroys the direct child after the tree walk.
        process.destroyForcibly()

        // Deepest-first (400 before its parent 200), every descendant killed, root last.
        assertEquals(listOf("kill:400", "kill:200", "kill:300", "destroy"), events)
    }

    @Test
    fun processWithNoChildrenResultsInASingleKillOfTheRoot() {
        val events = mutableListOf<String>()
        val process = FakeProcess(42) { events.add("destroy") }

        ProcessTreeKiller.killProcessTree(
            process,
            readChildren = { emptyList() },
            killPid = { pid -> events.add("kill:$pid") }
        )
        process.destroyForcibly()

        // No descendants exist: the only kill is the caller's destroyForcibly on the child.
        assertEquals(listOf("destroy"), events)
    }

    @Test
    fun pidCyclesAndRepeatedPidsNeitherLoopNorDoubleKill() {
        val children = mapOf(
            100 to listOf(200, 100), // self-reference plus a child
            200 to listOf(100, 300)  // back-edge to the root
        )
        val killed = mutableListOf<Int>()
        val process = FakeProcess(100) {}

        ProcessTreeKiller.killProcessTree(
            process,
            readChildren = { pid -> children[pid] ?: emptyList() },
            killPid = { pid -> killed.add(pid) }
        )

        // Root (100) is never killed via the killer; each descendant exactly once.
        assertEquals(listOf(300, 200), killed)
    }

    @Test
    fun readerFailuresDegradeToSkippingThatBranch() {
        val killed = mutableListOf<Int>()
        val process = FakeProcess(100) {}

        // No exception may escape; an unreadable /proc simply yields no descendants.
        ProcessTreeKiller.killProcessTree(
            process,
            readChildren = { throw IllegalStateException("/proc gone") },
            killPid = { pid -> killed.add(pid) }
        )

        assertEquals(emptyList<Int>(), killed)
    }

    @Test
    fun rootPidIsNeverPassedToTheKiller() {
        val children = mapOf(100 to listOf(100, 101))
        val killed = mutableListOf<Int>()
        val process = FakeProcess(100) {}

        ProcessTreeKiller.killProcessTree(
            process,
            readChildren = { pid -> children[pid] ?: emptyList() },
            killPid = { pid -> killed.add(pid) }
        )

        assertEquals(listOf(101), killed)
    }
}