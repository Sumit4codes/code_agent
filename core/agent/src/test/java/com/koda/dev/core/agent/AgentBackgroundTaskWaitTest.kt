package com.koda.dev.core.agent

import android.net.FakeUri
import com.koda.dev.core.ai.ChatStreamEvent
import com.koda.dev.core.ai.ToolCall
import com.koda.dev.core.model.ToolNames
import com.koda.dev.core.terminal.TaskLaunchResult
import com.koda.dev.core.terminal.TaskManager
import com.koda.dev.core.terminal.TaskStatusInfo
import com.koda.dev.core.terminal.TaskSummary
import com.koda.dev.core.testing.FakeAiProvider
import com.koda.dev.core.testing.FakeProjectFileSystem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

private class ControllableTaskManager : TaskManager {
    private val _activeTasks = MutableStateFlow<List<TaskSummary>>(emptyList())
    override val activeTasksFlow: StateFlow<List<TaskSummary>> = _activeTasks
    private val statuses = mutableMapOf<String, TaskStatusInfo>()

    override suspend fun launch(
        command: String,
        workingDir: File?,
        waitSeconds: Int,
        isBackground: Boolean,
        onOutputChunk: ((String) -> Unit)?,
        yieldEarlyIf: (() -> Boolean)?
    ): TaskLaunchResult {
        val id = "task_1"
        val detectedUrls = if (command.contains("http.server")) listOf("http://127.0.0.1:8000") else emptyList()
        val summary = TaskSummary(
            taskId = id,
            command = command,
            isAlive = true,
            exitCode = null,
            runtimeSeconds = 20L,
            silenceSeconds = 0L,
            isStalled = false,
            isDaemon = isBackground,
            detectedUrls = detectedUrls
        )
        statuses[id] = TaskStatusInfo(
            taskId = id,
            command = command,
            isAlive = true,
            exitCode = null,
            runtimeSeconds = 20L,
            silenceSeconds = 0L,
            isStalled = false,
            recentOutput = "starting...",
            detectedUrls = detectedUrls
        )
        _activeTasks.value = listOf(summary)
        return TaskLaunchResult.Running(
            taskId = id,
            command = command,
            initialOutput = "starting...",
            waitSeconds = waitSeconds,
            detectedUrls = detectedUrls
        )
    }

    fun completeTask(taskId: String, exitCode: Int, output: String) {
        val old = statuses[taskId] ?: return
        statuses[taskId] = old.copy(isAlive = false, exitCode = exitCode, runtimeSeconds = 45L, recentOutput = output)
        _activeTasks.value = _activeTasks.value.filterNot { it.taskId == taskId }
    }

    fun markStalled(taskId: String, output: String) {
        val old = statuses[taskId] ?: return
        statuses[taskId] = old.copy(isStalled = true, silenceSeconds = 35L, recentOutput = output)
        _activeTasks.value = _activeTasks.value.map {
            if (it.taskId == taskId) it.copy(isStalled = true, silenceSeconds = 35L) else it
        }
    }

    override fun getStatus(taskId: String): TaskStatusInfo? = statuses[taskId]
    override fun kill(taskId: String): Boolean {
        completeTask(taskId, 137, "killed")
        return true
    }
    override fun sendInput(taskId: String, input: String): Boolean = true
    override fun list(): List<TaskSummary> = _activeTasks.value
    override fun killAll() {
        _activeTasks.value = emptyList()
    }
}

class AgentBackgroundTaskWaitTest {

    private fun build(taskManager: ControllableTaskManager): Pair<FakeAiProvider, AgentOrchestrator> {
        val ai = FakeAiProvider()
        val fs = FakeProjectFileSystem("content://test/root")
        val executor = ToolExecutor(
            terminalExecutor = com.koda.dev.core.terminal.DefaultTerminalExecutor(),
            taskManager = taskManager,
            webSearchClient = com.koda.dev.core.data.web.DefaultWebSearchClient(),
            webPageFetcher = com.koda.dev.core.data.web.DefaultWebPageFetcher(),
            browserController = object : com.koda.dev.core.terminal.browser.AgentBrowserController {
                override val state = MutableStateFlow(com.koda.dev.core.terminal.browser.BrowserSessionState())
                override fun setSandboxMode(mode: com.koda.dev.core.terminal.browser.BrowserSandboxMode) = Unit
                override fun setUserAgentMode(mode: com.koda.dev.core.terminal.browser.BrowserUserAgentMode) = Unit
                override fun clearConsoleLogs() = Unit
                override fun clearErrorBanner() = Unit
                override fun setViewportSizePx(widthPx: Int, heightPx: Int) = Unit
                override suspend fun navigate(url: String, fromAgent: Boolean) =
                    com.koda.dev.core.terminal.browser.BrowserNavigateResult(false, "", "", message = "")
                override suspend fun goBack() = false
                override suspend fun goForward() = false
                override suspend fun reload() = false
                override suspend fun snapshot(includeHtml: Boolean) =
                    com.koda.dev.core.terminal.browser.BrowserSnapshotResult(false, "", "", "")
                override suspend fun act(
                    action: String, ref: String?, selector: String?, text: String?,
                    direction: String?, key: String?, x: Int?, y: Int?, submit: Boolean, waitMs: Long?
                ) = com.koda.dev.core.terminal.browser.BrowserActionResult(false, "", "", "")
                override suspend fun captureScreenshot() =
                    com.koda.dev.core.terminal.browser.BrowserScreenshotResult(false, "")
                override suspend fun resetSandbox() = false
            }
        )
        executor.bind(fs, FakeUri("content://test/root"))
        val orchestrator = AgentOrchestrator(ai, executor, ToolRegistry)
        return ai to orchestrator
    }

    @Test
    fun `waits reactively for finite background task and resumes agent with exit code and output`() = runTest {
        val tm = ControllableTaskManager()
        val (ai, orchestrator) = build(tm)

        ai.enqueueResponse(
            listOf(
                ChatStreamEvent.ToolCallComplete(ToolCall("tc1", ToolNames.EXECUTE_COMMAND, """{"command":"git pull"}""")),
                ChatStreamEvent.Done
            )
        )
        ai.enqueueResponse(
            listOf(
                ChatStreamEvent.TextDelta("Waiting for git pull to complete..."),
                ChatStreamEvent.Done
            )
        )
        ai.enqueueResponse(
            listOf(
                ChatStreamEvent.TextDelta("git pull finished cleanly: Already up to date."),
                ChatStreamEvent.Done
            )
        )

        val events = mutableListOf<AgentEvent>()
        val result = orchestrator.run(
            userMessage = "Run git pull",
            context = AgentContext("s1", "p1", emptyList()),
            model = "gpt-4o",
            onEvent = { ev ->
                events.add(ev)
                if (ev is AgentEvent.WaitingForTasks) {
                    tm.completeTask("task_1", exitCode = 0, output = "Already up to date.")
                }
            }
        )

        assertTrue(events.any { it is AgentEvent.WaitingForTasks })
        assertEquals(3, ai.recordedRequests.size)
        val wakeupMsg = ai.recordedRequests.last().messages.last { it.role == com.koda.dev.core.ai.ChatMessage.Role.USER }
        assertTrue(wakeupMsg.content.contains("SUCCEEDED (exit code 0)"))
        assertTrue(wakeupMsg.content.contains("Already up to date."))
        val finalAssistant = result.newMessages.last { it.role == com.koda.dev.core.ai.ChatMessage.Role.ASSISTANT }
        assertEquals("git pull finished cleanly: Already up to date.", finalAssistant.content)
    }

    @Test
    fun `does not wait for explicit daemon started with is_background true`() = runTest {
        val tm = ControllableTaskManager()
        val (ai, orchestrator) = build(tm)

        ai.enqueueResponse(
            listOf(
                ChatStreamEvent.ToolCallComplete(
                    ToolCall("tc1", ToolNames.EXECUTE_COMMAND, """{"command":"npm run dev","is_background":true}""")
                ),
                ChatStreamEvent.Done
            )
        )
        ai.enqueueResponse(listOf(ChatStreamEvent.TextDelta("Dev server started."), ChatStreamEvent.Done))

        val events = mutableListOf<AgentEvent>()
        val result = orchestrator.run(
            userMessage = "Start dev server",
            context = AgentContext("s1", "p1", emptyList()),
            model = "gpt-4o",
            onEvent = { events.add(it) }
        )

        assertTrue(events.none { it is AgentEvent.WaitingForTasks })
        assertEquals(2, ai.recordedRequests.size)
        assertEquals("Dev server started.", result.newMessages.last().content)
    }

    @Test
    fun `does not wait for task exposing a detected dev server url`() = runTest {
        val tm = ControllableTaskManager()
        val (ai, orchestrator) = build(tm)

        ai.enqueueResponse(
            listOf(
                ChatStreamEvent.ToolCallComplete(
                    ToolCall("tc1", ToolNames.EXECUTE_COMMAND, """{"command":"python3 -m http.server 8000"}""")
                ),
                ChatStreamEvent.Done
            )
        )
        ai.enqueueResponse(listOf(ChatStreamEvent.TextDelta("Server running on 8000."), ChatStreamEvent.Done))

        val events = mutableListOf<AgentEvent>()
        orchestrator.run(
            userMessage = "Serve files",
            context = AgentContext("s1", "p1", emptyList()),
            model = "gpt-4o",
            onEvent = { events.add(it) }
        )

        assertTrue(events.none { it is AgentEvent.WaitingForTasks })
    }
}
