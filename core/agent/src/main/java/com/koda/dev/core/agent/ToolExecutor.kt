package com.koda.dev.core.agent

import android.net.Uri
import com.koda.dev.core.ai.ImageAttachment
import com.koda.dev.core.files.ProjectFileSystem
import com.koda.dev.core.files.PathSafety
import com.koda.dev.core.model.PendingChange
import com.koda.dev.core.model.ChangeType
import com.koda.dev.core.model.ToolNames
import com.koda.dev.core.terminal.TerminalExecutor
import com.koda.dev.core.terminal.DefaultTerminalExecutor
import com.koda.dev.core.terminal.TerminalResult
import com.koda.dev.core.terminal.browser.AgentBrowserController
import com.koda.dev.core.terminal.browser.BrowserActionResult
import com.koda.dev.core.terminal.browser.BrowserNavigateResult
import com.koda.dev.core.terminal.browser.BrowserScreenshotResult
import com.koda.dev.core.terminal.browser.BrowserSandboxMode
import com.koda.dev.core.terminal.browser.BrowserSessionState
import com.koda.dev.core.terminal.browser.BrowserSnapshotResult
import com.koda.dev.core.terminal.browser.BrowserUserAgentMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class ToolResult(
    val success: Boolean,
    val output: String,
    val pendingChange: PendingChange? = null,
    val attachedImages: List<ImageAttachment> = emptyList()
)

@Singleton
class ToolExecutor @Inject constructor(
    private val terminalExecutor: TerminalExecutor,
    private val taskManager: com.koda.dev.core.terminal.TaskManager,
    private val webSearchClient: com.koda.dev.core.data.web.WebSearchClient,
    private val webPageFetcher: com.koda.dev.core.data.web.WebPageFetcher,
    private val browserController: AgentBrowserController,
    private val skillDiscovery: com.koda.dev.core.data.skills.WorkspaceSkillDiscovery? = null,
    val pendingQuestionStore: PendingQuestionStore = PendingQuestionStore(),
    private val deviceMetricsCollector: com.koda.dev.core.terminal.DeviceMetricsCollector? = null
) {
    // Secondary constructor with shared terminal executor for tests/lightweight usage
    constructor(
        terminalExecutor: TerminalExecutor = DefaultTerminalExecutor(),
        webSearchClient: com.koda.dev.core.data.web.WebSearchClient = com.koda.dev.core.data.web.DefaultWebSearchClient(),
        webPageFetcher: com.koda.dev.core.data.web.WebPageFetcher = com.koda.dev.core.data.web.DefaultWebPageFetcher(),
        browserController: AgentBrowserController = NoOpAgentBrowserController(),
        skillDiscovery: com.koda.dev.core.data.skills.WorkspaceSkillDiscovery? = null,
        pendingQuestionStore: PendingQuestionStore = PendingQuestionStore(),
        deviceMetricsCollector: com.koda.dev.core.terminal.DeviceMetricsCollector? = null
    ) : this(
        terminalExecutor,
        (terminalExecutor as? com.koda.dev.core.terminal.PosixTerminalExecutor)?.let {
            com.koda.dev.core.terminal.ManagedTaskManager(it)
        } ?: com.koda.dev.core.terminal.ManagedTaskManager(DefaultTerminalExecutor()),
        webSearchClient,
        webPageFetcher,
        browserController,
        skillDiscovery,
        pendingQuestionStore,
        deviceMetricsCollector
    )

    private var fileSystem: ProjectFileSystem? = null
    private var projectRootUri: Uri? = null
    private var localProjectDir: File? = null

    /**
     * Task ids launched as background tasks through THIS executor's [executeCommand].
     *
     * The injected [com.koda.dev.core.terminal.TaskManager] is app-global (shared across chat
     * sessions and projects), so [executeManageTask] only exposes tasks recorded here:
     * status/kill/send_input reject ids outside this set and list() filters to owned ids. The
     * set is cleared on [bind]/[unbind], so tasks from a previous project context intentionally
     * become invisible. Completed launches return their output inline and are never recorded.
     */
    private val ownedTaskIds: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun bind(fileSystem: ProjectFileSystem, rootUri: Uri, localWorkDir: File? = null) {
        this.fileSystem = fileSystem
        this.projectRootUri = rootUri
        val resolvedLocalDir = localWorkDir ?: run {
            val path = rootUri.path ?: rootUri.toString().removePrefix("file://")
            val f = File(path)
            if (f.exists()) f else null
        }
        this.localProjectDir = resolvedLocalDir
        // Per-project isolation: tasks from a previous project context become invisible.
        ownedTaskIds.clear()
        terminalExecutor.bind(fileSystem, rootUri, resolvedLocalDir)
    }

    fun unbind() {
        this.fileSystem = null
        this.projectRootUri = null
        this.localProjectDir = null
        ownedTaskIds.clear()
        terminalExecutor.unbind()
    }

    /**
     * Returns active finite (non-daemon, non-dev-server) tasks launched during this session.
     * Daemons started with `is_background=true` or tasks exposing a detected local server URL
     * are excluded so they do not block turn completion or notifications.
     */
    fun activeFiniteOwnedTasks(): List<com.koda.dev.core.terminal.TaskSummary> {
        if (ownedTaskIds.isEmpty()) return emptyList()
        return taskManager.list().filter { summary ->
            summary.taskId in ownedTaskIds &&
                summary.isAlive &&
                !summary.isDaemon &&
                summary.detectedUrls.isEmpty()
        }
    }

    fun getOwnedTaskStatus(taskId: String): com.koda.dev.core.terminal.TaskStatusInfo? {
        if (taskId !in ownedTaskIds) return null
        return taskManager.getStatus(taskId)
    }

    sealed class OwnedTaskWakeup {
        data class TaskUpdate(
            val completed: List<com.koda.dev.core.terminal.TaskStatusInfo>,
            val stalled: List<com.koda.dev.core.terminal.TaskStatusInfo>,
            val stillRunningIds: List<String>
        ) : OwnedTaskWakeup()

        data object Steered : OwnedTaskWakeup()

        data class TimedOut(val stillRunningIds: List<String>) : OwnedTaskWakeup()
    }

    /**
     * Reactively suspends on [taskManager]'s `activeTasksFlow` until at least one watched owned
     * task completes/exits, stalls (not yet in [stalledAlreadyNotified]), user steering arrives,
     * or [timeoutMs] elapses. Zero busy-wait polling.
     */
    suspend fun awaitOwnedTaskUpdate(
        watchedTaskIds: Set<String>,
        stalledAlreadyNotified: Set<String>,
        timeoutMs: Long,
        shouldAbort: () -> Boolean = { false }
    ): OwnedTaskWakeup {
        if (watchedTaskIds.isEmpty()) {
            return OwnedTaskWakeup.TaskUpdate(emptyList(), emptyList(), emptyList())
        }
        val triggered = withTimeoutOrNull(timeoutMs) {
            taskManager.activeTasksFlow.first { snapshot ->
                if (shouldAbort()) return@first true
                val byId = snapshot.associateBy { it.taskId }
                watchedTaskIds.any { id ->
                    val summary = byId[id]
                    summary == null || !summary.isAlive || (summary.isStalled && id !in stalledAlreadyNotified)
                }
            }
        }
        if (triggered == null) {
            val stillAlive = watchedTaskIds.filter { id ->
                taskManager.getStatus(id)?.isAlive == true
            }
            return OwnedTaskWakeup.TimedOut(stillAlive)
        }
        if (shouldAbort()) {
            return OwnedTaskWakeup.Steered
        }
        val completed = mutableListOf<com.koda.dev.core.terminal.TaskStatusInfo>()
        val stalled = mutableListOf<com.koda.dev.core.terminal.TaskStatusInfo>()
        val stillRunning = mutableListOf<String>()
        for (id in watchedTaskIds) {
            val info = taskManager.getStatus(id)
            when {
                info == null -> completed.add(
                    com.koda.dev.core.terminal.TaskStatusInfo(
                        taskId = id,
                        command = "(unknown)",
                        isAlive = false,
                        exitCode = null,
                        runtimeSeconds = 0L,
                        silenceSeconds = 0L,
                        isStalled = false,
                        recentOutput = "(task no longer tracked)"
                    )
                )
                !info.isAlive -> completed.add(info)
                info.isStalled && id !in stalledAlreadyNotified -> {
                    stalled.add(info)
                    stillRunning.add(id)
                }
                else -> stillRunning.add(id)
            }
        }
        return OwnedTaskWakeup.TaskUpdate(
            completed = completed,
            stalled = stalled,
            stillRunningIds = stillRunning
        )
    }

    private fun normalizeAgentPath(rawPath: String): String? {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty() || trimmed == ".") return "."

        val rootPath = projectRootUri?.let { uri ->
            val path = uri.path ?: uri.toString()
            if (path.startsWith("file://")) path.removePrefix("file://") else path
        }

        val withoutRoot = if (rootPath != null && trimmed.startsWith(rootPath)) {
            trimmed.removePrefix(rootPath).removePrefix("/")
        } else {
            trimmed.removePrefix("./").removePrefix("/")
        }

        val target = if (withoutRoot.isEmpty()) "." else withoutRoot
        return if (target == "." || PathSafety.isValidRelativePath(target)) target else null
    }

    suspend fun execute(
        name: String,
        argumentsJson: String,
        onOutput: ((String) -> Unit)? = null,
        yieldEarlyIf: (() -> Boolean)? = null
    ): ToolResult = withContext(Dispatchers.IO) {
        try {
            val args = try {
                Json.parseToJsonElement(argumentsJson).jsonObject
            } catch (_: Exception) {
                return@withContext ToolResult(false, "Invalid JSON arguments: $argumentsJson")
            }

            val cleanName = ToolNames.normalize(name)

            // Web search, page fetch, and task management do not require an open project filesystem
            if (cleanName == ToolNames.WEB_SEARCH) {
                return@withContext executeWebSearch(args)
            }
            if (cleanName == ToolNames.FETCH_WEB_PAGE) {
                return@withContext executeFetchWebPage(args)
            }
            if (cleanName == ToolNames.MANAGE_TASK) {
                return@withContext executeManageTask(args)
            }
            if (cleanName == ToolNames.ASK_USER) {
                return@withContext executeAskUser(args)
            }
            if (cleanName == ToolNames.GET_DEVICE_METRICS) {
                return@withContext executeGetDeviceMetrics()
            }
            if (cleanName == ToolNames.BROWSER_NAVIGATE) {
                return@withContext executeBrowserNavigate(args)
            }
            if (cleanName == ToolNames.BROWSER_SNAPSHOT) {
                return@withContext executeBrowserSnapshot(args)
            }
            if (cleanName == ToolNames.BROWSER_ACT) {
                return@withContext executeBrowserAct(args)
            }
            if (cleanName == ToolNames.BROWSER_SCREENSHOT) {
                return@withContext executeBrowserScreenshot()
            }
            if (cleanName == ToolNames.BROWSER_RESET) {
                return@withContext executeBrowserReset()
            }
            if (cleanName == ToolNames.READ_SKILL) {
                return@withContext executeReadSkill(args)
            }

            val fs = fileSystem
            if (fs == null) {
                return@withContext ToolResult(false, "No project is open. Please open a project first.")
            }

            when (cleanName) {
                ToolNames.LIST_FILES -> executeListFiles(fs, args)
                ToolNames.READ_FILE -> executeReadFile(fs, args)
                ToolNames.SEARCH_CODE -> executeSearchCode(fs, args)
                ToolNames.GET_FILE_SUMMARY -> executeGetFileSummary(fs, args)
                ToolNames.PROPOSE_FILE_EDIT -> executeProposeEdit(fs, args)
                ToolNames.CREATE_FILE -> executeCreateFile(fs, args)
                ToolNames.DELETE_FILE -> executeDeleteFile(fs, args)
                ToolNames.EXECUTE_COMMAND -> executeCommand(args, onOutput, yieldEarlyIf)
                ToolNames.SHOW_IMAGE -> executeShowImage(fs, args)
                else -> ToolResult(false, "Unknown tool: $name")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            ToolResult(false, "Tool execution failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun argString(args: JsonObject, key: String): String? {
        return args[key]?.jsonPrimitive?.content
    }

    private fun argInt(args: JsonObject, key: String): Int? {
        return args[key]?.jsonPrimitive?.content?.toIntOrNull()
    }

    private suspend fun executeWebSearch(args: JsonObject): ToolResult {
        val query = argString(args, "query") ?: return ToolResult(false, "Missing 'query' argument for web search.")
        val limit = argInt(args, "limit") ?: 5
        val result = webSearchClient.search(query, limit)
        return result.fold(
            onSuccess = { list ->
                ToolResult(true, webSearchClient.formatResultsForAgent(query, list))
            },
            onFailure = { e ->
                ToolResult(false, "Web search failed: ${e.message ?: "Network or query error"}")
            }
        )
    }

    private suspend fun executeFetchWebPage(args: JsonObject): ToolResult {
        val url = argString(args, "url") ?: return ToolResult(false, "Missing 'url' argument for fetch_web_page.")
        val startLine = argInt(args, "start_line")
        val endLine = argInt(args, "end_line")
        val result = webPageFetcher.fetch(url, startLine, endLine)
        return result.fold(
            onSuccess = { content ->
                ToolResult(true, content)
            },
            onFailure = { e ->
                ToolResult(false, "Failed to fetch web page ($url): ${e.message ?: "Network or content error"}")
            }
        )
    }

    private suspend fun executeListFiles(fs: ProjectFileSystem, args: JsonObject): ToolResult {
        val rawPath = argString(args, "path") ?: return ToolResult(false, "Missing 'path' argument")
        val safePath = normalizeAgentPath(rawPath) ?: return ToolResult(false, "Invalid path: $rawPath")

        val rootUri = projectRootUri ?: return ToolResult(false, "No project root")
        val targetUri = if (safePath == ".") rootUri else {
            fs.resolveRelativeUri(rootUri, safePath) ?: return ToolResult(false, "Cannot resolve path: $rawPath")
        }

        // Bound the output so a huge directory cannot flood the agent context. PathSafety is
        // intentionally NOT applied here: visibility semantics stay unchanged (ignored segments
        // remain listed); PathSafety already blocks .git/build etc. as path arguments.
        val children = fs.listChildren(targetUri)
        val totalCount = children.size
        val shownChildren = if (totalCount > MAX_LIST_FILES_ENTRIES) {
            children.take(MAX_LIST_FILES_ENTRIES)
        } else {
            children
        }

        var listing = shownChildren.joinToString("\n") { node ->
            val prefix = if (node.isDirectory) "DIR " else "    "
            val size = if (!node.isDirectory && node.size != null) " (${node.size}B)" else ""
            "${prefix}${node.name}$size"
        }

        var byteTruncated = false
        val utf8Bytes = listing.toByteArray(Charsets.UTF_8)
        if (utf8Bytes.size > MAX_BYTES_PER_READ) {
            byteTruncated = true
            val truncatedString = String(utf8Bytes, 0, MAX_BYTES_PER_READ, Charsets.UTF_8)
            val lastNewline = truncatedString.lastIndexOf('\n')
            listing = if (lastNewline > MAX_BYTES_PER_READ / 2) {
                truncatedString.substring(0, lastNewline)
            } else {
                truncatedString
            }
        }

        if (listing.isEmpty()) return ToolResult(true, "(empty directory)")

        val notice = buildString {
            if (totalCount > MAX_LIST_FILES_ENTRIES) {
                append("\n\n[Truncated: showing $MAX_LIST_FILES_ENTRIES of $totalCount entries.]")
            }
            if (byteTruncated) {
                append("\n\n[Content truncated at 45 KB (46,080 bytes) limit.]")
            }
        }
        return ToolResult(true, listing + notice)
    }

    private suspend fun executeReadFile(fs: ProjectFileSystem, args: JsonObject): ToolResult {
        val rawPath = argString(args, "path") ?: return ToolResult(false, "Missing 'path' argument")
        val relPath = normalizeAgentPath(rawPath) ?: return ToolResult(false, "Invalid path: $rawPath")

        val rootUri = projectRootUri ?: return ToolResult(false, "No project root")
        val fileUri = fs.resolveRelativeUri(rootUri, relPath)
            ?: return ToolResult(false, "File not found: $rawPath")

        if (!fs.exists(fileUri)) {
            return ToolResult(false, "File not found: $rawPath")
        }

        // Reject large/unknown files before materializing their contents in memory.
        val size = fs.fileSize(fileUri)
            ?: return ToolResult(false, "Cannot determine the size of '$relPath'; refusing to read it safely.")
        if (size > MAX_FILE_SIZE_BYTES) {
            val sizeMb = size / (1024 * 1024)
            return ToolResult(
                false,
                "File '$relPath' exceeds maximum allowed size (${sizeMb} MB > ${MAX_FILE_SIZE_MB} MB). Files larger than ${MAX_FILE_SIZE_MB} MB cannot be opened."
            )
        }

        val content = fs.readTextFile(fileUri)
            ?: return ToolResult(false, "Cannot read file: $relPath (may be binary or unreadable)")

        if (content.isEmpty()) {
            return ToolResult(true, "(0 lines)\n(empty file)")
        }

        val allLines = content.lines()
        val totalLines = allLines.size
        val requestedStart = argInt(args, "start_line")
        val requestedEnd = argInt(args, "end_line")

        // 2. Line bounds & 800 lines limit
        val startLine = (requestedStart ?: 1).coerceAtLeast(1)
        if (startLine > totalLines && totalLines > 0) {
            return ToolResult(
                true,
                "(0 lines shown of $totalLines total)\n[start_line $startLine is beyond end of file ($totalLines lines total).]"
            )
        }

        val maxAllowedEnd = startLine + MAX_LINES_PER_READ - 1
        val targetEnd = requestedEnd ?: if (requestedStart != null) totalLines else minOf(totalLines, MAX_LINES_PER_READ)

        var lineTruncated = false
        val endLine = if (targetEnd > maxAllowedEnd) {
            lineTruncated = true
            maxAllowedEnd.coerceAtMost(totalLines)
        } else {
            targetEnd.coerceAtMost(totalLines)
        }

        if (requestedEnd == null && requestedStart == null && totalLines > MAX_LINES_PER_READ) {
            lineTruncated = true
        }

        val startIndex = (startLine - 1).coerceIn(0, totalLines)
        val endIndex = endLine.coerceIn(startIndex, totalLines)
        val slicedLines = allLines.subList(startIndex, endIndex)
        val linesText = slicedLines.joinToString("\n")

        // 3. Byte limit: 45 KB (46,080 bytes)
        var byteTruncated = false
        var outputText = linesText
        val utf8Bytes = linesText.toByteArray(Charsets.UTF_8)
        if (utf8Bytes.size > MAX_BYTES_PER_READ) {
            byteTruncated = true
            val truncatedString = String(utf8Bytes, 0, MAX_BYTES_PER_READ, Charsets.UTF_8)
            val lastNewline = truncatedString.lastIndexOf('\n')
            outputText = if (lastNewline > MAX_BYTES_PER_READ / 2) {
                truncatedString.substring(0, lastNewline)
            } else {
                truncatedString
            }
        }

        val displayedLineCount = outputText.lines().size
        val notice = buildString {
            if (byteTruncated) {
                append("\n\n[Content truncated at 45 KB (46,080 bytes) limit. Showing lines $startLine to ${startLine + displayedLineCount - 1} of $totalLines total lines. Specify a narrower line range using 'start_line' and 'end_line'.]")
            } else if (lineTruncated) {
                val nextStart = endLine + 1
                append("\n\n[Showing lines $startLine to $endLine of $totalLines total lines (capped at $MAX_LINES_PER_READ lines per read). Specify 'start_line=$nextStart' to view remaining lines.]")
            }
        }

        val header = if (lineTruncated || byteTruncated || requestedStart != null || requestedEnd != null) {
            "($displayedLineCount lines shown of $totalLines total)"
        } else {
            "($totalLines lines)"
        }

        return ToolResult(true, "$header\n$outputText$notice")
    }

    private suspend fun executeSearchCode(fs: ProjectFileSystem, args: JsonObject): ToolResult = runCatching {
        val query = argString(args, "query") ?: return ToolResult(false, "Missing 'query' argument")
        val filePattern = argString(args, "file_pattern")

        // ReDoS mitigation 1/3: reject over-long queries — no legitimate per-line search needs
        // them, and a long pattern leaves a catastrophic regex more room to explode.
        if (query.length > MAX_SEARCH_QUERY_LENGTH) {
            return ToolResult(
                false,
                "Search query is too long (${query.length} characters, max $MAX_SEARCH_QUERY_LENGTH). Use a shorter query or narrow the search with 'file_pattern'."
            )
        }

        val rootUri = projectRootUri ?: return ToolResult(false, "No project root")
        val results = mutableListOf<String>()

        val queryRegex = if (query.contains('|') || query.contains(".*") || query.contains("\\b")) {
            // ReDoS mitigation 2/3: reject nested-quantifier patterns before compiling them.
            if (looksLikeNestedQuantifierPattern(query)) {
                return ToolResult(
                    false,
                    "Search query '$query' looks like a nested-quantifier regex (e.g. '(a+)+') that can hang the search. Simplify the pattern or search for a literal string."
                )
            }
            runCatching { Regex(query, RegexOption.IGNORE_CASE) }.getOrNull()
        } else null

        // ReDoS mitigation 3/3 (amplification guard): bound total directory listings per search.
        // Self-referential in-root symlinks (link -> .) would otherwise turn depth-bounded
        // recursion into an exponential fan-out of listChildren calls.
        val budget = SearchListBudget(MAX_SEARCH_LIST_CALLS)
        searchRecursive(fs, rootUri, rootUri, query, queryRegex, filePattern, results, depth = 0, maxDepth = 10, maxResults = 30, budget = budget)
        if (budget.exhausted) {
            results.add(
                "[Search stopped early: reached the limit of $MAX_SEARCH_LIST_CALLS directory listings " +
                    "(often caused by recursive symlinks); some directories were not searched.]"
            )
        }

        ToolResult(true, if (results.isEmpty()) "No matches found" else results.joinToString("\n"))
    }.getOrElse { e ->
        ToolResult(false, "Search failed: ${e.message ?: e.javaClass.simpleName}")
    }

    /**
     * Heuristic ReDoS guard for model-chosen search regexes: detects the classic catastrophic
     * backtracking shape — a quantifier (*, +, ?, {n,m}) applied to a group that itself contains
     * a quantifier, e.g. `(a+)+`, `(a*)*`, `((a)+)+`, `(a+){2,5}`.
     *
     * This is a scanner over the pattern string, NOT a full regex analyzer, and is imperfect by
     * nature: it does not model character classes (`[*]` inside `[...]` is a literal, not a
     * quantifier), and it misses some dangerous forms such as overlapping alternations
     * (`(a|aa)+`). False rejections and false acceptances are both possible; this guard only
     * narrows the attack surface alongside the query-length cap, the per-line input truncation,
     * and the listChildren budget.
     */
    internal fun looksLikeNestedQuantifierPattern(pattern: String): Boolean {
        // One entry per currently open group: whether a quantifier was seen inside it so far.
        val groupHasQuantifier = ArrayDeque<Boolean>()

        fun markInnermostGroup() {
            if (groupHasQuantifier.isNotEmpty()) {
                val lastIndex = groupHasQuantifier.size - 1
                groupHasQuantifier[lastIndex] = true
            }
        }

        fun isQuantifierChar(c: Char): Boolean = c == '*' || c == '+' || c == '?'

        /** True when the pattern position starts a quantifier (*, +, ?, or a {n,m} repetition). */
        fun startsQuantifierAt(index: Int): Boolean {
            if (index >= pattern.length) return false
            val c = pattern[index]
            if (isQuantifierChar(c)) return true
            if (c == '{') {
                val close = pattern.indexOf('}', index)
                if (close > index + 1) {
                    val body = pattern.substring(index + 1, close)
                    return body.all { it.isDigit() || it == ',' }
                }
            }
            return false
        }

        var i = 0
        while (i < pattern.length) {
            when (val c = pattern[i]) {
                '\\' -> i += 2 // Escaped character (or a trailing escape): skip it.
                '(' -> {
                    groupHasQuantifier.addLast(false)
                    i++
                }
                ')' -> {
                    val hasQuantifierInside = groupHasQuantifier.removeLastOrNull() ?: false
                    if (hasQuantifierInside && startsQuantifierAt(i + 1)) return true
                    // A quantified inner group makes the enclosing group quantified too.
                    if (hasQuantifierInside) markInnermostGroup()
                    i++
                }
                '*', '+', '?' -> {
                    // Count as a quantifier only when it follows a real atom: not at the start,
                    // right after '(' (handles (?: and (?= ...), or after another quantifier
                    // (lazy markers like +?).
                    val prev = pattern.getOrNull(i - 1)
                    if (prev != null && prev != '(' && !isQuantifierChar(prev)) {
                        markInnermostGroup()
                    }
                    i++
                }
                '{' -> {
                    // A repetition like a{2,3} quantifies the preceding atom; a '{' right after
                    // ')' is already covered by the ')' branch above.
                    val prev = pattern.getOrNull(i - 1)
                    val followsAtom = prev != null && prev != '(' && prev != '{' && !isQuantifierChar(prev)
                    if (followsAtom && startsQuantifierAt(i)) {
                        markInnermostGroup()
                    }
                    i++
                }
                else -> i++
            }
        }
        return false
    }

    private suspend fun searchRecursive(
        fs: ProjectFileSystem,
        rootUri: Uri,
        uri: Uri,
        query: String,
        queryRegex: Regex?,
        filePattern: String?,
        results: MutableList<String>,
        depth: Int,
        maxDepth: Int,
        maxResults: Int,
        currentPath: String = "",
        budget: SearchListBudget
    ) {
        if (depth > maxDepth || results.size >= maxResults) return
        // Stop descending once the per-search listing budget is spent (symlink-loop guard).
        if (!budget.tryConsume()) return

        val children = runCatching { fs.listChildren(uri) }.getOrElse { emptyList() }
        for (child in children) {
            if (results.size >= maxResults) break
            if (PathSafety.shouldIgnore(child.name, child.isDirectory)) continue

            val childPath = if (currentPath.isEmpty()) child.name else "$currentPath/${child.name}"
            val entryUri = if (fs.isSymbolicLink(child.uri)) {
                fs.resolveRelativeUri(rootUri, childPath) ?: continue
            } else {
                child.uri
            }

            if (child.isDirectory) {
                searchRecursive(fs, rootUri, entryUri, query, queryRegex, filePattern, results, depth + 1, maxDepth, maxResults, childPath, budget)
            } else {
                if (filePattern != null) {
                    val matchesName = globMatch(filePattern, child.name)
                    val matchesPath = if (filePattern.contains('/')) globMatch(filePattern, childPath) else false
                    if (!matchesName && !matchesPath) continue
                }
                val childSize = child.size
                if (childSize != null && childSize > 500_000) continue

                val content = runCatching { fs.readTextFile(entryUri) }.getOrNull() ?: continue
                val lines = content.lines()
                for ((i, line) in lines.withIndex()) {
                    // Bound the input the model-chosen regex sees per line (ReDoS mitigation);
                    // literal (non-regex) matching keeps the full line so its behavior is
                    // unchanged.
                    val matchSubject = if (queryRegex != null && line.length > MAX_SEARCH_LINE_LENGTH) {
                        line.substring(0, MAX_SEARCH_LINE_LENGTH)
                    } else {
                        line
                    }
                    val isMatch = if (queryRegex != null) {
                        queryRegex.containsMatchIn(matchSubject) || matchSubject.contains(query, ignoreCase = true)
                    } else {
                        line.contains(query, ignoreCase = true)
                    }
                    if (isMatch) {
                        results.add("$childPath:${i + 1}: ${line.trim().take(120)}")
                        if (results.size >= maxResults) return
                    }
                }
            }
        }
    }

    /**
     * Per-search budget on [ProjectFileSystem.listChildren] calls. Depth-bounded recursion over
     * self-referential in-root symlinks (link -> .) would otherwise amplify into ~k^maxDepth
     * listings; once the budget is exhausted the search stops descending and reports a notice.
     * Search recursion is sequential, so no synchronization is needed.
     */
    private class SearchListBudget(private val maxCalls: Int) {
        private var used = 0
        var exhausted: Boolean = false
            private set

        fun tryConsume(): Boolean {
            if (used >= maxCalls) {
                exhausted = true
                return false
            }
            used++
            return true
        }
    }

    internal fun globToRegex(pattern: String): Regex {
        val sb = StringBuilder("^")
        var inBrace = false
        var i = 0
        val len = pattern.length

        while (i < len) {
            val c = pattern[i]
            when (c) {
                '*' -> {
                    if (i + 1 < len && pattern[i + 1] == '*') {
                        sb.append(".*")
                        i++
                    } else {
                        sb.append(".*")
                    }
                }
                '?' -> sb.append(".")
                '.' -> sb.append("\\.")
                '\\' -> {
                    if (i + 1 < len) {
                        sb.append("\\").append(pattern[i + 1])
                        i++
                    } else {
                        sb.append("\\\\")
                    }
                }
                '{' -> {
                    sb.append("(?:")
                    inBrace = true
                }
                '}' -> {
                    if (inBrace) {
                        sb.append(")")
                        inBrace = false
                    } else {
                        sb.append("\\}")
                    }
                }
                ',' -> {
                    if (inBrace) {
                        sb.append("|")
                    } else {
                        sb.append(",")
                    }
                }
                '(', ')', '[', ']', '+', '^', '$', '|' -> {
                    sb.append('\\').append(c)
                }
                else -> sb.append(c)
            }
            i++
        }
        if (inBrace) {
            sb.append(")")
        }
        sb.append("$")
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    internal fun globMatch(pattern: String, name: String): Boolean {
        if (pattern.isBlank() || pattern == "*") return true
        return runCatching {
            globToRegex(pattern).matches(name)
        }.getOrElse {
            fallbackMatch(pattern, name)
        }
    }

    private fun fallbackMatch(pattern: String, name: String): Boolean {
        if (pattern.contains('{') && pattern.contains('}')) {
            val start = pattern.indexOf('{')
            val end = pattern.indexOf('}')
            if (start < end) {
                val prefix = pattern.substring(0, start)
                val suffix = pattern.substring(end + 1)
                val options = pattern.substring(start + 1, end).split(',')
                for (opt in options) {
                    if (fallbackMatch("$prefix$opt$suffix", name)) return true
                }
                return false
            }
        }
        if (pattern.startsWith("*.")) {
            val ext = pattern.removePrefix("*.")
            return name.endsWith(".$ext", ignoreCase = true)
        }
        if (pattern.startsWith("*") && pattern.endsWith("*") && pattern.length > 2) {
            val sub = pattern.removeSurrounding("*")
            return name.contains(sub, ignoreCase = true)
        }
        if (pattern.startsWith("*")) {
            return name.endsWith(pattern.removePrefix("*"), ignoreCase = true)
        }
        if (pattern.endsWith("*")) {
            return name.startsWith(pattern.removeSuffix("*"), ignoreCase = true)
        }
        return name.equals(pattern, ignoreCase = true)
    }

    private suspend fun executeGetFileSummary(fs: ProjectFileSystem, args: JsonObject): ToolResult {
        val rawPath = argString(args, "path") ?: return ToolResult(false, "Missing 'path' argument")
        val relPath = normalizeAgentPath(rawPath) ?: return ToolResult(false, "Invalid path: $rawPath")

        val rootUri = projectRootUri ?: return ToolResult(false, "No project root")
        val fileUri = fs.resolveRelativeUri(rootUri, relPath)
            ?: return ToolResult(false, "File not found: $rawPath")

        if (!fs.exists(fileUri)) {
            return ToolResult(false, "File not found: $rawPath")
        }

        val size = fs.fileSize(fileUri)
            ?: return ToolResult(false, "Cannot determine the size of '$relPath'; refusing to summarize it safely.")
        if (size > MAX_FILE_SIZE_BYTES) {
            return ToolResult(false, "File '$relPath' exceeds maximum allowed size (${size / (1024 * 1024)} MB > ${MAX_FILE_SIZE_MB} MB).")
        }
        val content = fs.readTextFile(fileUri)
            ?: return ToolResult(false, "Cannot read file: $rawPath")

        val lines = content.lines()
        val lineCount = lines.size
        val lang = languageFromPath(relPath)
        val head = lines.take(10).joinToString("\n")
        val tail = if (lineCount > 20) lines.takeLast(5).joinToString("\n") else ""

        val summary = buildString {
            append("File: $relPath\n")
            append("Language: $lang\n")
            append("Lines: $lineCount\n")
            append("Size: ${content.length} chars\n")
            append("\n--- First 10 lines ---\n")
            append(head)
            if (tail.isNotEmpty()) {
                append("\n\n--- Last 5 lines ---\n")
                append(tail)
            }
        }
        return ToolResult(true, summary)
    }

    private suspend fun executeProposeEdit(fs: ProjectFileSystem, args: JsonObject): ToolResult {
        val rawPath = argString(args, "path") ?: return ToolResult(false, "Missing 'path' argument")
        val newContent = argString(args, "content")
            ?: argString(args, "new_content")
            ?: argString(args, "replacement")
            ?: return ToolResult(false, "Missing 'content' argument")
        val oldContent = argString(args, "old_content")
            ?: argString(args, "target")
            ?: argString(args, "target_content")
            ?: argString(args, "search")

        val relPath = normalizeAgentPath(rawPath) ?: return ToolResult(false, "Invalid path: $rawPath")

        val rootUri = projectRootUri ?: return ToolResult(false, "No project root")
        val fileUri = fs.resolveRelativeUri(rootUri, relPath)
            ?: return ToolResult(false, "File not found: $rawPath")

        if (!fs.exists(fileUri)) {
            return ToolResult(false, "File not found: $rawPath")
        }

        // Rollback integrity: a rejected edit is restored from originalContent, so refuse files
        // whose content cannot be captured losslessly — the same guard delete_file applies.
        // Size is checked BEFORE reading so oversized files are never materialized in memory.
        val size = fs.fileSize(fileUri)
            ?: return ToolResult(false, "Cannot determine the size of '$relPath'; refusing to edit it safely.")
        if (size > MAX_FILE_SIZE_BYTES) {
            val sizeMb = size / (1024 * 1024)
            return ToolResult(
                false,
                "File '$relPath' exceeds maximum allowed size (${sizeMb} MB > ${MAX_FILE_SIZE_MB} MB). Files larger than ${MAX_FILE_SIZE_MB} MB cannot be edited."
            )
        }

        // A rejected edit is restored from this snapshot; unreadable or binary content could not
        // be restored, so refuse to propose the edit instead of staging an irreversible change.
        val originalContent = fs.readTextFile(fileUri)
            ?: return ToolResult(false, "Cannot safely edit '$relPath': original content is unreadable, so it could not be restored on rejection.")
        if (!isSafeTextContent(originalContent)) {
            return ToolResult(false, "Cannot safely edit '$relPath': content appears binary and cannot be restored losslessly by text rollback.")
        }

        val resolveResult = EditResolver.resolveEdit(
            originalContent = originalContent,
            newContent = newContent,
            oldContent = oldContent
        )

        if (!resolveResult.success) {
            return ToolResult(false, resolveResult.errorMessage ?: "Failed to resolve edit")
        }

        val proposedContent = resolveResult.proposedContent

        // Write directly to workspace filesystem so terminal execution and verification work immediately
        fs.writeTextFile(fileUri, proposedContent)

        // F-07: stage the exact on-disk bytes, not the pre-write resolved content, so any
        // write-time transformation (e.g. a formatter) is what review shows and hashes.
        val stagedContent = fs.readTextFile(fileUri) ?: proposedContent

        val change = PendingChange(
            id = java.util.UUID.randomUUID().toString(),
            sessionId = "",
            filePath = relPath,
            changeType = ChangeType.EDIT,
            originalContent = originalContent,
            proposedContent = stagedContent,
            createdAt = System.currentTimeMillis(),
            originalHash = ContentHash.sha256Hex(originalContent),
            proposedHash = ContentHash.sha256Hex(stagedContent)
        )

        return ToolResult(
            success = true,
            output = "Applied edit to $relPath in workspace. You can now execute terminal commands to build, run, or test it. Changes are staged for user review.",
            pendingChange = change
        )
    }

    private suspend fun executeCreateFile(fs: ProjectFileSystem, args: JsonObject): ToolResult {
        val rawPath = argString(args, "path") ?: return ToolResult(false, "Missing 'path' argument")
        val content = argString(args, "content") ?: return ToolResult(false, "Missing 'content' argument")

        val relPath = normalizeAgentPath(rawPath) ?: return ToolResult(false, "Invalid path: $rawPath")

        val rootUri = projectRootUri ?: return ToolResult(false, "No project root")
        // create_file must never silently overwrite an existing file: a CREATE change has no
        // original-content snapshot to restore during rejection.
        val existingUri = fs.resolveRelativeUri(rootUri, relPath)
        if (existingUri != null && fs.exists(existingUri)) {
            return ToolResult(false, "File already exists: $relPath. Use propose_file_edit to change it.")
        }
        val parentUri = resolveOrCreateParent(fs, rootUri, relPath)
            ?: return ToolResult(false, "Cannot resolve or create parent directory for: $rawPath")

        val fileName = relPath.substringAfterLast("/")
        val targetUri = fs.createFile(parentUri, fileName, mimeTypeForFileName(fileName))
            ?: return ToolResult(false, "Failed to create file: $rawPath")

        if (fs.resolveRelativeUri(rootUri, relPath) == null) {
            return ToolResult(false, "Invalid path (outside project root): $rawPath")
        }

        // Write content directly to the file in the workspace
        fs.writeTextFile(targetUri, content)

        // F-07: stage the exact on-disk bytes, not the pre-write content, so any
        // write-time transformation (e.g. a formatter) is what review shows and hashes.
        val stagedContent = fs.readTextFile(targetUri) ?: content

        val change = PendingChange(
            id = java.util.UUID.randomUUID().toString(),
            sessionId = "",
            filePath = relPath,
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = stagedContent,
            createdAt = System.currentTimeMillis(),
            originalHash = null,
            proposedHash = ContentHash.sha256Hex(stagedContent)
        )

        return ToolResult(
            success = true,
            output = "Created file $relPath in workspace. You can now execute terminal commands to build, run, or test it. Changes are staged for user review.",
            pendingChange = change
        )
    }

    private suspend fun executeDeleteFile(fs: ProjectFileSystem, args: JsonObject): ToolResult {
        val rawPath = argString(args, "path") ?: return ToolResult(false, "Missing 'path' argument")

        val relPath = normalizeAgentPath(rawPath) ?: return ToolResult(false, "Invalid path: $rawPath")

        val rootUri = projectRootUri ?: return ToolResult(false, "No project root")
        val fileUri = fs.resolveRelativeUri(rootUri, relPath)
            ?: return ToolResult(false, "File not found: $rawPath")

        if (!fs.exists(fileUri)) {
            return ToolResult(false, "File not found: $rawPath")
        }

        // Deletion is currently reversible only for text files captured by readTextFile. Refuse
        // unreadable/binary content instead of deleting data that rejection cannot restore.
        val originalContent = fs.readTextFile(fileUri)
            ?: return ToolResult(false, "Cannot safely delete '$relPath': original content is unreadable, so it could not be restored on rejection.")
        if (!isSafeTextContent(originalContent)) {
            return ToolResult(false, "Cannot safely delete '$relPath': content appears binary and cannot be restored losslessly by text rollback.")
        }

        // Delete from workspace filesystem and report failures rather than recording a false success.
        if (!fs.deleteFile(fileUri)) {
            return ToolResult(false, "Failed to delete file: $relPath")
        }

        val change = PendingChange(
            id = java.util.UUID.randomUUID().toString(),
            sessionId = "",
            filePath = relPath,
            changeType = ChangeType.DELETE,
            originalContent = originalContent,
            proposedContent = null,
            createdAt = System.currentTimeMillis(),
            originalHash = ContentHash.sha256Hex(originalContent),
            proposedHash = null
        )

        return ToolResult(
            success = true,
            output = "Deleted $relPath from workspace. Staged for user review.",
            pendingChange = change
        )
    }

    private fun isSafeTextContent(content: String): Boolean = content.none { char ->
        char == '\uFFFD' || (char != '\t' && char != '\n' && char != '\r' && char.isISOControl())
    }

    private fun languageFromPath(path: String): String {
        val ext = path.substringAfterLast('.', "")
        return when (ext.lowercase()) {
            "kt", "kts" -> "Kotlin"
            "java" -> "Java"
            "py" -> "Python"
            "js" -> "JavaScript"
            "ts", "tsx" -> "TypeScript"
            "jsx" -> "JSX"
            "rs" -> "Rust"
            "go" -> "Go"
            "c", "h" -> "C"
            "cpp", "cc", "cxx", "hpp" -> "C++"
            "rb" -> "Ruby"
            "swift" -> "Swift"
            "xml" -> "XML"
            "html", "htm" -> "HTML"
            "css" -> "CSS"
            "json" -> "JSON"
            "yaml", "yml" -> "YAML"
            "toml" -> "TOML"
            "md" -> "Markdown"
            "sh", "bash" -> "Shell"
            "sql" -> "SQL"
            "gradle", "gradle.kts" -> "Gradle"
            else -> "Unknown ($ext)"
        }
    }

    private suspend fun executeCommand(
        args: JsonObject,
        onOutput: ((String) -> Unit)? = null,
        yieldEarlyIf: (() -> Boolean)? = null
    ): ToolResult {
        val command = argString(args, "command") ?: return ToolResult(false, "Missing 'command' argument")
        val waitSeconds = argInt(args, "wait_seconds") ?: com.koda.dev.core.terminal.ManagedTaskManager.DEFAULT_WAIT_SECONDS
        val isBackground = args["is_background"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
        val currentWorkDir = (terminalExecutor as? com.koda.dev.core.terminal.PosixTerminalExecutor)?.let {
            it.currentWorkingDir ?: it.activeDirectory
        }

        return when (val res = taskManager.launch(
            command = command,
            workingDir = currentWorkDir,
            waitSeconds = waitSeconds,
            isBackground = isBackground,
            onOutputChunk = onOutput,
            yieldEarlyIf = yieldEarlyIf
        )) {
            is com.koda.dev.core.terminal.TaskLaunchResult.Completed -> {
                ToolResult(
                    success = res.exitCode == 0,
                    output = if (res.output.isEmpty()) "(command executed successfully with exit code 0)" else res.output
                )
            }
            is com.koda.dev.core.terminal.TaskLaunchResult.Running -> {
                // Record ownership so manage_task can reject cross-session task ids. Completed
                // results return their output inline and are never recorded (nothing to manage).
                ownedTaskIds.add(res.taskId)
                val msg = buildString {
                    append("Command is running in background task '${res.taskId}'.\n")
                    if (res.waitSeconds > 0) {
                        append("Status: Still active after ${res.waitSeconds}s.\n")
                    } else {
                        append("Status: Started as background daemon.\n")
                    }
                    if (res.detectedUrls.isNotEmpty()) {
                        append("[PREVIEW AVAILABLE] Local dev server detected at: ${res.detectedUrls.joinToString(", ")}\n")
                    }
                    if (res.initialOutput.isNotBlank()) {
                        append("\nInitial Output:\n")
                        append(res.initialOutput.trimEnd())
                        append("\n")
                    }
                    append("\nNEXT STEPS: Call `manage_task(action='status', task_id='${res.taskId}')` to inspect live progress, or `manage_task(action='kill', task_id='${res.taskId}')` if you decide to abort it.")
                }
                ToolResult(true, msg)
            }
            is com.koda.dev.core.terminal.TaskLaunchResult.Error -> {
                ToolResult(false, res.message)
            }
        }
    }

    /**
     * manage_task: inspect and control background tasks.
     *
     * Session-ownership semantics: [taskManager] is app-global (shared across chat sessions and
     * projects), so this executor records every task id it launches through [executeCommand] in
     * [ownedTaskIds]. status/kill/send_input reject ids outside that set with "Task not found or
     * not owned by this session", and list() filters the manager's results to owned ids only.
     * The set is cleared on bind()/unbind(), so tasks from a previous project context
     * intentionally become invisible after switching projects. Completed launches return their
     * output inline and are never recorded (there is nothing left to manage).
     */
    private fun executeManageTask(args: JsonObject): ToolResult {
        val action = argString(args, "action")?.lowercase()?.trim()
            ?: return ToolResult(false, "Missing 'action' parameter (must be 'status', 'kill', 'send_input', or 'list')")

        return when (action) {
            "list" -> {
                // Only tasks this session launched are visible (cross-session isolation).
                val list = taskManager.list().filter { it.taskId in ownedTaskIds }
                if (list.isEmpty()) {
                    ToolResult(true, "No background tasks currently running.")
                } else {
                    val sb = StringBuilder("Active Background Tasks (${list.size}):\n")
                    for (t in list) {
                        val stateStr = if (t.isAlive) "RUNNING" else "EXITED (code: ${t.exitCode})"
                        val stallStr = if (t.isStalled) " [STALL WARNING]" else ""
                        val previewStr = if (t.detectedUrls.isNotEmpty()) " [Preview: ${t.detectedUrls.joinToString(", ")}]" else ""
                        sb.append("• [${t.taskId}] '${t.command}' — $stateStr (${t.runtimeSeconds}s elapsed)$stallStr$previewStr\n")
                    }
                    ToolResult(true, sb.toString().trimEnd())
                }
            }
            "status" -> {
                val taskId = argString(args, "task_id")
                    ?: return ToolResult(false, "Missing 'task_id' parameter for status action")
                if (taskId !in ownedTaskIds) {
                    return ToolResult(false, "Task '$taskId' not found or not owned by this session.")
                }
                val status = taskManager.getStatus(taskId)
                    ?: return ToolResult(false, "Task '$taskId' not found")

                val sb = StringBuilder()
                sb.append("Task ID: ${status.taskId}\n")
                sb.append("Command: ${status.command}\n")
                sb.append("Status: ${if (status.isAlive) "RUNNING" else "EXITED (code: ${status.exitCode})"}\n")
                sb.append("Runtime: ${status.runtimeSeconds}s\n")
                sb.append("Silence: ${status.silenceSeconds}s since last output\n")
                deviceMetricsStatusLine()?.let { sb.append(it).append("\n") }
                if (status.detectedUrls.isNotEmpty()) {
                    sb.append("[PREVIEW AVAILABLE] Local dev server URL(s): ${status.detectedUrls.joinToString(", ")}\n")
                }

                if (status.isStalled) {
                    val isPipedToTailOrHead = Regex("""\|\s*(tail|head)\b""").containsMatchIn(status.command)
                    if (isPipedToTailOrHead) {
                        sb.append("\n[STALL WARNING] Process has produced 0 output for ${status.silenceSeconds} seconds. NOTICE: This command is piped to 'tail' or 'head', which buffers all output until the process exits (EOF). Do NOT pipe build or test commands to tail/head.\n")
                    } else {
                        sb.append("\n[STALL WARNING] Process has produced 0 output for ${status.silenceSeconds} seconds. It may be deadlocked, waiting for unhandled stdin, or hung on network. You may kill it using manage_task(action='kill', task_id='$taskId').\n")
                    }
                }

                sb.append("\nRecent Output:\n")
                sb.append(if (status.recentOutput.isNotBlank()) status.recentOutput.trimEnd() else "(no output recorded yet)")

                ToolResult(true, sb.toString())
            }
            "kill" -> {
                val taskId = argString(args, "task_id")
                    ?: return ToolResult(false, "Missing 'task_id' parameter for kill action")
                if (taskId !in ownedTaskIds) {
                    return ToolResult(false, "Task '$taskId' not found or not owned by this session.")
                }
                val success = taskManager.kill(taskId)
                if (success) {
                    ToolResult(true, "Task '$taskId' was terminated successfully.")
                } else {
                    ToolResult(false, "Failed to kill task '$taskId' (not found or already dead).")
                }
            }
            "send_input" -> {
                val taskId = argString(args, "task_id")
                    ?: return ToolResult(false, "Missing 'task_id' parameter for send_input action")
                if (taskId !in ownedTaskIds) {
                    return ToolResult(false, "Task '$taskId' not found or not owned by this session.")
                }
                val input = argString(args, "input")
                    ?: return ToolResult(false, "Missing 'input' parameter for send_input action")
                val success = taskManager.sendInput(taskId, input)
                if (success) {
                    ToolResult(true, "Sent input to task '$taskId'.")
                } else {
                    ToolResult(false, "Failed to send input to task '$taskId' (task not found, not running, or stdin closed).")
                }
            }
            else -> {
                ToolResult(false, "Unknown action '$action'. Supported actions are: 'status', 'kill', 'send_input', 'list'.")
            }
        }
    }

    /**
     * ask_user: suspends until the user answers in the chat UI (option tap,
     * custom text, or dismiss). See PendingQuestionStore and
     * docs/BUILD_EXPERIENCE_IMPROVEMENT_PLAN.md Phase 2.
     */
    private suspend fun executeAskUser(args: JsonObject): ToolResult {
        val question = argString(args, "question")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return ToolResult(false, "Missing 'question' argument for ask_user.")
        val optionsArray = args["options"] as? JsonArray
            ?: return ToolResult(false, "Missing 'options' array for ask_user. Provide 2-4 options: [{\"id\":\"...\",\"label\":\"...\"}].")

        val seenIds = mutableSetOf<String>()
        val options = mutableListOf<AskUserOption>()
        for ((index, element) in optionsArray.withIndex()) {
            val obj = element as? JsonObject
                ?: return ToolResult(false, "options[$index] must be an object with id and label.")
            val label = obj["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (label.isEmpty()) {
                return ToolResult(false, "options[$index] is missing a non-blank 'label'.")
            }
            var id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                .ifBlank { label.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(40) }
                .ifBlank { "option_$index" }
            if (!seenIds.add(id)) {
                var suffix = 2
                while (!seenIds.add("$id-$suffix")) suffix++
                id = "$id-$suffix"
            }
            val description = obj["description"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            options += AskUserOption(id = id, label = label, description = description)
        }
        if (options.size !in 2..4) {
            return ToolResult(false, "ask_user requires between 2 and 4 options; got ${options.size}.")
        }

        val allowCustom = (args["allow_custom"] as? JsonPrimitive)?.contentOrNull
            ?.toBooleanStrictOrNull() ?: true

        val call = PendingQuestionCall(question = question, options = options, allowCustom = allowCustom)
        val answer = pendingQuestionStore.ask(call)
            ?: return ToolResult(false, "Another question is already pending for the user. Wait for it to be answered before asking again.")

        val payload = buildJsonObject {
            when (answer) {
                is AskUserAnswer.OptionChosen -> {
                    put("choice", answer.id)
                    put("label", answer.label)
                }
                is AskUserAnswer.Custom -> {
                    put("choice", "custom")
                    put("text", answer.text)
                }
                AskUserAnswer.Dismissed -> put("choice", "dismissed")
            }
        }
        return ToolResult(true, payload.toString())
    }

    private suspend fun executeGetDeviceMetrics(): ToolResult {
        val collector = deviceMetricsCollector
            ?: return ToolResult(false, "Device metrics are unavailable in this environment.")
        return ToolResult(true, collector.snapshotNow().formatForAgent())
    }

    /** One-line live metrics appended to manage_task status so stalls are diagnosed with evidence. */
    private fun deviceMetricsStatusLine(): String? {
        val collector = deviceMetricsCollector ?: return null
        // Non-suspending path (executeManageTask is not a suspend fun): use the
        // sampler's latest snapshot; the get_device_metrics tool does a fresh one-shot.
        return collector.latest.value
            ?.formatForAgent()
            ?.take(320)
            ?.let { "\nDevice: $it" }
    }

    private suspend fun executeBrowserNavigate(args: JsonObject): ToolResult {
        val url = argString(args, "url")?.trim()
        if (url.isNullOrBlank()) {
            return ToolResult(false, "Missing 'url' parameter")
        }
        val res = browserController.navigate(url, fromAgent = true)
        val out = buildString {
            appendLine(res.message)
            if (res.finalUrl.isNotBlank()) appendLine("URL: ${res.finalUrl}")
            if (res.title.isNotBlank()) appendLine("Title: ${res.title}")
            if (res.consoleErrors.isNotEmpty()) {
                appendLine("Console Errors:")
                res.consoleErrors.forEach { appendLine("- $it") }
            }
        }.trimEnd()
        return ToolResult(res.success, out)
    }

    private suspend fun executeBrowserSnapshot(args: JsonObject): ToolResult {
        val includeHtml = args["include_html"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
        val snap = browserController.snapshot(includeHtml = includeHtml)
        if (!snap.success) {
            return ToolResult(false, snap.message.ifBlank { "Browser snapshot failed" })
        }
        val out = buildString {
            appendLine("URL: ${snap.url}")
            if (snap.title.isNotBlank()) appendLine("Title: ${snap.title}")
            if (snap.hasAuthOrCaptchaChallenge && snap.challengeReason.isNotBlank()) {
                appendLine("\n[ACTION REQUIRED] ${snap.challengeReason}")
            }
            if (snap.consoleErrors.isNotEmpty()) {
                appendLine("\nConsole/HTTP Errors (${snap.consoleErrors.size}):")
                snap.consoleErrors.forEach { appendLine("- $it") }
            }
            if (snap.interactiveElements.isNotEmpty()) {
                appendLine("\nInteractive Elements (${snap.interactiveElements.size}):")
                for (el in snap.interactiveElements) {
                    val attrs = buildList {
                        if (el.role.isNotBlank()) add("role=${el.role}")
                        if (el.type.isNotBlank()) add("type=${el.type}")
                        if (el.value.isNotBlank()) add("value=\"${el.value}\"")
                        if (el.href.isNotBlank()) add("href=\"${el.href}\"")
                        if (!el.inViewport) add("offscreen")
                        if (el.disabled) add("disabled")
                    }.joinToString(" ")
                    val attrPart = if (attrs.isNotBlank()) " ($attrs)" else ""
                    val labelPart = if (el.label.isNotBlank()) " \"${el.label}\"" else ""
                    val coordPart = if (el.normX >= 0 && el.normY >= 0) " @(${el.normX},${el.normY})" else ""
                    appendLine("[${el.ref}] <${el.tag}>$labelPart$attrPart$coordPart")
                }
            }
            if (snap.visibleText.isNotBlank()) {
                appendLine("\nVisible Text:")
                appendLine(snap.visibleText)
            }
            if (!snap.rawHtmlExcerpt.isNullOrBlank()) {
                appendLine("\nHTML Excerpt:")
                appendLine(snap.rawHtmlExcerpt)
            }
        }.trimEnd()
        return ToolResult(true, out)
    }

    private suspend fun executeBrowserAct(args: JsonObject): ToolResult {
        val action = argString(args, "action")?.trim()
        if (action.isNullOrBlank()) {
            return ToolResult(false, "Missing 'action' parameter")
        }
        val submit = args["submit"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
        val waitMs = argInt(args, "wait_ms")?.toLong()
        val res = browserController.act(
            action = action,
            ref = argString(args, "ref"),
            selector = argString(args, "selector"),
            text = argString(args, "text"),
            direction = argString(args, "direction"),
            key = argString(args, "key"),
            x = argInt(args, "x"),
            y = argInt(args, "y"),
            submit = submit,
            waitMs = waitMs
        )
        val out = buildString {
            if (res.actionSummary.isNotBlank()) appendLine(res.actionSummary)
            if (res.message.isNotBlank()) appendLine(res.message)
            if (res.finalUrl.isNotBlank()) appendLine("URL: ${res.finalUrl}")
            if (res.title.isNotBlank()) appendLine("Title: ${res.title}")
            if (res.consoleErrors.isNotEmpty()) {
                appendLine("Console Errors:")
                res.consoleErrors.forEach { appendLine("- $it") }
            }
        }.trimEnd()
        return ToolResult(res.success, out.ifBlank { if (res.success) "Action completed" else "Action failed" })
    }

    private suspend fun executeBrowserScreenshot(): ToolResult {
        val shot = browserController.captureScreenshot()
        if (!shot.success || shot.base64Data.isBlank()) {
            return ToolResult(false, shot.message.ifBlank { "Browser screenshot failed" })
        }
        return ToolResult(
            success = true,
            output = shot.message,
            attachedImages = listOf(
                ImageAttachment(
                    mimeType = shot.mimeType,
                    base64Data = shot.base64Data,
                    name = "browser_screenshot.jpg"
                )
            )
        )
    }

    private suspend fun executeBrowserReset(): ToolResult {
        val ok = browserController.resetSandbox()
        return ToolResult(
            success = ok,
            output = if (ok) "Sandboxed browser reset: cookies, storage, cache, and history cleared." else "Failed to reset browser."
        )
    }

    private suspend fun executeShowImage(fs: ProjectFileSystem, args: JsonObject): ToolResult {
        val rawPath = argString(args, "path")?.trim()
        if (rawPath.isNullOrBlank()) {
            return ToolResult(false, "Missing 'path' parameter for show_image")
        }
        val relPath = normalizeAgentPath(rawPath)
        if (relPath == null || relPath == ".") {
            return ToolResult(false, "Invalid or unsafe image path: $rawPath")
        }
        val ext = relPath.substringAfterLast('.', "").lowercase()
        val mimeType = SHOW_IMAGE_MIME_TYPES[ext]
            ?: return ToolResult(
                false,
                "Unsupported image format '.$ext'. Supported: ${SHOW_IMAGE_MIME_TYPES.keys.joinToString(", ") { ".$it" }}."
            )
        val rootUri = projectRootUri
            ?: return ToolResult(false, "No project is open. Please open a project first.")
        val targetUri = fs.resolveRelativeUri(rootUri, relPath)
            ?: return ToolResult(false, "Image not found: $relPath")
        if (!fs.exists(targetUri)) {
            return ToolResult(false, "Image not found: $relPath")
        }
        if (fs.isSymbolicLink(targetUri)) {
            return ToolResult(false, "Refusing to read symbolic link: $relPath")
        }
        val sizeBytes = fs.fileSize(targetUri) ?: 0L
        if (sizeBytes > FileAgentImageStore.MAX_IMAGE_BYTES) {
            return ToolResult(
                false,
                "Image is too large (${sizeBytes / (1024 * 1024)} MB). Maximum supported size is ${FileAgentImageStore.MAX_IMAGE_BYTES / (1024 * 1024)} MB."
            )
        }
        val bytes = fs.readBytes(targetUri)
            ?: return ToolResult(false, "Failed to read image bytes from: $relPath")
        if (bytes.isEmpty()) {
            return ToolResult(false, "Image file is empty: $relPath")
        }
        if (bytes.size > FileAgentImageStore.MAX_IMAGE_BYTES) {
            return ToolResult(
                false,
                "Image is too large (${bytes.size / (1024 * 1024)} MB). Maximum supported size is ${FileAgentImageStore.MAX_IMAGE_BYTES / (1024 * 1024)} MB."
            )
        }
        val caption = argString(args, "caption")?.trim()?.takeIf { it.isNotEmpty() }
        val fileName = relPath.substringAfterLast('/')
        val base64 = java.util.Base64.getEncoder().encodeToString(bytes)
        val summary = buildString {
            append("Displayed image '$fileName' (${bytes.size / 1024} KB)")
            if (caption != null) append(" — $caption")
        }
        return ToolResult(
            success = true,
            output = summary,
            attachedImages = listOf(
                ImageAttachment(
                    mimeType = mimeType,
                    base64Data = base64,
                    name = fileName
                )
            )
        )
    }

    private suspend fun executeReadSkill(args: JsonObject): ToolResult {
        val rawName = argString(args, "name")?.trim()
        if (rawName.isNullOrBlank()) {
            return ToolResult(false, "Missing 'name' argument for read_skill")
        }
        val companionFile = argString(args, "file")?.trim()?.takeIf { it.isNotBlank() }

        val discovery = skillDiscovery
        if (discovery != null) {
            // With a WorkspaceSkillDiscovery wired, it is the authority on the skill's enabled
            // state: a null resolution means the skill is missing or user-disabled, so return
            // the failure immediately. Falling through to the raw-filesystem fallback below
            // would bypass the disabled-skill control.
            val resolved = discovery.resolveSkillFile(localProjectDir, rawName, companionFile)
                ?: return ToolResult(false, "Skill '$rawName' not found or disabled.")
            val utf8 = resolved.content.toByteArray(Charsets.UTF_8)
            val body = if (utf8.size > MAX_BYTES_PER_READ) {
                String(utf8, 0, MAX_BYTES_PER_READ, Charsets.UTF_8) +
                    "\n\n[Truncated at 45 KB limit.]"
            } else {
                resolved.content
            }
            val companionsNotice = if (resolved.skill.companionFiles.isNotEmpty() && resolved.fileName == "SKILL.md") {
                "\n\n---\nCompanion files in '${resolved.skill.slug}': ${resolved.skill.companionFiles.joinToString(", ")}"
            } else {
                ""
            }
            return ToolResult(
                true,
                "Skill: ${resolved.skill.name} [${resolved.skill.scope.name.lowercase()}] (${resolved.fileName})\n\n$body$companionsNotice"
            )
        }

        // Fallback via ProjectFileSystem — only used when no WorkspaceSkillDiscovery is wired
        // (its stated test-only purpose with FakeProjectFileSystem).
        val fs = fileSystem
        val rootUri = projectRootUri
        if (fs != null && rootUri != null) {
            val cleanSlug = rawName.removePrefix("./").removePrefix("/")
            if (!PathSafety.isValidRelativePath(".agents/skills/$cleanSlug")) {
                return ToolResult(false, "Invalid skill name: $rawName")
            }
            val relFile = companionFile ?: "SKILL.md"
            val fullRel = ".agents/skills/$cleanSlug/$relFile"
            if (!PathSafety.isValidRelativePath(fullRel)) {
                return ToolResult(false, "Invalid skill file path: $relFile")
            }
            val targetUri = fs.resolveRelativeUri(rootUri, fullRel)
            if (targetUri != null && fs.exists(targetUri)) {
                val content = fs.readTextFile(targetUri)
                if (content != null) {
                    return ToolResult(true, "Skill: $cleanSlug ($relFile)\n\n$content")
                }
            }
        }

        return ToolResult(false, "Skill '$rawName' not found or disabled.")
    }

    private class NoOpAgentBrowserController : AgentBrowserController {
        override val state: StateFlow<BrowserSessionState> = MutableStateFlow(BrowserSessionState())
        override fun setSandboxMode(mode: BrowserSandboxMode) = Unit
        override fun setUserAgentMode(mode: BrowserUserAgentMode) = Unit
        override fun clearConsoleLogs() = Unit
        override fun clearErrorBanner() = Unit
        override fun setViewportSizePx(widthPx: Int, heightPx: Int) = Unit
        override suspend fun navigate(url: String, fromAgent: Boolean) =
            BrowserNavigateResult(false, "", "", emptyList(), "Sandboxed browser is unavailable in this environment.")
        override suspend fun goBack() = false
        override suspend fun goForward() = false
        override suspend fun reload() = false
        override suspend fun snapshot(includeHtml: Boolean) =
            BrowserSnapshotResult(false, "", "", "", emptyList(), null, emptyList(), message = "Sandboxed browser unavailable.")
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
        ) = BrowserActionResult(false, "", "", "", emptyList(), "Sandboxed browser unavailable.")
        override suspend fun captureScreenshot() =
            BrowserScreenshotResult(false, "", message = "Sandboxed browser unavailable.")
        override suspend fun resetSandbox() = false
    }

    companion object {
        const val MAX_LINES_PER_READ = 800
        const val MAX_BYTES_PER_READ = 46_080 // 45 KB (46,080 bytes)
        const val MAX_FILE_SIZE_MB = 10
        const val MAX_FILE_SIZE_BYTES = 10L * 1024L * 1024L
        const val MAX_LIST_FILES_ENTRIES = 500
        const val MAX_SEARCH_QUERY_LENGTH = 256
        const val MAX_SEARCH_LINE_LENGTH = 1_024
        const val MAX_SEARCH_LIST_CALLS = 2_000
        val SHOW_IMAGE_MIME_TYPES = mapOf(
            "png" to "image/png",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "webp" to "image/webp",
            "gif" to "image/gif"
        )
    }
}
