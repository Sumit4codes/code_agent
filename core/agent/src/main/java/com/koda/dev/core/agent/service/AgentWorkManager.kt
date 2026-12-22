package com.koda.dev.core.agent.service

import android.content.Context
import android.net.Uri
import android.util.Log
import com.koda.dev.core.agent.AgentContext
import com.koda.dev.core.agent.AgentEvent
import com.koda.dev.core.agent.AgentOrchestrator
import com.koda.dev.core.agent.ContentHash
import com.koda.dev.core.agent.mimeTypeForFileName
import com.koda.dev.core.agent.resolveOrCreateParent
import com.koda.dev.core.agent.PendingChangeManager
import com.koda.dev.core.agent.ToolExecutor
import com.koda.dev.core.ai.ChatMessage
import com.koda.dev.core.ai.ImageAttachment
import com.koda.dev.core.data.MessageDao
import com.koda.dev.core.data.MessageEntity
import com.koda.dev.core.data.PendingChangeDao
import com.koda.dev.core.data.PendingChangeEntity
import com.koda.dev.core.data.ProjectDao
import com.koda.dev.core.data.SessionDao
import com.koda.dev.core.files.ProjectFileSystem
import com.koda.dev.core.model.AttachmentType
import com.koda.dev.core.model.ChangeStatus
import com.koda.dev.core.model.ChangeType
import com.koda.dev.core.model.ChatAttachment
import com.koda.dev.core.model.PendingChange
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class AgentTaskState(
    val taskId: String,
    val sessionId: String,
    val projectId: String,
    val projectName: String,
    val userPrompt: String,
    val userMessageId: String? = null,
    val isGoalMode: Boolean = false,
    val stepCount: Int = 0,
    val currentAction: String = "Initializing...",
    val streamingThinking: String = "",
    val streamingDelta: String = "",
    val isRunning: Boolean = true,
    val isCancelled: Boolean = false,
    val completedSuccessfully: Boolean? = null,
    val error: String? = null,
    val startTimeMs: Long = System.currentTimeMillis(),
    val durationMs: Long = 0L,
    val pendingChanges: List<PendingChange> = emptyList(),
    val attachments: List<ChatAttachment> = emptyList()
)

@Singleton
class AgentWorkManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val agentOrchestrator: AgentOrchestrator,
    private val toolExecutor: ToolExecutor,
    private val pendingChangeManager: PendingChangeManager,
    private val messageDao: MessageDao,
    private val pendingChangeDao: PendingChangeDao,
    private val sessionDao: SessionDao,
    private val projectDao: ProjectDao,
    private val fileSystem: ProjectFileSystem,
    // Default value keeps manual constructions in tests (which cannot be
    // updated here) compiling; Hilt ignores the default and provides the
    // @Singleton TurnSnapshotStore binding instead.
    private val turnSnapshotStore: TurnSnapshotStore = TurnSnapshotStore(),
    var ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val _activeTaskState = MutableStateFlow<AgentTaskState?>(null)
    val activeTaskState: StateFlow<AgentTaskState?> = _activeTaskState.asStateFlow()

    private val _liveEvents = MutableSharedFlow<AgentEvent>(
        extraBufferCapacity = 1024,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )
    val liveEvents: SharedFlow<AgentEvent> = _liveEvents.asSharedFlow()

    /**
     * Project root most recently passed to [startTask]. [executeTask] does not
     * receive the root uri, so turn-snapshot capture (and undo) resolve the
     * workspace through this binding. Null when no task has bound a project
     * (or a task started without a project uri); undo fails in that state.
     */
    @Volatile
    private var boundProjectUri: Uri? = null

    private val steeringInbox = com.koda.dev.core.agent.SteeringInbox()
    private var activeJob: Job? = null
    val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    fun startTask(
        sessionId: String,
        projectId: String,
        projectName: String,
        projectUri: Uri?,
        prompt: String,
        model: String,
        userMessageId: String? = null,
        isGoalMode: Boolean = false,
        systemPrompt: String? = null,
        temperature: Float = 0.7f,
        attachments: List<ChatAttachment> = emptyList()
    ): String {
        // Cancel in-flight job if any, but do not send stop intent to service since we are starting a new task
        activeJob?.cancel()
        activeJob = null
        steeringInbox.clear()

        val taskId = UUID.randomUUID().toString()
        val initialTask = AgentTaskState(
            taskId = taskId,
            sessionId = sessionId,
            projectId = projectId,
            projectName = projectName,
            userPrompt = prompt,
            userMessageId = userMessageId,
            isGoalMode = isGoalMode,
            stepCount = 0,
            currentAction = if (isGoalMode) "Starting autonomous goal..." else "Thinking...",
            isRunning = true,
            startTimeMs = System.currentTimeMillis(),
            attachments = attachments
        )
        _activeTaskState.value = initialTask

        boundProjectUri = projectUri
        if (projectUri != null) {
            toolExecutor.bind(fileSystem, projectUri)
            pendingChangeManager.bind(fileSystem, projectUri)
        }

        try {
            KodaWorkService.startWork(context, taskId, projectName, prompt, isGoalMode)
        } catch (e: Throwable) {
            Log.w("AgentWorkManager", "Could not start KodaWorkService", e)
        }

        activeJob = coroutineScope.launch(ioDispatcher) {
            executeTask(initialTask, model, temperature, systemPrompt)
        }

        return taskId
    }

    fun cancelCurrentTask() {
        activeJob?.cancel()
        activeJob = null
        steeringInbox.clear()
        val current = _activeTaskState.value
        if (current != null && current.isRunning) {
            val duration = System.currentTimeMillis() - current.startTimeMs
            _activeTaskState.value = current.copy(
                isRunning = false,
                isCancelled = true,
                currentAction = "Cancelled by user",
                durationMs = duration
            )
        }
        try {
            KodaWorkService.stopWork(context)
        } catch (_: Throwable) {}
    }

    /**
     * Cancels the active task if it is still running for a DIFFERENT project
     * than [projectId]. ToolExecutor/PendingChangeManager are singletons that
     * get rebound on project open; without this, an in-flight task for another
     * project would resolve its next tool calls against the newly bound
     * filesystem and silently edit the wrong project. Re-opening the same
     * project is a no-op: the rebind is harmless (same root) and the task
     * keeps running.
     *
     * @return true if a mismatched running task was cancelled; false when
     *         nothing was cancelled (no active task, task already finished,
     *         or the task belongs to the same project).
     */
    fun cancelTaskIfProjectMismatch(projectId: String): Boolean {
        val current = _activeTaskState.value ?: return false
        if (!current.isRunning || current.projectId == projectId) return false
        cancelCurrentTask()
        return true
    }

    /**
     * Enqueue a live mid-run steering message to the active running task.
     * Returns true if a running task matches the session and accepted the guidance.
     */
    fun sendSteeringMessage(sessionId: String, message: String, messageId: String = UUID.randomUUID().toString()): Boolean {
        val activeTask = _activeTaskState.value
        if (activeTask != null && activeTask.isRunning && activeTask.sessionId == sessionId) {
            steeringInbox.send(message, messageId)
            _activeTaskState.update { current ->
                current?.copy(currentAction = "Applying user guidance...")
            }
            return true
        }
        return false
    }

    private suspend fun executeTask(
        task: AgentTaskState,
        model: String,
        temperature: Float,
        systemPrompt: String?
    ) {
        val streamBuffer = StringBuilder()
        // Pending changes seen live via events, so they survive
        // cancellation/failure of the run (when no AgentRunResult returns).
        // Declared outside the try so the catch blocks can attach them.
        val livePendingChanges = java.util.Collections.synchronizedList(mutableListOf<PendingChange>())

        try {
            // F-02: snapshot the workspace BEFORE the orchestrator runs so
            // undoLastTurn() can restore to this turn's starting state.
            // Best-effort only: capture failures are logged and swallowed
            // inside captureTurnSnapshot() and must never fail the task.
            captureTurnSnapshot(task.sessionId)

            // Reconstruct chat history from DB. ChatViewModel may still be inserting the same
            // user turn in parallel, so identify it by the shared ID when available.
            val existingEntities = messageDao.getBySessionList(task.sessionId)
            val persistedUserMessage = if (task.userMessageId != null) {
                existingEntities.find { it.id == task.userMessageId }
            } else {
                existingEntities.lastOrNull()?.takeIf {
                    it.role == "USER" && (
                        it.content.trim() == task.userPrompt.trim() ||
                        it.content.trim().removePrefix("/goal").trim() == task.userPrompt.trim()
                    )
                }
            }

            val historyEntities = if (persistedUserMessage != null) {
                existingEntities.filterNot { it.id == persistedUserMessage.id }
            } else {
                existingEntities
            }

            val rawHistory = historyEntities.map { entity ->
                val toolCalls = parseToolCalls(entity.toolCallsJson)
                val entityAttachments = parseAttachments(entity.attachmentsJson)
                val entityContent = if (entity.role == "USER" && entityAttachments.isNotEmpty()) {
                    formatPromptWithAttachments(entity.content, entityAttachments)
                } else {
                    entity.content
                }
                ChatMessage(
                    role = when (entity.role) {
                        "USER" -> ChatMessage.Role.USER
                        "ASSISTANT" -> ChatMessage.Role.ASSISTANT
                        "TOOL" -> ChatMessage.Role.TOOL
                        "SYSTEM" -> ChatMessage.Role.SYSTEM
                        else -> ChatMessage.Role.USER
                    },
                    content = entityContent,
                    toolCalls = toolCalls,
                    toolCallId = entity.toolCallId
                )
            }
            val history = com.koda.dev.core.agent.ContextHygiene.sliceAfterCompaction(rawHistory)

            // Ensure session exists in DB to prevent foreign key violations
            try {
                if (sessionDao.getById(task.sessionId) == null) {
                    sessionDao.upsert(
                        com.koda.dev.core.data.SessionEntity(
                            id = task.sessionId,
                            projectId = task.projectId,
                            title = task.userPrompt.lines().firstOrNull()?.take(40)?.trim()?.ifBlank { "New Chat" } ?: "New Chat",
                            createdAt = System.currentTimeMillis(),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            } catch (e: Exception) {
                Log.w("AgentWorkManager", "Failed to ensure session entity", e)
            }

            // Persist the user message if not already persisted
            if (persistedUserMessage == null) {
                val userMsgEntity = MessageEntity(
                    id = task.userMessageId ?: UUID.randomUUID().toString(),
                    sessionId = task.sessionId,
                    role = "USER",
                    content = task.userPrompt,
                    attachmentsJson = serializeAttachments(task.attachments),
                    toolCallsJson = null,
                    toolCallId = null,
                    timestamp = System.currentTimeMillis()
                )
                try {
                    messageDao.insert(userMsgEntity)
                } catch (e: Exception) {
                    Log.w("AgentWorkManager", "Failed to insert user message entity", e)
                }
            }

            val contextObj = AgentContext(
                sessionId = task.sessionId,
                projectId = task.projectId,
                history = history
            )

            val promptForAgent = formatPromptWithAttachments(task.userPrompt, task.attachments)
            val userImagesForTurn = loadImagesForTurn(task.attachments)

            var stepCounter = 0
            var lastAssistantMessageId: String? = null
            val lastAssistantAttachments = mutableListOf<com.koda.dev.core.model.ChatAttachment>()
            val insertJobs = java.util.Collections.synchronizedList(mutableListOf<Job>())
            val thinkingBuffer = StringBuilder()

            val result = agentOrchestrator.run(
                userMessage = promptForAgent,
                context = contextObj,
                model = model,
                temperature = temperature,
                systemPrompt = systemPrompt,
                isGoalMode = task.isGoalMode,
                userImages = userImagesForTurn,
                steeringInbox = steeringInbox,
                onDelta = { delta ->
                    streamBuffer.append(delta)
                    val currentText = streamBuffer.toString()
                    _activeTaskState.update { it?.copy(streamingDelta = currentText) }
                },
                onEvent = { event ->
                    _liveEvents.tryEmit(event)
                    when (event) {
                        is AgentEvent.ThinkingDelta -> {
                            thinkingBuffer.append(event.text)
                            val currentThinking = thinkingBuffer.toString()
                            _activeTaskState.update { it?.copy(streamingThinking = currentThinking) }
                        }
                        is AgentEvent.ToolCallStart -> {
                            thinkingBuffer.clear()
                            streamBuffer.clear()
                            stepCounter++
                            val actionDesc = formatToolAction(event.toolName, event.arguments)
                            _activeTaskState.update { current ->
                                current?.copy(
                                    stepCount = stepCounter,
                                    currentAction = actionDesc,
                                    streamingThinking = "",
                                    streamingDelta = ""
                                )
                            }
                        }
                        is AgentEvent.ToolCallComplete -> {
                            _activeTaskState.update { current ->
                                current?.copy(currentAction = "Completed step $stepCounter")
                            }
                            val targetMsgId = lastAssistantMessageId
                            if (event.attachments.isNotEmpty() && targetMsgId != null) {
                                val existingIds = lastAssistantAttachments.mapTo(mutableSetOf()) { it.id }
                                for (att in event.attachments) {
                                    if (existingIds.add(att.id)) {
                                        lastAssistantAttachments.add(att)
                                    }
                                }
                                val json = serializeAttachments(lastAssistantAttachments.toList())
                                val job = coroutineScope.launch(ioDispatcher) {
                                    try {
                                        messageDao.updateAttachmentsJson(targetMsgId, json)
                                    } catch (e: Exception) {
                                        Log.w("AgentWorkManager", "Failed to update message attachmentsJson", e)
                                    }
                                }
                                insertJobs.add(job)
                            }
                        }
                        is AgentEvent.PendingChangeCreated -> {
                            val boundChange = event.change.copy(sessionId = task.sessionId)
                            livePendingChanges.add(boundChange)
                            _activeTaskState.update { current ->
                                current?.copy(
                                    pendingChanges = (current.pendingChanges + boundChange)
                                        .distinctBy { it.id }
                                )
                            }
                            // Persist immediately (not at run end) so the change
                            // is reviewable/rollback-able even if the run is
                            // cancelled or fails part-way through a long task.
                            val job = coroutineScope.launch(ioDispatcher) {
                                try {
                                    pendingChangeManager.addChange(boundChange)
                                } catch (e: Exception) {
                                    Log.w("AgentWorkManager", "Failed to persist live pending change", e)
                                }
                            }
                            insertJobs.add(job)
                        }
                        is AgentEvent.MessageAdded -> {
                            thinkingBuffer.clear()
                            streamBuffer.clear()
                            _activeTaskState.update { current ->
                                current?.copy(streamingThinking = "", streamingDelta = "")
                            }
                            val msg = event.message
                            if (msg.role == ChatMessage.Role.ASSISTANT) {
                                lastAssistantMessageId = event.messageId
                                lastAssistantAttachments.clear()
                            }
                            val entity = MessageEntity(
                                id = event.messageId,
                                sessionId = task.sessionId,
                                role = when (msg.role) {
                                    ChatMessage.Role.USER -> "USER"
                                    ChatMessage.Role.ASSISTANT -> "ASSISTANT"
                                    ChatMessage.Role.TOOL -> "TOOL"
                                    ChatMessage.Role.SYSTEM -> "SYSTEM"
                                },
                                content = msg.content,
                                thinking = msg.thinking,
                                toolCallsJson = serializeToolCalls(msg.toolCalls),
                                toolCallId = msg.toolCallId,
                                timestamp = System.currentTimeMillis()
                            )
                            val job = coroutineScope.launch(ioDispatcher) {
                                try {
                                    messageDao.insert(entity)
                                } catch (e: Exception) {
                                    Log.w("AgentWorkManager", "Failed to insert message entity", e)
                                }
                            }
                            insertJobs.add(job)
                        }
                        is AgentEvent.WaitingForTasks -> {
                            _activeTaskState.update { current ->
                                current?.copy(currentAction = event.summary)
                            }
                        }
                        is AgentEvent.ContextCompacted -> {
                            thinkingBuffer.clear()
                            streamBuffer.clear()
                            _activeTaskState.update { current ->
                                current?.copy(streamingThinking = "", streamingDelta = "")
                            }
                            val msg = event.noticeMessage
                            val entity = MessageEntity(
                                id = event.noticeMessageId,
                                sessionId = task.sessionId,
                                role = "ASSISTANT",
                                content = msg.content,
                                toolCallsJson = null,
                                toolCallId = null,
                                timestamp = System.currentTimeMillis()
                            )
                            val job = coroutineScope.launch(ioDispatcher) {
                                try {
                                    messageDao.insert(entity)
                                } catch (e: Exception) {
                                    Log.w("AgentWorkManager", "Failed to insert auto-compaction notice entity", e)
                                }
                            }
                            insertJobs.add(job)
                        }
                        else -> {}
                    }
                }
            )

            // Ensure all asynchronous message inserts have settled before marking task complete
            try {
                insertJobs.joinAll()
            } catch (_: Exception) {}

            // Persist and register pending changes
            for (pc in result.pendingChanges) {
                try {
                    val boundChange = pc.copy(sessionId = task.sessionId)
                    pendingChangeManager.addChange(boundChange)
                    val pcEntity = PendingChangeEntity(
                        id = boundChange.id,
                        sessionId = task.sessionId,
                        filePath = boundChange.filePath,
                        changeType = boundChange.changeType.name,
                        originalContent = boundChange.originalContent,
                        proposedContent = boundChange.proposedContent,
                        createdAt = boundChange.createdAt,
                        status = boundChange.status.name,
                        originalHash = ContentHash.sha256Hex(boundChange.originalContent),
                        proposedHash = ContentHash.sha256Hex(boundChange.proposedContent)
                    )
                    pendingChangeDao.upsert(pcEntity)
                } catch (e: Exception) {
                    Log.w("AgentWorkManager", "Failed to upsert pending change entity", e)
                }
            }

            val duration = System.currentTimeMillis() - task.startTimeMs
            val lastAssistantMsg = result.newMessages.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }
            val errorText = lastAssistantMsg?.content?.takeIf { it.startsWith("Error: ") }?.removePrefix("Error: ")?.trim()
            val hasError = errorText != null

            _activeTaskState.update { current ->
                current?.copy(
                    isRunning = false,
                    completedSuccessfully = !hasError,
                    error = errorText,
                    currentAction = if (hasError) "Failed: $errorText" else "Completed in ${formatDuration(duration)}",
                    streamingDelta = "",
                    durationMs = duration,
                    pendingChanges = (livePendingChanges + result.pendingChanges).distinctBy { it.id }
                )
            }

            try {
                if (hasError && errorText != null) {
                    KodaWorkService.failWork(
                        context = context,
                        projectName = task.projectName,
                        errorMessage = errorText
                    )
                } else {
                    KodaWorkService.completeWork(
                        context = context,
                        projectName = task.projectName,
                        changesCount = result.pendingChanges.size,
                        durationMs = duration
                    )
                }
            } catch (_: Throwable) {}

        } catch (e: CancellationException) {
            val duration = System.currentTimeMillis() - task.startTimeMs
            _activeTaskState.update { current ->
                current?.copy(
                    isRunning = false,
                    isCancelled = true,
                    currentAction = "Task cancelled",
                    streamingDelta = "",
                    durationMs = duration,
                    pendingChanges = synchronized(livePendingChanges) { livePendingChanges.toList() }
                )
            }
            try {
                KodaWorkService.cancelWork(context)
            } catch (_: Throwable) {}
        } catch (e: Throwable) {
            Log.e("AgentWorkManager", "Task failed with exception", e)
            val duration = System.currentTimeMillis() - task.startTimeMs
            val errorMsg = e.message ?: e.javaClass.simpleName
            _activeTaskState.update { current ->
                current?.copy(
                    isRunning = false,
                    completedSuccessfully = false,
                    error = errorMsg,
                    currentAction = "Failed: $errorMsg",
                    streamingDelta = "",
                    durationMs = duration,
                    pendingChanges = synchronized(livePendingChanges) { livePendingChanges.toList() }
                )
            }
            try {
                KodaWorkService.failWork(
                    context = context,
                    projectName = task.projectName,
                    errorMessage = errorMsg
                )
            } catch (_: Throwable) {}
        }
    }

    // ---- F-02 turn snapshot capture / undo ---------------------------------

    /** Counters collected during one [walkProjectFiles] pass, for logging. */
    private class SnapshotWalkMetrics {
        var totalBytes: Long = 0
        var skippedDirs: Int = 0
        var skippedOversized: Int = 0
        var skippedUnreadable: Int = 0
        var skippedOverTotalCap: Int = 0
        var skippedInvalidPath: Int = 0
        var dirListFailures: Int = 0
        val visitedDirUris = mutableSetOf<String>()
        /** Existing files skipped due to size caps/unreadable content (rel paths). */
        val skippedPaths = mutableSetOf<String>()
    }

    private data class ProjectWalk(
        val files: Map<String, String>,
        /** False when even the root directory could not be listed. */
        val rootListed: Boolean,
        val metrics: SnapshotWalkMetrics,
        /** Existing files the walk saw but skipped; undo must never delete these. */
        val skippedPaths: Set<String> = emptySet()
    )

    /**
     * Captures the bound project's workspace into [turnSnapshotStore] for
     * [sessionId], replacing any previous snapshot. Best-effort: any failure
     * (no bound project, root listing failure, walk exception) is logged,
     * clears the session snapshot, and never propagates to the caller.
     * [CancellationException] is rethrown so task cancellation still works.
     */
    private suspend fun captureTurnSnapshot(sessionId: String) {
        val rootUri = boundProjectUri
        if (rootUri == null) {
            Log.w("AgentWorkManager", "No bound project; skipping turn snapshot for session $sessionId")
            turnSnapshotStore.clear(sessionId)
            return
        }
        try {
            val walk = walkProjectFiles(rootUri)
            if (!walk.rootListed) {
                Log.w(
                    "AgentWorkManager",
                    "Turn snapshot root listing failed for session $sessionId; continuing with no snapshot"
                )
                turnSnapshotStore.clear(sessionId)
                return
            }
            turnSnapshotStore.capture(sessionId, walk.files, walk.skippedPaths)
            val m = walk.metrics
            Log.i(
                "AgentWorkManager",
                "Turn snapshot captured for session $sessionId: ${walk.files.size} files " +
                    "(${m.totalBytes} bytes); skippedDirs=${m.skippedDirs}, " +
                    "skippedOversized=${m.skippedOversized}, skippedUnreadable=${m.skippedUnreadable}, " +
                    "skippedOverTotalCap=${m.skippedOverTotalCap}, skippedInvalidPath=${m.skippedInvalidPath}, " +
                    "dirListFailures=${m.dirListFailures}"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AgentWorkManager", "Failed to capture turn snapshot for session $sessionId", e)
            turnSnapshotStore.clear(sessionId)
        }
    }

    /**
     * Walks the project tree under [rootUri] collecting readable text files
     * keyed by project-relative path. Rules: directories named in
     * [SNAPSHOT_SKIPPED_DIR_NAMES] are not descended into; files over
     * [MAX_SNAPSHOT_FILE_BYTES] or pushing the total past
     * [MAX_SNAPSHOT_TOTAL_BYTES] are skipped; unreadable/binary files
     * (`readTextFile` returns null or throws) are skipped. Per-directory
     * listing failures skip that subtree instead of failing the walk.
     *
     * Note files skipped here are absent from the result, so a later undo
     * cannot restore them. Capture-side skips are recorded in
     * [ProjectWalk.skippedPaths] and passed to the snapshot so undo never
     * mistakes them for turn-created files and deletes them.
     */
    private suspend fun walkProjectFiles(rootUri: Uri): ProjectWalk {
        val files = LinkedHashMap<String, String>()
        val metrics = SnapshotWalkMetrics()
        metrics.visitedDirUris.add(rootUri.toString())
        val rootListed = walkProjectDir(
            dirUri = rootUri,
            rootUri = rootUri,
            relPrefix = "",
            depth = 0,
            files = files,
            metrics = metrics
        )
        return ProjectWalk(
            files = files,
            rootListed = rootListed,
            metrics = metrics,
            skippedPaths = metrics.skippedPaths.toSet()
        )
    }

    private suspend fun walkProjectDir(
        dirUri: Uri,
        rootUri: Uri,
        relPrefix: String,
        depth: Int,
        files: MutableMap<String, String>,
        metrics: SnapshotWalkMetrics
    ): Boolean {
        val children = try {
            fileSystem.listChildren(dirUri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            metrics.dirListFailures++
            Log.w("AgentWorkManager", "Turn snapshot: failed to list $dirUri; skipping subtree", e)
            return false
        }
        for (child in children) {
            val name = child.name
            if (name.isBlank() || name == "." || name == ".." || '/' in name || '\\' in name) {
                metrics.skippedInvalidPath++
                continue
            }
            val nameChain = if (relPrefix.isEmpty()) name else "$relPrefix/$name"
            val relPath = deriveSnapshotRelPath(child.uri, rootUri, nameChain)
            if (relPath == null) {
                metrics.skippedInvalidPath++
                continue
            }
            if (child.isDirectory) {
                if (name in SNAPSHOT_SKIPPED_DIR_NAMES) {
                    metrics.skippedDirs++
                    continue
                }
                if (depth + 1 > MAX_SNAPSHOT_DEPTH) {
                    metrics.skippedDirs++
                    continue
                }
                // Guards symlink loops that resolve back to an already-walked dir.
                if (!metrics.visitedDirUris.add(child.uri.toString())) continue
                walkProjectDir(child.uri, rootUri, relPath, depth + 1, files, metrics)
            } else {
                var declaredSize = child.size
                if (declaredSize == null) {
                    declaredSize = try {
                        fileSystem.fileSize(child.uri)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
                if (declaredSize != null && declaredSize > MAX_SNAPSHOT_FILE_BYTES) {
                    metrics.skippedOversized++
                    metrics.skippedPaths.add(relPath)
                    continue
                }
                val content = try {
                    fileSystem.readTextFile(child.uri)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (content == null) {
                    // Unreadable or binary content.
                    metrics.skippedUnreadable++
                    metrics.skippedPaths.add(relPath)
                    continue
                }
                val contentBytes = content.encodeToByteArray().size.toLong()
                if (contentBytes > MAX_SNAPSHOT_FILE_BYTES) {
                    metrics.skippedOversized++
                    metrics.skippedPaths.add(relPath)
                    continue
                }
                if (metrics.totalBytes + contentBytes > MAX_SNAPSHOT_TOTAL_BYTES) {
                    metrics.skippedOverTotalCap++
                    metrics.skippedPaths.add(relPath)
                    continue
                }
                files[relPath] = content
                metrics.totalBytes += contentBytes
            }
        }
        return true
    }

    /**
     * Derives the project-relative path for a child encountered during the
     * walk. Prefers stripping the root uri's path prefix from the child uri's
     * path, but only trusts that derivation when it exactly matches the name
     * chain accumulated from the traversal (SAF/document uris may embed extra
     * segments); otherwise falls back to the name chain. Never throws — uri
     * path accessors that fail (e.g. opaque/fake uris) yield the name chain.
     */
    private fun deriveSnapshotRelPath(childUri: Uri, rootUri: Uri, nameChain: String): String? {
        if (nameChain.isBlank()) return null
        val childPath = try {
            childUri.path
        } catch (_: Exception) {
            null
        } ?: return nameChain
        val rootPath = try {
            rootUri.path
        } catch (_: Exception) {
            null
        }
        if (!rootPath.isNullOrBlank()) {
            val rootTrimmed = rootPath.replace('\\', '/').trimEnd('/')
            val childNormalized = childPath.replace('\\', '/')
            if (rootTrimmed.isNotEmpty() && childNormalized.startsWith("$rootTrimmed/")) {
                val candidate = childNormalized.substring(rootTrimmed.length + 1).trimStart('/')
                if (candidate == nameChain) return candidate
            }
        }
        return nameChain
    }

    /**
     * Resolves [path] for a restore-write. Falls back to creating parent
     * directories and the file itself when [ProjectFileSystem.resolveRelativeUri]
     * returns null for a not-yet-existing path (the real file-backed FS
     * resolves missing paths directly; existence-based resolvers such as the
     * test fake do not).
     */
    private suspend fun resolveUriForRestore(rootUri: Uri, path: String): Uri? {
        fileSystem.resolveRelativeUri(rootUri, path)?.let { return it }
        val parentUri = resolveOrCreateParent(fileSystem, rootUri, path) ?: return null
        val fileName = path.substringAfterLast('/')
        if (fileName.isBlank()) return null
        return fileSystem.createFile(parentUri, fileName, mimeTypeForFileName(fileName))
    }

    /**
     * Undoes the last turn for [sessionId] by restoring the workspace to the
     * snapshot captured at that turn's start (see [TurnSnapshotStore]):
     * modified/missing files are rewritten with their snapshot content, files
     * created during the turn are deleted.
     *
     * Semantics/limitations:
     * - In-memory only: fails after process death (no snapshot retained).
     * - Restoring overwrites any edits made after the turn, including manual
     *   user edits — that is the documented snapshot semantics (cf. Claude
     *   Code checkpoints). Callers should invoke this only when no task for
     *   the session is running.
     * - The current tree is walked with the same caps as capture, so files
     *   over the size/total caps are invisible to the diff and are left
     *   untouched by undo (they were likewise absent from the snapshot).
     * - Best-effort: every planned path is attempted; if any fail, the
     *   snapshot is kept and a failure naming the failed paths is returned.
     *
     * On full success the snapshot is cleared and the restored/removed paths
     * are returned.
     */
    suspend fun undoLastTurn(sessionId: String): Result<List<String>> {
        val snapshot = turnSnapshotStore.snapshotFor(sessionId)
            ?: return Result.failure(IllegalStateException("No turn snapshot available to undo"))
        val rootUri = boundProjectUri
            ?: return Result.failure(
                IllegalStateException("No project is bound; cannot undo last turn for session $sessionId")
            )
        return try {
            val walk = walkProjectFiles(rootUri)
            if (!walk.rootListed) {
                return Result.failure(
                    IllegalStateException("Could not read current project files; undo aborted for session $sessionId")
                )
            }
            val plan = turnSnapshotStore.planRestore(
                snapshot,
                walk.files,
                protectedPaths = turnSnapshotStore.skippedPathsFor(sessionId)
            )
            val restored = mutableListOf<String>()
            val failures = mutableListOf<String>()
            for ((path, content) in plan) {
                if (path.split('/').any { it == ".." }) {
                    failures.add(path)
                    continue
                }
                try {
                    if (content == null) {
                        val uri = fileSystem.resolveRelativeUri(rootUri, path)
                        if (uri == null) {
                            failures.add(path)
                        } else if (fileSystem.deleteFile(uri)) {
                            restored.add(path)
                        } else {
                            failures.add(path)
                        }
                    } else {
                        val uri = resolveUriForRestore(rootUri, path)
                        if (uri == null) {
                            failures.add(path)
                        } else {
                            fileSystem.writeTextFile(uri, content)
                            restored.add(path)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("AgentWorkManager", "Undo last turn: failed to restore $path for session $sessionId", e)
                    failures.add(path)
                }
            }
            val m = walk.metrics
            Log.i(
                "AgentWorkManager",
                "Undo last turn for session $sessionId: restored=${restored.size}, " +
                    "failed=$failures; currentWalk skippedDirs=${m.skippedDirs}, " +
                    "skippedOversized=${m.skippedOversized}, skippedUnreadable=${m.skippedUnreadable}, " +
                    "skippedOverTotalCap=${m.skippedOverTotalCap}, skippedInvalidPath=${m.skippedInvalidPath}, " +
                    "dirListFailures=${m.dirListFailures}"
            )
            if (failures.isNotEmpty()) {
                Result.failure(
                    IllegalStateException("Undo partially failed for: ${failures.joinToString(", ")}")
                )
            } else {
                turnSnapshotStore.clear(sessionId)
                Result.success(restored)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun formatToolAction(toolName: String, args: String): String {
        return when (toolName) {
            "execute_command" -> {
                val cmd = extractJsonField(args, "command")
                if (cmd != null) "Executing: ${cmd.take(45)}" else "Executing command"
            }
            "read_file" -> {
                val path = extractJsonField(args, "path")
                if (path != null) "Reading: ${path.substringAfterLast('/')}" else "Reading file"
            }
            "propose_file_edit" -> {
                val path = extractJsonField(args, "path")
                if (path != null) "Editing: ${path.substringAfterLast('/')}" else "Proposing file edit"
            }
            "search_code" -> {
                val q = extractJsonField(args, "query")
                if (q != null) "Searching: '$q'" else "Searching codebase"
            }
            "list_directory" -> {
                val path = extractJsonField(args, "path")
                if (path != null) "Browsing: ${path.substringAfterLast('/')}" else "Listing directory"
            }
            else -> "Running tool: $toolName"
        }
    }

    private fun extractJsonField(jsonStr: String, fieldName: String): String? {
        return try {
            val regex = Regex("""\"$fieldName\"\s*:\s*\"([^\"]+)\"""")
            regex.find(jsonStr)?.groupValues?.get(1)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseToolCalls(rawJson: String?): List<com.koda.dev.core.ai.ToolCall> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return try {
            val array = Json.parseToJsonElement(rawJson).jsonArray
            array.mapNotNull { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val name = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val args = obj["arguments"]?.jsonPrimitive?.content ?: "{}"
                com.koda.dev.core.ai.ToolCall(id = id, name = name, arguments = args)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeToolCalls(calls: List<com.koda.dev.core.ai.ToolCall>): String? {
        if (calls.isEmpty()) return null
        return buildString {
            append("[")
            append(
                calls.joinToString(",") { tc ->
                    """{"id":"${escapeJson(tc.id)}","name":"${escapeJson(tc.name)}","arguments":"${escapeJson(tc.arguments)}"}"""
                }
            )
            append("]")
        }
    }

    private fun escapeJson(value: String): String {
        return value.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\b", "\\b")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSecs = durationMs / 1000
        val mins = totalSecs / 60
        val secs = totalSecs % 60
        return if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
    }

    private fun serializeAttachments(attachments: List<ChatAttachment>): String? {
        if (attachments.isEmpty()) return null
        return try {
            Json.encodeToString(attachments)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseAttachments(rawJson: String?): List<ChatAttachment> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return try {
            Json.decodeFromString<List<ChatAttachment>>(rawJson)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadImagesForTurn(attachments: List<ChatAttachment>): List<ImageAttachment> {
        val imageAttachments = attachments.filter { it.type == AttachmentType.IMAGE && !it.localFilePath.isNullOrBlank() }
        if (imageAttachments.isEmpty()) return emptyList()
        return imageAttachments.mapNotNull { att ->
            try {
                val file = java.io.File(att.localFilePath!!)
                if (!file.exists() || !file.isFile) return@mapNotNull null
                val bytes = file.readBytes()
                val b64 = java.util.Base64.getEncoder().encodeToString(bytes)
                ImageAttachment(
                    mimeType = att.mimeType.ifBlank { "image/jpeg" },
                    base64Data = b64,
                    name = att.name
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    companion object {
        /** Per-file cap for turn snapshots: larger files are skipped. */
        private const val MAX_SNAPSHOT_FILE_BYTES: Long = 2L * 1024 * 1024

        /** Total cap for a turn snapshot: files past this budget are skipped. */
        private const val MAX_SNAPSHOT_TOTAL_BYTES: Long = 50L * 1024 * 1024

        /** Depth cap for the snapshot walk (symlink-loop / runaway guard). */
        private const val MAX_SNAPSHOT_DEPTH: Int = 64

        private val SNAPSHOT_SKIPPED_DIR_NAMES: Set<String> = setOf(
            ".git", ".gradle", "build", "node_modules", ".cxx", ".kotlin"
        )

        fun formatPromptWithAttachments(prompt: String, attachments: List<ChatAttachment>): String {
            val textAttachments = attachments.filter { it.type == AttachmentType.TEXT_FILE && it.textContent != null }
            val hasImages = attachments.any { it.type == AttachmentType.IMAGE }
            val basePrompt = prompt.ifBlank {
                if (hasImages) "Please analyze the attached image(s)." else "Please analyze the attached file(s)."
            }
            if (textAttachments.isEmpty()) return basePrompt

            return buildString {
                append(basePrompt)
                append("\n\n<attached_files>\n")
                for (att in textAttachments) {
                    append("""<file name="${att.name.replace("\"", "'")}" size="${att.sizeBytes}" truncated="${att.isTruncated}">""")
                    append('\n')
                    append(att.textContent)
                    if (!att.textContent!!.endsWith('\n')) append('\n')
                    append("</file>\n")
                }
                append("</attached_files>")
            }
        }
    }
}
