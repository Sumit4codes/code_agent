package com.koda.dev.feature.chat

import android.content.ContextWrapper
import android.net.FakeUri
import android.net.Uri
import com.koda.dev.core.agent.AgentOrchestrator
import com.koda.dev.core.agent.PendingChangeManager
import com.koda.dev.core.agent.ToolExecutor
import com.koda.dev.core.agent.ToolRegistry
import com.koda.dev.core.agent.service.AgentWorkManager
import com.koda.dev.core.ai.ChatStreamEvent
import com.koda.dev.core.ai.ToolCall
import com.koda.dev.core.data.ApiKeyStorage
import com.koda.dev.core.data.MessageDao
import com.koda.dev.core.data.MessageEntity
import com.koda.dev.core.data.PendingChangeEntity
import com.koda.dev.core.data.ProjectDao
import com.koda.dev.core.data.ProjectEntity
import com.koda.dev.core.data.ProviderConfigDao
import com.koda.dev.core.data.ProviderConfigEntity
import com.koda.dev.core.data.SessionDao
import com.koda.dev.core.data.SessionEntity
import com.koda.dev.core.data.SettingsRepository
import com.koda.dev.core.model.AttachmentType
import com.koda.dev.core.model.ChangeType
import com.koda.dev.core.model.ChatAttachment
import com.koda.dev.core.model.Message
import com.koda.dev.core.model.MessageRole
import com.koda.dev.core.model.PendingChange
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

private class ChatTestMessageDao : MessageDao {
    private val lock = Any()
    private val messages = mutableListOf<MessageEntity>()

    fun snapshot(): List<MessageEntity> = synchronized(lock) { messages.toList() }

    override fun getBySession(sessionId: String): Flow<List<MessageEntity>> =
        flowOf(snapshot().filter { it.sessionId == sessionId })

    override suspend fun getBySessionList(sessionId: String): List<MessageEntity> =
        snapshot().filter { it.sessionId == sessionId }

    override suspend fun insert(message: MessageEntity) {
        synchronized(lock) {
            messages.removeAll { it.id == message.id }
            messages.add(message)
        }
    }

    override suspend fun insertAll(messages: List<MessageEntity>) {
        messages.forEach { insert(it) }
    }

    override suspend fun deleteBySession(sessionId: String) {
        synchronized(lock) { messages.removeAll { it.sessionId == sessionId } }
    }

    override suspend fun updateAttachmentsJson(messageId: String, attachmentsJson: String?) {
        synchronized(lock) {
            val idx = messages.indexOfFirst { it.id == messageId }
            if (idx >= 0) {
                messages[idx] = messages[idx].copy(attachmentsJson = attachmentsJson)
            }
        }
    }
}

private class ChatTestSessionDao : SessionDao {
    private val lock = Any()
    private val sessions = mutableListOf<SessionEntity>()

    override fun getByProject(projectId: String): Flow<List<SessionEntity>> =
        flowOf(synchronized(lock) { sessions.filter { it.projectId == projectId } })

    override suspend fun getById(id: String): SessionEntity? =
        synchronized(lock) { sessions.find { it.id == id } }

    override suspend fun upsert(session: SessionEntity) {
        synchronized(lock) {
            sessions.removeAll { it.id == session.id }
            sessions.add(session)
        }
    }

    override suspend fun delete(session: SessionEntity) {
        synchronized(lock) { sessions.remove(session) }
    }

    override suspend fun deleteById(id: String) {
        synchronized(lock) { sessions.removeAll { it.id == id } }
    }

    override suspend fun deleteByProject(projectId: String) {
        synchronized(lock) { sessions.removeAll { it.projectId == projectId } }
    }

    override suspend fun updateTitle(id: String, title: String, updatedAt: Long) {
        synchronized(lock) {
            val existing = sessions.find { it.id == id } ?: return
            sessions.remove(existing)
            sessions.add(existing.copy(title = title, updatedAt = updatedAt))
        }
    }
}

private class ChatTestProjectDao : ProjectDao {
    private val projects = mutableListOf<ProjectEntity>()

    override fun getAll(): Flow<List<ProjectEntity>> = flowOf(projects.toList())
    override suspend fun getById(id: String): ProjectEntity? = projects.find { it.id == id }

    override suspend fun upsert(project: ProjectEntity) {
        projects.removeAll { it.id == project.id }
        projects.add(project)
    }

    override suspend fun delete(project: ProjectEntity) {
        projects.remove(project)
    }
}

private class ChatTestProviderConfigDao : ProviderConfigDao {
    private val defaultProvider = MutableStateFlow<ProviderConfigEntity?>(null)

    fun setDefaultProvider(config: ProviderConfigEntity?) {
        defaultProvider.value = config
    }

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

private class ChatTestApiKeyStorage : ApiKeyStorage {
    override fun storeKey(providerId: String, apiKey: String) = Unit
    override fun getKey(providerId: String): String? = null
    override fun removeKey(providerId: String) = Unit
}

private class ChatTestTaskManager : TaskManager {
    override val activeTasksFlow: StateFlow<List<TaskSummary>> = MutableStateFlow(emptyList())

    override suspend fun launch(
        command: String,
        workingDir: File?,
        waitSeconds: Int,
        isBackground: Boolean,
        onOutputChunk: ((String) -> Unit)?,
        yieldEarlyIf: (() -> Boolean)?
    ): TaskLaunchResult = TODO("Not used in ChatViewModel tests")

    override fun getStatus(taskId: String): TaskStatusInfo? = TODO("Not used in ChatViewModel tests")
    override fun kill(taskId: String): Boolean = TODO("Not used in ChatViewModel tests")
    override fun sendInput(taskId: String, input: String): Boolean = TODO("Not used in ChatViewModel tests")
    override fun list(): List<TaskSummary> = TODO("Not used in ChatViewModel tests")
    override fun killAll() = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var messageDao: ChatTestMessageDao
    private lateinit var providerConfigDao: ChatTestProviderConfigDao
    private lateinit var viewModel: ChatViewModel
    private lateinit var aiProvider: FakeAiProvider
    private lateinit var fileSystem: FakeProjectFileSystem
    private lateinit var pendingChangeDao: FakePendingChangeDao
    private lateinit var sessionDao: ChatTestSessionDao
    private lateinit var workManager: AgentWorkManager
    private lateinit var attachmentOutcomes: MutableMap<Uri, AttachmentReadOutcome>

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        val aiProvider = FakeAiProvider().also { this.aiProvider = it }
        val fileSystem = FakeProjectFileSystem().also { this.fileSystem = it }
        val toolExecutor = ToolExecutor()
        val pendingChangeDao = FakePendingChangeDao().also { this.pendingChangeDao = it }
        val pendingChangeManager = PendingChangeManager(pendingChangeDao)
        val messageDao = ChatTestMessageDao()
        val sessionDao = ChatTestSessionDao().also { this.sessionDao = it }
        val projectDao = ChatTestProjectDao()
        val orchestrator = AgentOrchestrator(aiProvider, toolExecutor, ToolRegistry)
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
            ioDispatcher = testDispatcher
        ).also { this.workManager = it }
        val providerConfigDao = ChatTestProviderConfigDao()
        val settingsRepository = SettingsRepository(
            providerConfigDao,
            ChatTestApiKeyStorage()
        )

        this.messageDao = messageDao
        this.providerConfigDao = providerConfigDao
        this.attachmentOutcomes = mutableMapOf()
        val fakeAttachmentReader = object : ChatAttachmentReader {
            override suspend fun readUri(
                uri: Uri,
                existingAttachments: List<ChatAttachment>
            ): AttachmentReadOutcome {
                return attachmentOutcomes[uri]
                    ?: AttachmentReadOutcome.Rejected(uri.lastPathSegment ?: "file", "Unsupported")
            }
        }
        val fakeBrowserController = object : AgentBrowserController {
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
        viewModel = ChatViewModel(
            agentOrchestrator = orchestrator,
            agentWorkManager = workManager,
            aiProvider = aiProvider,
            toolExecutor = toolExecutor,
            taskManager = ChatTestTaskManager(),
            browserController = fakeBrowserController,
            pendingChangeManager = pendingChangeManager,
            projectDao = projectDao,
            sessionDao = sessionDao,
            messageDao = messageDao,
            pendingChangeDao = pendingChangeDao,
            settingsRepository = settingsRepository,
            fileSystem = fileSystem,
            attachmentReader = fakeAttachmentReader
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `persistMessage writes to the message session instead of the active session`() =
        runTest(testDispatcher) {
            advanceUntilIdle()

            val activeSessionId = viewModel.state.value.sessionId
            val otherSessionId = "other-session"
            val message = Message(
                id = "message-1",
                sessionId = otherSessionId,
                role = MessageRole.USER,
                content = "hello",
                timestamp = 1L
            )

            viewModel.persistMessage(message)

            val saved = messageDao.snapshot().filter { it.id == "message-1" }
            assertEquals(1, saved.size)
            assertEquals(otherSessionId, saved.single().sessionId)
            assertTrue(
                "Message must not be written to the active session",
                messageDao.snapshot().none {
                    it.id == "message-1" && it.sessionId == activeSessionId
                }
            )
        }

    @Test
    fun `approved pending change does not reappear when live task state merges again`() =
        runTest(testDispatcher) {
            advanceUntilIdle()
            val sessionId = viewModel.state.value.sessionId
            assertTrue(sessionId != null)

            fileSystem.putFile("Main.kt", "fun old() {}")
            aiProvider.enqueueResponse(
                listOf(
                    ChatStreamEvent.ToolCallComplete(
                        ToolCall("c-edit", "propose_file_edit", """{"path":"Main.kt","content":"fun new() {}"}""")
                    ),
                    ChatStreamEvent.Done
                )
            )
            // Extra rounds keep the run in progress after the edit lands, so
            // approving below happens mid-run with task-state emissions to follow.
            repeat(8) { i ->
                aiProvider.enqueueResponse(
                    listOf(
                        ChatStreamEvent.ToolCallComplete(
                            ToolCall("c-read-$i", "read_file", """{"path":"Main.kt"}""")
                        ),
                        ChatStreamEvent.Done
                    )
                )
            }
            aiProvider.enqueueResponse(
                listOf(
                    ChatStreamEvent.TextDelta("Done"),
                    ChatStreamEvent.Done
                )
            )

            workManager.startTask(
                sessionId = sessionId!!,
                projectId = "p1",
                projectName = "Test",
                projectUri = FakeUri("content://test/root"),
                prompt = "Edit Main.kt",
                model = "test-model"
            )

            // Tool execution runs on the real IO dispatcher; alternately drain
            // the test scheduler and yield real time until the live merge lands.
            val appearDeadline = System.currentTimeMillis() + 15_000
            while (viewModel.state.value.pendingChanges.isEmpty() && System.currentTimeMillis() < appearDeadline) {
                runCurrent()
                Thread.sleep(5)
            }
            assertEquals(1, viewModel.state.value.pendingChanges.size)

            viewModel.approveChange(viewModel.state.value.pendingChanges.first())

            val finishDeadline = System.currentTimeMillis() + 15_000
            while (viewModel.state.value.isStreaming && System.currentTimeMillis() < finishDeadline) {
                runCurrent()
                Thread.sleep(5)
            }
            advanceUntilIdle()

            assertTrue(
                "approved change resurfaced: ${viewModel.state.value.pendingChanges}",
                viewModel.state.value.pendingChanges.isEmpty()
            )
        }

    @Test
    fun `model is blank when no provider is configured and clears when active provider is removed`() =
        runTest(testDispatcher) {
            advanceUntilIdle()

            assertNull(viewModel.state.value.activeProvider)
            assertEquals("", viewModel.state.value.model)

            providerConfigDao.setDefaultProvider(
                ProviderConfigEntity(
                    id = "custom",
                    providerType = "OPENAI_COMPATIBLE",
                    name = "Custom",
                    model = "deepseek-chat",
                    baseUrl = "https://example.com/v1",
                    temperature = 0.7f,
                    maxTokens = 4096,
                    systemPrompt = null,
                    isDefault = true
                )
            )
            advanceUntilIdle()

            assertEquals("custom", viewModel.state.value.activeProvider?.id)
            assertEquals("deepseek-chat", viewModel.state.value.model)

            providerConfigDao.setDefaultProvider(null)
            advanceUntilIdle()

            assertNull(viewModel.state.value.activeProvider)
            assertEquals("", viewModel.state.value.model)
        }

    @Test
    fun `attachUris adds valid attachments, surfaces rejections, and removes pending attachment`() =
        runTest(testDispatcher) {
            advanceUntilIdle()

            val okUri = FakeUri("content://docs/notes.kt")
            val badUri = FakeUri("content://docs/archive.zip")
            val okAttachment = ChatAttachment(
                id = "att-1",
                name = "notes.kt",
                mimeType = "text/plain",
                sizeBytes = 32,
                type = AttachmentType.TEXT_FILE,
                textContent = "fun main() {}"
            )
            attachmentOutcomes[okUri] = AttachmentReadOutcome.Added(okAttachment)
            attachmentOutcomes[badUri] = AttachmentReadOutcome.Rejected(
                "archive.zip",
                "Compressed archives are not supported"
            )

            viewModel.attachUris(listOf(okUri, badUri))
            advanceUntilIdle()

            assertEquals(1, viewModel.state.value.pendingAttachments.size)
            assertEquals("notes.kt", viewModel.state.value.pendingAttachments.first().name)
            assertTrue(viewModel.state.value.error?.contains("archive.zip") == true)

            viewModel.removePendingAttachment("att-1")
            assertTrue(viewModel.state.value.pendingAttachments.isEmpty())
        }

    @Test
    fun `persistMessage saves attachmentsJson on MessageEntity`() =
        runTest(testDispatcher) {
            advanceUntilIdle()

            val attachment = ChatAttachment(
                id = "att-2",
                name = "screen.png",
                mimeType = "image/jpeg",
                sizeBytes = 2048,
                type = AttachmentType.IMAGE,
                localFilePath = "/tmp/att-2.jpg"
            )
            val message = Message(
                id = "message-att",
                sessionId = "s-att",
                role = MessageRole.USER,
                content = "See screenshot",
                attachments = listOf(attachment),
                timestamp = 10L
            )

            viewModel.persistMessage(message)

            val saved = messageDao.snapshot().single { it.id == "message-att" }
            assertTrue(saved.attachmentsJson?.contains("screen.png") == true)
            assertTrue(saved.attachmentsJson?.contains("IMAGE") == true)
        }

    @Test
    fun `workspace skills install toggle and inject into system prompt`() =
        runTest(testDispatcher) {
            val appFiles = java.nio.file.Files.createTempDirectory("chat-app-files").toFile()
            val projectDir = java.nio.file.Files.createTempDirectory("chat-project").toFile()
            val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
            try {
                server.createContext("/") { exchange ->
                    val path = exchange.requestURI.path
                    val (code, body) = when (path) {
                        "/repos/acme/ui-skills" -> 200 to """{"default_branch":"main"}"""
                        "/repos/acme/ui-skills/git/trees/main" -> 200 to """
                            {"truncated":false,"tree":[{"path":"skills/animate/SKILL.md","type":"blob","size":90}]}
                        """.trimIndent()
                        "/acme/ui-skills/main/skills/animate/SKILL.md" -> 200 to """
                            ---
                            name: animate
                            description: Animation engineering instructions
                            ---
                            Animate smoothly.
                        """.trimIndent()
                        else -> 404 to ""
                    }
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                    if (bytes.isNotEmpty()) {
                        exchange.responseBody.use { it.write(bytes) }
                    } else {
                        exchange.close()
                    }
                }
                server.start()
                val baseUrl = "http://127.0.0.1:${server.address.port}"
                val discovery = com.koda.dev.core.data.skills.WorkspaceSkillDiscovery(appFiles) { null }
                val installer = com.koda.dev.core.data.skills.GitHubSkillInstaller(
                    discovery = discovery,
                    apiBaseUrl = baseUrl,
                    rawBaseUrl = baseUrl,
                    ioDispatcher = testDispatcher
                )

                val aiProvider = FakeAiProvider()
                val fileSystem = FakeProjectFileSystem()
                val toolExecutor = ToolExecutor(skillDiscovery = discovery)
                val pendingChangeDao = FakePendingChangeDao()
                val pendingChangeManager = PendingChangeManager(pendingChangeDao)
                val workManager = AgentWorkManager(
                    context = ContextWrapper(null),
                    agentOrchestrator = AgentOrchestrator(aiProvider, toolExecutor, ToolRegistry),
                    toolExecutor = toolExecutor,
                    pendingChangeManager = pendingChangeManager,
                    messageDao = messageDao,
                    pendingChangeDao = pendingChangeDao,
                    sessionDao = ChatTestSessionDao(),
                    projectDao = ChatTestProjectDao(),
                    fileSystem = fileSystem,
                    ioDispatcher = testDispatcher
                )
                val settingsRepository = SettingsRepository(providerConfigDao, ChatTestApiKeyStorage())
                val fakeAttachmentReader = object : ChatAttachmentReader {
                    override suspend fun readUri(uri: Uri, existingAttachments: List<ChatAttachment>) =
                        AttachmentReadOutcome.Rejected("f", "none")
                }
                val fakeBrowserController = object : AgentBrowserController {
                    override val state: StateFlow<BrowserSessionState> = MutableStateFlow(BrowserSessionState())
                    override fun setSandboxMode(mode: BrowserSandboxMode) {}
                    override fun setUserAgentMode(mode: BrowserUserAgentMode) {}
                    override fun clearConsoleLogs() {}
                    override fun clearErrorBanner() {}
                    override fun setViewportSizePx(widthPx: Int, heightPx: Int) {}
                    override suspend fun navigate(url: String, fromAgent: Boolean) =
                        BrowserNavigateResult(true, url, "", emptyList(), "")
                    override suspend fun goBack() = false
                    override suspend fun goForward() = false
                    override suspend fun reload() = false
                    override suspend fun snapshot(includeHtml: Boolean) = BrowserSnapshotResult(true, "", "", "")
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
                    override suspend fun captureScreenshot() = BrowserScreenshotResult(false, "", "")
                    override suspend fun resetSandbox() = true
                }

                val skillVm = ChatViewModel(
                    agentOrchestrator = AgentOrchestrator(aiProvider, toolExecutor, ToolRegistry),
                    agentWorkManager = workManager,
                    aiProvider = aiProvider,
                    toolExecutor = toolExecutor,
                    taskManager = ChatTestTaskManager(),
                    browserController = fakeBrowserController,
                    pendingChangeManager = pendingChangeManager,
                    projectDao = ChatTestProjectDao(),
                    sessionDao = ChatTestSessionDao(),
                    messageDao = messageDao,
                    pendingChangeDao = pendingChangeDao,
                    settingsRepository = settingsRepository,
                    fileSystem = fileSystem,
                    attachmentReader = fakeAttachmentReader,
                    skillInstaller = installer,
                    skillDiscovery = discovery
                ).apply { skillIoDispatcher = testDispatcher }

                skillVm.openProject(FakeUri("file://${projectDir.absolutePath}"), "Demo", "p1")
                advanceUntilIdle()

                skillVm.updateSkillSourceInput("acme/ui-skills")
                skillVm.discoverSkillsFromSource()
                advanceUntilIdle()
                assertEquals(1, skillVm.state.value.skills.discoveredCandidates.size)

                skillVm.installSelectedSkills()
                advanceUntilIdle()
                assertEquals(1, skillVm.state.value.effectiveEnabledSkillCount)
                assertTrue(java.io.File(projectDir, ".agents/skills/animate/SKILL.md").exists())

                val systemPrompt = skillVm.buildSystemPrompt("Demo", null)
                assertTrue(systemPrompt.contains("AVAILABLE SKILLS (Project + Global):"))
                assertTrue(systemPrompt.contains("animate"))
                assertTrue(systemPrompt.contains("read_skill"))

                skillVm.removeInstalledSkill("animate")
                advanceUntilIdle()
                assertEquals(0, skillVm.state.value.effectiveEnabledSkillCount)
                assertTrue(!java.io.File(projectDir, ".agents/skills/animate").exists())
                assertTrue(!skillVm.buildSystemPrompt("Demo", null).contains("AVAILABLE SKILLS"))
            } finally {
                server.stop(0)
                appFiles.deleteRecursively()
                projectDir.deleteRecursively()
            }
        }

    @Test
    fun `rejectChange with reason appends and persists model feedback note`() =
        runTest(testDispatcher) {
            advanceUntilIdle()
            // openProject binds PendingChangeManager to the fake file system.
            viewModel.openProject(FakeUri("content://test/root"), "Test", "p1")
            advanceUntilIdle()
            val sessionId = viewModel.state.value.sessionId
            assertTrue(!sessionId.isNullOrBlank())

            // ToolExecutor has already applied the proposed edit on disk.
            fileSystem.putFile("Main.kt", "fun new() {}")
            val change = PendingChange(
                id = "change-reject-1",
                sessionId = sessionId!!,
                filePath = "Main.kt",
                changeType = ChangeType.EDIT,
                originalContent = "fun old() {}",
                proposedContent = "fun new() {}",
                createdAt = 1L
            )

            viewModel.rejectChange(change, "keep the old behavior please")
            advanceUntilIdle()

            val note = viewModel.state.value.messages.lastOrNull {
                it.role == MessageRole.USER &&
                    it.content.contains("Main.kt") &&
                    it.content.contains("keep the old behavior please")
            }
            assertTrue(
                "expected rejection note in messages: ${viewModel.state.value.messages}",
                note != null
            )
            assertTrue(note!!.content.contains("pre-edit"))

            // Rollback restored the base content the user kept.
            val fileUri = fileSystem.resolveRelativeUri(FakeUri("content://test/root"), "Main.kt")
            assertEquals("fun old() {}", fileSystem.readTextFile(fileUri!!))

            // The note is persisted (real IO dispatcher), so the next task's
            // DB-rebuilt history includes it. Poll like the live-merge test.
            val deadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline &&
                messageDao.snapshot().none {
                    it.role == "USER" && it.content.contains("keep the old behavior please")
                }
            ) {
                runCurrent()
                Thread.sleep(5)
            }
            assertTrue(
                "expected persisted rejection note: ${messageDao.snapshot()}",
                messageDao.snapshot().any {
                    it.sessionId == sessionId &&
                        it.role == "USER" &&
                        it.content.contains("Main.kt") &&
                        it.content.contains("keep the old behavior please")
                }
            )
        }

    @Test
    fun `failed rejectChange with reason does not emit feedback note`() =
        runTest(testDispatcher) {
            advanceUntilIdle()
            viewModel.openProject(FakeUri("content://test/root"), "Test", "p1")
            advanceUntilIdle()
            val sessionId = viewModel.state.value.sessionId
            assertTrue(!sessionId.isNullOrBlank())

            // File changed after the proposal, so rollback must fail.
            fileSystem.putFile("Main.kt", "fun tampered() {}")
            val change = PendingChange(
                id = "change-reject-2",
                sessionId = sessionId!!,
                filePath = "Main.kt",
                changeType = ChangeType.EDIT,
                originalContent = "fun old() {}",
                proposedContent = "fun new() {}",
                createdAt = 1L
            )

            viewModel.rejectChange(change, "should not reach the model")
            advanceUntilIdle()

            assertTrue(viewModel.state.value.error?.contains("Failed to revert change") == true)
            assertTrue(
                viewModel.state.value.messages.none {
                    it.content.contains("should not reach the model")
                }
            )
            // Give any (incorrect) async persist a chance to land, then re-check.
            Thread.sleep(300)
            assertTrue(
                messageDao.snapshot().none {
                    it.content.contains("should not reach the model")
                }
            )
        }

    // ---- helpers for bulk / conflict / coalesced seeding ----

    private suspend fun seedPending(change: PendingChange) {
        pendingChangeDao.upsert(
            PendingChangeEntity(
                id = change.id,
                sessionId = change.sessionId,
                filePath = change.filePath,
                changeType = change.changeType.name,
                originalContent = change.originalContent,
                proposedContent = change.proposedContent,
                createdAt = change.createdAt,
                status = change.status.name
            )
        )
    }

    private suspend fun daoStatus(sessionId: String, changeId: String): String? =
        pendingChangeDao.getAllBySession(sessionId).first().firstOrNull { it.id == changeId }?.status

    private suspend fun readProjectFile(path: String): String? {
        val uri = fileSystem.resolveRelativeUri(FakeUri("content://test/root"), path) ?: return null
        return fileSystem.readTextFile(uri)
    }

    private fun awaitPersistedNotes(reason: String, sessionId: String): List<MessageEntity> {
        // Notes persist via a real Dispatchers.IO launch; poll like the
        // single-reject test does.
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline &&
            messageDao.snapshot().none {
                it.sessionId == sessionId && it.role == "USER" && it.content.contains(reason)
            }
        ) {
            Thread.sleep(5)
        }
        return messageDao.snapshot().filter {
            it.sessionId == sessionId && it.role == "USER" && it.content.contains(reason)
        }
    }

    private fun editChange(
        id: String,
        sessionId: String,
        path: String,
        original: String,
        proposed: String,
        createdAt: Long = 1L
    ) = PendingChange(
        id = id,
        sessionId = sessionId,
        filePath = path,
        changeType = ChangeType.EDIT,
        originalContent = original,
        proposedContent = proposed,
        createdAt = createdAt
    )

    @Test
    fun `rejectAllChanges with reason emits exactly one bulk note and rolls back every file`() =
        runTest(testDispatcher) {
            advanceUntilIdle()
            viewModel.openProject(FakeUri("content://test/root"), "Test", "p1")
            advanceUntilIdle()
            val sessionId = viewModel.state.value.sessionId!!
            val reason = "bulk reason full success"

            val changeA = editChange("b1", sessionId, "A.kt", "fun oldA() {}", "fun newA() {}")
            val changeB = editChange("b2", sessionId, "B.kt", "fun oldB() {}", "fun newB() {}", 2L)
            // ToolExecutor already applied the proposals on disk.
            fileSystem.putFile("A.kt", "fun newA() {}")
            fileSystem.putFile("B.kt", "fun newB() {}")
            seedPending(changeA)
            seedPending(changeB)

            viewModel.rejectAllChanges(reason)
            advanceUntilIdle()

            assertEquals("REJECTED", daoStatus(sessionId, "b1"))
            assertEquals("REJECTED", daoStatus(sessionId, "b2"))
            assertEquals("fun oldA() {}", readProjectFile("A.kt"))
            assertEquals("fun oldB() {}", readProjectFile("B.kt"))

            val stateNotes = viewModel.state.value.messages.filter {
                it.role == MessageRole.USER && it.content.contains(reason)
            }
            assertEquals(1, stateNotes.size)
            assertTrue(stateNotes.single().content.contains("A.kt"))
            assertTrue(stateNotes.single().content.contains("B.kt"))

            awaitPersistedNotes(reason, sessionId)
            Thread.sleep(300)
            val persisted = messageDao.snapshot().filter {
                it.sessionId == sessionId && it.role == "USER" && it.content.contains(reason)
            }
            assertEquals(1, persisted.size)
            assertTrue(persisted.single().content.contains("A.kt"))
            assertTrue(persisted.single().content.contains("B.kt"))
            assertEquals(1, viewModel.state.value.messages.count {
                it.role == MessageRole.USER && it.content.contains(reason)
            })
        }

    @Test
    fun `rejectAllChanges partial failure notes only succeeded file and keeps failed change pending`() =
        runTest(testDispatcher) {
            advanceUntilIdle()
            viewModel.openProject(FakeUri("content://test/root"), "Test", "p1")
            advanceUntilIdle()
            val sessionId = viewModel.state.value.sessionId!!
            val reason = "bulk reason partial"

            val good = editChange("b1", sessionId, "A.kt", "fun oldA() {}", "fun newA() {}")
            val bad = editChange("b2", sessionId, "B.kt", "fun oldB() {}", "fun newB() {}", 2L)
            fileSystem.putFile("A.kt", "fun newA() {}")
            // Tampered after the proposal, so rolling B back must fail.
            fileSystem.putFile("B.kt", "fun tamperedB() {}")
            seedPending(good)
            seedPending(bad)

            viewModel.rejectAllChanges(reason)
            advanceUntilIdle()

            assertEquals("REJECTED", daoStatus(sessionId, "b1"))
            assertEquals("PENDING", daoStatus(sessionId, "b2"))
            assertEquals("fun oldA() {}", readProjectFile("A.kt"))
            assertEquals("fun tamperedB() {}", readProjectFile("B.kt"))

            assertTrue(
                "expected surfaced error: ${viewModel.state.value.error}",
                viewModel.state.value.error?.contains("B.kt") == true
            )

            awaitPersistedNotes(reason, sessionId)
            Thread.sleep(300)
            val persisted = messageDao.snapshot().filter {
                it.sessionId == sessionId && it.role == "USER" && it.content.contains(reason)
            }
            val stateNotes = viewModel.state.value.messages.filter {
                it.role == MessageRole.USER && it.content.contains(reason)
            }
            assertEquals(1, stateNotes.size)
            assertTrue(stateNotes.single().content.contains("A.kt"))
            assertTrue(!stateNotes.single().content.contains("B.kt"))
            assertEquals(1, persisted.size)
            assertTrue(persisted.single().content.contains("A.kt"))
            assertTrue(!persisted.single().content.contains("B.kt"))
        }

    @Test
    fun `rejectAllChanges total failure emits no note`() =
        runTest(testDispatcher) {
            advanceUntilIdle()
            viewModel.openProject(FakeUri("content://test/root"), "Test", "p1")
            advanceUntilIdle()
            val sessionId = viewModel.state.value.sessionId!!
            val reason = "bulk reason total failure"

            val changeA = editChange("b1", sessionId, "A.kt", "fun oldA() {}", "fun newA() {}")
            val changeB = editChange("b2", sessionId, "B.kt", "fun oldB() {}", "fun newB() {}", 2L)
            fileSystem.putFile("A.kt", "fun tamperedA() {}")
            fileSystem.putFile("B.kt", "fun tamperedB() {}")
            seedPending(changeA)
            seedPending(changeB)

            viewModel.rejectAllChanges(reason)
            advanceUntilIdle()

            assertEquals("PENDING", daoStatus(sessionId, "b1"))
            assertEquals("PENDING", daoStatus(sessionId, "b2"))
            assertTrue(viewModel.state.value.error?.contains("Failed to revert") == true)
            assertTrue(
                viewModel.state.value.messages.none {
                    it.role == MessageRole.USER && it.content.contains(reason)
                }
            )
            Thread.sleep(500)
            assertTrue(
                messageDao.snapshot().none {
                    it.role == "USER" && it.content.contains(reason)
                }
            )
        }

    @Test
    fun `approve conflict is captured in pendingConflict and dismiss clears it`() =
        runTest(testDispatcher) {
            advanceUntilIdle()
            viewModel.openProject(FakeUri("content://test/root"), "Test", "p1")
            advanceUntilIdle()
            val sessionId = viewModel.state.value.sessionId!!

            val change = editChange(
                "c1", sessionId, "Main.kt",
                original = "alpha\nbeta\ngamma",
                proposed = "ALPHA\nbeta\ngamma"
            )
            // User edited the same line the proposal touches.
            fileSystem.putFile("Main.kt", "tampered\nbeta\ngamma")
            seedPending(change)

            viewModel.approveChange(change)
            advanceUntilIdle()

            assertTrue(viewModel.state.value.error?.contains("Failed to apply change") == true)
            val conflict = viewModel.state.value.pendingConflict
            assertTrue("expected pendingConflict, was $conflict", conflict != null)
            assertEquals("c1", conflict!!.change.id)
            assertEquals("Main.kt", conflict.change.filePath)
            assertTrue(conflict.conflictingHunks >= 1)
            assertTrue(conflict.operation.isNotBlank())
            assertEquals("PENDING", daoStatus(sessionId, "c1"))

            viewModel.dismissPendingConflict()

            assertNull(viewModel.state.value.pendingConflict)
            // Dismiss keeps disk as-is and leaves the change PENDING.
            assertEquals("PENDING", daoStatus(sessionId, "c1"))
            assertEquals("tampered\nbeta\ngamma", readProjectFile("Main.kt"))
        }

    @Test
    fun `reject conflict is captured in pendingConflict`() =
        runTest(testDispatcher) {
            advanceUntilIdle()
            viewModel.openProject(FakeUri("content://test/root"), "Test", "p1")
            advanceUntilIdle()
            val sessionId = viewModel.state.value.sessionId!!

            val change = editChange(
                "c2", sessionId, "Main.kt",
                original = "alpha\nbeta\ngamma",
                proposed = "ALPHA\nbeta\ngamma"
            )
            // Neither proposed nor original: inverse rollback conflicts.
            fileSystem.putFile("Main.kt", "tampered\nbeta\ngamma")
            seedPending(change)

            viewModel.rejectChange(change)
            advanceUntilIdle()

            assertTrue(viewModel.state.value.error?.contains("Failed to revert change") == true)
            val conflict = viewModel.state.value.pendingConflict
            assertTrue("expected pendingConflict, was $conflict", conflict != null)
            assertEquals("Main.kt", conflict!!.change.filePath)
            assertEquals("PENDING", daoStatus(sessionId, "c2"))

            viewModel.dismissPendingConflict()
            assertNull(viewModel.state.value.pendingConflict)
        }

    @Test
    fun `forceApprovePendingConflict resolves the conflicted change`() =
        runTest(testDispatcher) {
            advanceUntilIdle()
            viewModel.openProject(FakeUri("content://test/root"), "Test", "p1")
            advanceUntilIdle()
            val sessionId = viewModel.state.value.sessionId!!

            val change = editChange(
                "c3", sessionId, "Main.kt",
                original = "alpha\nbeta\ngamma",
                proposed = "ALPHA\nbeta\ngamma"
            )
            fileSystem.putFile("Main.kt", "tampered\nbeta\ngamma")
            seedPending(change)

            viewModel.approveChange(change)
            advanceUntilIdle()
            assertTrue(viewModel.state.value.pendingConflict != null)

            viewModel.forceApprovePendingConflict()
            advanceUntilIdle()

            assertNull(viewModel.state.value.pendingConflict)
            assertEquals("APPLIED", daoStatus(sessionId, "c3"))
            assertEquals("ALPHA\nbeta\ngamma", readProjectFile("Main.kt"))
        }

    @Test
    fun `approveCoalescedHunks success removes all group ids from pending changes`() =
        runTest(testDispatcher) {
            advanceUntilIdle()
            viewModel.openProject(FakeUri("content://test/root"), "Test", "p1")
            advanceUntilIdle()
            val sessionId = viewModel.state.value.sessionId!!

            // Coalesced group: two chained edits to the same file, as the
            // per-file hunk review produces. Disk holds the final proposal
            // (ToolExecutor applied both edits immediately).
            val changeA = editChange(
                "g1", sessionId, "Main.kt",
                original = "alpha\nbeta\ngamma\ndelta\nepsilon",
                proposed = "ALPHA\nbeta\ngamma\ndelta\nepsilon"
            )
            val changeB = editChange(
                "g2", sessionId, "Main.kt",
                original = "ALPHA\nbeta\ngamma\ndelta\nepsilon",
                proposed = "ALPHA\nbeta\nGAMMA\ndelta\nepsilon",
                createdAt = 2L
            )
            fileSystem.putFile("Main.kt", "ALPHA\nbeta\nGAMMA\ndelta\nepsilon")
            seedPending(changeA)
            seedPending(changeB)

            // Re-open so restoreSession loads the seeded pendings into state.
            viewModel.openProject(FakeUri("content://test/root"), "Test", "p1")
            advanceUntilIdle()
            assertEquals(
                setOf("g1", "g2"),
                viewModel.state.value.pendingChanges.map { it.id }.toSet()
            )

            viewModel.approveCoalescedHunks(viewModel.state.value.pendingChanges.toList(), setOf(0, 1))
            advanceUntilIdle()

            assertTrue(
                "expected group removed from pendingChanges: ${viewModel.state.value.pendingChanges}",
                viewModel.state.value.pendingChanges.none { it.id in setOf("g1", "g2") }
            )
            assertNull(viewModel.state.value.pendingConflict)
        }

    @Test
    fun `undoLastTurn restores file from live task and prunes pending change`() =
        runTest(testDispatcher) {
            advanceUntilIdle()
            val sessionId = viewModel.state.value.sessionId
            assertTrue(sessionId != null)

            fileSystem.putFile("Main.kt", "fun old() {}")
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
                    ChatStreamEvent.TextDelta("Done"),
                    ChatStreamEvent.Done
                )
            )

            workManager.startTask(
                sessionId = sessionId!!,
                projectId = "p1",
                projectName = "Test",
                projectUri = FakeUri("content://test/root"),
                prompt = "Edit Main.kt",
                model = "test-model"
            )

            val appearDeadline = System.currentTimeMillis() + 15_000
            while (viewModel.state.value.pendingChanges.isEmpty() && System.currentTimeMillis() < appearDeadline) {
                runCurrent()
                Thread.sleep(5)
            }
            assertEquals(1, viewModel.state.value.pendingChanges.size)

            val finishDeadline = System.currentTimeMillis() + 15_000
            while (viewModel.state.value.isStreaming && System.currentTimeMillis() < finishDeadline) {
                runCurrent()
                Thread.sleep(5)
            }
            advanceUntilIdle()

            viewModel.undoLastTurn()

            val undoDeadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < undoDeadline) {
                runCurrent()
                if (readProjectFile("Main.kt") == "fun old() {}") break
                Thread.sleep(5)
            }
            advanceUntilIdle()

            assertEquals("fun old() {}", readProjectFile("Main.kt"))
            assertTrue(
                "undone change still pending: ${viewModel.state.value.pendingChanges}",
                viewModel.state.value.pendingChanges.isEmpty()
            )
        }
}
