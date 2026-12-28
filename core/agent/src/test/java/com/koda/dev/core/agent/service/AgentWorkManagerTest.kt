package com.koda.dev.core.agent.service

import android.content.ContextWrapper
import android.net.FakeUri
import com.koda.dev.core.agent.AgentOrchestrator
import com.koda.dev.core.agent.PendingChangeManager
import com.koda.dev.core.agent.ToolExecutor
import com.koda.dev.core.agent.ToolRegistry
import com.koda.dev.core.ai.ChatStreamEvent
import com.koda.dev.core.ai.ToolCall
import com.koda.dev.core.data.MessageDao
import com.koda.dev.core.data.MessageEntity
import com.koda.dev.core.data.ProjectDao
import com.koda.dev.core.data.ProjectEntity
import com.koda.dev.core.data.SessionDao
import com.koda.dev.core.data.SessionEntity
import com.koda.dev.core.testing.FakeAiProvider
import com.koda.dev.core.testing.FakePendingChangeDao
import com.koda.dev.core.testing.FakeProjectFileSystem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class TestMessageDao : MessageDao {
    val messages = mutableListOf<MessageEntity>()

    /** When set, [getBySessionList] snapshots the rows and then waits, simulating DB latency. */
    var readGate: CompletableDeferred<Unit>? = null

    override fun getBySession(sessionId: String): Flow<List<MessageEntity>> =
        flowOf(messages.filter { it.sessionId == sessionId })

    override suspend fun getBySessionList(sessionId: String): List<MessageEntity> {
        val snapshot = messages.filter { it.sessionId == sessionId }
        readGate?.await()
        return snapshot
    }

    override suspend fun insert(message: MessageEntity) {
        messages.removeAll { it.id == message.id }
        messages.add(message)
    }

    override suspend fun insertAll(messages: List<MessageEntity>) {
        messages.forEach { insert(it) }
    }

    override suspend fun deleteBySession(sessionId: String) {
        messages.removeAll { it.sessionId == sessionId }
    }

    override suspend fun updateAttachmentsJson(messageId: String, attachmentsJson: String?) {
        val idx = messages.indexOfFirst { it.id == messageId }
        if (idx >= 0) {
            messages[idx] = messages[idx].copy(attachmentsJson = attachmentsJson)
        }
    }
}

private class TestSessionDao : SessionDao {
    val sessions = mutableListOf<SessionEntity>()
    override fun getByProject(projectId: String): Flow<List<SessionEntity>> =
        flowOf(sessions.filter { it.projectId == projectId })

    override suspend fun getById(id: String): SessionEntity? =
        sessions.find { it.id == id }

    override suspend fun upsert(session: SessionEntity) {
        sessions.removeAll { it.id == session.id }
        sessions.add(session)
    }

    override suspend fun delete(session: SessionEntity) {
        sessions.remove(session)
    }

    override suspend fun deleteById(id: String) {
        sessions.removeAll { it.id == id }
    }

    override suspend fun deleteByProject(projectId: String) {
        sessions.removeAll { it.projectId == projectId }
    }

    override suspend fun updateTitle(id: String, title: String, updatedAt: Long) {
        val s = sessions.find { it.id == id }
        if (s != null) {
            sessions.remove(s)
            sessions.add(s.copy(title = title, updatedAt = updatedAt))
        }
    }
}

private class TestProjectDao : ProjectDao {
    val projects = mutableListOf<ProjectEntity>()
    override fun getAll(): Flow<List<ProjectEntity>> = flowOf(projects)
    override suspend fun getById(id: String): ProjectEntity? = projects.find { it.id == id }
    override suspend fun upsert(project: ProjectEntity) {
        projects.removeAll { it.id == project.id }
        projects.add(project)
    }

    override suspend fun delete(project: ProjectEntity) {
        projects.remove(project)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AgentWorkManagerTest {

    private lateinit var aiProvider: FakeAiProvider
    private lateinit var fs: FakeProjectFileSystem
    private lateinit var toolExecutor: ToolExecutor
    private lateinit var pendingChangeManager: PendingChangeManager
    private lateinit var orchestrator: AgentOrchestrator
    private lateinit var messageDao: TestMessageDao
    private lateinit var pendingChangeDao: FakePendingChangeDao
    private lateinit var sessionDao: TestSessionDao
    private lateinit var projectDao: TestProjectDao
    private lateinit var turnSnapshotStore: TurnSnapshotStore
    private lateinit var workManager: AgentWorkManager

    private val rootUri = FakeUri("content://test/root")
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        aiProvider = FakeAiProvider()
        fs = FakeProjectFileSystem("content://test/root")
        toolExecutor = ToolExecutor()
        toolExecutor.bind(fs, rootUri)
        pendingChangeDao = FakePendingChangeDao()
        pendingChangeManager = PendingChangeManager(pendingChangeDao)
        pendingChangeManager.bind(fs, rootUri)

        orchestrator = AgentOrchestrator(
            aiProvider = aiProvider,
            toolExecutor = toolExecutor,
            toolRegistry = ToolRegistry
        )

        messageDao = TestMessageDao()
        sessionDao = TestSessionDao()
        projectDao = TestProjectDao()

        val context = ContextWrapper(null)

        workManager = AgentWorkManager(
            context = context,
            agentOrchestrator = orchestrator,
            toolExecutor = toolExecutor,
            pendingChangeManager = pendingChangeManager,
            messageDao = messageDao,
            pendingChangeDao = pendingChangeDao,
            sessionDao = sessionDao,
            projectDao = projectDao,
            fileSystem = fs,
            turnSnapshotStore = TurnSnapshotStore().also { turnSnapshotStore = it },
            ioDispatcher = testDispatcher
        )
    }

    @Test
    fun `startTask initializes activeTaskState and runs execution`() = runTest(testDispatcher) {
        aiProvider.enqueueResponse(
            listOf(
                ChatStreamEvent.TextDelta("Done!"),
                ChatStreamEvent.Done
            )
        )

        val taskId = workManager.startTask(
            sessionId = "s1",
            projectId = "p1",
            projectName = "TestProj",
            projectUri = rootUri,
            prompt = "Build the feature",
            model = "gpt-4o",
            isGoalMode = false
        )

        assertNotNull(taskId)
        val initial = workManager.activeTaskState.value
        assertNotNull(initial)
        assertEquals("s1", initial?.sessionId)
        assertEquals("TestProj", initial?.projectName)
        assertEquals("Build the feature", initial?.userPrompt)
        assertFalse(initial?.isGoalMode ?: true)
        assertTrue(initial?.isRunning ?: false)

        advanceUntilIdle()

        val completed = workManager.activeTaskState.value
        assertNotNull(completed)
        assertFalse(completed?.isRunning ?: true)
        assertEquals(true, completed?.completedSuccessfully)

        // Verify user message and assistant message persisted to Room
        val savedMessages = messageDao.getBySessionList("s1")
        assertEquals(2, savedMessages.size)
        assertEquals("USER", savedMessages[0].role)
        assertEquals("Build the feature", savedMessages[0].content)
        assertEquals("ASSISTANT", savedMessages[1].role)
        assertEquals("Done!", savedMessages[1].content)
    }

    @Test
    fun `file change is persisted and exposed on task state for live review`() = runTest(testDispatcher) {
        fs.putFile("Main.kt", "fun old() {}")
        aiProvider.enqueueResponse(
            listOf(
                ChatStreamEvent.ToolCallComplete(
                    ToolCall("c-edit", "propose_file_edit", """{"path":"Main.kt","content":"fun new() {}"}""")
                ),
                ChatStreamEvent.Done
            )
        )
        aiProvider.enqueueResponse(
            listOf(
                ChatStreamEvent.TextDelta("Edited."),
                ChatStreamEvent.Done
            )
        )

        workManager.startTask(
            sessionId = "s-live",
            projectId = "p1",
            projectName = "TestProj",
            projectUri = rootUri,
            prompt = "Update Main.kt",
            model = "gpt-4o",
            isGoalMode = false
        )
        // Tool execution runs on the real IO dispatcher, so advanceUntilIdle
        // alone cannot finish the task; alternately drain the test scheduler
        // and yield real time until the run completes.
        val deadline = System.currentTimeMillis() + 10_000
        while (workManager.activeTaskState.value?.isRunning == true && System.currentTimeMillis() < deadline) {
            runCurrent()
            Thread.sleep(10)
        }
        advanceUntilIdle()

        val completed = workManager.activeTaskState.value
        assertEquals(1, completed?.pendingChanges?.size)
        assertEquals("Main.kt", completed?.pendingChanges?.first()?.filePath)

        // Persisted (exactly once) so it stays reviewable/rollback-able.
        val persisted = pendingChangeDao.getPendingBySessionList("s-live")
        assertEquals(1, persisted.size)
        assertEquals(completed?.pendingChanges?.first()?.id, persisted.first().id)
    }

    @Test
    fun `startTask in Goal Mode sets isGoalMode true`() = runTest(testDispatcher) {
        aiProvider.enqueueResponse(
            listOf(
                ChatStreamEvent.TextDelta("Objective reached!"),
                ChatStreamEvent.Done
            )
        )

        workManager.startTask(
            sessionId = "s2",
            projectId = "p1",
            projectName = "GoalProj",
            projectUri = rootUri,
            prompt = "Run tests and refactor",
            model = "gpt-4o",
            isGoalMode = true
        )

        val initial = workManager.activeTaskState.value
        assertNotNull(initial)
        assertTrue(initial?.isGoalMode ?: false)
        assertTrue(initial?.currentAction?.contains("autonomous goal", ignoreCase = true) ?: false)

        advanceUntilIdle()

        val completed = workManager.activeTaskState.value
        assertNotNull(completed)
        assertFalse(completed?.isRunning ?: true)
        assertEquals(true, completed?.completedSuccessfully)
    }

    @Test
    fun `cancelCurrentTask cancels running task and marks state cancelled`() = runTest(testDispatcher) {
        workManager.startTask(
            sessionId = "s3",
            projectId = "p1",
            projectName = "CancelProj",
            projectUri = rootUri,
            prompt = "Long running task",
            model = "gpt-4o"
        )

        workManager.cancelCurrentTask()

        val cancelled = workManager.activeTaskState.value
        assertNotNull(cancelled)
        assertFalse(cancelled?.isRunning ?: true)
        assertTrue(cancelled?.isCancelled ?: false)
        assertEquals("Cancelled by user", cancelled?.currentAction)
    }

    @Test
    fun `startTask does not duplicate user message if already persisted in Room DB`() = runTest(testDispatcher) {
        // Simulate ChatViewModel persisting the user message first
        messageDao.insert(
            com.koda.dev.core.data.MessageEntity(
                id = "pre-persisted-user-msg",
                sessionId = "s4",
                role = "USER",
                content = "Autonomous Goal Objective",
                toolCallsJson = null,
                toolCallId = null,
                timestamp = System.currentTimeMillis()
            )
        )

        aiProvider.enqueueResponse(
            listOf(
                ChatStreamEvent.TextDelta("Goal fully achieved!"),
                ChatStreamEvent.Done
            )
        )

        workManager.startTask(
            sessionId = "s4",
            projectId = "p1",
            projectName = "DedupeProj",
            projectUri = rootUri,
            prompt = "Autonomous Goal Objective",
            model = "gpt-4o",
            isGoalMode = true
        )

        advanceUntilIdle()

        val savedMessages = messageDao.getBySessionList("s4")
        assertEquals(2, savedMessages.size)
        assertEquals("USER", savedMessages[0].role)
        assertEquals("Autonomous Goal Objective", savedMessages[0].content)
        assertEquals("ASSISTANT", savedMessages[1].role)
        assertEquals("Goal fully achieved!", savedMessages[1].content)
    }

    @Test
    fun `startTask does not duplicate a concurrently persisted user message`() = runTest(testDispatcher) {
        aiProvider.enqueueResponse(
            listOf(
                ChatStreamEvent.TextDelta("Done!"),
                ChatStreamEvent.Done
            )
        )

        val readGate = CompletableDeferred<Unit>()
        messageDao.readGate = readGate

        workManager.startTask(
            sessionId = "race-session",
            projectId = "p1",
            projectName = "RaceProj",
            projectUri = rootUri,
            prompt = "Race prompt",
            model = "gpt-4o",
            userMessageId = "shared-user-id"
        )

        // Let executeTask read an empty history, then hold it before the user-message insert.
        runCurrent()
        assertEquals(0, messageDao.messages.count { it.sessionId == "race-session" })

        // Simulate ChatViewModel's delayed persistence of the same user turn.
        messageDao.insert(
            MessageEntity(
                id = "shared-user-id",
                sessionId = "race-session",
                role = "USER",
                content = "Race prompt",
                toolCallsJson = null,
                toolCallId = null,
                timestamp = System.currentTimeMillis()
            )
        )

        readGate.complete(Unit)
        messageDao.readGate = null
        advanceUntilIdle()

        val userMessages = messageDao.messages.filter {
            it.sessionId == "race-session" && it.role == "USER"
        }
        assertEquals(1, userMessages.size)
        assertEquals("shared-user-id", userMessages.single().id)
    }

    @Test
    fun `startTask resets streamingDelta on completion and emits liveEvents`() = runTest(testDispatcher) {
        val receivedEvents = mutableListOf<com.koda.dev.core.agent.AgentEvent>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            workManager.liveEvents.collect { receivedEvents.add(it) }
        }

        aiProvider.enqueueResponse(
            listOf(
                ChatStreamEvent.TextDelta("Step 1 "),
                ChatStreamEvent.TextDelta("in progress"),
                ChatStreamEvent.Done
            )
        )

        workManager.startTask(
            sessionId = "s5",
            projectId = "p1",
            projectName = "StreamingProj",
            projectUri = rootUri,
            prompt = "Stream this task",
            model = "gpt-4o",
            isGoalMode = true
        )

        advanceUntilIdle()

        val completed = workManager.activeTaskState.value
        assertNotNull(completed)
        assertEquals("", completed?.streamingDelta)
        assertEquals(true, completed?.completedSuccessfully)

        assertTrue(receivedEvents.any { it is com.koda.dev.core.agent.AgentEvent.TextDelta && it.text == "Step 1 " })
        assertTrue(receivedEvents.any { it is com.koda.dev.core.agent.AgentEvent.TextDelta && it.text == "in progress" })
        assertTrue(receivedEvents.any { it is com.koda.dev.core.agent.AgentEvent.MessageAdded })

        job.cancel()
    }

    @Test
    fun `undoLastTurn restores modified recreates deleted and removes created files`() = runTest(testDispatcher) {
        fs.putFile("Main.kt", "original")
        fs.putFile("src/Util.kt", "util v1")
        fs.putFile("build/ignored.txt", "build v1")
        aiProvider.enqueueResponse(
            listOf(
                ChatStreamEvent.TextDelta("Done!"),
                ChatStreamEvent.Done
            )
        )

        workManager.startTask(
            sessionId = "s-undo",
            projectId = "p1",
            projectName = "UndoProj",
            projectUri = rootUri,
            prompt = "Make some changes",
            model = "gpt-4o"
        )
        advanceUntilIdle()

        // The task's start-of-turn capture holds the pre-turn workspace,
        // without descending into skipped directories.
        val snapshot = turnSnapshotStore.snapshotFor("s-undo")
        assertNotNull(snapshot)
        assertEquals("original", snapshot?.get("Main.kt"))
        assertEquals("util v1", snapshot?.get("src/Util.kt"))
        assertFalse(snapshot?.containsKey("build/ignored.txt") ?: true)

        // Simulate the turn (and later edits): modify one file, delete one,
        // create a new one, and touch a skipped-directory file.
        fs.writeTextFile(FakeUri("content://test/root/Main.kt"), "agent changed")
        assertTrue(fs.deleteFile(FakeUri("content://test/root/src/Util.kt")))
        fs.putFile("New.kt", "created during turn")
        fs.writeTextFile(FakeUri("content://test/root/build/ignored.txt"), "build v2")

        val result = workManager.undoLastTurn("s-undo")

        assertTrue("expected success but was ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(
            setOf("Main.kt", "src/Util.kt", "New.kt"),
            result.getOrNull()?.toSet()
        )
        assertEquals("original", fs.readTextFile(FakeUri("content://test/root/Main.kt")))
        assertEquals("util v1", fs.readTextFile(FakeUri("content://test/root/src/Util.kt")))
        assertNull(fs.readTextFile(FakeUri("content://test/root/New.kt")))
        // Skipped directories are outside snapshot scope: left untouched.
        assertEquals("build v2", fs.readTextFile(FakeUri("content://test/root/build/ignored.txt")))

        // Snapshot is cleared on success, so a second undo fails.
        assertNull(turnSnapshotStore.snapshotFor("s-undo"))
        assertTrue(workManager.undoLastTurn("s-undo").isFailure)
    }

    @Test
    fun `undoLastTurn does not delete files skipped during capture`() = runTest(testDispatcher) {
        fs.putFile("Main.kt", "original")
        aiProvider.enqueueResponse(
            listOf(
                ChatStreamEvent.TextDelta("Done!"),
                ChatStreamEvent.Done
            )
        )
        workManager.startTask(
            sessionId = "s-skip",
            projectId = "p1",
            projectName = "UndoProj",
            projectUri = rootUri,
            prompt = "Make some changes",
            model = "gpt-4o"
        )
        advanceUntilIdle()

        // Simulate a capture that skipped big.txt (size cap): it existed before
        // the turn but is absent from the snapshot.
        turnSnapshotStore.capture(
            "s-skip",
            mapOf("Main.kt" to "original"),
            skippedPaths = setOf("big.txt")
        )
        fs.writeTextFile(FakeUri("content://test/root/Main.kt"), "agent changed")
        fs.putFile("big.txt", "pre-existing file that was skipped at capture")

        val result = workManager.undoLastTurn("s-skip")

        assertTrue("expected success but was ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals("original", fs.readTextFile(FakeUri("content://test/root/Main.kt")))
        assertEquals(
            "pre-existing file that was skipped at capture",
            fs.readTextFile(FakeUri("content://test/root/big.txt"))
        )
    }

    @Test
    fun `undoLastTurn fails when no snapshot exists`() = runTest(testDispatcher) {
        val result = workManager.undoLastTurn("no-such-session")

        assertTrue(result.isFailure)
        assertEquals("No turn snapshot available to undo", result.exceptionOrNull()?.message)
    }

    @Test
    fun `undoLastTurn fails when no project is bound`() = runTest(testDispatcher) {
        // No startTask call => AgentWorkManager has no bound project uri.
        turnSnapshotStore.capture("s-unbound", mapOf("a.txt" to "1"))

        val result = workManager.undoLastTurn("s-unbound")

        assertTrue(result.isFailure)
    }

    @Test
    fun `sendSteeringMessage returns false when no task is running`() {
        val result = workManager.sendSteeringMessage("any-session", "Don't do that")
        assertFalse(result)
    }

    @Test
    fun `sendSteeringMessage returns true when task is running for matching session`() = runTest(testDispatcher) {
        aiProvider.enqueueResponse(
            listOf(
                ChatStreamEvent.TextDelta("Working..."),
                ChatStreamEvent.Done
            )
        )

        val taskId = workManager.startTask(
            sessionId = "steer-sess",
            projectId = "p-steer",
            projectName = "SteerProj",
            projectUri = rootUri,
            prompt = "Initial prompt",
            model = "gpt-4o"
        )

        // While task is active
        val steered = workManager.sendSteeringMessage("steer-sess", "Use Kotlin instead of Java")
        assertTrue(steered)
        assertEquals("Applying user guidance...", workManager.activeTaskState.value?.currentAction)

        // Different session returns false
        val wrongSession = workManager.sendSteeringMessage("other-sess", "Should fail")
        assertFalse(wrongSession)

        advanceUntilIdle()
    }
}
