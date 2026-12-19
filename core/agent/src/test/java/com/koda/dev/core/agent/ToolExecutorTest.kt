package com.koda.dev.core.agent

import android.net.FakeUri
import android.net.Uri
import com.koda.dev.core.data.skills.WorkspaceSkillDiscovery
import com.koda.dev.core.files.FileNode
import com.koda.dev.core.files.ProjectFileSystem
import com.koda.dev.core.model.ChangeType
import com.koda.dev.core.terminal.TaskLaunchResult
import com.koda.dev.core.terminal.TaskManager
import com.koda.dev.core.terminal.TaskStatusInfo
import com.koda.dev.core.terminal.TaskSummary
import com.koda.dev.core.terminal.TerminalExecutor
import com.koda.dev.core.terminal.TerminalResult
import com.koda.dev.core.terminal.browser.AgentBrowserController
import com.koda.dev.core.terminal.browser.BrowserActionResult
import com.koda.dev.core.terminal.browser.BrowserNavigateResult
import com.koda.dev.core.terminal.browser.BrowserSandboxMode
import com.koda.dev.core.terminal.browser.BrowserScreenshotResult
import com.koda.dev.core.terminal.browser.BrowserSessionState
import com.koda.dev.core.terminal.browser.BrowserSnapshotResult
import com.koda.dev.core.terminal.browser.BrowserUserAgentMode
import com.koda.dev.core.testing.FakeProjectFileSystem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ToolExecutorTest {

    private lateinit var fs: FakeProjectFileSystem
    private lateinit var executor: ToolExecutor
    private lateinit var tempDir: File
    private val rootUri = FakeUri("content://test/root")

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("tool-exec-test").toFile()
        fs = FakeProjectFileSystem("content://test/root")
        executor = ToolExecutor()
        executor.bind(fs, rootUri, tempDir)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `execute returns error when unbound`() = runTest {
        executor.unbind()
        val result = executor.execute("read_file", """{"path":"foo.txt"}""")
        assertFalse(result.success)
        assertTrue(result.output.contains("No project is open"))
    }

    @Test
    fun `execute rejects invalid json`() = runTest {
        val result = executor.execute("read_file", "invalid-json")
        assertFalse(result.success)
        assertTrue(result.output.contains("Invalid JSON"))
    }

    @Test
    fun `execute list_files lists directory entries`() = runTest {
        fs.putFile("Main.kt", "fun main() {}")
        fs.putFile("nested/Helper.kt", "class Helper")

        val result = executor.execute("list_files", """{"path":"."}""")
        assertTrue(result.success)
        assertTrue(result.output.contains("Main.kt"))
        assertTrue(result.output.contains("nested"))
    }

    @Test
    fun `execute list_files blocks path traversal`() = runTest {
        val result = executor.execute("list_files", """{"path":"../../etc"}""")
        assertFalse(result.success)
        assertTrue(result.output.contains("Invalid path"))
    }

    @Test
    fun `execute read_file reads whole content and slices lines`() = runTest {
        val lines = (1..10).joinToString("\n") { "line $it" }
        fs.putFile("test.txt", lines)

        val full = executor.execute("read_file", """{"path":"test.txt"}""")
        assertTrue(full.success)
        assertTrue(full.output.contains("line 1"))
        assertTrue(full.output.contains("line 10"))

        val sliced = executor.execute("read_file", """{"path":"test.txt","start_line":3,"end_line":5}""")
        assertTrue(sliced.success)
        assertTrue(sliced.output.contains("line 3"))
        assertTrue(sliced.output.contains("line 5"))
        assertFalse(sliced.output.contains("line 1\n"))
    }

    @Test
    fun `execute read_file caps at 800 lines by default and includes pagination notice`() = runTest {
        val lines = (1..1000).joinToString("\n") { "line $it" }
        fs.putFile("large.txt", lines)

        val result = executor.execute("read_file", """{"path":"large.txt"}""")
        assertTrue(result.success)
        assertTrue(result.output.contains("line 1"))
        assertTrue(result.output.contains("line 800"))
        assertFalse(result.output.contains("line 801"))
        assertTrue(result.output.contains("capped at 800 lines per read"))
        assertTrue(result.output.contains("start_line=801"))
    }

    @Test
    fun `execute read_file paginates with start_line and end_line`() = runTest {
        val lines = (1..1000).joinToString("\n") { "line $it" }
        fs.putFile("large.txt", lines)

        val result = executor.execute("read_file", """{"path":"large.txt","start_line":801,"end_line":900}""")
        assertTrue(result.success)
        assertFalse(result.output.contains("line 800\n"))
        assertTrue(result.output.contains("line 801"))
        assertTrue(result.output.contains("line 900"))
        assertFalse(result.output.contains("line 901"))
        assertTrue(result.output.contains("(100 lines shown of 1000 total)"))
    }

    @Test
    fun `execute read_file truncates at 45KB byte limit`() = runTest {
        val longLine = "A".repeat(1000)
        val lines = (1..100).joinToString("\n") { "$it: $longLine" }
        fs.putFile("huge_bytes.txt", lines)

        val result = executor.execute("read_file", """{"path":"huge_bytes.txt"}""")
        assertTrue(result.success)
        assertTrue(result.output.contains("Content truncated at 45 KB (46,080 bytes) limit"))
        assertTrue(result.output.toByteArray(Charsets.UTF_8).size <= 47_000)
    }

    @Test
    fun `execute read_file rejects files exceeding 10MB`() = runTest {
        val baseFs = FakeProjectFileSystem("content://test/root")
        baseFs.putFile("giant.iso", "fake content")
        val customFs = object : com.koda.dev.core.files.ProjectFileSystem by baseFs {
            override suspend fun fileSize(uri: android.net.Uri): Long? = 150L * 1024L * 1024L
        }
        val customExecutor = ToolExecutor()
        customExecutor.bind(customFs, rootUri, tempDir)

        val result = customExecutor.execute("read_file", """{"path":"giant.iso"}""")
        assertFalse(result.success)
        assertTrue(result.output.contains("exceeds maximum allowed size"))
        assertTrue(result.output.contains("10 MB"))
    }

    @Test
    fun `execute read_file handles empty file cleanly`() = runTest {
        fs.putFile("empty.txt", "")
        val result = executor.execute("read_file", """{"path":"empty.txt"}""")
        assertTrue(result.success)
        assertTrue(result.output.contains("(0 lines)"))
        assertTrue(result.output.contains("(empty file)"))
    }

    @Test
    fun `execute search_code finds matching occurrences`() = runTest {
        fs.putFile("src/App.kt", "fun searchTarget() {\n    println(\"hit\")\n}")
        fs.putFile("src/Other.kt", "fun irrelevant() {}")

        val result = executor.execute("search_code", """{"query":"searchTarget"}""")
        assertTrue(result.success)
        assertTrue(result.output.contains("src/App.kt:1: fun searchTarget()"))
    }

    @Test
    fun `execute get_file_summary returns language and preview`() = runTest {
        fs.putFile("Main.kt", "fun main() {\n    println(1)\n}")

        val result = executor.execute("get_file_summary", """{"path":"Main.kt"}""")
        assertTrue(result.success)
        assertTrue(result.output.contains("Language: Kotlin"))
        assertTrue(result.output.contains("Lines: 3"))
    }

    @Test
    fun `execute propose_file_edit creates pending change and writes to workspace`() = runTest {
        fs.putFile("file.kt", "val a = 1")

        val result = executor.execute(
            "propose_file_edit",
            """{"path":"file.kt","content":"val a = 2"}"""
        )
        assertTrue(result.success)
        assertNotNull(result.pendingChange)
        assertEquals("file.kt", result.pendingChange?.filePath)
        assertEquals(ChangeType.EDIT, result.pendingChange?.changeType)
        assertEquals("val a = 1", result.pendingChange?.originalContent)
        assertEquals("val a = 2", result.pendingChange?.proposedContent)

        // Verifies the file is written immediately so terminal commands can run
        val fileUri = fs.resolveRelativeUri(rootUri, "file.kt")!!
        assertEquals("val a = 2", fs.readTextFile(fileUri))
    }

    @Test
    fun `execute propose_file_edit stages content hashes for original and proposed`() = runTest {
        fs.putFile("file.kt", "val a = 1")

        val result = executor.execute(
            "propose_file_edit",
            """{"path":"file.kt","content":"val a = 2"}"""
        )
        assertTrue(result.success)
        val change = result.pendingChange
        assertNotNull(change)
        assertEquals(ContentHash.sha256Hex("val a = 1"), change?.originalHash)
        assertEquals(ContentHash.sha256Hex("val a = 2"), change?.proposedHash)
        assertTrue(change?.originalHash?.matches(Regex("[0-9a-f]{64}")) == true)
        assertTrue(change?.proposedHash?.matches(Regex("[0-9a-f]{64}")) == true)
    }

    @Test
    fun `execute propose_file_edit stages exact on-disk bytes after write-time formatting`() = runTest {
        // F-07: a write-time transform (standing in for a formatter) must be reflected in the
        // staged proposed content and hash, not the pre-write resolved content.
        fs.putFile("file.kt", "val a = 1")
        val formattingFs = object : ProjectFileSystem by fs {
            override suspend fun writeTextFile(uri: android.net.Uri, content: String) {
                fs.writeTextFile(uri, content + "\n// formatted")
            }
        }
        val formattingExecutor = ToolExecutor()
        formattingExecutor.bind(formattingFs, rootUri, tempDir)

        val result = formattingExecutor.execute(
            "propose_file_edit",
            """{"path":"file.kt","content":"val a = 2"}"""
        )
        assertTrue(result.success)
        val change = result.pendingChange
        assertNotNull(change)

        val fileUri = fs.resolveRelativeUri(rootUri, "file.kt")!!
        val onDisk = fs.readTextFile(fileUri)
        assertEquals("val a = 2\n// formatted", onDisk)
        assertEquals(onDisk, change?.proposedContent)
        assertEquals(ContentHash.sha256Hex("val a = 1"), change?.originalHash)
        assertEquals(ContentHash.sha256Hex(onDisk), change?.proposedHash)
        assertTrue(change?.proposedHash?.matches(Regex("[0-9a-f]{64}")) == true)
    }

    @Test
    fun `execute create_file stages content hash with null original hash`() = runTest {
        val result = executor.execute(
            "create_file",
            """{"path":"new_file.kt","content":"val newVar = true"}"""
        )
        assertTrue(result.success)
        val change = result.pendingChange
        assertNotNull(change)
        assertNull(change?.originalHash)
        assertEquals(ContentHash.sha256Hex("val newVar = true"), change?.proposedHash)
        assertTrue(change?.proposedHash?.matches(Regex("[0-9a-f]{64}")) == true)
    }

    @Test
    fun `execute create_file stages exact on-disk bytes after write-time formatting`() = runTest {
        // F-07 for CREATE: staged content/hash must match the transformed on-disk bytes.
        val formattingFs = object : ProjectFileSystem by fs {
            override suspend fun writeTextFile(uri: android.net.Uri, content: String) {
                fs.writeTextFile(uri, content + "\n// formatted")
            }
        }
        val formattingExecutor = ToolExecutor()
        formattingExecutor.bind(formattingFs, rootUri, tempDir)

        val result = formattingExecutor.execute(
            "create_file",
            """{"path":"new_file.kt","content":"val newVar = true"}"""
        )
        assertTrue(result.success)
        val change = result.pendingChange
        assertNotNull(change)

        val fileUri = fs.resolveRelativeUri(rootUri, "new_file.kt")!!
        val onDisk = fs.readTextFile(fileUri)
        assertEquals("val newVar = true\n// formatted", onDisk)
        assertEquals(onDisk, change?.proposedContent)
        assertNull(change?.originalHash)
        assertEquals(ContentHash.sha256Hex(onDisk), change?.proposedHash)
    }

    @Test
    fun `execute delete_file stages content hash for original with null proposed hash`() = runTest {
        fs.putFile("delete_me.txt", "bye")

        val result = executor.execute(
            "delete_file",
            """{"path":"delete_me.txt"}"""
        )
        assertTrue(result.success)
        val change = result.pendingChange
        assertNotNull(change)
        assertEquals(ContentHash.sha256Hex("bye"), change?.originalHash)
        assertNull(change?.proposedHash)
        assertTrue(change?.originalHash?.matches(Regex("[0-9a-f]{64}")) == true)
    }

    @Test
    fun `execute propose_file_edit with old_content replaces target section`() = runTest {
        val original = "fun foo() {\n    val a = 1\n    val b = 2\n}"
        fs.putFile("foo.kt", original)

        val result = executor.execute(
            "propose_file_edit",
            """{"path":"foo.kt","old_content":"val a = 1","content":"val a = 100"}"""
        )
        assertTrue(result.success)
        assertNotNull(result.pendingChange)
        assertEquals("fun foo() {\n    val a = 100\n    val b = 2\n}", result.pendingChange?.proposedContent)

        val fileUri = fs.resolveRelativeUri(rootUri, "foo.kt")!!
        assertEquals("fun foo() {\n    val a = 100\n    val b = 2\n}", fs.readTextFile(fileUri))
    }

    @Test
    fun `execute propose_file_edit preserves code when given a snippet without old_content`() = runTest {
        val original = "fun run() {\n    var i = 0\n    while (i < 5) {\n        i++\n    }\n    return i\n}"
        fs.putFile("loop.kt", original)

        val snippet = "    while (i < 5) {\n        // comment\n        i++\n    }"
        val escapedSnippet = snippet.replace("\n", "\\n").replace("\"", "\\\"")

        val result = executor.execute(
            "propose_file_edit",
            """{"path":"loop.kt","content":"$escapedSnippet"}"""
        )
        assertTrue(result.success)
        val proposed = result.pendingChange?.proposedContent ?: ""
        assertTrue(proposed.contains("fun run() {"))
        assertTrue(proposed.contains("// comment"))
        assertTrue(proposed.contains("return i"))
    }

    @Test
    fun `execute create_file creates CREATE pending change and writes to workspace`() = runTest {
        val result = executor.execute(
            "create_file",
            """{"path":"new_file.kt","content":"val newVar = true"}"""
        )
        assertTrue(result.success)
        assertNotNull(result.pendingChange)
        assertEquals(ChangeType.CREATE, result.pendingChange?.changeType)
        assertEquals("val newVar = true", result.pendingChange?.proposedContent)

        // Verifies the file is written immediately so terminal commands can run
        val fileUri = fs.resolveRelativeUri(rootUri, "new_file.kt")!!
        assertEquals("val newVar = true", fs.readTextFile(fileUri))
    }

    @Test
    fun `execute create_file refuses to overwrite existing file`() = runTest {
        fs.putFile("existing.txt", "keep original")

        val result = executor.execute(
            "create_file",
            """{"path":"existing.txt","content":"replacement"}"""
        )

        assertFalse(result.success)
        assertTrue(result.output.contains("already exists"))
        val fileUri = fs.resolveRelativeUri(rootUri, "existing.txt")!!
        assertEquals("keep original", fs.readTextFile(fileUri))
        assertEquals(null, result.pendingChange)
    }

    @Test
    fun `execute create_file succeeds on filesystem that resolves non-existent paths`() = runTest {
        val resolvingFs = object : com.koda.dev.core.files.ProjectFileSystem by fs {
            override suspend fun resolveRelativeUri(rootUri: android.net.Uri, relPath: String): android.net.Uri =
                FakeUri("$rootUri/$relPath")
        }
        val customExecutor = ToolExecutor()
        customExecutor.bind(resolvingFs, rootUri, tempDir)

        val result = customExecutor.execute(
            "create_file",
            """{"path":"brand_new.kt","content":"println(\"hi\")"}"""
        )
        assertTrue(result.success)
        assertNotNull(result.pendingChange)
    }

    @Test
    fun `execute read_file returns not found when file does not exist even if URI resolves`() = runTest {
        val resolvingFs = object : com.koda.dev.core.files.ProjectFileSystem by fs {
            override suspend fun resolveRelativeUri(rootUri: android.net.Uri, relPath: String): android.net.Uri =
                FakeUri("$rootUri/$relPath")
        }
        val customExecutor = ToolExecutor()
        customExecutor.bind(resolvingFs, rootUri, tempDir)

        val result = customExecutor.execute("read_file", """{"path":"does_not_exist.txt"}""")
        assertFalse(result.success)
        assertTrue(result.output.contains("File not found"))
    }

    @Test
    fun `execute delete_file refuses unreadable content so rejection can restore it`() = runTest {
        fs.putFile("binary.bin", "opaque bytes")
        val unreadableFs = object : com.koda.dev.core.files.ProjectFileSystem by fs {
            override suspend fun readTextFile(uri: android.net.Uri): String? = null
        }
        val safeExecutor = ToolExecutor()
        safeExecutor.bind(unreadableFs, rootUri, tempDir)

        val result = safeExecutor.execute("delete_file", """{"path":"binary.bin"}""")

        assertFalse(result.success)
        assertTrue(result.output.contains("could not be restored"))
        assertNotNull(fs.resolveRelativeUri(rootUri, "binary.bin"))
    }

    @Test
    fun `execute delete_file refuses text-decoded binary content containing control bytes`() = runTest {
        fs.putFile("binary.bin", "header\u0000\u0001payload")

        val result = executor.execute("delete_file", """{"path":"binary.bin"}""")

        assertFalse(result.success)
        assertTrue(result.output.contains("appears binary"))
        assertNotNull(fs.resolveRelativeUri(rootUri, "binary.bin"))
    }

    @Test
    fun `execute delete_file reports filesystem delete failure`() = runTest {
        fs.putFile("undeletable.txt", "still here")
        val failingFs = object : com.koda.dev.core.files.ProjectFileSystem by fs {
            override suspend fun deleteFile(uri: android.net.Uri): Boolean = false
        }
        val safeExecutor = ToolExecutor()
        safeExecutor.bind(failingFs, rootUri, tempDir)

        val result = safeExecutor.execute("delete_file", """{"path":"undeletable.txt"}""")

        assertFalse(result.success)
        assertTrue(result.output.contains("Failed to delete"))
        assertEquals(null, result.pendingChange)
        assertNotNull(fs.resolveRelativeUri(rootUri, "undeletable.txt"))
    }

    @Test
    fun `read_file and get_file_summary reject large files before reading contents`() = runTest {
        fs.putFile("too-large.txt", "small fake body")
        var readCount = 0
        val largeFs = object : com.koda.dev.core.files.ProjectFileSystem by fs {
            override suspend fun fileSize(uri: android.net.Uri): Long = 11L * 1024L * 1024L
            override suspend fun readTextFile(uri: android.net.Uri): String? {
                readCount++
                return fs.readTextFile(uri)
            }
        }
        val boundedExecutor = ToolExecutor()
        boundedExecutor.bind(largeFs, rootUri, tempDir)

        val read = boundedExecutor.execute("read_file", """{"path":"too-large.txt"}""")
        val summary = boundedExecutor.execute("get_file_summary", """{"path":"too-large.txt"}""")

        assertFalse(read.success)
        assertFalse(summary.success)
        assertEquals("Oversized file contents must not be materialized", 0, readCount)
    }

    @Test
    fun `read_file refuses files with unknown size before reading`() = runTest {
        fs.putFile("unknown-size.txt", "content")
        var readCount = 0
        val unknownSizeFs = object : com.koda.dev.core.files.ProjectFileSystem by fs {
            override suspend fun fileSize(uri: android.net.Uri): Long? = null
            override suspend fun readTextFile(uri: android.net.Uri): String? {
                readCount++
                return fs.readTextFile(uri)
            }
        }
        val boundedExecutor = ToolExecutor()
        boundedExecutor.bind(unknownSizeFs, rootUri, tempDir)

        val result = boundedExecutor.execute("read_file", """{"path":"unknown-size.txt"}""")

        assertFalse(result.success)
        assertEquals(0, readCount)
    }

    @Test
    fun `execute delete_file creates DELETE pending change and removes from workspace`() = runTest {
        fs.putFile("delete_me.txt", "bye")

        val result = executor.execute(
            "delete_file",
            """{"path":"delete_me.txt"}"""
        )
        assertTrue(result.success)
        assertNotNull(result.pendingChange)
        assertEquals(ChangeType.DELETE, result.pendingChange?.changeType)
        assertEquals("bye", result.pendingChange?.originalContent)

        val fileUri = fs.resolveRelativeUri(rootUri, "delete_me.txt")
        org.junit.Assert.assertNull(fileUri)
    }

    @Test
    fun `execute tool with Harmony channel commentary suffix normalizes and executes successfully`() = runTest {
        fs.putFile("keyboard_firmware.c.txt", "delay_ms(1); // allow signals to settle")

        val result = executor.execute(
            "propose_file_edit<|channel|>commentary",
            """{"path":"keyboard_firmware.c.txt","old_content":"delay_ms(1); // allow signals to settle","content":"delay_ms(10000); // allow signals to settle (10 s pause)"}"""
        )
        assertTrue(result.success)
        assertNotNull(result.pendingChange)
        assertEquals(
            "delay_ms(10000); // allow signals to settle (10 s pause)",
            result.pendingChange?.proposedContent
        )
    }

    @Test
    fun `execute execute_command runs real shell command`() = runTest {
        val file = File(tempDir, "README.md")
        file.writeText("# My Project\nLine 2")
        fs.putFile("README.md", "# My Project\nLine 2")
        val result = executor.execute("execute_command", """{"command":"cat README.md"}""")
        assertTrue(result.success)
        assertTrue(result.output.contains("# My Project"))
    }

    @Test
    fun `execute execute_command with ls flags`() = runTest {
        val file = File(tempDir, "main.py")
        file.writeText("print('hello')")
        fs.putFile("main.py", "print('hello')")
        val result = executor.execute("execute_command", """{"command":"ls -la"}""")
        assertTrue(result.success)
        assertTrue(result.output.contains("main.py"))
    }

    @Test
    fun `execute web_search executes successfully even when project is unbound`() = runTest {
        val fakeSearchClient = object : com.koda.dev.core.data.web.WebSearchClient {
            override suspend fun search(query: String, limit: Int): Result<List<com.koda.dev.core.model.WebSearchResult>> {
                return Result.success(listOf(
                    com.koda.dev.core.model.WebSearchResult("Kotlin Flows", "https://kotlinlang.org/flow", "Flow guide")
                ))
            }
            override fun formatResultsForAgent(query: String, results: List<com.koda.dev.core.model.WebSearchResult>): String {
                return "Results for $query: ${results.first().title}"
            }
        }
        val customExecutor = ToolExecutor(
            terminalExecutor = com.koda.dev.core.terminal.DefaultTerminalExecutor(),
            webSearchClient = fakeSearchClient,
            webPageFetcher = com.koda.dev.core.data.web.DefaultWebPageFetcher()
        )
        // No bind call on customExecutor
        val result = customExecutor.execute("web_search", """{"query":"kotlin flow"}""")
        assertTrue(result.success)
        assertTrue(result.output.contains("Results for kotlin flow: Kotlin Flows"))
    }

    @Test
    fun `execute fetch_web_page executes successfully even when project is unbound`() = runTest {
        val fakeFetcher = object : com.koda.dev.core.data.web.WebPageFetcher {
            override suspend fun fetch(url: String, startLine: Int?, endLine: Int?): Result<String> {
                return Result.success("# Sample Documentation\nContent from $url")
            }
        }
        val customExecutor = ToolExecutor(
            terminalExecutor = com.koda.dev.core.terminal.DefaultTerminalExecutor(),
            webSearchClient = com.koda.dev.core.data.web.DefaultWebSearchClient(),
            webPageFetcher = fakeFetcher
        )
        // No bind call on customExecutor
        val result = customExecutor.execute("fetch_web_page", """{"url":"https://example.com/docs"}""")
        assertTrue(result.success)
        assertTrue(result.output.contains("# Sample Documentation"))
        assertTrue(result.output.contains("https://example.com/docs"))
    }

    @Test
    fun `execute execute_command with background true launches managed task`() = runTest {
        val result = executor.execute("execute_command", """{"command":"sleep 10","is_background":true}""")
        assertTrue(result.success)
        assertTrue(result.output.contains("Command is running in background task"))

        val taskId = result.output.substringAfter("background task '").substringBefore("'")
        assertTrue(taskId.startsWith("task_"))

        // Status
        val statusRes = executor.execute("manage_task", """{"action":"status","task_id":"$taskId"}""")
        assertTrue(statusRes.success)
        assertTrue(statusRes.output.contains("RUNNING"))

        // List
        val listRes = executor.execute("manage_task", """{"action":"list"}""")
        assertTrue(listRes.success)
        assertTrue(listRes.output.contains(taskId))

        // Kill
        val killRes = executor.execute("manage_task", """{"action":"kill","task_id":"$taskId"}""")
        assertTrue(killRes.success)
        assertTrue(killRes.output.contains("was terminated successfully"))
    }

    @Test
    fun `globMatch handles brace patterns correctly without throwing regex exceptions`() {
        val pattern = "*.{kts,sh,toml}"
        assertTrue(executor.globMatch(pattern, "build.gradle.kts"))
        assertTrue(executor.globMatch(pattern, "scripts/check-env.sh"))
        assertTrue(executor.globMatch(pattern, "gradle.properties.toml"))
        assertFalse(executor.globMatch(pattern, "App.kt"))
        assertFalse(executor.globMatch(pattern, "MainActivity.java"))

        // Malformed brace pattern should not throw
        assertTrue(executor.globMatch("*.{kts,sh", "test.kts"))

        // Special regex characters in pattern
        assertTrue(executor.globMatch("file+name[1].txt", "file+name[1].txt"))
        assertTrue(executor.globMatch("*.kt", "App.kt"))
        assertTrue(executor.globMatch("*Test*.java", "ToolExecutorTest.java"))
    }

    @Test
    fun `execute search_code with brace glob pattern and alternation query`() = runTest {
        fs.putFile("build.gradle.kts", "org.gradle.parallel=true\norg.gradle.jvmargs=-Xmx2048m")
        fs.putFile("build.sh", "#!/bin/bash\nexport GRADLE_OPTS=\"-Dorg.gradle.workers.max=4\"")
        fs.putFile("gradle/libs.versions.toml", "[versions]\nkotlin = \"2.1.0\"")
        fs.putFile("Main.kt", "fun main() {\n    val parallel = false\n}")

        val result = executor.execute(
            "search_code",
            """{"file_pattern":"*.{kts,sh,toml}","query":"no-daemon|parallel|workers.max|org.gradle"}"""
        )
        assertTrue(result.success)
        assertTrue(result.output.contains("build.gradle.kts:1: org.gradle.parallel=true"))
        assertTrue(result.output.contains("build.sh:2: export GRADLE_OPTS=\"-Dorg.gradle.workers.max=4\""))
        assertFalse(result.output.contains("Main.kt"))
    }

    @Test
    fun `execute create_file refuses directory symlink escaping project root`() = runTest {
        val outsideDir = Files.createTempDirectory("outside-target").toFile()
        try {
            val outsideExisting = File(outsideDir, "secret.txt").apply { writeText("KEEP") }
            val outsideNew = File(outsideDir, "new.txt")
            Files.createSymbolicLink(File(tempDir, "escape").toPath(), outsideDir.toPath())

            val realFs = com.koda.dev.core.files.FileProjectFileSystem(
                dispatchers = com.koda.dev.core.common.DefaultAppDispatchers,
                uriFactory = { file -> FakeUri("file://${file.absolutePath}") }
            )
            val realExecutor = ToolExecutor()
            val realRootUri = FakeUri("file://${tempDir.absolutePath}")
            realExecutor.bind(realFs, realRootUri, tempDir)

            val overwriteAttempt = realExecutor.execute(
                "create_file",
                """{"path":"escape/secret.txt","content":"PWNED"}"""
            )
            assertFalse(overwriteAttempt.success)
            assertEquals("KEEP", outsideExisting.readText())

            val createAttempt = realExecutor.execute(
                "create_file",
                """{"path":"escape/new.txt","content":"PWNED"}"""
            )
            assertFalse(createAttempt.success)
            assertFalse(outsideNew.exists())
        } finally {
            outsideDir.deleteRecursively()
        }
    }

    @Test
    fun `execute create_file refuses leaf symlink escaping project root`() = runTest {
        val outsideDir = Files.createTempDirectory("outside-leaf").toFile()
        try {
            val outsideTarget = File(outsideDir, "secret.txt").apply { writeText("KEEP") }
            Files.createSymbolicLink(File(tempDir, "leaf_escape.txt").toPath(), outsideTarget.toPath())

            val realFs = com.koda.dev.core.files.FileProjectFileSystem(
                dispatchers = com.koda.dev.core.common.DefaultAppDispatchers,
                uriFactory = { file -> FakeUri("file://${file.absolutePath}") }
            )
            val realExecutor = ToolExecutor()
            val realRootUri = FakeUri("file://${tempDir.absolutePath}")
            realExecutor.bind(realFs, realRootUri, tempDir)

            val result = realExecutor.execute(
                "create_file",
                """{"path":"leaf_escape.txt","content":"PWNED"}"""
            )
            assertFalse(result.success)
            assertEquals("KEEP", outsideTarget.readText())
        } finally {
            outsideDir.deleteRecursively()
        }
    }

    @Test
    fun `execute search_code skips symlinks escaping project root`() = runTest {
        val outsideDir = Files.createTempDirectory("outside-search").toFile()
        try {
            val outsideSecret = File(outsideDir, "secret.txt").apply { writeText("TOP_SECRET_TOKEN") }
            Files.createSymbolicLink(File(tempDir, "escape_dir").toPath(), outsideDir.toPath())
            Files.createSymbolicLink(File(tempDir, "escape_file.txt").toPath(), outsideSecret.toPath())
            File(tempDir, "safe.txt").writeText("normal code")

            val realFs = com.koda.dev.core.files.FileProjectFileSystem(
                dispatchers = com.koda.dev.core.common.DefaultAppDispatchers,
                uriFactory = { file -> FakeUri("file://${file.absolutePath}") }
            )
            val realExecutor = ToolExecutor()
            val realRootUri = FakeUri("file://${tempDir.absolutePath}")
            realExecutor.bind(realFs, realRootUri, tempDir)

            val result = realExecutor.execute("search_code", """{"query":"TOP_SECRET_TOKEN"}""")
            assertTrue(result.success)
            assertEquals("No matches found", result.output)
        } finally {
            outsideDir.deleteRecursively()
        }
    }

    @Test
    fun `execute read_skill resolves project global companion files and rejects traversal`() = runTest {
        val filesRoot = Files.createTempDirectory("global-skills-test").toFile()
        try {
            val discovery = WorkspaceSkillDiscovery(filesRoot) { null }
            val projectSkillDir = File(tempDir, ".agents/skills/compose-polish").apply { mkdirs() }
            File(projectSkillDir, "SKILL.md").writeText(
                """
                ---
                name: compose-polish
                description: Polish Compose UI
                ---
                Use spring animations.
                """.trimIndent()
            )
            File(projectSkillDir, "references").mkdirs()
            File(projectSkillDir, "references/tokens.md").writeText("Token list here")

            val globalSkillDir = File(filesRoot, "global_skills/git-conventions").apply { mkdirs() }
            File(globalSkillDir, "SKILL.md").writeText(
                """
                ---
                name: git-conventions
                description: Global commit conventions
                ---
                Use conventional commits.
                """.trimIndent()
            )

            val realFs = com.koda.dev.core.files.FileProjectFileSystem(
                dispatchers = com.koda.dev.core.common.DefaultAppDispatchers,
                uriFactory = { file -> FakeUri("file://${file.absolutePath}") }
            )
            val skillExecutor = ToolExecutor(skillDiscovery = discovery)
            skillExecutor.bind(realFs, FakeUri("file://${tempDir.absolutePath}"), tempDir)

            val projectSkill = skillExecutor.execute("read_skill", """{"name":"compose-polish"}""")
            assertTrue(projectSkill.success)
            assertTrue(projectSkill.output.contains("Use spring animations."))

            val companion = skillExecutor.execute(
                "read_skill",
                """{"name":"compose-polish","file":"references/tokens.md"}"""
            )
            assertTrue(companion.success)
            assertTrue(companion.output.contains("Token list here"))

            val globalSkill = skillExecutor.execute("read_skill", """{"name":"git-conventions"}""")
            assertTrue(globalSkill.success)
            assertTrue(globalSkill.output.contains("Use conventional commits."))

            val traversal = skillExecutor.execute(
                "read_skill",
                """{"name":"compose-polish","file":"../../secret.txt"}"""
            )
            assertFalse(traversal.success)
        } finally {
            filesRoot.deleteRecursively()
        }
    }

    @Test
    fun `execute propose_file_edit rejects oversized files before reading contents`() = runTest {
        fs.putFile("too-large.kt", "small fake body")
        var readCount = 0
        val largeFs = object : com.koda.dev.core.files.ProjectFileSystem by fs {
            override suspend fun fileSize(uri: android.net.Uri): Long = 11L * 1024L * 1024L
            override suspend fun readTextFile(uri: android.net.Uri): String? {
                readCount++
                return fs.readTextFile(uri)
            }
        }
        val boundedExecutor = ToolExecutor()
        boundedExecutor.bind(largeFs, rootUri, tempDir)

        val result = boundedExecutor.execute(
            "propose_file_edit",
            """{"path":"too-large.kt","content":"val x = 1"}"""
        )

        assertFalse(result.success)
        assertTrue(result.output.contains("exceeds maximum allowed size"))
        assertEquals("Oversized file contents must not be materialized", 0, readCount)
        assertNull(result.pendingChange)
    }

    @Test
    fun `execute propose_file_edit refuses unreadable content so rejection can restore it`() = runTest {
        fs.putFile("opaque.bin", "opaque bytes")
        val unreadableFs = object : com.koda.dev.core.files.ProjectFileSystem by fs {
            override suspend fun readTextFile(uri: android.net.Uri): String? = null
        }
        val safeExecutor = ToolExecutor()
        safeExecutor.bind(unreadableFs, rootUri, tempDir)

        val result = safeExecutor.execute(
            "propose_file_edit",
            """{"path":"opaque.bin","content":"replacement"}"""
        )

        assertFalse(result.success)
        assertTrue(result.output.contains("could not be restored"))
        assertNull(result.pendingChange)
        // The original content is untouched: the edit was never applied.
        val fileUri = fs.resolveRelativeUri(rootUri, "opaque.bin")!!
        assertEquals("opaque bytes", fs.readTextFile(fileUri))
    }

    @Test
    fun `execute propose_file_edit refuses binary content as not safely restorable`() = runTest {
        fs.putFile("binary.bin", "header\u0000\u0001payload")

        val result = executor.execute(
            "propose_file_edit",
            """{"path":"binary.bin","content":"replacement"}"""
        )

        assertFalse(result.success)
        assertTrue(result.output.contains("appears binary"))
        assertNull(result.pendingChange)
        val fileUri = fs.resolveRelativeUri(rootUri, "binary.bin")!!
        assertEquals("header\u0000\u0001payload", fs.readTextFile(fileUri))
    }

    @Test
    fun `execute read_skill does not fall back to filesystem when discovery cannot resolve the skill`() = runTest {
        // The skill exists in the workspace filesystem, but discovery (the enabled-state
        // authority) cannot resolve it — e.g. the user disabled it. The raw-filesystem
        // fallback must not bypass that control when a WorkspaceSkillDiscovery is wired.
        fs.putFile(".agents/skills/disabled-skill/SKILL.md", "must not leak")
        val emptySkillsRoot = Files.createTempDirectory("disabled-skills-root").toFile()
        val emptyProjectDir = Files.createTempDirectory("disabled-skills-project").toFile()
        try {
            val discovery = WorkspaceSkillDiscovery(emptySkillsRoot) { null }
            val discoveryExecutor = ToolExecutor(skillDiscovery = discovery)
            discoveryExecutor.bind(fs, rootUri, emptyProjectDir)

            val result = discoveryExecutor.execute("read_skill", """{"name":"disabled-skill"}""")

            assertFalse(result.success)
            assertTrue(result.output.contains("not found or disabled"))
            assertFalse(result.output.contains("must not leak"))
        } finally {
            emptySkillsRoot.deleteRecursively()
            emptyProjectDir.deleteRecursively()
        }
    }

    @Test
    fun `execute search_code rejects overlong queries and nested-quantifier regexes`() = runTest {
        fs.putFile("App.kt", "fun target() {}")

        val tooLong = executor.execute("search_code", """{"query":"${"q".repeat(257)}"}""")
        assertFalse(tooLong.success)
        assertTrue(tooLong.output.contains("too long"))

        // Contains '|' so it takes the regex path; the nested-quantifier heuristic rejects it.
        val nested = executor.execute("search_code", """{"query":"(a+)+|b"}""")
        assertFalse(nested.success)
        assertTrue(nested.output.contains("nested-quantifier"))
    }

    @Test
    fun `looksLikeNestedQuantifierPattern flags ReDoS shapes and spares benign patterns`() {
        assertTrue(executor.looksLikeNestedQuantifierPattern("(a+)+"))
        assertTrue(executor.looksLikeNestedQuantifierPattern("(a*)*"))
        assertTrue(executor.looksLikeNestedQuantifierPattern("((a)+)+"))
        assertTrue(executor.looksLikeNestedQuantifierPattern("(a+){2,5}"))
        assertTrue(executor.looksLikeNestedQuantifierPattern("(x+y)*z"))
        assertTrue(executor.looksLikeNestedQuantifierPattern("(a+)+|b"))

        assertFalse(executor.looksLikeNestedQuantifierPattern("no-daemon|parallel|workers.max|org.gradle"))
        assertFalse(executor.looksLikeNestedQuantifierPattern("(?i)search.*target"))
        assertFalse(executor.looksLikeNestedQuantifierPattern("(ab)+cd"))
        assertFalse(executor.looksLikeNestedQuantifierPattern("[0-9]+\\s*="))
        assertFalse(executor.looksLikeNestedQuantifierPattern("a.*b"))
    }

    @Test
    fun `execute search_code stops self-referential directory recursion at the listing budget`() = runTest {
        val loopDirUri = FakeUri("content://test/root/loop")
        var listCalls = 0
        val loopFs = object : com.koda.dev.core.files.ProjectFileSystem by fs {
            override suspend fun listChildren(uri: android.net.Uri): List<FileNode> {
                listCalls++
                // Every listing (including of the "loop" directory itself) yields the same
                // three self-referential child directories — an amplified symlink-loop shape.
                return listOf(
                    FileNode(uri = loopDirUri, name = "loopA", isDirectory = true),
                    FileNode(uri = loopDirUri, name = "loopB", isDirectory = true),
                    FileNode(uri = loopDirUri, name = "loopC", isDirectory = true)
                )
            }
        }
        val loopExecutor = ToolExecutor()
        loopExecutor.bind(loopFs, rootUri, tempDir)

        val result = loopExecutor.execute("search_code", """{"query":"needle"}""")

        assertTrue(result.success)
        assertTrue("search must terminate within the listing budget, got $listCalls calls",
            listCalls <= ToolExecutor.MAX_SEARCH_LIST_CALLS)
        assertTrue(listCalls >= 100)
        assertTrue(result.output.contains("directory listings"))
    }

    @Test
    fun `execute list_files caps entries at 500 with a truncation notice`() = runTest {
        repeat(600) { i ->
            fs.putFile("f%03d.txt".format(i), "x")
        }

        val result = executor.execute("list_files", """{"path":"."}""")

        assertTrue(result.success)
        assertTrue(result.output.contains("f000.txt"))
        assertFalse(result.output.contains("f500.txt"))
        assertTrue(result.output.contains("Truncated: showing 500 of 600 entries"))
    }

    @Test
    fun `execute list_files truncates output at the 45 KB byte limit`() = runTest {
        repeat(250) { i ->
            fs.putFile("entry_%03d_%s.txt".format(i, "x".repeat(190)), "y")
        }

        val result = executor.execute("list_files", """{"path":"."}""")

        assertTrue(result.success)
        assertTrue(result.output.contains("Content truncated at 45 KB (46,080 bytes) limit"))
        assertFalse(result.output.contains("Truncated: showing"))
        assertTrue(result.output.toByteArray(Charsets.UTF_8).size <= 47_000)
    }

    @Test
    fun `execute manage_task only exposes tasks launched through this executor`() = runTest {
        val taskManager = FakeTaskManager()
        // A task belonging to ANOTHER session, already present in the app-global manager.
        taskManager.registerRunningTask("task_9", command = "other-session-build")
        taskManager.nextLaunchResult = TaskLaunchResult.Running(
            taskId = "task_7",
            command = "sleep 100",
            initialOutput = "",
            waitSeconds = 0
        )

        val sessionExecutor = ToolExecutor(
            terminalExecutor = FakeTerminalExecutor(),
            taskManager = taskManager,
            webSearchClient = com.koda.dev.core.data.web.DefaultWebSearchClient(),
            webPageFetcher = com.koda.dev.core.data.web.DefaultWebPageFetcher(),
            browserController = NoOpBrowserController()
        )
        sessionExecutor.bind(fs, rootUri, tempDir)

        // Launch a background task through execute_command: task_7 becomes owned by this session.
        val launch = sessionExecutor.execute("execute_command", """{"command":"sleep 100","is_background":true}""")
        assertTrue(launch.success)
        assertTrue(launch.output.contains("task_7"))

        // list shows the owned task but not the foreign one.
        val list = sessionExecutor.execute("manage_task", """{"action":"list"}""")
        assertTrue(list.success)
        assertTrue(list.output.contains("task_7"))
        assertFalse(list.output.contains("task_9"))

        // status and send_input work for the owned task.
        val status = sessionExecutor.execute("manage_task", """{"action":"status","task_id":"task_7"}""")
        assertTrue(status.success)
        assertTrue(status.output.contains("RUNNING"))

        val input = sessionExecutor.execute("manage_task", """{"action":"send_input","task_id":"task_7","input":"y"}""")
        assertTrue(input.success)
        assertTrue(taskManager.sentInputs.contains("task_7" to "y"))

        // An unrecorded (foreign) task id is rejected for status/kill/send_input.
        val foreignStatus = sessionExecutor.execute("manage_task", """{"action":"status","task_id":"task_9"}""")
        assertFalse(foreignStatus.success)
        assertTrue(foreignStatus.output.contains("not found or not owned by this session"))

        val foreignKill = sessionExecutor.execute("manage_task", """{"action":"kill","task_id":"task_9"}""")
        assertFalse(foreignKill.success)
        assertTrue(foreignKill.output.contains("not found or not owned by this session"))

        val foreignInput = sessionExecutor.execute("manage_task", """{"action":"send_input","task_id":"task_9","input":"y"}""")
        assertFalse(foreignInput.success)
        assertTrue(foreignInput.output.contains("not found or not owned by this session"))
        assertFalse("task_9" in taskManager.killedTaskIds)
        assertFalse(taskManager.sentInputs.any { it.first == "task_9" })

        // kill works for the owned task.
        val kill = sessionExecutor.execute("manage_task", """{"action":"kill","task_id":"task_7"}""")
        assertTrue(kill.success)
        assertTrue("task_7" in taskManager.killedTaskIds)

        // unbind clears ownership: the task becomes invisible to this executor.
        sessionExecutor.unbind()
        val afterUnbind = sessionExecutor.execute("manage_task", """{"action":"list"}""")
        assertTrue(afterUnbind.success)
        assertFalse(afterUnbind.output.contains("task_7"))
    }
}

/** Minimal [TaskManager] for testing manage_task session-ownership semantics. */
private class FakeTaskManager : TaskManager {
    override val activeTasksFlow = MutableStateFlow<List<TaskSummary>>(emptyList())

    data class RegisteredTask(
        val summary: TaskSummary,
        val status: TaskStatusInfo
    )

    val registered = mutableMapOf<String, RegisteredTask>()
    var nextLaunchResult: TaskLaunchResult = TaskLaunchResult.Error("No task configured")
    val killedTaskIds = mutableListOf<String>()
    val sentInputs = mutableListOf<Pair<String, String>>()

    fun registerRunningTask(taskId: String, command: String = "sleep 100") {
        registered[taskId] = RegisteredTask(
            summary = TaskSummary(
                taskId = taskId,
                command = command,
                isAlive = true,
                exitCode = null,
                runtimeSeconds = 5,
                silenceSeconds = 1,
                isStalled = false,
                isDaemon = true
            ),
            status = TaskStatusInfo(
                taskId = taskId,
                command = command,
                isAlive = true,
                exitCode = null,
                runtimeSeconds = 5,
                silenceSeconds = 1,
                isStalled = false,
                recentOutput = "fake task output"
            )
        )
    }

    override suspend fun launch(
        command: String,
        workingDir: File?,
        waitSeconds: Int,
        isBackground: Boolean,
        onOutputChunk: ((String) -> Unit)?,
        yieldEarlyIf: (() -> Boolean)?
    ): TaskLaunchResult {
        val result = nextLaunchResult
        // Mirror the real manager: a launched background task is immediately visible
        // to list()/getStatus()/kill()/sendInput().
        if (result is TaskLaunchResult.Running) {
            registerRunningTask(result.taskId, command = result.command)
        }
        return result
    }

    override fun getStatus(taskId: String): TaskStatusInfo? = registered[taskId]?.status

    override fun kill(taskId: String): Boolean {
        if (taskId !in registered) return false
        killedTaskIds.add(taskId)
        return true
    }

    override fun sendInput(taskId: String, input: String): Boolean {
        if (taskId !in registered) return false
        sentInputs.add(taskId to input)
        return true
    }

    override fun list(): List<TaskSummary> = registered.values.map { it.summary }

    override fun killAll() {
        killedTaskIds.addAll(registered.keys)
    }
}

/** Minimal [TerminalExecutor] for tests that inject a [FakeTaskManager]. */
private class FakeTerminalExecutor : TerminalExecutor {
    override fun bind(fileSystem: ProjectFileSystem, rootUri: Uri?, localWorkDir: File?) {}
    override fun unbind() {}
    override suspend fun execute(command: String, onOutput: ((String) -> Unit)?): TerminalResult =
        TerminalResult.Success("")
    override val isEnabled: Boolean = true
}

/** No-op browser controller so ToolExecutor's primary constructor can be used in tests. */
private class NoOpBrowserController : AgentBrowserController {
    override val state: StateFlow<BrowserSessionState> = MutableStateFlow(BrowserSessionState())
    override fun setSandboxMode(mode: BrowserSandboxMode) {}
    override fun setUserAgentMode(mode: BrowserUserAgentMode) {}
    override fun clearConsoleLogs() {}
    override fun clearErrorBanner() {}
    override fun setViewportSizePx(widthPx: Int, heightPx: Int) {}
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
