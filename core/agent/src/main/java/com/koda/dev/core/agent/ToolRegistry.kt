package com.koda.dev.core.agent

import com.koda.dev.core.ai.ToolSpec
import com.koda.dev.core.ai.ToolParameters
import com.koda.dev.core.ai.PropertyDef

import com.koda.dev.core.model.ToolNames

object ToolRegistry {

    data class RegisteredTool(
        val spec: ToolSpec,
        val readOnly: Boolean
    )

    private val tools = mutableMapOf<String, RegisteredTool>()

    fun register(spec: ToolSpec, readOnly: Boolean = true) {
        tools[spec.name] = RegisteredTool(spec, readOnly)
    }

    fun get(name: String): RegisteredTool? = tools[name] ?: tools[ToolNames.normalize(name)]

    fun allSpecs(): List<ToolSpec> = tools.values.map { it.spec }

    fun isReadOnly(name: String): Boolean = tools[name]?.readOnly ?: tools[ToolNames.normalize(name)]?.readOnly ?: true

    fun populateDefaults() {
        register(
            ToolSpec(
                name = "list_files",
                description = "List files and directories at the given path within the project. Returns file names, types, and sizes.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to PropertyDef("string", "Relative directory path from project root. Use '.' for root.")
                    ),
                    required = listOf("path")
                )
            ),
            readOnly = true
        )
        register(
            ToolSpec(
                name = "read_file",
                description = "Read the contents of a text file in the project. Returns up to 800 lines or 45 KB (46,080 bytes) at a time. If the file is larger, specify 'start_line' and 'end_line' to paginate through subsequent chunks. Maximum supported file size is 10 MB.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to PropertyDef("string", "Relative file path from project root."),
                        "start_line" to PropertyDef("integer", "Optional 1-based start line for pagination (inclusive). Defaults to 1."),
                        "end_line" to PropertyDef("integer", "Optional 1-based end line for pagination (inclusive). Maximum 800 lines per call.")
                    ),
                    required = listOf("path")
                )
            ),
            readOnly = true
        )
        register(
            ToolSpec(
                name = ToolNames.READ_SKILL,
                description = "Load an installed workspace or global Agent Skill (SKILL.md) or one of its companion files (e.g. references, recipes, scripts). Call this before implementing when an available skill matches the task.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "name" to PropertyDef("string", "Skill slug or name from AVAILABLE SKILLS (e.g. 'animate')."),
                        "file" to PropertyDef("string", "Optional relative path inside the skill folder (defaults to 'SKILL.md').")
                    ),
                    required = listOf("name")
                )
            ),
            readOnly = true
        )
        register(
            ToolSpec(
                name = "search_code",
                description = "Search for a text pattern across project files. Returns matching file paths and line numbers.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "query" to PropertyDef("string", "Text or regex pattern to search for."),
                        "file_pattern" to PropertyDef("string", "Optional glob pattern to filter files, e.g. '*.kt'.")
                    ),
                    required = listOf("query")
                )
            ),
            readOnly = true
        )
        register(
            ToolSpec(
                name = "get_file_summary",
                description = "Get a summary of a text file: line count, language, and first/last few lines. Maximum supported file size is 10 MB.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to PropertyDef("string", "Relative file path from project root.")
                    ),
                    required = listOf("path")
                )
            ),
            readOnly = true
        )
        register(
            ToolSpec(
                name = "propose_file_edit",
                description = "Edit an existing file in the project. The change is applied immediately to the workspace so you can build, run, or test it with execute_command, and is also staged as a diff for user review. For partial edits, provide 'old_content' (the exact text to replace) and 'content' (the replacement text). For whole-file changes, provide 'content' with the entire file.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to PropertyDef("string", "Relative file path from project root."),
                        "content" to PropertyDef("string", "The replacement content. If old_content is specified, this replaces only old_content. If old_content is omitted, this must be the COMPLETE file content."),
                        "old_content" to PropertyDef("string", "Optional. The exact existing block of text from the file to replace. Highly recommended for targeted edits to avoid modifying or deleting unchanged code.")
                    ),
                    required = listOf("path", "content")
                )
            ),
            readOnly = false
        )
        register(
            ToolSpec(
                name = "create_file",
                description = "Create a new file in the project. The file is created immediately in the workspace so you can compile, run, or test it with execute_command, and is also staged for user review.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to PropertyDef("string", "Relative file path from project root."),
                        "content" to PropertyDef("string", "Initial content for the new file.")
                    ),
                    required = listOf("path", "content")
                )
            ),
            readOnly = false
        )
        register(
            ToolSpec(
                name = "delete_file",
                description = "Delete a file from the project. The file is deleted immediately and staged for user review.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to PropertyDef("string", "Relative file path from project root.")
                    ),
                    required = listOf("path")
                )
            ),
            readOnly = false
        )
        register(
            ToolSpec(
                name = ToolNames.EXECUTE_COMMAND,
                description = "Execute a shell, git, or build command in the workspace directory. Commands run in an Ubuntu 24.04 LTS (glibc) environment with bash and full access to apt (e.g. 'apt update && apt install -y <pkg>'), GCC/G++, Python 3, OpenJDK 21, Node.js, Rust, Go, Make, CMake, and build tools. If a command takes longer than wait_seconds (default 20s), it automatically moves to a background task so you regain control. Use is_background: true for long-running servers or watchers. IMPORTANT: Do NOT pipe commands to 'tail' or 'head' (e.g. '| tail -60'); piping to tail buffers until EOF and prevents real-time streaming to the user. The system automatically captures and buffers output.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "command" to PropertyDef("string", "The shell command line to execute (e.g. 'git status', './build.sh', 'python3 main.py', 'gcc -o app main.c', 'apt install -y <pkg>')."),
                        "wait_seconds" to PropertyDef("integer", "Seconds to wait synchronously before detaching into a background task (default 20)."),
                        "is_background" to PropertyDef("boolean", "Set to true for long-running daemons or dev servers that should immediately run in the background.")
                    ),
                    required = listOf("command")
                )
            ),
            readOnly = false
        )
        register(
            ToolSpec(
                name = ToolNames.MANAGE_TASK,
                description = "Manage active and completed background tasks. Use action='status' to inspect real-time stdout/stderr, runtime, and stall warnings. Use action='kill' to terminate a stuck, looping, or unneeded task. Use action='send_input' to provide interactive input to a running task. Use action='list' to see all tasks.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "action" to PropertyDef("string", "The task action to perform: 'status' (get recent logs & status), 'kill' (terminate process), 'send_input' (write to stdin), or 'list' (list all active/recent tasks)."),
                        "task_id" to PropertyDef("string", "The task ID (e.g. 'task_1') returned when a command was backgrounded. Required for 'status', 'kill', and 'send_input'."),
                        "input" to PropertyDef("string", "The text input to send to the task's standard input. Required for 'send_input'.")
                    ),
                    required = listOf("action")
                )
            ),
            readOnly = false
        )
        register(
            ToolSpec(
                name = ToolNames.ASK_USER,
                description = "Ask the user a structured question and pause until they answer. Presents 2-4 tappable options plus an optional free-text 'type your answer' field. Use ONLY for genuine decisions: license/permission acceptance, ambiguous requirements where guessing risks rework, destructive or expensive choices, or missing information you cannot obtain yourself. Do NOT use for trivial defaults you can decide yourself, and NEVER ask for secrets, passwords, or API keys. The result JSON is either {\"choice\":\"<option id>\",\"label\":\"<option label>\"}, {\"choice\":\"custom\",\"text\":\"<typed answer>\"}, or {\"choice\":\"dismissed\"} if the user dismissed without answering — in that case proceed with your recommended default or stop gracefully.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "question" to PropertyDef("string", "The question to pose, one or two sentences. Shown as the sheet title."),
                        "options" to PropertyDef("array", "2-4 option objects, e.g. [{\"id\":\"accept\",\"label\":\"Accept & continue\",\"description\":\"optional one-line detail\"}, {\"id\":\"abort\",\"label\":\"Abort\"}]. 'id' is a short snake_case identifier returned as the choice; 'label' is the tappable text; 'description' is optional smaller text."),
                        "allow_custom" to PropertyDef("boolean", "Whether to also offer a free-text 'Type your answer' field (default true).")
                    ),
                    required = listOf("question", "options")
                )
            ),
            readOnly = true
        )
        register(
            ToolSpec(
                name = ToolNames.GET_DEVICE_METRICS,
                description = "Get a current device resource snapshot: free/total RAM, system memory threshold and lowMemory flag, swap, this app's PSS, background-task RSS, CPU %, load average, thermal status, battery level/temperature, free storage (internal and shared), and the composite LMK (low-memory-killer) risk with reasons. Call before long builds or large downloads, and when diagnosing stalls, instead of guessing about memory pressure.",
                parameters = ToolParameters(
                    properties = emptyMap(),
                    required = emptyList()
                )
            ),
            readOnly = true
        )
        register(
            ToolSpec(
                name = ToolNames.WEB_SEARCH,
                description = "Search the web for up-to-date documentation, APIs, library releases, guides, and error solutions. Returns search results with titles, URLs, and concise snippets.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "query" to PropertyDef("string", "Search terms or keywords (e.g. 'jetpack compose navigation 3 example', 'ktor 3.0 migration guide')."),
                        "limit" to PropertyDef("integer", "Optional maximum number of search results to return (1-10, default 5).")
                    ),
                    required = listOf("query")
                )
            ),
            readOnly = true
        )
        register(
            ToolSpec(
                name = ToolNames.FETCH_WEB_PAGE,
                description = "Fetch and read the content of a web page URL. Converts HTML to clean, readable Markdown, stripping navigation, ads, and boilerplate. Supports pagination via start_line and end_line for large pages.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "url" to PropertyDef("string", "The HTTP or HTTPS URL to fetch (e.g. 'https://developer.android.com/...')."),
                        "start_line" to PropertyDef("integer", "Optional 1-based start line for pagination (inclusive). Defaults to 1."),
                        "end_line" to PropertyDef("integer", "Optional 1-based end line for pagination (inclusive). Maximum 600 lines per call.")
                    ),
                    required = listOf("url")
                )
            ),
            readOnly = true
        )
        register(
            ToolSpec(
                name = ToolNames.BROWSER_NAVIGATE,
                description = "Open a local dev server URL (http://localhost:..., http://127.0.0.1:...) or public HTTPS website inside Koda Dev's sandboxed in-app WebView browser. Executes JavaScript and returns page title, URL, and JS console/HTTP errors.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "url" to PropertyDef("string", "Target URL to open (e.g. 'http://127.0.0.1:5173/' or 'https://example.com').")
                    ),
                    required = listOf("url")
                )
            ),
            readOnly = false
        )
        register(
            ToolSpec(
                name = ToolNames.BROWSER_SNAPSHOT,
                description = "Inspect the live rendered page inside the sandboxed browser. Returns visible text, JS console/HTTP errors, and interactive DOM elements tagged with `ref` handles (e.g. e1, e2) for use with browser_act.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "include_html" to PropertyDef("boolean", "Optional. Set true to include a truncated outerHTML excerpt.")
                    ),
                    required = emptyList()
                )
            ),
            readOnly = true
        )
        register(
            ToolSpec(
                name = ToolNames.BROWSER_ACT,
                description = "Interact with elements inside the sandboxed browser: click/tap buttons/links, type into inputs or rich editors (submit with Enter), press native keys, tap normalized coordinates, select dropdowns, wait for dynamic rendering, scroll, or navigate history.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "action" to PropertyDef("string", "Action to perform: 'click', 'type', 'press_key', 'tap_at', 'focus', 'clear', 'select', 'wait', 'scroll', 'back', 'forward', or 'reload'."),
                        "ref" to PropertyDef("string", "Element ref handle returned by browser_snapshot (e.g. 'e1'). Preferred for click/type/focus/clear/select."),
                        "selector" to PropertyDef("string", "Optional CSS selector fallback if ref is not used (also searches open Shadow DOM)."),
                        "text" to PropertyDef("string", "Text to type or option value/label to select."),
                        "direction" to PropertyDef("string", "For scroll: 'down', 'up', 'top', or 'bottom'."),
                        "key" to PropertyDef("string", "For press_key: native key name ('Enter', 'Escape', 'Tab', 'Backspace', 'ArrowDown', 'ArrowUp', 'ArrowLeft', 'ArrowRight', 'Space')."),
                        "x" to PropertyDef("integer", "For tap_at: normalized viewport X coordinate (0..1000 from snapshot @(x,y) hints or screenshot)."),
                        "y" to PropertyDef("integer", "For tap_at: normalized viewport Y coordinate (0..1000 from snapshot @(x,y) hints or screenshot)."),
                        "submit" to PropertyDef("boolean", "For type: optional boolean to press Enter right after typing (useful for search boxes and chat prompts)."),
                        "wait_ms" to PropertyDef("integer", "For wait: milliseconds to wait (100..10000) before settling the DOM.")
                    ),
                    required = listOf("action")
                )
            ),
            readOnly = false
        )
        register(
            ToolSpec(
                name = ToolNames.BROWSER_SCREENSHOT,
                description = "Capture a visual screenshot of the current sandboxed browser viewport so you can inspect layout, styling, or rendering visually.",
                parameters = ToolParameters(
                    properties = emptyMap(),
                    required = emptyList()
                )
            ),
            readOnly = true
        )
        register(
            ToolSpec(
                name = ToolNames.BROWSER_RESET,
                description = "Reset the sandboxed browser session by clearing cookies, localStorage/WebStorage, cache, and navigating to blank.",
                parameters = ToolParameters(
                    properties = emptyMap(),
                    required = emptyList()
                )
            ),
            readOnly = false
        )
        register(
            ToolSpec(
                name = ToolNames.SHOW_IMAGE,
                description = "Display a raster image file (.png, .jpg, .jpeg, .webp, .gif) from the workspace directly to the user inline in chat.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to PropertyDef("string", "Workspace-relative path to the image file."),
                        "caption" to PropertyDef("string", "Optional short caption shown beneath the image.")
                    ),
                    required = listOf("path")
                )
            ),
            readOnly = true
        )
    }

    init {
        populateDefaults()
    }
}
