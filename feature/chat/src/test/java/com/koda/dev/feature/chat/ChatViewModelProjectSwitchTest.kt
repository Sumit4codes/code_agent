package com.koda.dev.feature.chat

import android.content.ContextWrapper
import android.net.FakeUri
import android.net.Uri
import com.koda.dev.core.agent.AgentOrchestrator
import com.koda.dev.core.agent.PendingChangeManager
import com.koda.dev.core.agent.ToolExecutor
import com.koda.dev.core.agent.ToolRegistry
import com.koda.dev.core.agent.service.AgentWorkManager
import com.koda.dev.core.data.ApiKeyStorage
import com.koda.dev.core.data.MessageDao
import com.koda.dev.core.data.MessageEntity
import com.koda.dev.core.data.ProjectDao
import com.koda.dev.core.data.ProjectEntity
import com.koda.dev.core.data.ProviderConfigDao
import com.koda.dev.core.data.ProviderConfigEntity
import com.koda.dev.core.data.SessionDao
import com.koda.dev.core.data.SessionEntity
import com.koda.dev.core.data.SettingsRepository
import com.koda.dev.core.model.ChatAttachment
import com.koda.dev.core.terminal.TaskLaunchResult
import com.koda.dev.core.terminal.TaskManager
import com.koda.dev.core.terminal.TaskStatusInfo
import com.koda.dev.core.terminal.TaskSummary
import com.koda.dev.core.terminal.browser.AgentBrowserController
import com.koda.dev.core.terminal.browser.BrowserActionResult
import com.koda.dev.core.terminal.browser.BrowserNavigateResult
import com.koda.dev.core.terminal.browser.BrowserSandboxMode
import com.koda.dev.core.terminal.browser.BrowserScreenshotResult
import com.koda.dev.core.terminal.browser.BrowserSessionState
import com.koda.dev.core.terminal.browser.BrowserSnapshotResult
import com.koda.dev.core.terminal.browser.BrowserUserAgentMode
import com.koda.dev.core.testing.FakeAiProvider
import com.koda.dev.core.testing.FakePendingChangeDao
import com.koda.dev.core.testing.FakeProjectFileSystem
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class SwitchTestMessageDao : MessageDao {
    override fun getBySession(sessionId: String): Flow<List<MessageEntity>> = flowOf(emptyList())
    override suspend fun getBySessionList(sessionId: String): List<MessageEntity> = emptyList()
    override suspend fun insert(message: MessageEntity) = Unit
    override suspend fun insertAll(messages: List<MessageEntity>) = Unit
    override suspend fun deleteBySession(sessionId: String) = Unit
    override suspend fun updateAttachmentsJson(messageId: String, attachmentsJson: String?) = Unit
}

private class SwitchTestSessionDao : SessionDao {
    override fun getByProject(projectId: String): Flow<List<SessionEntity>> = flowOf(emptyList())
    override suspend fun getById(id: String): SessionEntity? = null
    override suspend fun upsert(session: SessionEntity) = Unit
    override suspend fun delete(session: SessionEntity) = Unit
    override suspend fun deleteById(id: String) = Unit
    override suspend fun deleteByProject(projectId: String) = Unit
    override suspend fun updateTitle(id: String, title: String, updatedAt: Long) = Unit
}

private class SwitchTestProjectDao : ProjectDao {
    override fun getAll(): Flow<List<ProjectEntity>> = flowOf(emptyList())
    override suspend fun getById(id: String): ProjectEntity? = null
    override suspend fun upsert(project: ProjectEntity) = Unit
    override suspend fun delete(project: ProjectEntity) = Unit
}

private class SwitchTestProviderConfigDao : ProviderConfigDao {
    private val defaultProvider = MutableStateFlow<ProviderConfigEntity?>(null)

    override fun getAll(): Flow<List<ProviderConfigEntity>> = flowOf(listOfNotNull(defaultProvider.value))
    override suspend fun getAllList(): List<ProviderConfigEntity> = listOfNotNull(defaultProvider.value)
    override suspend fun getDefault(): ProviderConfigEntity? = defaultProvider.value
    override fun getDefaultFlow(): Flow<ProviderConfigEntity?> = defaultProvider
    override suspend fun getById(id: String): ProviderConfigEntity? = defaultProvider.value?.takeIf { it.id == id }
    override suspend fun upsert(config: ProviderConfigEntity) = Unit
    override suspend fun delete(config: ProviderConfigEntity) = Unit
    override suspend fun deleteById(id: String) = Unit
    override suspend fun setDefault(providerId: String) = Unit
}

private class SwitchTestApiKeyStorage : ApiKeyStorage {
    override fun storeKey(providerId: String, apiKey: String) = Unit
    override fun getKey(providerId: String): String? = null
    override fun removeKey(providerId: String) = Unit
}

private class SwitchTestTaskManager : TaskManager {
    override val activeTasksFlow: StateFlow<List<TaskSummary>> = MutableStateFlow(emptyList())

    override suspend fun launch(
        command: String,
        workingDir: java.io.File?,
        waitSeconds: Int,
        isBackground: Boolean,
        onOutputChunk: ((String) -> Unit)?,
        yieldEarlyIf: (() -> Boolean)?
    ): TaskLaunchResult = TODO("Not used in project-switch tests")

    override fun getStatus(taskId: String): TaskStatusInfo? = TODO("Not used in project-switch tests")
    override fun kill(taskId: String): Boolean = TODO("Not used in project-switch tests")
    override fun sendInput(taskId: String, input: String): Boolean = TODO("Not used in project-switch tests")
    override fun list(): List<TaskSummary> = TODO("Not used in project-switch tests")
    override fun killAll() = Unit
}

private class SwitchTestBrowserController : AgentBrowserController {
    override val state: StateFlow<BrowserSessionState> = MutableStateFlow(BrowserSessionState())
    override fun setSandboxMode(mode: BrowserSandboxMode) {}
    override fun setUserAgentMode(mode: BrowserUserAgentMode) {}
    override fun clearConsoleLogs() {}
    override fun clearErrorBanner() {}
    override fun setViewportSizePx(widthPx: Int, heightPx: Int) {}
    override suspend fun navigate(url: String, fromAgent: Boolean) =
        BrowserNavigateResult(true, url, "Test", emptyList(), "Loaded")
    override suspend fun goBack() = false
    override suspend fun goForward() = false
    override suspend fun reload() = false
    override suspend fun snapshot(includeHtml: Boolean) =
        BrowserSnapshotResult(true, "", "", "")
    override suspend fun act(
        action: String,
        ref: String?,
        selector: String?,
        text: String?,
        direction: String?,
        key: String?,
        x: Int?,
        y: Int?,
        submit: Boolean,
        waitMs: Long?
    ) = BrowserActionResult(true, "", "", action)
    override suspend fun captureScreenshot() =
        BrowserScreenshotResult(false, "", message = "Unavailable")
    override suspend fun resetSandbox() = true
}

private class SwitchTestAttachmentReader : ChatAttachmentReader {
    override suspend fun readUri(
        uri: Uri,
        existingAttachments: List<ChatAttachment>
    ): AttachmentReadOutcome =
        AttachmentReadOutcome.Rejected(uri.lastPathSegment ?: "file", "Unsupported")
}

/**
 * Dispatcher that holds dispatched coroutines until [release] is called, so a
 * task started via [AgentWorkManager.startTask] stays in its initial running
 * state instead of racing to completion on the test scheduler.
 */
private class GatedDispatcher : CoroutineDispatcher() {
    private var released = false
    private val held = mutableListOf<Runnable>()

    fun release() {
        released = true
        val toRun = held.toList()
        held.clear()
        toRun.forEach { it.run() }
    }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        if (released) block.run() else held.add(block)
    }
}

/**
 * Regression tests for the cross-project task rebinding fix: opening a project
 * must cancel a running AgentWorkManager task that belongs to a DIFFERENT
 * project before rebinding the singleton ToolExecutor/PendingChangeManager, so
 * the stale task cannot resolve its next tool calls against the wrong
 * project's filesystem.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelProjectSwitchTest {

    private val testDispatcher = StandardTestDispatcher()

    private class Fixture(
        val viewModel: ChatViewModel,
        val workManager: AgentWorkManager,
        val gated: GatedDispatcher
    )

    private fun newFixture(): Fixture {
        val aiProvider = FakeAiProvider()
        val fileSystem = FakeProjectFileSystem()
        val toolExecutor = ToolExecutor()
        val pendingChangeDao = FakePendingChangeDao()
        val pendingChangeManager = PendingChangeManager(pendingChangeDao)
        val messageDao = SwitchTestMessageDao()
        val sessionDao = SwitchTestSessionDao()
        val projectDao = SwitchTestProjectDao()
        val orchestrator = AgentOrchestrator(aiProvider, toolExecutor, ToolRegistry)
        val gated = GatedDispatcher()
        val workManager = AgentWorkManager(
            context = ContextWrapper(null),
            agentOrchestrator = orchestrator,
            toolExecutor = toolExecutor,
            pendingChangeManager = pendingChangeManager,
            messageDao = messageDao,
            pendingChangeDao = pendingChangeDao,
            sessionDao = sessionDao,
            projectDao = projectDao,
            fileSystem = fileSystem,
            ioDispatcher = gated
        )
        val settingsRepository = SettingsRepository(
            SwitchTestProviderConfigDao(),
            SwitchTestApiKeyStorage()
        )
        val viewModel = ChatViewModel(
            agentOrchestrator = orchestrator,
            agentWorkManager = workManager,
            aiProvider = aiProvider,
            toolExecutor = toolExecutor,
            taskManager = SwitchTestTaskManager(),
            browserController = SwitchTestBrowserController(),
            pendingChangeManager = pendingChangeManager,
            projectDao = projectDao,
            sessionDao = sessionDao,
            messageDao = messageDao,
            pendingChangeDao = pendingChangeDao,
            settingsRepository = settingsRepository,
            fileSystem = fileSystem,
            attachmentReader = SwitchTestAttachmentReader()
        )
        return Fixture(viewModel, workManager, gated)
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `opening a different project cancels the running task before rebinding`() =
        runTest(testDispatcher) {
            val fixture = newFixture()
            advanceUntilIdle()

            val taskId = fixture.workManager.startTask(
                sessionId = "session-a",
                projectId = "project-a",
                projectName = "Project A",
                projectUri = FakeUri("content://test/a"),
                prompt = "do work",
                model = "test-model"
            )
            val running = fixture.workManager.activeTaskState.value
            assertNotNull(running)
            assertTrue(running!!.isRunning)
            assertEquals(taskId, running.taskId)

            // Rebind to project B while A's task is still in flight.
            fixture.viewModel.openProject(FakeUri("content://test/b"), "Project B", "project-b")

            val after = fixture.workManager.activeTaskState.value
            assertNotNull(after)
            assertEquals(taskId, after!!.taskId)
            assertFalse("mismatched task must not keep running", after.isRunning)
            assertTrue("mismatched task must be marked cancelled", after.isCancelled)
            assertEquals("project-b", fixture.viewModel.state.value.projectId)
        }

    @Test
    fun `reopening the same project keeps its running task alive`() =
        runTest(testDispatcher) {
            val fixture = newFixture()
            advanceUntilIdle()

            val taskId = fixture.workManager.startTask(
                sessionId = "session-a",
                projectId = "project-a",
                projectName = "Project A",
                projectUri = FakeUri("content://test/a"),
                prompt = "do work",
                model = "test-model"
            )

            // Re-open project A: the rebind is harmless (same root), so the
            // running task must not be cancelled.
            fixture.viewModel.openProject(FakeUri("content://test/a"), "Project A", "project-a")

            val after = fixture.workManager.activeTaskState.value
            assertNotNull(after)
            assertEquals(taskId, after!!.taskId)
            assertTrue("same-project reopen must not cancel the task", after.isRunning)
            assertFalse(after.isCancelled)
            assertEquals("project-a", fixture.viewModel.state.value.projectId)
        }

    @Test
    fun `opening a project with no active task proceeds normally`() =
        runTest(testDispatcher) {
            val fixture = newFixture()
            advanceUntilIdle()

            assertNull(fixture.workManager.activeTaskState.value)

            fixture.viewModel.openProject(FakeUri("content://test/root"), "Test", "p1")
            advanceUntilIdle()

            assertEquals("p1", fixture.viewModel.state.value.projectId)
            assertEquals("Test", fixture.viewModel.state.value.projectName)
            assertNotNull(fixture.viewModel.state.value.projectUri)
            assertFalse(fixture.viewModel.state.value.sessionId.isNullOrBlank())
            assertNull("no task must be fabricated by openProject", fixture.workManager.activeTaskState.value)
        }
}