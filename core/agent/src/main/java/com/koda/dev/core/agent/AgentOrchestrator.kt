package com.koda.dev.core.agent

import com.koda.dev.core.ai.AiProvider
import com.koda.dev.core.ai.ChatMessage
import com.koda.dev.core.ai.ChatStreamEvent
import com.koda.dev.core.ai.ChatRequest
import com.koda.dev.core.ai.ModelCatalogResolver
import com.koda.dev.core.model.ChatAttachment
import com.koda.dev.core.model.PendingChange
import com.koda.dev.core.model.ToolNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class AgentRunResult(
    val messages: List<ChatMessage>,
    val newMessages: List<ChatMessage> = emptyList(),
    val pendingChanges: List<PendingChange>,
    val totalTokens: Int
)

sealed class AgentEvent {
    data class ThinkingDelta(val text: String) : AgentEvent()
    data class TextDelta(val text: String) : AgentEvent()
    data class ToolCallStart(
        val toolCallId: String,
        val toolName: String,
        val arguments: String
    ) : AgentEvent()
    data class ToolCallOutputChunk(
        val toolCallId: String,
        val chunk: String
    ) : AgentEvent()
    data class ToolCallComplete(
        val toolCallId: String,
        val toolName: String,
        val arguments: String,
        val output: String,
        val success: Boolean,
        val durationMs: Long,
        val attachments: List<ChatAttachment> = emptyList()
    ) : AgentEvent()
    data class MessageAdded(
        val message: ChatMessage,
        val messageId: String = UUID.randomUUID().toString()
    ) : AgentEvent()
    data class PendingChangeCreated(val change: PendingChange) : AgentEvent()
    data class ContextEstimated(val usage: ContextUsageState) : AgentEvent()
    data class ContextCompacted(
        val summary: String,
        val noticeMessage: ChatMessage,
        val noticeMessageId: String = UUID.randomUUID().toString()
    ) : AgentEvent()
    data class WaitingForTasks(
        val taskIds: List<String>,
        val summary: String
    ) : AgentEvent()
}

@Singleton
class AgentOrchestrator @Inject constructor(
    private val aiProvider: AiProvider,
    private val toolExecutor: ToolExecutor,
    private val toolRegistry: ToolRegistry,
    private val imageStore: AgentImageStore = NoOpAgentImageStore()
) {
    private val mutex = Mutex()

    companion object {
        const val MAX_CONTEXT_TOKENS = 100_000
        const val AUTO_COMPACT_THRESHOLD = 0.80f
        const val MIN_AUTO_COMPACT_CHARS = 500
        const val MAX_BACKGROUND_WAIT_CYCLES = 8
        const val BACKGROUND_TASK_WAIT_TIMEOUT_MS = 30L * 60L * 1000L // 30 minutes
    }

    suspend fun run(
        userMessage: String,
        context: AgentContext,
        model: String,
        temperature: Float = 0.7f,
        maxTokens: Int = 4096,
        systemPrompt: String? = null,
        isGoalMode: Boolean = false,
        userImages: List<com.koda.dev.core.ai.ImageAttachment> = emptyList(),
        steeringInbox: SteeringInbox? = null,
        onEvent: ((AgentEvent) -> Unit)? = null,
        onDelta: ((String) -> Unit)? = null
    ): AgentRunResult = mutex.withLock {
        val history = context.history.toMutableList()
        val allPendingChanges = mutableListOf<PendingChange>()
        val newMessages = mutableListOf<ChatMessage>()
        var totalTokens = 0

        val effectiveSystemPrompt = buildString {
            if (systemPrompt != null) {
                append(systemPrompt)
                append("\n\n")
            }
            append("""
                ONLINE RESEARCH & SANDBOXED BROWSER:
                - Use `web_search(query)` and `fetch_web_page(url)` for fast static documentation lookups.
                - Use `browser_navigate`, `browser_snapshot`, `browser_act`, `browser_screenshot`, and `browser_reset` to open and interact with JavaScript web apps, localhost dev servers, or public HTTPS websites in Koda Dev's sandboxed in-app browser (shared live with Web Preview). `browser_screenshot` captures are automatically displayed inline to the user.
                - Use `show_image(path, caption?)` to display any raster image file (`.png`, `.jpg`, `.jpeg`, `.webp`, `.gif`) from the workspace inline in the chat stream.
                - On dynamic SPAs (YouTube, ChatGPT, Notion): `browser_snapshot` pierces open Shadow DOM & same-origin iframes and includes `@(x,y)` coordinates (0..1000). Use `browser_act(action="type", ref=..., text=..., submit=true)` or `press_key(key="Enter")` to submit searches/prompts cleanly, fall back to `tap_at(x=..., y=...)` if a custom widget ignores synthetic `click`, and use `wait(wait_ms=2000)` when waiting for streaming or hydration.
                - Never try to bypass login walls, Google OAuth WebView blocks, or Cloudflare/CAPTCHA verification (`[ACTION REQUIRED]` in snapshot): stop and ask the user to open Web Preview (`Watch`) to complete authentication or verification manually.
                - When running a local dev server (`python3 -m http.server`, `npm run dev`, Vite, Flask, etc.), start it with `execute_command(..., is_background=true)` and share direct clickable `http://127.0.0.1:<port>/...` or `http://localhost:<port>/...` links so the user can open it in Web Preview.
            """.trimIndent())
            append("\n\n")
            append("""
                WORKSPACE & FILE OPERATIONS:
                When you create or edit files using `create_file` or `propose_file_edit`, the files are applied immediately to your workspace. You do NOT need to wait for or ask the user to approve changes before executing commands. You can and should immediately use `execute_command` to compile, run, test, or lint your code (e.g. running gcc, python, pytest, cargo test) to verify that your changes work. Changes are simultaneously staged for the user's visual diff review.
            """.trimIndent())
            append("\n\n")
            append("""
                TASK MANAGEMENT & PROCESS CONTROL:
                Commands that take longer than 20s automatically move to background tasks with a task_id. You can also launch background daemons via `execute_command(command="...", is_background=true)`.
                Use `manage_task(action="status", task_id="...")` to inspect live progress, runtime, and output.
                DECISION RULES:
                1. KEEP RUNNING: If recent output shows active compilation, downloads, or ongoing test progress, allow it to continue.
                2. ANSWER, THEN KILL: If a task prompts on stdin (license acceptance, `(y/N)`, confirmation), first call `manage_task(action="send_input", task_id="...", input="y")` once — installers like sdkmanager/apt only need a `y`. If it stays silent after that, or you see a [STALL WARNING]/infinite loop, call `manage_task(action="kill", task_id="...")` immediately.
                3. Maximum 5 background tasks can run at once. Clean up tasks with `kill` when finished or no longer needed.
                4. NEVER PIPE BUILDS/TESTS TO TAIL OR HEAD: Do NOT pipe long-running, test, or build commands to `tail` or `head` (e.g. `bash build.sh 2>&1 | tail -60` or `./gradlew ... | tail -n 50`). In Unix, `tail` buffers and blocks ALL output until the process exits (EOF), which prevents real-time streaming to the user chat UI and triggers false stall warnings. The task runner and circular buffer already automatically capture and truncate output. Run commands directly (e.g. `bash build.sh` or `./test.sh`).
                5. NO BUSY-WAIT POLLING: Do NOT poll `manage_task(action="status")` repeatedly in a loop while waiting for a finite background task (e.g., `git pull`, builds, installs, or tests). After confirming it started cleanly, provide a concise status note and END YOUR TURN without calling more tools — Koda Dev automatically waits for finite tasks to finish and wakes you up with their exit code and output so you can verify the result and deliver your final answer. Explicit daemons started with `is_background=true` (or dev servers with detected URLs) do not block completion.
            """.trimIndent())
            append("\n\n")
            append("""
                ANDROID ON-DEVICE BUILD TOOLCHAIN (building Koda Dev itself on this phone):
                Requires JDK 21 + Android SDK platform 37.2. Do NOT improvise toolchain downloads. Use the shipped script:
                1. Run `bash scripts/check-env.sh`. If it PASSES, build with `bash build.sh` (never pipe build/test/install commands to tail/head).
                2. If it FAILS, run `bash scripts/setup-toolchain.sh` — one idempotent command that installs JDK 21, cmdline-tools in the correct layout, accepts SDK licenses, installs platforms;android-37.2 + build-tools, writes local.properties, and persists JAVA_HOME/ANDROID_HOME. Then re-run check-env.sh.
                3. NEVER run bare `sdkmanager` without `yes |` (e.g. `yes | sdkmanager --licenses`) — it prompts interactively for licenses and stalls background tasks. If a license prompt appears anyway, answer via `manage_task(action="send_input", input="y")`.
                4. sdkmanager must live at `ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager`. If you ever extract cmdline-tools manually: unzip into a TEMP dir, then MOVE the inner `cmdline-tools` folder to `cmdline-tools/latest`. Never unzip inside `latest/` — that creates `latest/cmdline-tools/` and fails with "Could not determine SDK root".
                5. Environment variables set in one execute_command do NOT persist to the next shell. The setup script persists them in ~/.bashrc; still prefix build commands harmlessly, e.g. `export JAVA_HOME=... ANDROID_HOME=... && bash build.sh`.
                6. If the same command fails twice with the same error, STOP retrying variations — change approach (different flag/path/tool), or explain the blocker to the user.
                7. Before long builds or large downloads, call `get_device_metrics` instead of guessing about memory/storage. If free RAM is under 15% or free storage under 2 GB, surface that to the user (ask_user if a decision is needed) before proceeding. manage_task status results include a live Device line — silence with high CPU/memory activity usually means a long compile step, not a deadlock, so do not kill it on silence alone.
            """.trimIndent())
            append("\n\n")
            append("""
                STRUCTURED QUESTIONS (ask_user):
                When you are blocked on a genuine human decision — license/permission acceptance, ambiguous requirements where guessing risks rework, destructive or costly choices (deleting files, overwriting, long downloads/builds), or missing information you cannot obtain yourself — call `ask_user` with a clear `question` and 2-4 `options` (short snake_case `id`, human `label`, optional `description`). The user taps an option or types a custom answer; execution pauses until they respond. A `{"choice":"dismissed"}` result means they skipped it — proceed with your recommended default or stop gracefully, do not re-ask the same question.
                Rules: ask only when the decision is genuinely the user's; decide trivial defaults yourself. NEVER ask for secrets, passwords, or API keys. Prefer ask_user over stalling on a stdin prompt, guessing among materially different paths, or dumping a wall of text. One question pending at a time.
            """.trimIndent())
            append("\n\n")
            append("""
                MID-RUN USER STEERING & GUIDANCE:
                The user may send live steering directives during your task enclosed in `<user_steering_guidance>...</user_steering_guidance>`.
                When you receive user steering guidance:
                1. Immediately prioritize and adhere to the user's new instructions or constraints over prior assumptions.
                2. Acknowledge the user's guidance concisely in your next response.
                3. Adapt your ongoing execution without restarting completed, valid work.
            """.trimIndent())
            append("\n\n")
            if (isGoalMode) {
                append("""
                    AUTONOMOUS GOAL MODE ACTIVE:
                    You are running autonomously to achieve the user's objective: "$userMessage".
                    Guidelines:
                    1. Formulate a plan and execute changes step-by-step.
                    2. If you need documentation or library examples, use `web_search` and `fetch_web_page`.
                    3. After modifying files, verify your changes using `execute_command` (e.g., run test suites, linters, or compiler commands).
                    4. If any test or command fails, inspect the error output, diagnose the issue, and apply fixes until all verifications pass.
                    5. Do not stop until the objective is fully satisfied and all verification tests pass.
                """.trimIndent())
            }
        }.trim().takeIf { it.isNotBlank() }

        // Add system prompt if provided
        val messages = mutableListOf<ChatMessage>()
        if (effectiveSystemPrompt != null) {
            messages.add(ChatMessage(role = ChatMessage.Role.SYSTEM, content = effectiveSystemPrompt))
        }
        val sanitizedHistory = if (history.lastOrNull()?.let {
            it.role == ChatMessage.Role.USER && (
                it.content.trim() == userMessage.trim() ||
                it.content.trim().removePrefix("/goal").trim() == userMessage.trim()
            )
        } == true) {
            history.dropLast(1)
        } else {
            history
        }
        val supportsVision = ModelCatalogResolver.resolveModalities(model).supportsVisionInput
        val slicedHistory = ContextHygiene.sliceAfterCompaction(sanitizedHistory)
        val prunedHistory = pruneStatusHistory(slicedHistory).map { msg ->
            if (!supportsVision && msg.images.isNotEmpty()) msg.copy(images = emptyList()) else msg
        }
        messages.addAll(prunedHistory)
        val effectiveUserContent = if (userImages.isNotEmpty() && !supportsVision) {
            val suffix = "\n\n[Note: ${userImages.size} image(s) attached by the user, but model '$model' does not support vision input so image bytes were omitted.]"
            userMessage + suffix
        } else {
            userMessage
        }
        messages.add(
            ChatMessage(
                role = ChatMessage.Role.USER,
                content = effectiveUserContent,
                images = if (supportsVision) userImages else emptyList()
            )
        )

        var iteration = 0
        var lastAssistantContent = ""
        var consecutiveRunningStatusChecks = 0
        var lastRunningStatusTaskId: String? = null
        var autoCompactionAttempts = 0
        var backgroundWaitCycles = 0
        val notifiedStallTaskIds = mutableSetOf<String>()
        val repetitionGuard = RepetitionGuard()

        while (currentCoroutineContext().isActive) {
            iteration++

            if (consecutiveRunningStatusChecks >= 5 && lastRunningStatusTaskId != null) {
                val yieldMsg = ChatMessage(
                    role = ChatMessage.Role.ASSISTANT,
                    content = "Task '$lastRunningStatusTaskId' is currently running in the background. I have yielded control so you can monitor progress or steer further tasks."
                )
                messages.add(yieldMsg)
                newMessages.add(yieldMsg)
                onEvent?.invoke(AgentEvent.MessageAdded(yieldMsg))
                break
            }

            var hygieneMessages = ContextHygiene.shrinkToolResults(messages)
            var currentEstimate = ContextEstimator.estimate(
                messages = hygieneMessages,
                systemPrompt = effectiveSystemPrompt,
                tools = toolRegistry.allSpecs(),
                maxTokens = com.koda.dev.core.ai.ModelCatalogResolver.resolveContextLimit(model)
            )
            onEvent?.invoke(AgentEvent.ContextEstimated(currentEstimate))

            // Autonomous 80% context threshold compaction guard on active working context sent to model
            if (currentEstimate.fraction >= AUTO_COMPACT_THRESHOLD &&
                autoCompactionAttempts < 2 &&
                canAutoCompact(messages)
            ) {
                autoCompactionAttempts++
                val startIndex = if (messages.firstOrNull()?.role == ChatMessage.Role.SYSTEM) 1 else 0
                val endIndex = (messages.size - 2).coerceAtLeast(startIndex)
                if (endIndex - startIndex >= 2) {
                    val candidateMessages = messages.subList(startIndex, endIndex).toList()
                    val noticeText = "\n\n> 📦 *Context reached 80% threshold (${currentEstimate.usedTokens}/${currentEstimate.maxTokens} tokens). Automatically compacting earlier history...*\n\n"
                    onDelta?.invoke(noticeText)
                    onEvent?.invoke(AgentEvent.TextDelta(noticeText))

                    try {
                        val summary = HistoryCompactor.summarizeHistory(aiProvider, candidateMessages, model)
                        if (summary.isNotBlank()) {
                            val formattedNotice = buildString {
                                append("### 📦 Context Compacted (80% Threshold Reached)\n\n")
                                append("Earlier conversation turns have been automatically summarized to free up working context:\n\n")
                                append(summary)
                            }
                            val noticeMsg = ChatMessage(
                                role = ChatMessage.Role.ASSISTANT,
                                content = formattedNotice
                            )
                            val systemSummaryMsg = ChatMessage(
                                role = ChatMessage.Role.SYSTEM,
                                content = "${HistoryCompactor.COMPACTION_PREFIX}\n$summary"
                            )

                            val retainedTail = messages.subList(endIndex, messages.size).toList()
                            messages.clear()
                            if (startIndex == 1 && effectiveSystemPrompt != null) {
                                messages.add(ChatMessage(role = ChatMessage.Role.SYSTEM, content = effectiveSystemPrompt))
                            }
                            messages.add(systemSummaryMsg)
                            messages.addAll(retainedTail)

                            newMessages.add(noticeMsg)
                            onEvent?.invoke(
                                AgentEvent.ContextCompacted(
                                    summary = summary,
                                    noticeMessage = noticeMsg
                                )
                            )

                            hygieneMessages = ContextHygiene.shrinkToolResults(messages)
                            currentEstimate = ContextEstimator.estimate(
                                messages = hygieneMessages,
                                systemPrompt = effectiveSystemPrompt,
                                tools = toolRegistry.allSpecs(),
                                maxTokens = com.koda.dev.core.ai.ModelCatalogResolver.resolveContextLimit(model)
                            )
                            onEvent?.invoke(AgentEvent.ContextEstimated(currentEstimate))
                        }
                    } catch (_: Exception) {
                        // If auto-compaction fails, proceed with current working context
                    }
                }
            }

            val request = ChatRequest(
                messages = hygieneMessages.toList(),
                model = model,
                temperature = temperature,
                maxTokens = maxTokens,
                tools = toolRegistry.allSpecs()
            )

            val currentThinking = StringBuilder()
            val currentContent = StringBuilder()
            val toolCalls = mutableListOf<com.koda.dev.core.ai.ToolCall>()
            var currentToolCallId: String? = null
            var currentToolCallName: String? = null
            var currentToolCallArgs = StringBuilder()

            try {
                val stream = aiProvider.streamChat(request)
                stream.collect { event ->
                    when (event) {
                        is ChatStreamEvent.ThinkingDelta -> {
                            currentThinking.append(event.text)
                            onEvent?.invoke(AgentEvent.ThinkingDelta(event.text))
                        }
                        is ChatStreamEvent.TextDelta -> {
                            currentContent.append(event.text)
                            onDelta?.invoke(event.text)
                            onEvent?.invoke(AgentEvent.TextDelta(event.text))
                        }
                        is ChatStreamEvent.ToolCallStart -> {
                            // Flush any previous tool call being accumulated
                            if (currentToolCallId != null && currentToolCallName != null) {
                                toolCalls.add(
                                    com.koda.dev.core.ai.ToolCall(
                                        id = currentToolCallId!!,
                                        name = ToolNames.normalize(currentToolCallName!!),
                                        arguments = currentToolCallArgs.toString()
                                    )
                                )
                            }
                            currentToolCallId = event.id
                            currentToolCallName = ToolNames.normalize(event.name)
                            currentToolCallArgs = StringBuilder()
                        }
                        is ChatStreamEvent.ToolCallArgsDelta -> {
                            currentToolCallArgs.append(event.args)
                        }
                        is ChatStreamEvent.ToolCallComplete -> {
                            toolCalls.add(event.call)
                            currentToolCallId = null
                            currentToolCallName = null
                            currentToolCallArgs = StringBuilder()
                        }
                        is ChatStreamEvent.Usage -> {
                            totalTokens += event.promptTokens + event.completionTokens
                            val updatedEstimate = currentEstimate.copy(
                                usedTokens = event.promptTokens + event.completionTokens,
                                lastInputTokens = event.promptTokens,
                                lastOutputTokens = event.completionTokens
                            )
                            onEvent?.invoke(AgentEvent.ContextEstimated(updatedEstimate))
                        }
                        is ChatStreamEvent.Error -> {
                            throw AgentException(event.message, event.cause)
                        }
                        is ChatStreamEvent.Done -> { /* stream ended */ }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errorMsg = ChatMessage(
                    role = ChatMessage.Role.ASSISTANT,
                    content = "Error: ${e.message ?: "Unknown error"}"
                )
                messages.add(errorMsg)
                newMessages.add(errorMsg)
                onEvent?.invoke(AgentEvent.MessageAdded(errorMsg))
                break
            }

            // Flush any remaining tool call
            if (currentToolCallId != null && currentToolCallName != null) {
                toolCalls.add(
                    com.koda.dev.core.ai.ToolCall(
                        id = currentToolCallId!!,
                        name = ToolNames.normalize(currentToolCallName!!),
                        arguments = currentToolCallArgs.toString()
                    )
                )
            }

            lastAssistantContent = currentContent.toString()
            val lastThinkingContent = currentThinking.toString().trim().ifBlank { null }

            // Add assistant message to history
            val assistantMessage = ChatMessage(
                role = ChatMessage.Role.ASSISTANT,
                content = lastAssistantContent,
                thinking = lastThinkingContent,
                toolCalls = toolCalls
            )
            messages.add(assistantMessage)
            newMessages.add(assistantMessage)
            onEvent?.invoke(AgentEvent.MessageAdded(assistantMessage))

            // If no tool calls, check if there is pending mid-run steering before finishing
            if (toolCalls.isEmpty()) {
                val pendingSteering = steeringInbox?.drain() ?: emptyList()
                if (pendingSteering.isNotEmpty()) {
                    for (steer in pendingSteering) {
                        val formatted = buildString {
                            append("<user_steering_guidance>\n")
                            append(steer.text)
                            append("\n</user_steering_guidance>")
                        }
                        val steerMsg = ChatMessage(
                            role = ChatMessage.Role.USER,
                            content = formatted
                        )
                        messages.add(steerMsg)
                        newMessages.add(steerMsg)
                        onEvent?.invoke(AgentEvent.MessageAdded(steerMsg, messageId = steer.id))
                    }
                    continue // Continue loop to address the user's live guidance
                }

                // Wait reactively for any finite (non-daemon, non-server) background tasks
                // owned by this session before finishing the turn or firing completion notifications.
                val pendingFiniteTasks = if (
                    !lastAssistantContent.startsWith("Error: ") &&
                    backgroundWaitCycles < MAX_BACKGROUND_WAIT_CYCLES
                ) {
                    toolExecutor.activeFiniteOwnedTasks()
                } else {
                    emptyList()
                }

                if (pendingFiniteTasks.isNotEmpty()) {
                    backgroundWaitCycles++
                    val watchedIds = pendingFiniteTasks.map { it.taskId }.toSet()
                    val waitSummary = if (pendingFiniteTasks.size == 1) {
                        val t = pendingFiniteTasks.first()
                        "Waiting for ${t.taskId} (${t.command.take(40)}) to finish..."
                    } else {
                        "Waiting for ${pendingFiniteTasks.size} background tasks to finish..."
                    }
                    onEvent?.invoke(
                        AgentEvent.WaitingForTasks(
                            taskIds = pendingFiniteTasks.map { it.taskId },
                            summary = waitSummary
                        )
                    )

                    val wakeup = toolExecutor.awaitOwnedTaskUpdate(
                        watchedTaskIds = watchedIds,
                        stalledAlreadyNotified = notifiedStallTaskIds,
                        timeoutMs = BACKGROUND_TASK_WAIT_TIMEOUT_MS,
                        shouldAbort = { steeringInbox?.hasPending == true }
                    )

                    when (wakeup) {
                        is ToolExecutor.OwnedTaskWakeup.Steered -> {
                            val steered = steeringInbox?.drain() ?: emptyList()
                            for (steer in steered) {
                                val steerMsg = ChatMessage(
                                    role = ChatMessage.Role.USER,
                                    content = "<user_steering_guidance>\n${steer.text}\n</user_steering_guidance>"
                                )
                                messages.add(steerMsg)
                                newMessages.add(steerMsg)
                                onEvent?.invoke(AgentEvent.MessageAdded(steerMsg, messageId = steer.id))
                            }
                            continue
                        }
                        is ToolExecutor.OwnedTaskWakeup.TaskUpdate -> {
                            wakeup.stalled.forEach { notifiedStallTaskIds.add(it.taskId) }
                            val report = formatBackgroundTaskWakeup(wakeup)
                            messages.add(ChatMessage(role = ChatMessage.Role.USER, content = report))
                            continue
                        }
                        is ToolExecutor.OwnedTaskWakeup.TimedOut -> {
                            backgroundWaitCycles = MAX_BACKGROUND_WAIT_CYCLES
                            val ids = wakeup.stillRunningIds.joinToString(", ")
                            val report = "<background_task_update>\nTimed out waiting for background task(s): $ids after ${BACKGROUND_TASK_WAIT_TIMEOUT_MS / 60_000L} minutes. Summarize the current status and inform the user.\n</background_task_update>"
                            messages.add(ChatMessage(role = ChatMessage.Role.USER, content = report))
                            continue
                        }
                    }
                }
                break
            }

            // Execute tool calls and add results
            for ((index, tc) in toolCalls.withIndex()) {
                // If user provided steering guidance during previous tools, skip remaining planned tools
                if (index > 0 && steeringInbox?.hasPending == true) {
                    val skippedOutput = "Tool execution skipped: User provided mid-run steering guidance"
                    onEvent?.invoke(
                        AgentEvent.ToolCallComplete(
                            toolCallId = tc.id,
                            toolName = ToolNames.normalize(tc.name),
                            arguments = tc.arguments,
                            output = skippedOutput,
                            success = false,
                            durationMs = 0
                        )
                    )
                    val toolMsg = ChatMessage(
                        role = ChatMessage.Role.TOOL,
                        content = skippedOutput,
                        toolCallId = tc.id
                    )
                    messages.add(toolMsg)
                    newMessages.add(toolMsg)
                    onEvent?.invoke(AgentEvent.MessageAdded(toolMsg))
                    continue
                }

                val cleanName = ToolNames.normalize(tc.name)
                val (manageAction, manageTaskId) = extractManageTaskArgs(tc.arguments)
                val isStatusCheck = cleanName == ToolNames.MANAGE_TASK && manageAction == "status" && manageTaskId != null

                // Anti-spin guard: suppress repetitive status polling for the same running background task
                if (isStatusCheck && manageTaskId == lastRunningStatusTaskId && consecutiveRunningStatusChecks >= 4) {
                    val suppressedOutput = "Task '$manageTaskId' is actively running in the background. [Anti-polling guard active]: Repetitive polling has been blocked. DO NOT call manage_task(status) again. Provide a concise update to the user and END YOUR TURN now."
                    onEvent?.invoke(
                        AgentEvent.ToolCallComplete(
                            toolCallId = tc.id,
                            toolName = cleanName,
                            arguments = tc.arguments,
                            output = suppressedOutput,
                            success = false,
                            durationMs = 0
                        )
                    )
                    pruneSupersededStatusChecks(messages, manageTaskId)
                    val toolMsg = ChatMessage(
                        role = ChatMessage.Role.TOOL,
                        content = suppressedOutput,
                        toolCallId = tc.id
                    )
                    messages.add(toolMsg)
                    newMessages.add(toolMsg)
                    onEvent?.invoke(AgentEvent.MessageAdded(toolMsg))
                    continue
                }

                val startTime = System.currentTimeMillis()
                onEvent?.invoke(AgentEvent.ToolCallStart(tc.id, cleanName, tc.arguments))

                val result = toolExecutor.execute(
                    name = cleanName,
                    argumentsJson = tc.arguments,
                    onOutput = { chunk ->
                        onEvent?.invoke(AgentEvent.ToolCallOutputChunk(tc.id, chunk))
                    },
                    yieldEarlyIf = { steeringInbox?.hasPending == true }
                )
                val duration = System.currentTimeMillis() - startTime
                var toolOutput = if (result.success) result.output else "Error: ${result.output}"

                if (isStatusCheck) {
                    val isStillRunning = toolOutput.contains("Status: RUNNING") || toolOutput.contains("is running")
                    if (isStillRunning) {
                        if (manageTaskId == lastRunningStatusTaskId) {
                            consecutiveRunningStatusChecks++
                        } else {
                            lastRunningStatusTaskId = manageTaskId
                            consecutiveRunningStatusChecks = 1
                        }
                        if (consecutiveRunningStatusChecks >= 3) {
                            toolOutput += "\n\n[NOTICE: Task '$manageTaskId' is actively running in the background. Active tasks are displayed in real-time in the UI. DO NOT call manage_task(status) again in a loop. Provide a concise update to the user and END YOUR TURN now. Do not call any further tools.]"
                        }
                    } else {
                        // Finished or failed
                        consecutiveRunningStatusChecks = 0
                        lastRunningStatusTaskId = null
                    }
                } else if (cleanName != ToolNames.MANAGE_TASK) {
                    consecutiveRunningStatusChecks = 0
                    lastRunningStatusTaskId = null
                }

                // Anti-repetition guard: same command failing with the same error twice
                // means variations of it will keep failing — tell the model to change approach.
                if (!result.success && cleanName != ToolNames.MANAGE_TASK) {
                    repetitionGuard.recordFailure(cleanName, tc.arguments, toolOutput)?.let { notice ->
                        toolOutput += "\n\n$notice"
                    }
                } else if (result.success && cleanName != ToolNames.MANAGE_TASK) {
                    repetitionGuard.recordSuccess(cleanName, tc.arguments)
                }

                val persistedAttachments = if (result.attachedImages.isNotEmpty()) {
                    val caption = if (cleanName == ToolNames.SHOW_IMAGE) {
                        extractJsonStringArg(tc.arguments, "caption")
                    } else null
                    result.attachedImages.mapNotNull { img ->
                        imageStore.saveBase64Image(
                            base64Data = img.base64Data,
                            mimeType = img.mimeType,
                            name = img.name,
                            caption = caption
                        )
                    }
                } else {
                    emptyList()
                }

                onEvent?.invoke(
                    AgentEvent.ToolCallComplete(
                        toolCallId = tc.id,
                        toolName = cleanName,
                        arguments = tc.arguments,
                        output = toolOutput,
                        success = result.success,
                        durationMs = duration,
                        attachments = persistedAttachments
                    )
                )

                if (result.pendingChange != null) {
                    val pendingChange = result.pendingChange.copy(sessionId = context.sessionId)
                    allPendingChanges.add(pendingChange)
                    // Surface the change immediately so the UI can offer diff
                    // review while the run is still in progress, instead of
                    // only after the whole run completes.
                    onEvent?.invoke(AgentEvent.PendingChangeCreated(pendingChange))
                }

                if (isStatusCheck) {
                    pruneSupersededStatusChecks(messages, manageTaskId)
                }

                val finalToolOutput = if (result.attachedImages.isNotEmpty() && cleanName != ToolNames.SHOW_IMAGE && !supportsVision) {
                    "$toolOutput\n\n[Note: Screenshot was saved and displayed inline to the user, but model '$model' does not support vision input so image bytes were omitted. Use browser_snapshot for text inspection.]"
                } else {
                    toolOutput
                }
                val toolMsg = ChatMessage(
                    role = ChatMessage.Role.TOOL,
                    content = finalToolOutput,
                    toolCallId = tc.id
                )
                messages.add(toolMsg)
                newMessages.add(toolMsg)
                onEvent?.invoke(AgentEvent.MessageAdded(toolMsg))

                if (result.attachedImages.isNotEmpty() && cleanName != ToolNames.SHOW_IMAGE && supportsVision) {
                    val obsMsg = ChatMessage(
                        role = ChatMessage.Role.USER,
                        content = "${ContextHygiene.SCREENSHOT_OBSERVATION_PREFIX} captured from $cleanName]",
                        images = result.attachedImages
                    )
                    messages.add(obsMsg)
                }
            }

            // Drain any user steering directives submitted during tool execution
            val pendingSteering = steeringInbox?.drain() ?: emptyList()
            if (pendingSteering.isNotEmpty()) {
                for (steer in pendingSteering) {
                    val formatted = buildString {
                        append("<user_steering_guidance>\n")
                        append(steer.text)
                        append("\n</user_steering_guidance>")
                    }
                    val steerMsg = ChatMessage(
                        role = ChatMessage.Role.USER,
                        content = formatted
                    )
                    messages.add(steerMsg)
                    newMessages.add(steerMsg)
                    onEvent?.invoke(AgentEvent.MessageAdded(steerMsg, messageId = steer.id))
                }
            }
        }

        AgentRunResult(
            messages = messages,
            newMessages = newMessages,
            pendingChanges = allPendingChanges,
            totalTokens = totalTokens
        )
    }
}

class AgentException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class AgentContext(
    val sessionId: String,
    val projectId: String,
    val history: List<ChatMessage> = emptyList()
)

internal fun extractManageTaskArgs(argumentsJson: String): Pair<String?, String?> {
    return try {
        val json = Json.parseToJsonElement(argumentsJson).jsonObject
        val action = json["action"]?.jsonPrimitive?.content
        val taskId = json["task_id"]?.jsonPrimitive?.content
        Pair(action, taskId)
    } catch (_: Exception) {
        Pair(null, null)
    }
}

internal fun pruneStatusHistory(history: List<ChatMessage>): List<ChatMessage> {
    if (history.isEmpty()) return history

    val lastIndexByTaskId = mutableMapOf<String, Int>()
    val taskIdRegex = Regex("""^Task ID:\s*([^\s\n]+)""")

    for ((index, msg) in history.withIndex()) {
        if (msg.role == ChatMessage.Role.TOOL) {
            val match = taskIdRegex.find(msg.content)
            if (match != null) {
                val taskId = match.groupValues[1]
                lastIndexByTaskId[taskId] = index
            }
        }
    }

    if (lastIndexByTaskId.isEmpty()) return history

    return history.mapIndexed { index, msg ->
        if (msg.role == ChatMessage.Role.TOOL) {
            val match = taskIdRegex.find(msg.content)
            if (match != null) {
                val taskId = match.groupValues[1]
                val lastIdx = lastIndexByTaskId[taskId]
                if (lastIdx != null && index < lastIdx) {
                    msg.copy(content = "(Task $taskId status output superseded by newer check)")
                } else {
                    msg
                }
            } else {
                msg
            }
        } else {
            msg
        }
    }
}

internal fun pruneSupersededStatusChecks(messages: MutableList<ChatMessage>, taskId: String) {
    val prefix = "Task ID: $taskId\n"
    for (i in 0 until messages.size) {
        val msg = messages[i]
        if (msg.role == ChatMessage.Role.TOOL && msg.content.startsWith(prefix)) {
            messages[i] = msg.copy(content = "(Task $taskId status output superseded by newer check)")
        }
    }
}

internal fun canAutoCompact(messages: List<ChatMessage>): Boolean {
    val startIndex = if (messages.firstOrNull()?.role == ChatMessage.Role.SYSTEM) 1 else 0
    val endIndex = messages.size - 2
    if (endIndex - startIndex < 2) return false
    val candidateChars = messages.subList(startIndex, endIndex).sumOf { it.content.length }
    return candidateChars >= AgentOrchestrator.MIN_AUTO_COMPACT_CHARS
}

internal fun extractJsonStringArg(argumentsJson: String, key: String): String? {
    return runCatching {
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(argumentsJson)
            as? kotlinx.serialization.json.JsonObject ?: return null
        val prim = obj[key] as? kotlinx.serialization.json.JsonPrimitive ?: return null
        if (!prim.isString) return null
        prim.content.trim().takeIf { it.isNotEmpty() }
    }.getOrNull()
}

internal fun formatBackgroundTaskWakeup(update: ToolExecutor.OwnedTaskWakeup.TaskUpdate): String {
    return buildString {
        appendLine("<background_task_update>")
        for (task in update.completed) {
            val status = if (task.exitCode == 0) "SUCCEEDED (exit code 0)" else "EXITED (exit code ${task.exitCode ?: "unknown"})"
            appendLine("Task '${task.taskId}' ($status) after ${task.runtimeSeconds}s: `${task.command}`")
            val tail = task.recentOutput.trim()
            if (tail.isNotEmpty()) {
                appendLine("Recent output:")
                appendLine(tail.takeLast(2000))
            }
            appendLine()
        }
        for (task in update.stalled) {
            appendLine("Task '${task.taskId}' appears STALLED (no output for ${task.silenceSeconds}s): `${task.command}`")
            val tail = task.recentOutput.trim()
            if (tail.isNotEmpty()) {
                appendLine("Recent output:")
                appendLine(tail.takeLast(1200))
            }
            appendLine("Check if it is waiting on stdin (`manage_task(action='send_input', ...)`) or stuck (`manage_task(action='kill', ...)`).")
            appendLine()
        }
        if (update.stillRunningIds.isNotEmpty()) {
            appendLine("Still running: ${update.stillRunningIds.joinToString(", ")}")
        }
        appendLine("Inspect the result above and continue or give your final verified response to the user.")
        append("</background_task_update>")
    }
}
