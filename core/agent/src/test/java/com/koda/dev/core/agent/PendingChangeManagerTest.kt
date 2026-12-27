package com.koda.dev.core.agent

import android.net.FakeUri
import android.net.Uri
import com.koda.dev.core.files.ProjectFileSystem
import com.koda.dev.core.model.ChangeStatus
import com.koda.dev.core.model.ChangeType
import com.koda.dev.core.model.PendingChange
import com.koda.dev.core.testing.FakePendingChangeDao
import com.koda.dev.core.testing.FakeProjectFileSystem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class PendingChangeManagerTest {

    private lateinit var dao: FakePendingChangeDao
    private lateinit var fs: FakeProjectFileSystem
    private lateinit var manager: PendingChangeManager
    private val rootUri = FakeUri("content://test/root")

    @Before
    fun setUp() {
        PendingChangeMetrics.resetForTests()
        dao = FakePendingChangeDao()
        fs = FakeProjectFileSystem("content://test/root")
        manager = PendingChangeManager(dao)
        manager.bind(fs, rootUri)
    }

    @Test
    fun `approve edit updates file content and marks status APPLIED`() = runTest {
        fs.putFile("Main.kt", "println(\"Hello\")")

        val change = PendingChange(
            id = "c1",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "println(\"Hello\")",
            proposedContent = "println(\"Hello, World!\")",
            createdAt = 1000L
        )
        manager.addChange(change)

        val result = manager.approve(change)
        assertTrue(result.isSuccess)

        val fileUri = fs.resolveRelativeUri(rootUri, "Main.kt")!!
        val updated = fs.readTextFile(fileUri)
        assertEquals("println(\"Hello, World!\")", updated)

        val all = dao.getAllBySession("s1").first()
        assertEquals(ChangeStatus.APPLIED.name, all.first().status)
    }

    @Test
    fun `approve create creates nested directories and file with content`() = runTest {
        val change = PendingChange(
            id = "c2",
            sessionId = "s1",
            filePath = "nested/sub/NewClass.kt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "class NewClass",
            createdAt = 2000L
        )
        manager.addChange(change)

        val result = manager.approve(change)
        assertTrue(result.isSuccess)

        val fileUri = fs.resolveRelativeUri(rootUri, "nested/sub/NewClass.kt")
        assertTrue(fileUri != null)
        val content = fs.readTextFile(fileUri!!)
        assertEquals("class NewClass", content)

        val all = dao.getAllBySession("s1").first()
        assertEquals(ChangeStatus.APPLIED.name, all.first().status)
    }

    @Test
    fun `approve delete removes file and marks status APPLIED`() = runTest {
        fs.putFile("old.txt", "deprecated")

        val change = PendingChange(
            id = "c3",
            sessionId = "s1",
            filePath = "old.txt",
            changeType = ChangeType.DELETE,
            originalContent = "deprecated",
            proposedContent = null,
            createdAt = 3000L
        )
        manager.addChange(change)

        val result = manager.approve(change)
        assertTrue(result.isSuccess)

        val fileUri = fs.resolveRelativeUri(rootUri, "old.txt")
        assertNull(fileUri)

        val all = dao.getAllBySession("s1").first()
        assertEquals(ChangeStatus.APPLIED.name, all.first().status)
    }

    @Test
    fun `approveAll succeeds when the same file was edited twice in one run`() = runTest {
        // ToolExecutor writes each edit immediately, so after two edits the
        // file holds the second proposal, matching neither the first
        // change's proposed nor its original content.
        fs.putFile("Main.kt", "v3")

        val first = PendingChange(
            id = "chain1",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "v1",
            proposedContent = "v2",
            createdAt = 1000L
        )
        val second = PendingChange(
            id = "chain2",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "v2",
            proposedContent = "v3",
            createdAt = 2000L
        )
        manager.addChange(first)
        manager.addChange(second)

        val results = manager.approveAll("s1")

        assertTrue(results.all { it.result.isSuccess })
        assertEquals("v3", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertTrue(dao.getAllBySession("s1").first().all { it.status == ChangeStatus.APPLIED.name })
    }

    @Test
    fun `approve earlier edit superseded by later pending edit succeeds without overwriting`() = runTest {
        fs.putFile("Main.kt", "v3")

        val first = PendingChange(
            id = "chain1",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "v1",
            proposedContent = "v2",
            createdAt = 1000L
        )
        val second = PendingChange(
            id = "chain2",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "v2",
            proposedContent = "v3",
            createdAt = 2000L
        )
        manager.addChange(first)
        manager.addChange(second)

        val result = manager.approve(first)

        assertTrue(result.isSuccess)
        // Later content must not be clobbered back to this change's proposal.
        assertEquals("v3", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        val statuses = dao.getAllBySession("s1").first().associate { it.id to it.status }
        assertEquals(ChangeStatus.APPLIED.name, statuses["chain1"])
        assertEquals(ChangeStatus.PENDING.name, statuses["chain2"])
    }

    @Test
    fun `approve earlier edit succeeds after later edit was already applied`() = runTest {
        fs.putFile("Main.kt", "v3")

        val first = PendingChange(
            id = "chain1",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "v1",
            proposedContent = "v2",
            createdAt = 1000L
        )
        val second = PendingChange(
            id = "chain2",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "v2",
            proposedContent = "v3",
            createdAt = 2000L
        )
        manager.addChange(first)
        manager.addChange(second)

        assertTrue(manager.approve(second).isSuccess)
        assertTrue(manager.approve(first).isSuccess)
        assertEquals("v3", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
    }

    @Test
    fun `approve create superseded by later edit succeeds without overwriting`() = runTest {
        fs.putFile("new.txt", "edited")

        val create = PendingChange(
            id = "chain_create",
            sessionId = "s1",
            filePath = "new.txt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "created",
            createdAt = 1000L
        )
        val edit = PendingChange(
            id = "chain_edit",
            sessionId = "s1",
            filePath = "new.txt",
            changeType = ChangeType.EDIT,
            originalContent = "created",
            proposedContent = "edited",
            createdAt = 2000L
        )
        manager.addChange(create)
        manager.addChange(edit)

        val result = manager.approve(create)

        assertTrue(result.isSuccess)
        assertEquals("edited", fs.readTextFile(fs.resolveRelativeUri(rootUri, "new.txt")!!))
    }

    @Test
    fun `approve edit still refuses content no later pending change accounts for`() = runTest {
        fs.putFile("Main.kt", "user's later edit")

        val change = PendingChange(
            id = "c_conflict",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "v1",
            proposedContent = "v2",
            createdAt = 1000L
        )
        manager.addChange(change)

        val result = manager.approve(change)

        assertFalse(result.isSuccess)
        assertEquals("user's later edit", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertEquals(ChangeStatus.PENDING.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `approve rebases edit onto external change elsewhere in the file`() = runTest {
        // User appended a line after the proposal; the edited line itself is untouched.
        fs.putFile("Main.kt", "line1\nline2\nline3\nuser appended")

        val change = PendingChange(
            id = "c_rebase",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "line1\nline2\nline3",
            proposedContent = "line1\nCHANGED\nline3",
            createdAt = 1000L
        )
        manager.addChange(change)

        val result = manager.approve(change)

        assertTrue(result.isSuccess)
        assertEquals(
            "line1\nCHANGED\nline3\nuser appended",
            fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!)
        )
        assertEquals(ChangeStatus.APPLIED.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `approve refuses when external change overlaps the edited lines`() = runTest {
        fs.putFile("Main.kt", "line1\nUSER\nline3")

        val change = PendingChange(
            id = "c_overlap",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "line1\nline2\nline3",
            proposedContent = "line1\nCHANGED\nline3",
            createdAt = 1000L
        )
        manager.addChange(change)

        val result = manager.approve(change)

        assertFalse(result.isSuccess)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("file changed since the proposal"))
        assertEquals("line1\nUSER\nline3", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertEquals(ChangeStatus.PENDING.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `reject earlier edit preserves later disjoint pending edit and rebases it`() = runTest {
        // Chain: a/b/c -> a/B/c (edit1) -> a/B/C! (edit2). Rejecting edit1 must
        // restore its line while keeping edit2's line, and rebase edit2's pair.
        fs.putFile("Main.kt", "a\nB\nC!")

        val first = PendingChange(
            id = "r1",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "a\nb\nc",
            proposedContent = "a\nB\nc",
            createdAt = 1000L
        )
        val second = PendingChange(
            id = "r2",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "a\nB\nc",
            proposedContent = "a\nB\nC!",
            createdAt = 2000L
        )
        manager.addChange(first)
        manager.addChange(second)

        val result = manager.reject(first)

        assertTrue(result.isSuccess)
        assertEquals("a\nb\nC!", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        val entities = dao.getAllBySession("s1").first().associateBy { it.id }
        assertEquals(ChangeStatus.REJECTED.name, entities["r1"]?.status)
        assertEquals(ChangeStatus.PENDING.name, entities["r2"]?.status)
        assertEquals("a\nb\nc", entities["r2"]?.originalContent)
        assertEquals("a\nb\nC!", entities["r2"]?.proposedContent)

        // The rebased later edit must still be approvable/rejectable coherently:
        // rejecting it now restores the fully original content.
        val rejectSecond = manager.reject(second.copy(originalContent = "a\nb\nc", proposedContent = "a\nb\nC!"))
        assertTrue(rejectSecond.isSuccess)
        assertEquals("a\nb\nc", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
    }

    @Test
    fun `reject edit refuses when a later edit overlaps the reverted lines`() = runTest {
        // Edit2 rewrote the same line edit1 changed, so edit1 cannot be surgically reverted.
        fs.putFile("Main.kt", "a\nB2\nc")

        val first = PendingChange(
            id = "r1",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "a\nb\nc",
            proposedContent = "a\nB\nc",
            createdAt = 1000L
        )
        val second = PendingChange(
            id = "r2",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "a\nB\nc",
            proposedContent = "a\nB2\nc",
            createdAt = 2000L
        )
        manager.addChange(first)
        manager.addChange(second)

        val result = manager.reject(first)

        assertFalse(result.isSuccess)
        assertEquals("a\nB2\nc", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertTrue(dao.getAllBySession("s1").first().all { it.status == ChangeStatus.PENDING.name })
    }

    @Test
    fun `reject edit already at original content succeeds as no-op`() = runTest {
        fs.putFile("Main.kt", "original")

        val change = PendingChange(
            id = "r_noop",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "original",
            proposedContent = "modified",
            createdAt = 1000L
        )
        manager.addChange(change)

        val result = manager.reject(change)

        assertTrue(result.isSuccess)
        assertEquals("original", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertEquals(ChangeStatus.REJECTED.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `approve create refuses to overwrite a different existing file`() = runTest {
        fs.putFile("new.txt", "user content")
        val change = PendingChange(
            id = "c_create_conflict",
            sessionId = "s1",
            filePath = "new.txt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "agent content",
            createdAt = 3500L
        )
        manager.addChange(change)

        val result = manager.approve(change)

        assertFalse(result.isSuccess)
        assertEquals("user content", fs.readTextFile(fs.resolveRelativeUri(rootUri, "new.txt")!!))
        assertEquals(ChangeStatus.PENDING.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `approve delete leaves change pending when filesystem delete fails`() = runTest {
        fs.putFile("cannot-delete.txt", "keep")
        val failingFs = object : com.koda.dev.core.files.ProjectFileSystem by fs {
            override suspend fun deleteFile(uri: android.net.Uri): Boolean = false
        }
        manager.bind(failingFs, rootUri)
        val change = PendingChange(
            id = "c_delete_failure",
            sessionId = "s1",
            filePath = "cannot-delete.txt",
            changeType = ChangeType.DELETE,
            originalContent = "keep",
            proposedContent = null,
            createdAt = 3600L
        )
        manager.addChange(change)

        val result = manager.approve(change)

        assertFalse(result.isSuccess)
        assertEquals(ChangeStatus.PENDING.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `reject edit reverts file content to originalContent and marks status REJECTED`() = runTest {
        // File has the agent's staged modified content
        fs.putFile("keep.txt", "modified")

        val change = PendingChange(
            id = "c4",
            sessionId = "s1",
            filePath = "keep.txt",
            changeType = ChangeType.EDIT,
            originalContent = "original",
            proposedContent = "modified",
            createdAt = 4000L
        )
        manager.addChange(change)

        val result = manager.reject(change)
        assertTrue(result.isSuccess)

        // File must be rolled back to original
        val fileUri = fs.resolveRelativeUri(rootUri, "keep.txt")!!
        assertEquals("original", fs.readTextFile(fileUri))

        val all = dao.getAllBySession("s1").first()
        assertEquals(ChangeStatus.REJECTED.name, all.first().status)
    }

    @Test
    fun `reject create deletes newly created file and marks status REJECTED`() = runTest {
        fs.putFile("created.txt", "new file content")

        val change = PendingChange(
            id = "c_create",
            sessionId = "s1",
            filePath = "created.txt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "new file content",
            createdAt = 4100L
        )
        manager.addChange(change)

        val result = manager.reject(change)
        assertTrue(result.isSuccess)

        // Created file must be deleted on rejection
        val fileUri = fs.resolveRelativeUri(rootUri, "created.txt")
        assertNull(fileUri)

        val all = dao.getAllBySession("s1").first()
        assertEquals(ChangeStatus.REJECTED.name, all.first().status)
    }

    @Test
    fun `reject delete restores file with originalContent and marks status REJECTED`() = runTest {
        val change = PendingChange(
            id = "c_del",
            sessionId = "s1",
            filePath = "restored.txt",
            changeType = ChangeType.DELETE,
            originalContent = "restored original",
            proposedContent = null,
            createdAt = 4200L
        )
        manager.addChange(change)

        val result = manager.reject(change)
        assertTrue(result.isSuccess)

        // File must be recreated with original content
        val fileUri = fs.resolveRelativeUri(rootUri, "restored.txt")!!
        assertEquals("restored original", fs.readTextFile(fileUri))

        val all = dao.getAllBySession("s1").first()
        assertEquals(ChangeStatus.REJECTED.name, all.first().status)
    }

    @Test
    fun `reject create preserves file changed by user after agent created it`() = runTest {
        fs.putFile("created.txt", "user's later edit")
        val change = PendingChange(
            id = "c_create_modified",
            sessionId = "s1",
            filePath = "created.txt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "agent's initial content",
            createdAt = 4300L
        )
        manager.addChange(change)

        val result = manager.reject(change)

        assertFalse(result.isSuccess)
        assertEquals("user's later edit", fs.readTextFile(fs.resolveRelativeUri(rootUri, "created.txt")!!))
        assertEquals(ChangeStatus.PENDING.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `reject edit does not overwrite user changes made after agent edit`() = runTest {
        fs.putFile("edited.txt", "user's later edit")
        val change = PendingChange(
            id = "c_edit_modified",
            sessionId = "s1",
            filePath = "edited.txt",
            changeType = ChangeType.EDIT,
            originalContent = "before agent",
            proposedContent = "agent version",
            createdAt = 4400L
        )
        manager.addChange(change)

        val result = manager.reject(change)

        assertFalse(result.isSuccess)
        assertEquals("user's later edit", fs.readTextFile(fs.resolveRelativeUri(rootUri, "edited.txt")!!))
        assertEquals(ChangeStatus.PENDING.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `reject delete fails visibly when original bytes were not captured`() = runTest {
        val change = PendingChange(
            id = "c_del_binary",
            sessionId = "s1",
            filePath = "binary.dat",
            changeType = ChangeType.DELETE,
            originalContent = null,
            proposedContent = null,
            createdAt = 4500L
        )
        manager.addChange(change)

        val result = manager.reject(change)

        assertFalse(result.isSuccess)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("original contents were not recorded"))
        assertEquals(ChangeStatus.PENDING.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `reject delete refuses to overwrite a replacement created at the deleted path`() = runTest {
        fs.putFile("restored.txt", "new file from another actor")
        val change = PendingChange(
            id = "c_del_conflict",
            sessionId = "s1",
            filePath = "restored.txt",
            changeType = ChangeType.DELETE,
            originalContent = "deleted original",
            proposedContent = null,
            createdAt = 4600L
        )
        manager.addChange(change)

        val result = manager.reject(change)

        assertFalse(result.isSuccess)
        assertEquals("new file from another actor", fs.readTextFile(fs.resolveRelativeUri(rootUri, "restored.txt")!!))
        assertEquals(ChangeStatus.PENDING.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `reject delete restores file when filesystem resolves non-existent paths`() = runTest {
        val resolvingFs = object : com.koda.dev.core.files.ProjectFileSystem by fs {
            override suspend fun resolveRelativeUri(rootUri: android.net.Uri, relPath: String): android.net.Uri =
                FakeUri("$rootUri/$relPath")
        }
        manager.bind(resolvingFs, rootUri)
        val change = PendingChange(
            id = "c_del_resolving",
            sessionId = "s1",
            filePath = "deleted_path.txt",
            changeType = ChangeType.DELETE,
            originalContent = "restored content",
            proposedContent = null,
            createdAt = 4800L
        )
        manager.addChange(change)

        val result = manager.reject(change)

        assertTrue(result.isSuccess)
        assertEquals("restored content", fs.readTextFile(fs.resolveRelativeUri(rootUri, "deleted_path.txt")!!))
        assertEquals(ChangeStatus.REJECTED.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `reject fails and leaves change pending when project is unbound`() = runTest {
        val change = PendingChange(
            id = "c_unbound_reject",
            sessionId = "s1",
            filePath = "file.txt",
            changeType = ChangeType.EDIT,
            originalContent = "old",
            proposedContent = "new",
            createdAt = 4700L
        )
        manager.addChange(change)
        manager.unbind()

        val result = manager.reject(change)

        assertFalse(result.isSuccess)
        assertEquals(ChangeStatus.PENDING.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `approve fails when unbound`() = runTest {
        manager.unbind()

        val change = PendingChange(
            id = "c5",
            sessionId = "s1",
            filePath = "file.txt",
            changeType = ChangeType.EDIT,
            originalContent = "",
            proposedContent = "test",
            createdAt = 5000L
        )

        val result = manager.approve(change)
        assertFalse(result.isSuccess)
    }

    @Test
    fun `reject fails when unbound and keeps change pending`() = runTest {
        val change = PendingChange(
            id = "c_unbound_reject",
            sessionId = "s1",
            filePath = "keep.txt",
            changeType = ChangeType.EDIT,
            originalContent = "original",
            proposedContent = "modified",
            createdAt = 5900L
        )
        manager.addChange(change)
        manager.unbind()

        val result = manager.reject(change)

        assertTrue(result.isFailure)
        assertEquals(
            ChangeStatus.PENDING.name,
            dao.getAllBySession("s1").first().first().status
        )
    }

    @Test
    fun `reject edit keeps change pending when rollback write fails`() = runTest {
        fs.putFile("keep.txt", "modified")
        manager.bind(
            RollbackFailingFileSystem(fs, failWrites = true),
            rootUri
        )

        val change = PendingChange(
            id = "c_fail_edit",
            sessionId = "s1",
            filePath = "keep.txt",
            changeType = ChangeType.EDIT,
            originalContent = "original",
            proposedContent = "modified",
            createdAt = 6000L
        )
        manager.addChange(change)

        val result = manager.reject(change)

        assertTrue(result.isFailure)
        assertEquals(
            ChangeStatus.PENDING.name,
            dao.getAllBySession("s1").first().first().status
        )
        assertEquals(
            "modified",
            fs.readTextFile(fs.resolveRelativeUri(rootUri, "keep.txt")!!)
        )
    }

    @Test
    fun `reject create keeps change pending when delete fails`() = runTest {
        fs.putFile("created.txt", "new file content")
        manager.bind(
            RollbackFailingFileSystem(fs, deleteSucceeds = false),
            rootUri
        )

        val change = PendingChange(
            id = "c_fail_create",
            sessionId = "s1",
            filePath = "created.txt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "new file content",
            createdAt = 6100L
        )
        manager.addChange(change)

        val result = manager.reject(change)

        assertTrue(result.isFailure)
        assertEquals(
            ChangeStatus.PENDING.name,
            dao.getAllBySession("s1").first().first().status
        )
        assertEquals(
            "new file content",
            fs.readTextFile(fs.resolveRelativeUri(rootUri, "created.txt")!!)
        )
    }

    @Test
    fun `approve delete keeps change pending when delete fails`() = runTest {
        fs.putFile("old.txt", "deprecated")
        manager.bind(
            RollbackFailingFileSystem(fs, deleteSucceeds = false),
            rootUri
        )

        val change = PendingChange(
            id = "c_fail_delete",
            sessionId = "s1",
            filePath = "old.txt",
            changeType = ChangeType.DELETE,
            originalContent = "deprecated",
            proposedContent = null,
            createdAt = 6200L
        )
        manager.addChange(change)

        val result = manager.approve(change)

        assertTrue(result.isFailure)
        assertEquals(
            ChangeStatus.PENDING.name,
            dao.getAllBySession("s1").first().first().status
        )
        assertEquals(
            "deprecated",
            fs.readTextFile(fs.resolveRelativeUri(rootUri, "old.txt")!!)
        )
    }

    @Test
    fun `approve edit superseded by later delete succeeds and file stays missing`() = runTest {
        // File is gone: a later DELETE in the same session already removed it.
        val edit = PendingChange(
            id = "sup_edit",
            sessionId = "s1",
            filePath = "gone.txt",
            changeType = ChangeType.EDIT,
            originalContent = "v1",
            proposedContent = "v2",
            createdAt = 1000L
        )
        val delete = PendingChange(
            id = "sup_delete",
            sessionId = "s1",
            filePath = "gone.txt",
            changeType = ChangeType.DELETE,
            originalContent = "v2",
            proposedContent = null,
            createdAt = 2000L
        )
        manager.addChange(edit)
        manager.addChange(delete)

        val result = manager.approve(edit)

        assertTrue(result.isSuccess)
        assertNull(fs.resolveRelativeUri(rootUri, "gone.txt"))
        val statuses = dao.getAllBySession("s1").first().associate { it.id to it.status }
        assertEquals(ChangeStatus.APPLIED.name, statuses["sup_edit"])
        assertEquals(ChangeStatus.PENDING.name, statuses["sup_delete"])
    }

    @Test
    fun `approve create superseded by later delete does not resurrect file then approve delete succeeds`() = runTest {
        val create = PendingChange(
            id = "sup_create",
            sessionId = "s1",
            filePath = "gone.txt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "created",
            createdAt = 1000L
        )
        val delete = PendingChange(
            id = "sup_create_delete",
            sessionId = "s1",
            filePath = "gone.txt",
            changeType = ChangeType.DELETE,
            originalContent = "created",
            proposedContent = null,
            createdAt = 2000L
        )
        manager.addChange(create)
        manager.addChange(delete)

        assertTrue(manager.approve(create).isSuccess)
        assertNull(fs.resolveRelativeUri(rootUri, "gone.txt"))

        assertTrue(manager.approve(delete).isSuccess)
        assertNull(fs.resolveRelativeUri(rootUri, "gone.txt"))
        assertTrue(dao.getAllBySession("s1").first().all { it.status == ChangeStatus.APPLIED.name })
    }

    @Test
    fun `approveHunks partial keeps only the selected hunk of a single edit`() = runTest {
        fs.putFile("Main.kt", "A\nb\nc\nd\nE")

        val change = PendingChange(
            id = "hunk1",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "a\nb\nc\nd\ne",
            proposedContent = "A\nb\nc\nd\nE",
            createdAt = 1000L
        )
        manager.addChange(change)

        // Hunk 0 is a->A, hunk 1 is e->E; keep only the first.
        val result = manager.approveHunks(listOf(change), setOf(0))

        assertTrue(result.isSuccess)
        assertEquals("A\nb\nc\nd\ne", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertEquals(ChangeStatus.APPLIED.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `approveHunks keep none rejects the edit back to original`() = runTest {
        fs.putFile("Main.kt", "A\nb\nc\nd\nE")

        val change = PendingChange(
            id = "hunk_none",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "a\nb\nc\nd\ne",
            proposedContent = "A\nb\nc\nd\nE",
            createdAt = 1000L
        )
        manager.addChange(change)

        val result = manager.approveHunks(listOf(change), emptySet())

        assertTrue(result.isSuccess)
        assertEquals("a\nb\nc\nd\ne", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertEquals(ChangeStatus.REJECTED.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `approveHunks keep all applies the full proposal`() = runTest {
        fs.putFile("Main.kt", "A\nb\nc\nd\nE")

        val change = PendingChange(
            id = "hunk_all",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "a\nb\nc\nd\ne",
            proposedContent = "A\nb\nc\nd\nE",
            createdAt = 1000L
        )
        manager.addChange(change)

        val result = manager.approveHunks(listOf(change), setOf(0, 1))

        assertTrue(result.isSuccess)
        assertEquals("A\nb\nc\nd\nE", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertEquals(ChangeStatus.APPLIED.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `approveHunks partial across chained edits keeps only second edit line`() = runTest {
        fs.putFile("Main.kt", "A\nb\nc\nd\nE")

        val first = PendingChange(
            id = "chain_hunk1",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "a\nb\nc\nd\ne",
            proposedContent = "A\nb\nc\nd\ne",
            createdAt = 1000L
        )
        val second = PendingChange(
            id = "chain_hunk2",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "A\nb\nc\nd\ne",
            proposedContent = "A\nb\nc\nd\nE",
            createdAt = 2000L
        )
        manager.addChange(first)
        manager.addChange(second)

        // Net diff hunks: 0 is a->A (first edit), 1 is e->E (second edit).
        val result = manager.approveHunks(listOf(first, second), setOf(1))

        assertTrue(result.isSuccess)
        assertEquals("a\nb\nc\nd\nE", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertTrue(dao.getAllBySession("s1").first().all { it.status == ChangeStatus.APPLIED.name })
    }

    @Test
    fun `approveHunks validates inputs`() = runTest {
        fs.putFile("Main.kt", "A\nb\nc\nd\nE")

        val change = PendingChange(
            id = "hunk_invalid",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "a\nb\nc\nd\ne",
            proposedContent = "A\nb\nc\nd\nE",
            createdAt = 1000L
        )
        val other = PendingChange(
            id = "hunk_other",
            sessionId = "s1",
            filePath = "Other.kt",
            changeType = ChangeType.EDIT,
            originalContent = "x",
            proposedContent = "X",
            createdAt = 2000L
        )
        manager.addChange(change)
        manager.addChange(other)

        assertTrue(manager.approveHunks(emptyList(), emptySet()).isFailure)
        assertTrue(manager.approveHunks(listOf(change, other), setOf(0)).isFailure)
        assertTrue(manager.approveHunks(listOf(change), setOf(7)).isFailure)
        assertEquals("A\nb\nc\nd\nE", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertTrue(dao.getAllBySession("s1").first().all { it.status == ChangeStatus.PENDING.name })
    }

    @Test
    fun `reject create preserves later disjoint edit appended after creation`() = runTest {
        // Chain: CREATE "x\ny", then an EDIT appending "z" (disjoint from the
        // created lines). Rejecting the create inverts proposed->"" on disk:
        // the created block [x,y] is replaced by a single blank line, and the
        // appended line survives, so the file content is "\nz".
        fs.putFile("new.txt", "x\ny\nz")

        val create = PendingChange(
            id = "create_append",
            sessionId = "s1",
            filePath = "new.txt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "x\ny",
            createdAt = 1000L
        )
        val edit = PendingChange(
            id = "create_append_edit",
            sessionId = "s1",
            filePath = "new.txt",
            changeType = ChangeType.EDIT,
            originalContent = "x\ny",
            proposedContent = "x\ny\nz",
            createdAt = 2000L
        )
        manager.addChange(create)
        manager.addChange(edit)

        val result = manager.reject(create)

        assertTrue(result.isSuccess)
        assertEquals("\nz", fs.readTextFile(fs.resolveRelativeUri(rootUri, "new.txt")!!))
        val entities = dao.getAllBySession("s1").first().associateBy { it.id }
        assertEquals(ChangeStatus.REJECTED.name, entities["create_append"]?.status)
        assertEquals(ChangeStatus.PENDING.name, entities["create_append_edit"]?.status)
        assertEquals("", entities["create_append_edit"]?.originalContent)
        assertEquals("\nz", entities["create_append_edit"]?.proposedContent)
    }

    @Test
    fun `reject create conflicts when later edit overlaps created lines`() = runTest {
        fs.putFile("new.txt", "x\nY")

        val create = PendingChange(
            id = "create_overlap",
            sessionId = "s1",
            filePath = "new.txt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "x\ny",
            createdAt = 1000L
        )
        val edit = PendingChange(
            id = "create_overlap_edit",
            sessionId = "s1",
            filePath = "new.txt",
            changeType = ChangeType.EDIT,
            originalContent = "x\ny",
            proposedContent = "x\nY",
            createdAt = 2000L
        )
        manager.addChange(create)
        manager.addChange(edit)

        val result = manager.reject(create)

        assertFalse(result.isSuccess)
        val error = result.exceptionOrNull()
        assertTrue(error is PendingChangeConflictException)
        assertEquals("reject", (error as PendingChangeConflictException).operation)
        assertTrue(error.conflictingHunks >= 1)
        assertTrue(error.message.orEmpty().contains("it changed after the agent created it"))
        assertEquals("x\nY", fs.readTextFile(fs.resolveRelativeUri(rootUri, "new.txt")!!))
        assertTrue(dao.getAllBySession("s1").first().all { it.status == ChangeStatus.PENDING.name })
    }

    @Test
    fun `forceApprove overwrites divergent disk content`() = runTest {
        fs.putFile("Main.kt", "divergent user content")

        val change = PendingChange(
            id = "force_edit",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "v1",
            proposedContent = "v2",
            createdAt = 1000L
        )
        manager.addChange(change)

        val result = manager.forceApprove(change)

        assertTrue(result.isSuccess)
        assertEquals("v2", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertEquals(ChangeStatus.APPLIED.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `forceReject overwrites divergent disk content`() = runTest {
        fs.putFile("Main.kt", "divergent user content")

        val change = PendingChange(
            id = "force_reject_edit",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "v1",
            proposedContent = "v2",
            createdAt = 1000L
        )
        manager.addChange(change)

        val result = manager.forceReject(change)

        assertTrue(result.isSuccess)
        assertEquals("v1", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertEquals(ChangeStatus.REJECTED.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `forceApprove create overwrites existing file and forceReject delete recreates file`() = runTest {
        fs.putFile("created.txt", "user content")

        val create = PendingChange(
            id = "force_create",
            sessionId = "s1",
            filePath = "created.txt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "agent content",
            createdAt = 1000L
        )
        manager.addChange(create)
        assertTrue(manager.forceApprove(create).isSuccess)
        assertEquals("agent content", fs.readTextFile(fs.resolveRelativeUri(rootUri, "created.txt")!!))

        val delete = PendingChange(
            id = "force_delete",
            sessionId = "s1",
            filePath = "restored.txt",
            changeType = ChangeType.DELETE,
            originalContent = "restored original",
            proposedContent = null,
            createdAt = 2000L
        )
        manager.addChange(delete)
        assertTrue(manager.forceReject(delete).isSuccess)
        assertEquals("restored original", fs.readTextFile(fs.resolveRelativeUri(rootUri, "restored.txt")!!))
        assertEquals(ChangeStatus.REJECTED.name, dao.getAllBySession("s1").first().first { it.id == "force_delete" }.status)
    }

    @Test
    fun `force operations refuse while later changes exist`() = runTest {
        fs.putFile("Main.kt", "v3")

        val first = PendingChange(
            id = "force_chain1",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "v1",
            proposedContent = "v2",
            createdAt = 1000L
        )
        val second = PendingChange(
            id = "force_chain2",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "v2",
            proposedContent = "v3",
            createdAt = 2000L
        )
        manager.addChange(first)
        manager.addChange(second)

        assertTrue(manager.forceApprove(first).isFailure)
        assertTrue(manager.forceReject(first).isFailure)
        assertEquals("v3", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertTrue(dao.getAllBySession("s1").first().all { it.status == ChangeStatus.PENDING.name })
    }

    @Test
    fun `approve conflict is typed and carries disk hash`() = runTest {
        fs.putFile("Main.kt", "line1\nUSER\nline3")

        val change = PendingChange(
            id = "typed_conflict",
            sessionId = "s1",
            filePath = "Main.kt",
            changeType = ChangeType.EDIT,
            originalContent = "line1\nline2\nline3",
            proposedContent = "line1\nCHANGED\nline3",
            createdAt = 1000L
        )
        manager.addChange(change)

        val result = manager.approve(change)

        assertFalse(result.isSuccess)
        val error = result.exceptionOrNull()
        assertTrue(error is PendingChangeConflictException)
        val conflict = error as PendingChangeConflictException
        assertEquals("Main.kt", conflict.filePath)
        assertEquals("approve", conflict.operation)
        assertTrue(conflict.conflictingHunks >= 1)
        assertTrue(conflict.message.orEmpty().contains("file changed since the proposal"))
        val expectedHash = ContentHash.sha256Hex("line1\nUSER\nline3")!!.take(8)
        assertTrue(conflict.message.orEmpty().contains("(disk sha256:$expectedHash)"))
        assertEquals("line1\nUSER\nline3", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Main.kt")!!))
        assertEquals(ChangeStatus.PENDING.name, dao.getAllBySession("s1").first().first().status)
    }

    @Test
    fun `metrics count one approved and one conflict`() = runTest {
        fs.putFile("a.txt", "v2")

        val approved = PendingChange(
            id = "metrics_ok",
            sessionId = "s1",
            filePath = "a.txt",
            changeType = ChangeType.EDIT,
            originalContent = "v1",
            proposedContent = "v2",
            createdAt = 1000L
        )
        manager.addChange(approved)
        assertTrue(manager.approve(approved).isSuccess)

        fs.putFile("b.txt", "line1\nUSER\nline3")
        val conflict = PendingChange(
            id = "metrics_conflict",
            sessionId = "s1",
            filePath = "b.txt",
            changeType = ChangeType.EDIT,
            originalContent = "line1\nline2\nline3",
            proposedContent = "line1\nCHANGED\nline3",
            createdAt = 2000L
        )
        manager.addChange(conflict)
        assertTrue(manager.approve(conflict).isFailure)

        val snapshot = PendingChangeMetrics.snapshot()
        assertEquals(1L, snapshot["approved"])
        assertEquals(1L, snapshot["conflicts"])
        assertEquals(0L, snapshot["rejected"])
        assertEquals(0L, snapshot["superseded"])
    }

    @Test
    fun `addChange stores sha256 hashes derived from contents`() = runTest {
        val edit = PendingChange(
            id = "hash_edit",
            sessionId = "s1",
            filePath = "edit.txt",
            changeType = ChangeType.EDIT,
            originalContent = "original",
            proposedContent = "proposed",
            createdAt = 1000L,
            originalHash = "bogus-original",
            proposedHash = "bogus-proposed"
        )
        val create = PendingChange(
            id = "hash_create",
            sessionId = "s1",
            filePath = "create.txt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "new content",
            createdAt = 2000L
        )
        val delete = PendingChange(
            id = "hash_delete",
            sessionId = "s1",
            filePath = "delete.txt",
            changeType = ChangeType.DELETE,
            originalContent = "old content",
            proposedContent = null,
            createdAt = 3000L
        )
        manager.addChange(edit)
        manager.addChange(create)
        manager.addChange(delete)

        val entities = dao.getAllBySession("s1").first().associateBy { it.id }
        val editEntity = entities["hash_edit"]!!
        assertEquals(ContentHash.sha256Hex("original"), editEntity.originalHash)
        assertEquals(ContentHash.sha256Hex("proposed"), editEntity.proposedHash)
        assertEquals(64, editEntity.originalHash!!.length)
        assertEquals(64, editEntity.proposedHash!!.length)

        val createEntity = entities["hash_create"]!!
        assertNull(createEntity.originalHash)
        assertEquals(ContentHash.sha256Hex("new content"), createEntity.proposedHash)
        assertEquals(64, createEntity.proposedHash!!.length)

        val deleteEntity = entities["hash_delete"]!!
        assertEquals(ContentHash.sha256Hex("old content"), deleteEntity.originalHash)
        assertNull(deleteEntity.proposedHash)

        // Hashes round-trip back to the model.
        val models = manager.getPendingChanges("s1").first().associateBy { it.id }
        assertEquals(editEntity.originalHash, models["hash_edit"]?.originalHash)
        assertEquals(editEntity.proposedHash, models["hash_edit"]?.proposedHash)
    }

    @Test
    fun `approve create and reject delete refuse symlink directories escaping project root`() = runTest {
        val projDir = java.nio.file.Files.createTempDirectory("pcm-proj").toFile()
        val outsideDir = java.nio.file.Files.createTempDirectory("pcm-outside").toFile()
        try {
            val outsideSecret = java.io.File(outsideDir, "secret.txt").apply { writeText("KEEP") }
            val outsideRestored = java.io.File(outsideDir, "restored.txt")
            java.nio.file.Files.createSymbolicLink(java.io.File(projDir, "escape").toPath(), outsideDir.toPath())

            val realFs = com.koda.dev.core.files.FileProjectFileSystem(
                dispatchers = com.koda.dev.core.common.DefaultAppDispatchers,
                uriFactory = { file -> FakeUri("file://${file.absolutePath}") }
            )
            val realRootUri = FakeUri("file://${projDir.absolutePath}")
            manager.bind(realFs, realRootUri)

            val createEscape = PendingChange(
                id = "c_escape_create",
                sessionId = "s1",
                filePath = "escape/secret.txt",
                changeType = ChangeType.CREATE,
                originalContent = null,
                proposedContent = "PWNED",
                createdAt = 6300L
            )
            assertTrue(manager.approve(createEscape).isFailure)
            assertEquals("KEEP", outsideSecret.readText())

            val deleteRestoreEscape = PendingChange(
                id = "c_escape_restore",
                sessionId = "s1",
                filePath = "escape/restored.txt",
                changeType = ChangeType.DELETE,
                originalContent = "PWNED",
                proposedContent = null,
                createdAt = 6400L
            )
            assertTrue(manager.reject(deleteRestoreEscape).isFailure)
            assertFalse(outsideRestored.exists())
        } finally {
            projDir.deleteRecursively()
            outsideDir.deleteRecursively()
        }
    }

    @Test
    fun `approveGroup and rejectGroup resolve CREATE plus EDIT chain atomically`() = runTest {
        val create = PendingChange(
            id = "grp_c1",
            sessionId = "s1",
            filePath = "Widget.kt",
            changeType = ChangeType.CREATE,
            originalContent = null,
            proposedContent = "v1",
            createdAt = 1000L
        )
        val edit = PendingChange(
            id = "grp_e1",
            sessionId = "s1",
            filePath = "Widget.kt",
            changeType = ChangeType.EDIT,
            originalContent = "v1",
            proposedContent = "v2",
            createdAt = 2000L
        )
        fs.putFile("Widget.kt", "v2")
        manager.addChange(create)
        manager.addChange(edit)

        assertTrue(manager.approveGroup(listOf(edit, create)).isSuccess)
        assertEquals("v2", fs.readTextFile(fs.resolveRelativeUri(rootUri, "Widget.kt")!!))
        assertTrue(dao.getAllBySession("s1").first().all { it.status == ChangeStatus.APPLIED.name })

        // Reset both to PENDING and verify rejectGroup rolls back in LIFO order and deletes file.
        val create2 = create.copy(id = "grp_c2")
        val edit2 = edit.copy(id = "grp_e2")
        manager.addChange(create2)
        manager.addChange(edit2)

        assertTrue(manager.rejectGroup(listOf(create2, edit2)).isSuccess)
        assertNull(fs.resolveRelativeUri(rootUri, "Widget.kt"))
        val statuses = dao.getAllBySession("s1").first().associate { it.id to it.status }
        assertEquals(ChangeStatus.REJECTED.name, statuses["grp_c2"])
        assertEquals(ChangeStatus.REJECTED.name, statuses["grp_e2"])
    }
}

private class RollbackFailingFileSystem(
    private val delegate: FakeProjectFileSystem,
    private val failWrites: Boolean = false,
    private val deleteSucceeds: Boolean = true
) : ProjectFileSystem by delegate {

    override suspend fun writeTextFile(uri: Uri, content: String) {
        if (failWrites) throw IOException("Simulated write failure")
        delegate.writeTextFile(uri, content)
    }

    override suspend fun deleteFile(uri: Uri): Boolean {
        if (!deleteSucceeds) return false
        return delegate.deleteFile(uri)
    }
}
