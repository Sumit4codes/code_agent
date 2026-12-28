package com.koda.dev.feature.chat

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.koda.dev.core.agent.AgentContext
import com.koda.dev.core.agent.AgentEvent
import com.koda.dev.core.agent.AgentOrchestrator
import com.koda.dev.core.agent.ContextEstimator
import com.koda.dev.core.agent.ContextHygiene
import com.koda.dev.core.agent.ContextUsageState
import com.koda.dev.core.agent.HistoryCompactor
import com.koda.dev.core.agent.AskUserAnswer
import com.koda.dev.core.agent.PendingChangeActionResult
import com.koda.dev.core.agent.PendingChangeConflict
import com.koda.dev.core.agent.PendingChangeConflictException
import com.koda.dev.core.agent.PendingChangeManager
import com.koda.dev.core.agent.PendingQuestionStore
import com.koda.dev.core.agent.ToolExecutor
import com.koda.dev.core.agent.ToolRegistry
import com.koda.dev.core.model.DeviceMetricsSnapshot
import com.koda.dev.core.terminal.DeviceMetricsCollector
import com.koda.dev.core.agent.service.AgentWorkManager
import com.koda.dev.core.ai.AiProvider
import com.koda.dev.core.ai.ChatMessage
import com.koda.dev.core.ai.stt.AndroidSpeechTranscriber
import com.koda.dev.core.ai.stt.SttState
import com.koda.dev.core.ai.ModelCatalogResolver
import com.koda.dev.core.data.MessageDao
import com.koda.dev.core.data.MessageEntity
import com.koda.dev.core.data.PendingChangeDao
import com.koda.dev.core.data.ProjectDao
import com.koda.dev.core.data.QuickChatWorkspaceManager
import com.koda.dev.core.data.SessionDao
import com.koda.dev.core.data.SessionEntity
import com.koda.dev.core.data.SettingsRepository
import com.koda.dev.core.model.QuickChatWorkspace
import com.koda.dev.core.data.skills.GitHubSkillInstaller
import com.koda.dev.core.data.skills.SkillManagerDelegate
import com.koda.dev.core.data.skills.WorkspaceSkillDiscovery
import com.koda.dev.core.files.FileProjectFileSystem
import com.koda.dev.core.files.ProjectFileSystem
import com.koda.dev.core.model.ActiveToolExecution
import com.koda.dev.core.model.AttachmentType
import com.koda.dev.core.model.ChangeStatus
import com.koda.dev.core.model.ChatAttachment
import com.koda.dev.core.model.ChatSession
import com.koda.dev.core.model.CuratedSkillEntry
import com.koda.dev.core.model.GitHubRepoSearchResult
import com.koda.dev.core.model.InstalledSkill
import com.koda.dev.core.model.Message
import com.koda.dev.core.model.MessageRole
import com.koda.dev.core.model.PendingChange
import com.koda.dev.core.model.ProviderConfig
import com.koda.dev.core.model.SkillManagerUiState
import com.koda.dev.core.model.SkillScope
import com.koda.dev.core.model.ToolCallData
import com.koda.dev.core.model.ToolExecutionStatus
import com.koda.dev.core.terminal.browser.AgentBrowserController
import com.koda.dev.core.terminal.browser.BrowserSessionState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID
import javax.inject.Inject

data class ChatState(
    val sessionId: String? = null,
    val sessionTitle: String = "",
    val sessions: List<ChatSession> = emptyList(),
    val messages: List<Message> = emptyList(),
    val isStreaming: Boolean = false,
    val streamingText: String = "",
    val streamingThinking: String = "",
    val activeTool: ActiveToolExecution? = null,
    val pendingChanges: List<PendingChange> = emptyList(),
    val pendingConflict: PendingChangeConflict? = null,
    val error: String? = null,
    val model: String = "",
    val projectUri: Uri? = null,
    val projectName: String = "",
    val projectId: String = "",
    val isGoalMode: Boolean = false,
    val activeStepCount: Int = 0,
    val activeBackgroundTasks: List<com.koda.dev.core.terminal.TaskSummary> = emptyList(),
    val availableProviders: List<ProviderConfig> = emptyList(),
    val activeProvider: ProviderConfig? = null,
    val contextUsage: ContextUsageState = ContextUsageState(),
    val pendingAttachments: List<ChatAttachment> = emptyList(),
    val browserState: BrowserSessionState = BrowserSessionState(),
    val skills: SkillManagerUiState = SkillManagerUiState(scope = SkillScope.PROJECT),
    val effectiveEnabledSkillCount: Int = 0
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val agentOrchestrator: AgentOrchestrator,
    private val agentWorkManager: AgentWorkManager,
    private val aiProvider: AiProvider,
    private val toolExecutor: ToolExecutor,
    private val taskManager: com.koda.dev.core.terminal.TaskManager,
    private val browserController: AgentBrowserController,
    private val pendingChangeManager: PendingChangeManager,
    private val projectDao: ProjectDao,
    private val sessionDao: SessionDao,
    private val messageDao: MessageDao,
    private val pendingChangeDao: PendingChangeDao,
    private val settingsRepository: SettingsRepository,
    private val fileSystem: ProjectFileSystem,
    private val attachmentReader: ChatAttachmentReader,
    private val skillInstaller: GitHubSkillInstaller? = null,
    private val skillDiscovery: WorkspaceSkillDiscovery? = null,
    private val pendingQuestionStore: PendingQuestionStore = PendingQuestionStore(),
    private val deviceMetricsCollector: DeviceMetricsCollector? = null,
    private val androidSpeechTranscriber: AndroidSpeechTranscriber? = null,
    private val quickChatWorkspaceManager: QuickChatWorkspaceManager? = null
) : ViewModel() {

    private val _sttState = MutableStateFlow<SttState>(SttState.Idle)
    val sttState: StateFlow<SttState> = _sttState.asStateFlow()
    private var sttStateCollectJob: Job? = null

    private val _state = MutableStateFlow(ChatState())
    val state: StateFlow<ChatState> = _state.asStateFlow()

    /** Pending structured agent question (ask_user tool), null when none. */
    val pendingQuestion: StateFlow<com.koda.dev.core.agent.PendingQuestionCall?> =
        pendingQuestionStore.pending

    fun answerPendingQuestion(callId: String, answer: AskUserAnswer) {
        pendingQuestionStore.answer(callId, answer)
    }

    fun dismissPendingQuestion(callId: String) {
        pendingQuestionStore.dismiss(callId)
    }

    /** Live device metrics while chat is on screen (null in tests/lightweight use). */
    val deviceMetrics: StateFlow<DeviceMetricsSnapshot?> =
        deviceMetricsCollector?.latest ?: MutableStateFlow(null)
    val deviceMetricsHistory: StateFlow<List<DeviceMetricsSnapshot>> =
        deviceMetricsCollector?.history ?: MutableStateFlow(emptyList())

    init {
        deviceMetricsCollector?.acquire()
    }

    override fun onCleared() {
        stopVoiceInput()
        androidSpeechTranscriber?.release()
        deviceMetricsCollector?.release()
        super.onCleared()
    }

    fun startVoiceInput(onFinalText: (String) -> Unit) {
        val transcriber = androidSpeechTranscriber
        if (transcriber == null) {
            _sttState.value = SttState.Error("Voice input is unavailable.")
            return
        }
        if (sttStateCollectJob == null) {
            sttStateCollectJob = viewModelScope.launch {
                transcriber.state.collect { st ->
                    _sttState.value = st
                }
            }
        }
        transcriber.start(
            onPartial = { /* reflected via sttState.partialText */ },
            onFinal = { text -> onFinalText(text) },
            onError = { msg -> _state.update { it.copy(error = msg) } }
        )
    }

    fun stopVoiceInput() {
        androidSpeechTranscriber?.stop()
    }

    fun cancelVoiceInput() {
        androidSpeechTranscriber?.cancel()
    }

    fun clearSttError() {
        if (_sttState.value is SttState.Error) {
            _sttState.value = SttState.Idle
        }
    }

    private var chatHistory: List<ChatMessage> = emptyList()
    private var agentJob: Job? = null
    private var sessionsJob: Job? = null
    private var activeTaskId: String? = null

    // IDs the user already approved/rejected here. AgentWorkManager keeps its
    // own copy of pending changes in AgentTaskState, so merging from there
    // would resurrect a change resolved mid-run; merges must exclude these.
    private val resolvedPendingChangeIds =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())
    @Volatile
    private var cachedEffectiveSkills: List<InstalledSkill> = emptyList()
    internal var skillIoDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO

    private val skillDelegate: SkillManagerDelegate? by lazy {
        if (skillInstaller != null && skillDiscovery != null) {
            SkillManagerDelegate(
                scope = SkillScope.PROJECT,
                installer = skillInstaller,
                discovery = skillDiscovery,
                coroutineScope = viewModelScope,
                ioDispatcher = skillIoDispatcher,
                projectDirProvider = { resolveProjectDir() }
            )
        } else {
            null
        }
    }

    init {
        viewModelScope.launch {
            skillDelegate?.state?.collect { skillState ->
                _state.update { it.copy(skills = skillState) }
            }
        }
        // Observe active background tasks to surface in the UI
        viewModelScope.launch {
            taskManager.activeTasksFlow.collect { tasks ->
                _state.update { it.copy(activeBackgroundTasks = tasks) }
            }
        }
        viewModelScope.launch {
            browserController.state.collect { bState ->
                _state.update { it.copy(browserState = bState) }
            }
        }
        viewModelScope.launch {
            settingsRepository.getAllProvidersFlow().collect { providers ->
                _state.update { it.copy(availableProviders = providers) }
            }
        }
        viewModelScope.launch {
            settingsRepository.getActiveProviderFlow().collect { config ->
                _state.update {
                    it.copy(
                        activeProvider = config,
                        model = config?.model ?: ""
                    )
                }
            }
        }

        // Ensure an initial session exists so messages are never dropped
        val initialSessionId = UUID.randomUUID().toString()
        _state.value = _state.value.copy(sessionId = initialSessionId, sessionTitle = "New Chat")
        viewModelScope.launch(Dispatchers.IO) {
            try {
                sessionDao.upsert(
                    SessionEntity(
                        id = initialSessionId,
                        projectId = "",
                        title = "New Chat",
                        createdAt = System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis()
                    )
                )
            } catch (e: Exception) {
                Log.w("ChatViewModel", "Could not initialize default session", e)
            }
        }

        // Observe background service tasks (Goal mode or background runs)
        viewModelScope.launch {
            agentWorkManager.activeTaskState.collect { taskState ->
                if (taskState == null) return@collect
                val currentSessionId = _state.value.sessionId ?: return@collect
                if (taskState.sessionId == currentSessionId) {
                    val isNowRunning = taskState.isRunning
                    val currentTaskId = activeTaskId

                    // Ignore stale/completed tasks from previous runs if they don't match activeTaskId
                    if (!isNowRunning && currentTaskId != null && taskState.taskId != currentTaskId) {
                        return@collect
                    }
                    if (!isNowRunning && currentTaskId == taskState.taskId) {
                        activeTaskId = null
                    }

                    if (isNowRunning) {
                        _state.update { current ->
                            val mergedPending = mergePendingChanges(
                                current.pendingChanges,
                                taskState.pendingChanges
                            )
                            current.copy(
                                isStreaming = true,
                                isGoalMode = taskState.isGoalMode,
                                activeStepCount = taskState.stepCount,
                                pendingChanges = mergedPending,
                                streamingThinking = if (taskState.streamingThinking.isNotBlank()) taskState.streamingThinking else current.streamingThinking,
                                streamingText = if (taskState.streamingDelta.isNotBlank()) taskState.streamingDelta else current.streamingText
                            )
                        }
                    } else {
                        // Task completed or stopped - fetch messages first so the transition is atomic
                        val syncedMessages = if (taskState.completedSuccessfully == true) {
                            loadMessagesFromDb(currentSessionId)
                        } else {
                            emptyList()
                        }

                        _state.update { current ->
                            // Merge regardless of outcome: a cancelled/failed long
                            // run may already have applied file changes that are
                            // persisted as pending changes and must stay reviewable.
                            val newPending = mergePendingChanges(
                                current.pendingChanges,
                                taskState.pendingChanges
                            )

                            current.copy(
                                isStreaming = false,
                                isGoalMode = false,
                                activeStepCount = taskState.stepCount,
                                streamingThinking = "",
                                streamingText = "",
                                activeTool = null,
                                error = if (taskState.completedSuccessfully == false) taskState.error else current.error,
                                pendingChanges = newPending,
                                messages = if (syncedMessages.isNotEmpty()) syncedMessages else current.messages
                            )
                        }

                        if (taskState.completedSuccessfully == true) {
                            try {
                                val resolvedTitle = _state.value.sessionTitle.ifBlank { "Chat with ${_state.value.projectName}" }
                                sessionDao.updateTitle(
                                    id = currentSessionId,
                                    title = resolvedTitle,
                                    updatedAt = System.currentTimeMillis()
                                )
                                if (QuickChatWorkspace.isQuickChat(_state.value.projectId)) {
                                    quickChatWorkspaceManager?.renameQuickChat(_state.value.projectId, resolvedTitle)
                                }
                            } catch (_: Exception) {}
                        }
                    }
                }
            }
        }

        // Observe live events from background work manager
        viewModelScope.launch {
            val thinkingBuffer = StringBuilder()
            var lastThinkingDeltaTime = 0L
            val streamBuffer = StringBuilder()
            var lastDeltaTime = 0L
            val toolOutputBuffer = StringBuilder()
            var lastToolChunkTime = 0L
            val maxToolOutputPreview = 24_000

            fun flushThinkingBuffer() {
                if (thinkingBuffer.isNotEmpty()) {
                    val flushed = thinkingBuffer.toString()
                    _state.update { it.copy(streamingThinking = flushed) }
                }
            }

            fun flushStreamBuffer() {
                if (streamBuffer.isNotEmpty()) {
                    val flushed = streamBuffer.toString()
                    _state.update { it.copy(streamingText = flushed) }
                }
            }

            agentWorkManager.liveEvents.collect { event ->
                val currentSessionId = _state.value.sessionId ?: return@collect
                val activeTask = agentWorkManager.activeTaskState.value
                if (activeTask != null && activeTask.sessionId != currentSessionId) return@collect

                when (event) {
                    is AgentEvent.ThinkingDelta -> {
                        thinkingBuffer.append(event.text)
                        val now = System.currentTimeMillis()
                        if (now - lastThinkingDeltaTime >= 40L) {
                            lastThinkingDeltaTime = now
                            val thinkingSnapshot = thinkingBuffer.toString()
                            _state.update { it.copy(streamingThinking = thinkingSnapshot) }
                        }
                    }
                    is AgentEvent.TextDelta -> {
                        flushThinkingBuffer()
                        streamBuffer.append(event.text)
                        val now = System.currentTimeMillis()
                        if (now - lastDeltaTime >= 40L) {
                            lastDeltaTime = now
                            val textSnapshot = streamBuffer.toString()
                            _state.update { it.copy(streamingText = textSnapshot) }
                        }
                    }
                    is AgentEvent.ToolCallStart -> {
                        flushThinkingBuffer()
                        flushStreamBuffer()
                        thinkingBuffer.clear()
                        streamBuffer.clear()
                        toolOutputBuffer.clear()
                        _state.update {
                            it.copy(
                                activeTool = ActiveToolExecution(
                                    id = event.toolCallId,
                                    name = event.toolName,
                                    arguments = event.arguments,
                                    status = ToolExecutionStatus.RUNNING,
                                    output = "",
                                    startTime = System.currentTimeMillis()
                                ),
                                streamingThinking = "",
                                streamingText = ""
                            )
                        }
                    }
                    is AgentEvent.ToolCallOutputChunk -> {
                        toolOutputBuffer.append(event.chunk).append('\n')
                        val now = System.currentTimeMillis()
                        if (now - lastToolChunkTime >= 60L) {
                            lastToolChunkTime = now
                            val currentStr = if (toolOutputBuffer.length > maxToolOutputPreview) {
                                toolOutputBuffer.substring(toolOutputBuffer.length - maxToolOutputPreview)
                            } else {
                                toolOutputBuffer.toString()
                            }
                            _state.update { state ->
                                val cur = state.activeTool
                                if (cur != null && cur.id == event.toolCallId) {
                                    state.copy(activeTool = cur.copy(output = currentStr))
                                } else state
                            }
                        }
                    }
                    is AgentEvent.ToolCallComplete -> {
                        toolOutputBuffer.clear()
                        _state.update { s ->
                            val cur = s.activeTool
                            val updatedActive = if (cur != null && cur.id == event.toolCallId) {
                                cur.copy(
                                    status = if (event.success) ToolExecutionStatus.SUCCESS else ToolExecutionStatus.ERROR,
                                    output = event.output,
                                    durationMs = event.durationMs
                                )
                            } else cur

                            val updatedMessages = if (event.attachments.isNotEmpty()) {
                                s.messages.map { existing ->
                                    if (existing.role == MessageRole.ASSISTANT &&
                                        existing.toolCalls.any { it.id == event.toolCallId }
                                    ) {
                                        val existingIds = existing.attachments.mapTo(mutableSetOf()) { it.id }
                                        val merged = existing.attachments + event.attachments.filter { it.id !in existingIds }
                                        existing.copy(attachments = merged)
                                    } else {
                                        existing
                                    }
                                }
                            } else {
                                s.messages
                            }

                            s.copy(
                                activeTool = updatedActive,
                                messages = updatedMessages
                            )
                        }
                    }
                    is AgentEvent.PendingChangeCreated -> {
                        // Merge immediately so diff review is available at
                        // runtime, while the agent run is still in progress.
                        if (event.change.sessionId == currentSessionId) {
                            _state.update { state ->
                                val merged = mergePendingChanges(
                                    state.pendingChanges,
                                    listOf(event.change)
                                )
                                if (merged === state.pendingChanges) state
                                else state.copy(pendingChanges = merged)
                            }
                        }
                    }
                    is AgentEvent.ContextEstimated -> {
                        _state.update { it.copy(contextUsage = event.usage) }
                    }
                    is AgentEvent.WaitingForTasks -> {
                        flushThinkingBuffer()
                        flushStreamBuffer()
                        thinkingBuffer.clear()
                        streamBuffer.clear()
                        toolOutputBuffer.clear()
                        _state.update { state ->
                            state.copy(
                                streamingThinking = "",
                                streamingText = "",
                                activeTool = null
                            )
                        }
                    }
                    is AgentEvent.ContextCompacted -> {
                        flushThinkingBuffer()
                        flushStreamBuffer()
                        thinkingBuffer.clear()
                        streamBuffer.clear()
                        toolOutputBuffer.clear()
                        val noticeMsg = Message(
                            id = event.noticeMessageId,
                            sessionId = currentSessionId,
                            role = MessageRole.ASSISTANT,
                            content = event.noticeMessage.content,
                            timestamp = System.currentTimeMillis()
                        )
                        _state.update { state ->
                            if (state.messages.any { it.id == noticeMsg.id }) {
                                state
                            } else {
                                state.copy(
                                    messages = state.messages + noticeMsg,
                                    streamingThinking = "",
                                    streamingText = ""
                                )
                            }
                        }
                        val tail = chatHistory.takeLast(2)
                        chatHistory = listOf(
                            ChatMessage(role = ChatMessage.Role.SYSTEM, content = "${HistoryCompactor.COMPACTION_PREFIX}\n${event.summary}")
                        ) + tail
                        recalculateContextUsage()
                    }
                    is AgentEvent.MessageAdded -> {
                        flushThinkingBuffer()
                        flushStreamBuffer()
                        thinkingBuffer.clear()
                        streamBuffer.clear()
                        toolOutputBuffer.clear()
                        val msg = event.message
                        val uiMsg = Message(
                            id = event.messageId,
                            sessionId = currentSessionId,
                            role = when (msg.role) {
                                ChatMessage.Role.ASSISTANT -> MessageRole.ASSISTANT
                                ChatMessage.Role.TOOL -> MessageRole.TOOL
                                ChatMessage.Role.USER -> MessageRole.USER
                                ChatMessage.Role.SYSTEM -> MessageRole.SYSTEM
                            },
                            content = msg.content,
                            thinking = msg.thinking,
                            toolCalls = msg.toolCalls.map { tc ->
                                ToolCallData(
                                    id = tc.id,
                                    name = tc.name,
                                    arguments = tc.arguments,
                                    result = if (msg.role == ChatMessage.Role.ASSISTANT) null else msg.content
                                )
                            },
                            toolCallId = msg.toolCallId,
                            timestamp = System.currentTimeMillis()
                        )

                        _state.update { state ->
                            val updatedMessages = if (uiMsg.role == MessageRole.TOOL && uiMsg.toolCallId != null) {
                                state.messages.map { existing ->
                                    if (existing.role == MessageRole.ASSISTANT && existing.toolCalls.any { it.id == uiMsg.toolCallId }) {
                                        existing.copy(
                                            toolCalls = existing.toolCalls.map { tc ->
                                                if (tc.id == uiMsg.toolCallId) tc.copy(result = uiMsg.content) else tc
                                            }
                                        )
                                    } else {
                                        existing
                                    }
                                }
                            } else if (uiMsg.role == MessageRole.TOOL) {
                                state.messages
                            } else if (state.messages.any { it.id == uiMsg.id }) {
                                state.messages
                            } else {
                                state.messages + uiMsg
                            }

                            state.copy(
                                messages = updatedMessages,
                                activeTool = if (uiMsg.role == MessageRole.TOOL) null else state.activeTool,
                                streamingThinking = "",
                                streamingText = ""
                            )
                        }

                        // Keep in-memory chatHistory in sync for ViewModel
                        chatHistory = chatHistory + msg
                        recalculateContextUsage()
                    }
                }
            }
        }
    }

    fun openProject(treeUri: Uri, name: String, projectId: String) {
        // ToolExecutor/PendingChangeManager are singletons: rebinding them while
        // a task for another project is still in flight would make that task's
        // next tool calls resolve paths against the newly opened project.
        // Cancel the mismatched task before rebinding; re-opening the same
        // project keeps its task running (same root, harmless rebind).
        if (agentWorkManager.cancelTaskIfProjectMismatch(projectId)) {
            Log.i("ChatViewModel", "Cancelled running task for another project before opening '$projectId'")
        }

        toolExecutor.bind(fileSystem, treeUri)
        pendingChangeManager.bind(fileSystem, treeUri)

        _state.value = _state.value.copy(
            projectUri = treeUri,
            projectName = name,
            projectId = projectId
        )
        refreshSkills()

        // Observe all sessions for this project
        sessionsJob?.cancel()
        sessionsJob = viewModelScope.launch {
            sessionDao.getByProject(projectId).collect { entities ->
                _state.value = _state.value.copy(
                    sessions = entities.map { entity ->
                        ChatSession(
                            id = entity.id,
                            projectId = entity.projectId,
                            title = entity.title,
                            createdAt = entity.createdAt,
                            updatedAt = entity.updatedAt
                        )
                    }
                )
            }
        }

        // Restore last session for this project, or create new
        viewModelScope.launch {
            val existing = sessionDao.getByProject(projectId)
            val lastSession = existing.first().firstOrNull()
            if (lastSession != null) {
                restoreSession(lastSession.id, treeUri, name, projectId)
            } else {
                createNewSession(treeUri, name, projectId)
            }
        }
    }

    fun openProjectById(projectId: String) {
        viewModelScope.launch {
            val entity = projectDao.getById(projectId)
            if (entity != null) {
                val treeUri = Uri.parse(entity.treeUri)
                openProject(treeUri, entity.name, projectId)
            }
        }
    }

    private suspend fun createNewSession(treeUri: Uri, name: String, projectId: String) {
        val sessionId = UUID.randomUUID().toString()
        val title = "New Chat"
        _state.value = _state.value.copy(
            sessionId = sessionId,
            sessionTitle = title,
            messages = emptyList(),
            pendingChanges = emptyList(),
            error = null,
            isStreaming = false,
            isGoalMode = false,
            activeStepCount = 0
        )
        chatHistory = emptyList()
        try {
            sessionDao.upsert(
                SessionEntity(
                    id = sessionId,
                    projectId = projectId,
                    title = title,
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
            )
        } catch (e: Exception) {
            Log.w("ChatViewModel", "Could not upsert new session", e)
        }
    }

    private suspend fun syncMessagesFromDb(sessionId: String): List<Message> {
        val displayMessages = loadMessagesFromDb(sessionId)
        _state.update { it.copy(messages = displayMessages) }
        return displayMessages
    }

    private suspend fun loadMessagesFromDb(sessionId: String): List<Message> {
        try {
            val entities = messageDao.getBySessionList(sessionId)
            val restoredMessages = entities.map { entity ->
                val toolCalls = entity.toolCallsJson?.let { parseToolCalls(it) } ?: emptyList()
                Message(
                    id = entity.id,
                    sessionId = entity.sessionId,
                    role = try { MessageRole.valueOf(entity.role) } catch (_: Exception) { MessageRole.ASSISTANT },
                    content = entity.content,
                    thinking = entity.thinking,
                    attachments = parseAttachments(entity.attachmentsJson),
                    toolCalls = toolCalls,
                    toolCallId = entity.toolCallId,
                    timestamp = entity.timestamp
                )
            }

            val toolResultsById = restoredMessages.filter { it.role == MessageRole.TOOL && it.toolCallId != null }
                .associate { it.toolCallId!! to it.content }

            val linkedMessages = restoredMessages.map { msg ->
                if (msg.role == MessageRole.ASSISTANT && msg.toolCalls.isNotEmpty()) {
                    msg.copy(
                        toolCalls = msg.toolCalls.map { tc ->
                            if (tc.result == null && toolResultsById.containsKey(tc.id)) {
                                tc.copy(result = toolResultsById[tc.id])
                            } else tc
                        }
                    )
                } else msg
            }

            val fullChatHistory = linkedMessages.map { msg ->
                val historyContent = if (msg.role == MessageRole.USER && msg.attachments.isNotEmpty()) {
                    AgentWorkManager.formatPromptWithAttachments(msg.content, msg.attachments)
                } else {
                    msg.content
                }
                ChatMessage(
                    role = when (msg.role) {
                        MessageRole.SYSTEM -> ChatMessage.Role.SYSTEM
                        MessageRole.USER -> ChatMessage.Role.USER
                        MessageRole.ASSISTANT -> ChatMessage.Role.ASSISTANT
                        MessageRole.TOOL -> ChatMessage.Role.TOOL
                    },
                    content = historyContent,
                    toolCalls = msg.toolCalls.map { tc ->
                        com.koda.dev.core.ai.ToolCall(id = tc.id, name = tc.name, arguments = tc.arguments)
                    },
                    toolCallId = msg.toolCallId
                )
            }
            chatHistory = ContextHygiene.sliceAfterCompaction(fullChatHistory)
            recalculateContextUsage()

            return linkedMessages.filter { it.role != MessageRole.TOOL }
        } catch (e: Exception) {
            Log.w("ChatViewModel", "Failed to load messages from DB", e)
            return emptyList()
        }
    }

    private var lastAutoCompactAttemptTime = 0L

    fun recalculateContextUsage() {
        val currentModel = _state.value.model
        val maxTokens = ModelCatalogResolver.resolveContextLimit(currentModel)
        val activeWorkingHistory = ContextHygiene.sliceAfterCompaction(chatHistory)
        chatHistory = activeWorkingHistory
        val pendingDraft = _state.value.pendingAttachments
        val draftMessages = if (pendingDraft.isNotEmpty()) {
            val draftText = AgentWorkManager.formatPromptWithAttachments("", pendingDraft)
            val draftImgs = pendingDraft.filter { it.type == AttachmentType.IMAGE }.map {
                com.koda.dev.core.ai.ImageAttachment(it.mimeType, "", it.name)
            }
            listOf(ChatMessage(role = ChatMessage.Role.USER, content = draftText, images = draftImgs))
        } else {
            emptyList()
        }
        val hygieneMessages = ContextHygiene.shrinkToolResults(activeWorkingHistory) + draftMessages
        val estimate = ContextEstimator.estimate(
            messages = hygieneMessages,
            systemPrompt = buildSystemPrompt(_state.value.projectName, null),
            tools = ToolRegistry.allSpecs(),
            maxTokens = maxTokens,
            lastInputTokens = _state.value.contextUsage.lastInputTokens,
            lastOutputTokens = _state.value.contextUsage.lastOutputTokens
        )
        _state.update { it.copy(contextUsage = estimate) }

        // Automatically compact when working context approaches or exceeds 80% threshold and agent is idle
        val now = System.currentTimeMillis()
        val shouldAutoCompact = estimate.fraction >= AgentOrchestrator.AUTO_COMPACT_THRESHOLD &&
                !_state.value.isStreaming &&
                activeWorkingHistory.size >= 4 &&
                (now - lastAutoCompactAttemptTime > 30_000L)

        if (shouldAutoCompact) {
            lastAutoCompactAttemptTime = now
            compactHistory()
        }
    }

    fun selectProvider(providerId: String) {
        viewModelScope.launch {
            try {
                settingsRepository.setActiveProvider(providerId)
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Failed to switch active provider", e)
            }
        }
    }

    fun compactHistory() {
        if (chatHistory.isEmpty() || _state.value.isStreaming) return
        val currentSessionId = _state.value.sessionId ?: return
        val currentModel = _state.value.model

        viewModelScope.launch {
            _state.update { it.copy(isStreaming = true, streamingText = "Compacting conversation history...") }
            try {
                val summary = HistoryCompactor.summarizeHistory(aiProvider, chatHistory, currentModel)
                if (summary.isNotBlank()) {
                    val formattedNotice = buildString {
                        append("### 📦 Context Compacted\n\n")
                        append("Earlier conversation turns have been summarized to free up working context:\n\n")
                        append(summary)
                    }
                    val summaryMsg = Message(
                        id = UUID.randomUUID().toString(),
                        sessionId = currentSessionId,
                        role = MessageRole.ASSISTANT,
                        content = formattedNotice,
                        timestamp = System.currentTimeMillis()
                    )

                    // Retain the last 2 messages in working history + the new summary
                    val tail = chatHistory.takeLast(2)
                    chatHistory = listOf(
                        ChatMessage(role = ChatMessage.Role.SYSTEM, content = "${HistoryCompactor.COMPACTION_PREFIX}\n$summary")
                    ) + tail

                    messageDao.insert(
                        MessageEntity(
                            id = summaryMsg.id,
                            sessionId = currentSessionId,
                            role = summaryMsg.role.name,
                            content = summaryMsg.content,
                            toolCallsJson = null,
                            toolCallId = null,
                            timestamp = summaryMsg.timestamp
                        )
                    )

                    _state.update { state ->
                        state.copy(
                            messages = state.messages + summaryMsg,
                            isStreaming = false,
                            streamingText = ""
                        )
                    }
                    recalculateContextUsage()
                } else {
                    _state.update { it.copy(isStreaming = false, streamingText = "") }
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Compaction failed", e)
                _state.update { it.copy(isStreaming = false, streamingText = "", error = "Compaction failed: ${e.message}") }
            }
        }
    }

    private suspend fun restoreSession(sessionId: String, treeUri: Uri, name: String, projectId: String) {
        val sessionEntity = sessionDao.getById(sessionId)
        val title = sessionEntity?.title ?: "Chat with $name"
        _state.value = _state.value.copy(
            sessionId = sessionId,
            sessionTitle = title,
            messages = emptyList(),
            pendingChanges = emptyList(),
            error = null
        )

        // Load persisted messages
        val restoredMessages = syncMessagesFromDb(sessionId)

        // Load pending changes
        val pendingEntities = pendingChangeDao.getPendingBySessionList(sessionId)
        val restoredPending = pendingEntities.map { entity ->
            PendingChange(
                id = entity.id,
                sessionId = entity.sessionId,
                filePath = entity.filePath,
                changeType = com.koda.dev.core.model.ChangeType.valueOf(entity.changeType),
                originalContent = entity.originalContent,
                proposedContent = entity.proposedContent,
                createdAt = entity.createdAt,
                status = ChangeStatus.valueOf(entity.status)
            )
        }

        val activeTask = agentWorkManager.activeTaskState.value
        val isThisTaskRunning = activeTask != null && activeTask.sessionId == sessionId && activeTask.isRunning

        _state.value = _state.value.copy(
            messages = restoredMessages,
            pendingChanges = restoredPending,
            isStreaming = isThisTaskRunning,
            isGoalMode = isThisTaskRunning && activeTask.isGoalMode,
            activeStepCount = if (isThisTaskRunning) activeTask.stepCount else 0,
            streamingThinking = if (isThisTaskRunning) activeTask.streamingThinking else "",
            streamingText = if (isThisTaskRunning) activeTask.streamingDelta else ""
        )
    }

    fun steerCurrentTask(text: String) {
        val cleanText = text.trim()
        if (cleanText.isBlank()) return
        val currentSessionId = _state.value.sessionId
        val steerId = UUID.randomUUID().toString()
        val accepted = if (currentSessionId != null) {
            agentWorkManager.sendSteeringMessage(currentSessionId, cleanText, steerId)
        } else {
            false
        }

        if (accepted && currentSessionId != null) {
            // Optimistically display the steering bubble immediately in the chat stream
            val formatted = buildString {
                append("<user_steering_guidance>\n")
                append(cleanText)
                append("\n</user_steering_guidance>")
            }
            val steerMsg = Message(
                id = steerId,
                sessionId = currentSessionId,
                role = MessageRole.USER,
                content = formatted,
                timestamp = System.currentTimeMillis()
            )
            _state.update { state ->
                if (state.messages.any { it.id == steerId }) state else state.copy(messages = state.messages + steerMsg)
            }
        } else if (!accepted && !_state.value.isStreaming) {
            // Task already finished or not running; send as regular next turn
            sendMessage(cleanText)
        }
    }

    fun attachUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val currentList = _state.value.pendingAttachments.toMutableList()
            val rejectionMessages = mutableListOf<String>()
            for (uri in uris) {
                when (val outcome = attachmentReader.readUri(uri, currentList)) {
                    is AttachmentReadOutcome.Added -> currentList.add(outcome.attachment)
                    is AttachmentReadOutcome.Rejected -> rejectionMessages.add("${outcome.fileName}: ${outcome.reason}")
                }
            }
            _state.update { state ->
                state.copy(
                    pendingAttachments = currentList,
                    error = if (rejectionMessages.isNotEmpty()) rejectionMessages.joinToString("\n") else state.error
                )
            }
            recalculateContextUsage()
        }
    }

    fun removePendingAttachment(attachmentId: String) {
        _state.update { state ->
            state.copy(pendingAttachments = state.pendingAttachments.filterNot { it.id == attachmentId })
        }
        recalculateContextUsage()
    }

    fun sendMessage(text: String) {
        val attachments = _state.value.pendingAttachments
        if (text.isBlank() && attachments.isEmpty()) return
        if (_state.value.isStreaming) {
            steerCurrentTask(text)
            return
        }

        val isCompact = text.trim().equals("/compact", ignoreCase = true)
        if (isCompact) {
            compactHistory()
            return
        }

        val isGoal = text.trimStart().startsWith("/goal")
        val cleanGoalPrompt = if (isGoal) text.trimStart().removePrefix("/goal").trim() else text
        val displayPrompt = if (isGoal) cleanGoalPrompt.ifBlank { text } else text

        // Ensure session exists
        val currentSessionId = _state.value.sessionId ?: UUID.randomUUID().toString()
        val currentTitle = _state.value.sessionTitle
        val firstLine = displayPrompt.lines().firstOrNull()?.trim().orEmpty()
        val generatedTitle = firstLine.take(40).trimEnd().ifBlank { null }
            ?: attachments.firstOrNull()?.name
            ?: "New Chat"
        // Don't auto-title from trivial greetings ("hi", "ok"): keep "New Chat"
        // so a later substantive message can still title the session. The
        // isFirstMessage gate is dropped for the same reason — retitling stays
        // eligible on every message while the title is still generic.
        val shouldAutoTitle = (currentTitle.isBlank() || currentTitle == "New Chat" || currentTitle.startsWith("Chat with ")) &&
            (firstLine.length >= 4 || attachments.isNotEmpty())
        val activeTitle = if (shouldAutoTitle) generatedTitle else currentTitle.ifBlank { "New Chat" }

        val userMsg = Message(
            id = UUID.randomUUID().toString(),
            sessionId = currentSessionId,
            role = MessageRole.USER,
            content = text,
            attachments = attachments,
            timestamp = System.currentTimeMillis()
        )

        // If user typed only "/goal" with no objective, show helpful guidance immediately
        if (isGoal && cleanGoalPrompt.isBlank()) {
            val helpMsg = Message(
                id = UUID.randomUUID().toString(),
                sessionId = currentSessionId,
                role = MessageRole.ASSISTANT,
                content = """
                    **Autonomous Goal Mode (`/goal`)**

                    Goal Mode autonomously formulates plans, executes edits across files, and verifies work with tests until your objective is met.

                    To start, specify your objective after `/goal`, for example:
                    • `/goal Create a README.md explaining the codebase architecture`
                    • `/goal Write unit tests for all domain models`
                    • `/goal Refactor network calls to include retry handling`
                """.trimIndent(),
                timestamp = System.currentTimeMillis()
            )
            _state.update {
                it.copy(
                    sessionId = currentSessionId,
                    sessionTitle = activeTitle,
                    messages = it.messages + userMsg + helpMsg,
                    isStreaming = false,
                    isGoalMode = false,
                    streamingThinking = "",
                    streamingText = "",
                    activeTool = null,
                    error = null
                )
            }
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    if (sessionDao.getById(currentSessionId) == null) {
                        sessionDao.upsert(
                            SessionEntity(
                                id = currentSessionId,
                                projectId = _state.value.projectId,
                                title = activeTitle,
                                createdAt = System.currentTimeMillis(),
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }
                } catch (_: Exception) {}
                persistMessage(userMsg)
                persistMessage(helpMsg)
            }
            return
        }

        _state.update {
            it.copy(
                sessionId = currentSessionId,
                sessionTitle = activeTitle,
                messages = it.messages + userMsg,
                isStreaming = true,
                isGoalMode = isGoal,
                streamingThinking = "",
                streamingText = "",
                pendingAttachments = emptyList(),
                activeTool = null,
                error = null
            )
        }

        // Upsert session record in Room
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (sessionDao.getById(currentSessionId) == null) {
                    sessionDao.upsert(
                        SessionEntity(
                            id = currentSessionId,
                            projectId = _state.value.projectId,
                            title = activeTitle,
                            createdAt = System.currentTimeMillis(),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                } else if (shouldAutoTitle) {
                    sessionDao.updateTitle(currentSessionId, activeTitle)
                    if (QuickChatWorkspace.isQuickChat(_state.value.projectId)) {
                        quickChatWorkspaceManager?.renameQuickChat(_state.value.projectId, activeTitle)
                    }
                }
            } catch (e: Exception) {
                Log.w("ChatViewModel", "Could not upsert session record", e)
            }
        }

        val projectId = _state.value.projectId
        val projectName = _state.value.projectName
        val projectUri = _state.value.projectUri

        val promptToSend = if (isGoal) cleanGoalPrompt else text
        val historyPrompt = AgentWorkManager.formatPromptWithAttachments(promptToSend, attachments)
        agentJob?.cancel()
        agentJob = null
        persistMessageAsync(userMsg)
        chatHistory = chatHistory + ChatMessage(ChatMessage.Role.USER, historyPrompt)

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val activeConfig = settingsRepository.getActiveProvider()
                val currentModel = activeConfig?.model?.takeIf { it.isNotBlank() } ?: _state.value.model
                val custom = activeConfig?.systemPrompt?.takeIf { it.isNotBlank() }
                refreshEffectiveSkillsSync()
                val effectiveSystemPrompt = buildSystemPrompt(projectName, custom)

                val taskId = agentWorkManager.startTask(
                    sessionId = currentSessionId,
                    projectId = projectId,
                    projectName = projectName,
                    projectUri = projectUri,
                    prompt = promptToSend,
                    model = currentModel,
                    userMessageId = userMsg.id,
                    isGoalMode = isGoal,
                    systemPrompt = effectiveSystemPrompt,
                    attachments = attachments
                )
                activeTaskId = taskId
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Failed to launch agent task", e)
                _state.update {
                    it.copy(
                        isStreaming = false,
                        isGoalMode = false,
                        error = "Failed to start ${if (isGoal) "Goal Mode" else "Agent"}: ${e.message ?: "Unknown error"}"
                    )
                }
            }
        }
    }

    internal fun buildSystemPrompt(projectName: String, custom: String?): String {
        return buildString {
            if (projectName.isNotBlank()) {
                append("You are an expert coding assistant working within the project '$projectName'.\n")
            } else {
                append("You are an expert coding assistant.\n")
            }
            if (QuickChatWorkspace.isQuickChat(_state.value.projectId)) {
                append("This is an isolated, app-private Quick Chat scratch workspace. You may freely create and run temporary files here; note that these files stay inside Koda Dev and are removed if the user deletes this chat or uninstalls the app.\n")
            }
            append("Use the available tools to inspect, execute commands, and modify files.\n\n")
            append("FILE EDITING RULES:\n")
            append("1. Always use `read_file` to read the file before editing it.\n")
            append("2. When calling `propose_file_edit`:\n")
            append("   - For partial/targeted edits, specify `old_content` with the exact code snippet to replace, and `content` with the replacement code. This preserves all surrounding code.\n")
            append("   - If `old_content` is omitted, `content` MUST be the 100% complete new file content including all unchanged lines. NEVER truncate unchanged code or use placeholders like '// ... existing code ...'.\n")
            append("3. Always preserve existing code structure and indentation.\n")
            append("\nON-DEVICE BUILD & ENVIRONMENT CONSTRAINTS:\n")
            append("- Platform: Android device running Ubuntu 24.04 LTS (PRoot Linux userland).\n")
            append("- Architecture: Always check `uname -m`. If running on aarch64/arm64, standard AGP downloads x86_64 AAPT2 which will fail with 'Exec format error'.\n")
            append("- Bundled ARM64 AAPT2: A native ARM64 AAPT2 binary is pre-bundled in the repository at `tools/bin/arm64-v8a/aapt2`. Gradle automatically detects and uses it via `android.aapt2FromMavenOverride`.\n")
            append("- Pre-Build Inspection Checklist (when asked to build or compile on device):\n")
            append("  1. Run `./scripts/check-env.sh` (or `./build.sh --check`) to inspect available tools, SDK, AAPT2, and RAM.\n")
            append("  2. JDK 21: Required. If missing, install via `apt update && apt install -y openjdk-21-jdk-headless`.\n")
            append("  3. Android SDK: Ensure `ANDROID_HOME` or `local.properties` points to an SDK with API 37 (`platforms/android-37/android.jar`).\n")
            append("  4. Memory Safety: To prevent Android Low Memory Killer (LMK) aborts, always use `./build.sh` or pass `--no-daemon -Dorg.gradle.parallel=false -Dorg.gradle.workers.max=2` when running Gradle.\n")
            append("\nTASK MANAGEMENT & PROCESS CONTROL:\n")
            append("- Long-running commands (e.g. dev servers, file watchers, builds, continuous tests) automatically move to the background after wait_seconds (default 20s).\n")
            append("- You can also pass `is_background: true` to `execute_command` to immediately background a task.\n")
            append("- NEVER PIPE BUILDS/TESTS TO TAIL OR HEAD: Do NOT pipe long-running, test, or build commands to `tail` or `head` (e.g. `bash build.sh 2>&1 | tail -60`). Piping to `tail` buffers until the command exits (EOF), preventing real-time terminal streaming in chat and causing false stall warnings. Run commands directly (e.g. `bash build.sh` or `./test.sh`). Output is automatically capped and managed by the task buffer.\n")
            append("- Use `manage_task` to inspect, control, or kill background tasks:\n")
            append("  * `status`: Check task output, runtime, and status. Pay close attention to [STALL WARNING] (indicates >= 30s of no output).\n")
            append("  * `send_input`: Send input (e.g. 'y', answers, or commands) to interactive processes waiting on stdin.\n")
            append("  * `kill`: Terminate a task immediately if it is frozen, looping, stalled, or no longer needed.\n")
            append("  * `list`: View all currently active background tasks.\n")
            append("- NO BUSY-WAIT POLLING: Do NOT poll `manage_task(action=\"status\")` in a loop while waiting for a background task to complete. Background tasks are already monitored live in the Background Tasks strip in the UI. When a long task (build, test, daemon) is running: check status once to confirm it started cleanly, then provide a concise update to the user and END YOUR TURN (do not execute any more tools). The user can steer you or let you know when to proceed. Never loop calling manage_task(status).\n")
            append("- Concurrency cap: At most 5 background tasks can run simultaneously to avoid Low Memory Killer (LMK).\n")
            append("\nSANDBOXED BROWSER & IN-APP WEB PREVIEW:\n")
            append("- You have a persistent, sandboxed in-app browser shared live with the Web Preview sheet (`browser_navigate`, `browser_snapshot`, `browser_act`, `browser_screenshot`, `browser_reset`).\n")
            append("- By default it can browse BOTH public `https://` websites (docs, search, web apps) AND loopback dev servers (`http://127.0.0.1` / `http://localhost`). Non-loopback cleartext `http://`, `file://`, `content://`, `javascript:`, private LAN IPs (`10.*`, `192.168.*`, `172.16-31.*`), and metadata IPs (`169.254.*`) are blocked by policy.\n")
            append("- Prefer `browser_snapshot` after navigation or actions: it returns shadow-piercing interactive `[ref]` IDs with `@(x,y)` coordinates, visible text, and recent JS console/page errors cleanly.\n")
            append("- On dynamic SPAs (YouTube, ChatGPT): use `browser_act(action=\"type\", ref=..., text=..., submit=true)` or `press_key(key=\"Enter\")` for search/prompt submission, fall back to `tap_at(x, y)` if synthetic `click` does not trigger custom controls, and use `wait(wait_ms=2000)` while responses stream.\n")
            append("- If snapshot reports `[ACTION REQUIRED]` (login wall, Google OAuth block, or CAPTCHA/Turnstile), do not retry blindly — ask the user to open Web Preview (`Watch`) to sign in or verify manually.\n")
            append("- Call `browser_screenshot` when layout, styling, responsiveness, or visual rendering matters.\n")
            append("- Use `browser_reset` to clear isolated sandbox cookies, DOM storage, and history between tasks.\n")
            val skillsPrompt = skillDiscovery?.formatAvailableSkillsPrompt(cachedEffectiveSkills).orEmpty()
            if (skillsPrompt.isNotBlank()) {
                append("\n")
                append(skillsPrompt)
                append("\n")
            }
            if (custom != null) {
                append("\nUser Instructions:\n$custom\n")
            }
        }
    }

    fun killBackgroundTask(taskId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            taskManager.kill(taskId)
        }
    }

    fun sendInputToBackgroundTask(taskId: String, input: String) {
        viewModelScope.launch(Dispatchers.IO) {
            taskManager.sendInput(taskId, input)
        }
    }

    fun getTaskStatus(taskId: String): com.koda.dev.core.terminal.TaskStatusInfo? {
        return taskManager.getStatus(taskId)
    }

    fun cancelGeneration() {
        agentJob?.cancel()
        agentJob = null
        activeTaskId = null
        agentWorkManager.cancelCurrentTask()
        _state.update {
            it.copy(
                isStreaming = false,
                isGoalMode = false,
                streamingThinking = "",
                streamingText = "",
                activeTool = null,
                error = "Generation cancelled"
            )
        }
    }

    /**
     * Union of [current] and [incoming] pending changes, excluding IDs the
     * user already resolved in this ViewModel. AgentWorkManager's task state
     * never drops resolved changes, so without this exclusion a change
     * approved/rejected mid-run would reappear on the next task-state merge.
     * Returns [current] unchanged when nothing new is added.
     */
    private fun mergePendingChanges(
        current: List<PendingChange>,
        incoming: List<PendingChange>
    ): List<PendingChange> {
        if (incoming.isEmpty()) return current
        val resolved = synchronized(resolvedPendingChangeIds) { resolvedPendingChangeIds.toSet() }
        val existingIds = current.map { it.id }.toSet()
        val toAdd = incoming.filter { it.id !in existingIds && it.id !in resolved }
        return if (toAdd.isEmpty()) current else current + toAdd
    }

    private fun conflictOrNull(change: PendingChange, throwable: Throwable?): PendingChangeConflict? {
        val ex = throwable as? PendingChangeConflictException ?: return null
        return PendingChangeConflict(change, ex.conflictingHunks, ex.operation, ex.message ?: "Conflict")
    }

    fun approveChange(change: PendingChange) {
        viewModelScope.launch {
            val result = pendingChangeManager.approve(change)
            if (result.isFailure) {
                val conflict = conflictOrNull(change, result.exceptionOrNull())
                _state.update {
                    it.copy(
                        error = "Failed to apply change: ${result.exceptionOrNull()?.message}",
                        pendingConflict = conflict ?: it.pendingConflict
                    )
                }
            } else {
                resolvedPendingChangeIds.add(change.id)
                _state.update { state ->
                    state.copy(
                        pendingChanges = state.pendingChanges.filter { it.id != change.id },
                        pendingConflict = if (state.pendingConflict?.change?.id == change.id) null else state.pendingConflict
                    )
                }
            }
        }
    }

    fun rejectChange(change: PendingChange, reason: String? = null) {
        viewModelScope.launch {
            val result = pendingChangeManager.reject(change)
            if (result.isFailure) {
                val conflict = conflictOrNull(change, result.exceptionOrNull())
                _state.update {
                    it.copy(
                        error = "Failed to revert change: ${result.exceptionOrNull()?.message}",
                        pendingConflict = conflict ?: it.pendingConflict
                    )
                }
            } else {
                resolvedPendingChangeIds.add(change.id)
                _state.update { state ->
                    state.copy(
                        pendingChanges = state.pendingChanges.filter { it.id != change.id },
                        pendingConflict = if (state.pendingConflict?.change?.id == change.id) null else state.pendingConflict
                    )
                }
                val cleanReason = reason?.trim()?.takeIf { it.isNotEmpty() }
                if (cleanReason != null) {
                    appendRejectionReasonNote(
                        buildRejectionReasonNote(change, cleanReason),
                        sessionId = _state.value.sessionId ?: change.sessionId
                    )
                }
            }
        }
    }

    fun approveFileChanges(changes: List<PendingChange>) {
        if (changes.isEmpty()) return
        viewModelScope.launch {
            val result = pendingChangeManager.approveGroup(changes)
            if (result.isFailure) {
                val conflict = conflictOrNull(changes.first(), result.exceptionOrNull())
                _state.update {
                    it.copy(
                        error = "Failed to apply change: ${result.exceptionOrNull()?.message}",
                        pendingConflict = conflict ?: it.pendingConflict
                    )
                }
            } else {
                val ids = changes.map { it.id }.toSet()
                resolvedPendingChangeIds.addAll(ids)
                _state.update { state ->
                    state.copy(
                        pendingChanges = state.pendingChanges.filterNot { it.id in ids },
                        pendingConflict = if (state.pendingConflict?.change?.id?.let { it in ids } == true) null else state.pendingConflict
                    )
                }
            }
        }
    }

    fun rejectFileChanges(changes: List<PendingChange>, reason: String? = null) {
        if (changes.isEmpty()) return
        viewModelScope.launch {
            val result = pendingChangeManager.rejectGroup(changes)
            if (result.isFailure) {
                val conflict = conflictOrNull(changes.last(), result.exceptionOrNull())
                _state.update {
                    it.copy(
                        error = "Failed to revert change: ${result.exceptionOrNull()?.message}",
                        pendingConflict = conflict ?: it.pendingConflict
                    )
                }
            } else {
                val ids = changes.map { it.id }.toSet()
                resolvedPendingChangeIds.addAll(ids)
                _state.update { state ->
                    state.copy(
                        pendingChanges = state.pendingChanges.filterNot { it.id in ids },
                        pendingConflict = if (state.pendingConflict?.change?.id?.let { it in ids } == true) null else state.pendingConflict
                    )
                }
                val cleanReason = reason?.trim()?.takeIf { it.isNotEmpty() }
                if (cleanReason != null) {
                    val displayChange = com.koda.dev.core.agent.PendingChangeCoalescer
                        .coalesce(changes)
                        .firstOrNull()
                        ?.toDisplayChange()
                        ?: changes.last()
                    appendRejectionReasonNote(
                        buildRejectionReasonNote(displayChange, cleanReason),
                        sessionId = _state.value.sessionId ?: displayChange.sessionId
                    )
                }
            }
        }
    }

    fun approveAllChanges() {
        val sessionId = _state.value.sessionId ?: return
        viewModelScope.launch {
            applyBulkChangeResults(pendingChangeManager.approveAll(sessionId), "apply")
        }
    }

    fun rejectAllChanges(reason: String? = null) {
        val sessionId = _state.value.sessionId ?: return
        viewModelScope.launch {
            applyBulkChangeResults(
                pendingChangeManager.rejectAll(sessionId),
                "revert",
                rejectionReason = reason?.trim()?.takeIf { it.isNotEmpty() },
                rejectionSessionId = sessionId
            )
        }
    }

    fun approveCoalescedHunks(changes: List<PendingChange>, keepHunkIndices: Set<Int>) {
        if (changes.isEmpty()) return
        viewModelScope.launch {
            val result = pendingChangeManager.approveHunks(changes, keepHunkIndices)
            if (result.isFailure) {
                val conflict = conflictOrNull(changes.first(), result.exceptionOrNull())
                _state.update {
                    it.copy(
                        error = "Failed to apply change: ${result.exceptionOrNull()?.message}",
                        pendingConflict = conflict ?: it.pendingConflict
                    )
                }
            } else {
                val ids = changes.map { it.id }.toSet()
                resolvedPendingChangeIds.addAll(ids)
                _state.update { state ->
                    state.copy(
                        pendingChanges = state.pendingChanges.filterNot { it.id in ids },
                        pendingConflict = if (state.pendingConflict?.change?.id?.let { it in ids } == true) null else state.pendingConflict
                    )
                }
            }
        }
    }

    fun dismissPendingConflict() {
        _state.update { it.copy(pendingConflict = null) }
    }

    fun forceApprovePendingConflict() {
        val conflict = _state.value.pendingConflict ?: return
        val change = conflict.change
        viewModelScope.launch {
            val result = pendingChangeManager.forceApprove(change)
            if (result.isFailure) {
                _state.update {
                    it.copy(error = "Failed to apply change: ${result.exceptionOrNull()?.message}")
                }
            } else {
                resolvedPendingChangeIds.add(change.id)
                _state.update { state ->
                    state.copy(
                        pendingChanges = state.pendingChanges.filter { it.id != change.id },
                        pendingConflict = if (state.pendingConflict?.change?.id == change.id) null else state.pendingConflict
                    )
                }
            }
        }
    }

    fun forceRejectPendingConflict() {
        val conflict = _state.value.pendingConflict ?: return
        val change = conflict.change
        viewModelScope.launch {
            val result = pendingChangeManager.forceReject(change)
            if (result.isFailure) {
                _state.update {
                    it.copy(error = "Failed to revert change: ${result.exceptionOrNull()?.message}")
                }
            } else {
                resolvedPendingChangeIds.add(change.id)
                _state.update { state ->
                    state.copy(
                        pendingChanges = state.pendingChanges.filter { it.id != change.id },
                        pendingConflict = if (state.pendingConflict?.change?.id == change.id) null else state.pendingConflict
                    )
                }
            }
        }
    }

    fun undoLastTurn() {
        val sessionId = _state.value.sessionId ?: return
        viewModelScope.launch {
            val result = agentWorkManager.undoLastTurn(sessionId)
            if (result.isFailure) {
                _state.update {
                    it.copy(error = "Failed to undo last turn: ${result.exceptionOrNull()?.message}")
                }
            } else {
                val restoredPaths = result.getOrNull().orEmpty().toSet()
                if (restoredPaths.isNotEmpty()) {
                    // resolvedPendingChangeIds is the mechanism mergePendingChanges
                    // uses to keep resolved changes from resurfacing; adding the
                    // undone changes there is the chatHistory-adjacent pruning.
                    val restoredIds = _state.value.pendingChanges
                        .filter { it.filePath in restoredPaths }
                        .map { it.id }
                    resolvedPendingChangeIds.addAll(restoredIds)
                    _state.update { state ->
                        state.copy(
                            pendingChanges = state.pendingChanges.filterNot { it.filePath in restoredPaths },
                            pendingConflict = if (state.pendingConflict?.change?.filePath?.let { it in restoredPaths } == true) {
                                null
                            } else {
                                state.pendingConflict
                            }
                        )
                    }
                }
            }
        }
    }

    private fun applyBulkChangeResults(
        results: List<PendingChangeActionResult>,
        action: String,
        rejectionReason: String? = null,
        rejectionSessionId: String? = null
    ) {
        val succeededIds = results.filter { it.result.isSuccess }.map { it.change.id }.toSet()
        resolvedPendingChangeIds.addAll(succeededIds)
        val failures = results.filter { it.result.isFailure }
        _state.update { state ->
            state.copy(
                pendingChanges = state.pendingChanges.filterNot { it.id in succeededIds },
                pendingConflict = if (state.pendingConflict?.change?.id?.let { it in succeededIds } == true) null else state.pendingConflict,
                error = if (failures.isNotEmpty()) {
                    val first = failures.first()
                    val reason = first.result.exceptionOrNull()?.message ?: "Unknown error"
                    val more = if (failures.size > 1) " (+${failures.size - 1} more)" else ""
                    "Failed to $action ${first.change.filePath}: $reason$more"
                } else {
                    state.error
                }
            )
        }
        val cleanReason = rejectionReason?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanReason != null) {
            val succeededChanges = results.filter { it.result.isSuccess }.map { it.change }
            if (succeededChanges.isNotEmpty()) {
                appendRejectionReasonNote(
                    buildBulkRejectionReasonNote(succeededChanges, cleanReason),
                    sessionId = rejectionSessionId ?: succeededChanges.first().sessionId
                )
            }
        }
    }

    private fun buildRejectionReasonNote(change: PendingChange, reason: String): String {
        val outcome = when (change.changeType) {
            com.koda.dev.core.model.ChangeType.CREATE ->
                "The created file has been removed"
            com.koda.dev.core.model.ChangeType.DELETE ->
                "The deleted file has been restored to its pre-edit content"
            com.koda.dev.core.model.ChangeType.EDIT ->
                "The file on disk now contains the pre-edit content"
        }
        return "[User rejected the agent's edit to ${change.filePath}. Reason: $reason. " +
            "$outcome; do not re-apply that change unless asked. " +
            "The base content the user kept is ground truth.]"
    }

    private fun buildBulkRejectionReasonNote(changes: List<PendingChange>, reason: String): String {
        val filePaths = changes.map { it.filePath }.distinct().joinToString(", ")
        return "[User rejected the agent's edits to $filePaths. Reason: $reason. " +
            "The files on disk now contain their pre-edit content; " +
            "do not re-apply those changes unless asked. " +
            "The base content the user kept is ground truth.]"
    }

    /**
     * Surfaces a rejection reason as a user-role steering-style note so it
     * reaches the model's context: injected live via [AgentWorkManager]
     * steering when a run is active, and otherwise (canonically) through the
     * persisted message history that the next task is rebuilt from.
     */
    private fun appendRejectionReasonNote(note: String, sessionId: String?) {
        val cleanNote = note.trim()
        val resolvedSessionId = sessionId?.takeIf { it.isNotBlank() } ?: _state.value.sessionId
        if (cleanNote.isBlank() || resolvedSessionId.isNullOrBlank()) return
        val formatted = buildString {
            append("<user_steering_guidance>\n")
            append(cleanNote)
            append("\n</user_steering_guidance>")
        }
        if (_state.value.messages.any { it.content == formatted || it.content == cleanNote }) return
        val noteId = UUID.randomUUID().toString()
        val noteMessage = Message(
            id = noteId,
            sessionId = resolvedSessionId,
            role = MessageRole.USER,
            content = formatted,
            timestamp = System.currentTimeMillis()
        )
        _state.update { state ->
            if (state.messages.any { it.id == noteId || it.content == formatted }) {
                state
            } else {
                state.copy(messages = state.messages + noteMessage)
            }
        }
        val steered = agentWorkManager.sendSteeringMessage(resolvedSessionId, cleanNote, noteId)
        // Persist unconditionally: AgentWorkManager rebuilds the next turn's
        // history from the DB, and MessageDao inserts REPLACE on the shared
        // id, so the live-steering persist (when drained) stays idempotent.
        persistMessageAsync(noteMessage)
        if (!steered) {
            chatHistory = chatHistory + ChatMessage(ChatMessage.Role.USER, formatted)
        }
    }

    fun setModel(model: String) {
        _state.value = _state.value.copy(model = model)
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    fun startNewSession() {
        val treeUri = _state.value.projectUri
        val name = _state.value.projectName
        val projectId = _state.value.projectId
        cancelGeneration()
        viewModelScope.launch {
            if (treeUri != null) {
                createNewSession(treeUri, name, projectId)
            } else {
                val newSessionId = UUID.randomUUID().toString()
                _state.value = _state.value.copy(
                    sessionId = newSessionId,
                    sessionTitle = "New Chat",
                    messages = emptyList(),
                    pendingChanges = emptyList(),
                    error = null
                )
                chatHistory = emptyList()
                try {
                    sessionDao.upsert(
                        SessionEntity(
                            id = newSessionId,
                            projectId = "",
                            title = "New Chat",
                            createdAt = System.currentTimeMillis(),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                } catch (_: Exception) {}
            }
        }
    }

    fun switchSession(sessionId: String) {
        if (sessionId == _state.value.sessionId) return
        val treeUri = _state.value.projectUri ?: return
        val name = _state.value.projectName
        val projectId = _state.value.projectId
        cancelGeneration()
        viewModelScope.launch {
            restoreSession(sessionId, treeUri, name, projectId)
        }
    }

    fun createFreshQuickChat(onReady: (String) -> Unit) {
        val manager = quickChatWorkspaceManager ?: return
        viewModelScope.launch {
            val workspace = manager.createQuickChat()
            onReady(workspace.id)
        }
    }

    fun renameSession(sessionId: String, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            try {
                sessionDao.updateTitle(sessionId, trimmed)
                if (QuickChatWorkspace.isQuickChat(_state.value.projectId)) {
                    quickChatWorkspaceManager?.renameQuickChat(_state.value.projectId, trimmed)
                }
            } catch (_: Exception) {}
            if (_state.value.sessionId == sessionId) {
                _state.value = _state.value.copy(sessionTitle = trimmed)
            }
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            val isCurrent = _state.value.sessionId == sessionId
            try {
                sessionDao.deleteById(sessionId)
            } catch (_: Exception) {}
            if (isCurrent) {
                val remaining = _state.value.sessions.filter { it.id != sessionId }
                if (remaining.isNotEmpty()) {
                    val next = remaining.first()
                    val treeUri = _state.value.projectUri ?: return@launch
                    restoreSession(next.id, treeUri, _state.value.projectName, _state.value.projectId)
                } else {
                    val treeUri = _state.value.projectUri
                    if (treeUri != null) {
                        createNewSession(treeUri, _state.value.projectName, _state.value.projectId)
                    } else {
                        startNewSession()
                    }
                }
            }
        }
    }

    private fun persistMessageAsync(message: Message) {
        viewModelScope.launch(Dispatchers.IO) {
            persistMessage(message)
        }
    }

    internal suspend fun persistMessage(message: Message) {
        // Bind the row to the message's own session. The active session may have changed while
        // this write was queued (for example, the deferred /goal guidance path).
        val sessionId = message.sessionId
        val projectId = _state.value.projectId
        val sessionTitle = _state.value.sessionTitle
        try {
            // Ensure session exists
            if (sessionDao.getById(sessionId) == null) {
                sessionDao.upsert(
                    SessionEntity(
                        id = sessionId,
                        projectId = projectId,
                        title = sessionTitle.ifBlank { "New Chat" },
                        createdAt = System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }

            val toolCallsJson = if (message.toolCalls.isNotEmpty()) {
                Json.encodeToString(
                    kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.json.JsonElement.serializer()),
                    message.toolCalls.map { tc ->
                        buildJsonObject {
                            put("id", tc.id)
                            put("name", tc.name)
                            put("arguments", tc.arguments)
                            if (tc.result != null) put("result", tc.result)
                        }
                    }
                )
            } else null

            messageDao.insert(
                MessageEntity(
                    id = message.id,
                    sessionId = sessionId,
                    role = message.role.name,
                    content = message.content,
                    thinking = message.thinking,
                    attachmentsJson = serializeAttachments(message.attachments),
                    toolCallsJson = toolCallsJson,
                    toolCallId = message.toolCallId,
                    timestamp = message.timestamp
                )
            )
        } catch (e: Exception) {
            Log.w("ChatViewModel", "Could not persist message", e)
        }
    }

    private fun serializeAttachments(attachments: List<ChatAttachment>): String? {
        if (attachments.isEmpty()) return null
        return try {
            Json.encodeToString(attachments)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseAttachments(json: String?): List<ChatAttachment> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            Json.decodeFromString<List<ChatAttachment>>(json)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseToolCalls(json: String): List<ToolCallData> {
        return try {
            val array = Json.parseToJsonElement(json).jsonArray
            array.map { element ->
                val obj = element.jsonObject
                ToolCallData(
                    id = obj["id"]?.jsonPrimitive?.content ?: "",
                    name = obj["name"]?.jsonPrimitive?.content ?: "",
                    arguments = obj["arguments"]?.jsonPrimitive?.content ?: "",
                    result = obj["result"]?.jsonPrimitive?.content
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun refreshSkills() {
        skillDelegate?.refreshInstalled()
        viewModelScope.launch(Dispatchers.IO) {
            refreshEffectiveSkillsSync()
        }
    }

    fun updateSkillSearchQuery(query: String) {
        skillDelegate?.updateSearchQuery(query)
    }

    fun searchSkillRepos() {
        skillDelegate?.searchGitHubRepos()
    }

    fun openSkillSearchRepo(repo: GitHubRepoSearchResult) {
        skillDelegate?.openSearchRepo(repo)
    }

    fun updateSkillSourceInput(input: String) {
        skillDelegate?.updateSourceInput(input)
    }

    fun discoverSkillsFromSource() {
        skillDelegate?.discoverFromSource()
    }

    fun selectCuratedSkill(entry: CuratedSkillEntry) {
        skillDelegate?.selectCuratedSkill(entry)
    }

    fun toggleSkillCandidate(slug: String) {
        skillDelegate?.toggleCandidateSelection(slug)
    }

    fun installSelectedSkills() {
        skillDelegate?.installSelectedCandidates {
            refreshEffectiveSkillsSync()
        }
    }

    fun clearDiscoveredSkills() {
        skillDelegate?.clearDiscovered()
    }

    fun toggleInstalledSkill(slug: String, enabled: Boolean) {
        skillDelegate?.toggleInstalledSkill(slug, enabled) {
            refreshEffectiveSkillsSync()
        }
    }

    fun updateInstalledSkill(skill: InstalledSkill) {
        skillDelegate?.updateInstalledSkill(skill) {
            refreshEffectiveSkillsSync()
        }
    }

    fun removeInstalledSkill(slug: String) {
        skillDelegate?.removeInstalledSkill(slug) {
            refreshEffectiveSkillsSync()
        }
    }

    fun readInstalledSkillPreview(skill: InstalledSkill): String? {
        return skillDiscovery?.resolveSkillFile(resolveProjectDir(), skill.slug)?.content
    }

    private fun refreshEffectiveSkillsSync() {
        val disc = skillDiscovery ?: return
        val effective = runCatching { disc.getEffectiveEnabledSkills(resolveProjectDir()) }.getOrDefault(emptyList())
        cachedEffectiveSkills = effective
        _state.update { it.copy(effectiveEnabledSkillCount = effective.size) }
    }

    private fun resolveProjectDir(): File? {
        val uri = _state.value.projectUri ?: return null
        val file = FileProjectFileSystem.uriToFile(uri)
        return if (file.exists() && file.isDirectory) file else null
    }
}
