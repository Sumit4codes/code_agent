package com.koda.dev.core.data

import com.koda.dev.core.model.Project
import com.koda.dev.core.model.QuickChatWorkspace
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class QuickChatWorkspaceManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeProjectDao : ProjectDao {
        private val items = MutableStateFlow<List<ProjectEntity>>(emptyList())

        override fun getAll(): Flow<List<ProjectEntity>> =
            items.map { list -> list.sortedByDescending { it.lastOpened } }

        override suspend fun getById(id: String): ProjectEntity? =
            items.value.firstOrNull { it.id == id }

        override suspend fun upsert(project: ProjectEntity) {
            items.value = items.value.filterNot { it.id == project.id } + project
        }

        override suspend fun delete(project: ProjectEntity) {
            items.value = items.value.filterNot { it.id == project.id }
        }

        fun current(): List<ProjectEntity> = items.value.sortedByDescending { it.lastOpened }
    }

    private class FakeSessionDao : SessionDao {
        private val items = MutableStateFlow<List<SessionEntity>>(emptyList())
        val deletedProjectIds = mutableListOf<String>()

        override fun getByProject(projectId: String): Flow<List<SessionEntity>> =
            items.map { list -> list.filter { it.projectId == projectId }.sortedByDescending { it.updatedAt } }

        override suspend fun getById(id: String): SessionEntity? =
            items.value.firstOrNull { it.id == id }

        override suspend fun upsert(session: SessionEntity) {
            items.value = items.value.filterNot { it.id == session.id } + session
        }

        override suspend fun delete(session: SessionEntity) {
            items.value = items.value.filterNot { it.id == session.id }
        }

        override suspend fun deleteById(id: String) {
            items.value = items.value.filterNot { it.id == id }
        }

        override suspend fun deleteByProject(projectId: String) {
            deletedProjectIds += projectId
            items.value = items.value.filterNot { it.projectId == projectId }
        }

        override suspend fun updateTitle(id: String, title: String, updatedAt: Long) {
            items.value = items.value.map {
                if (it.id == id) it.copy(title = title, updatedAt = updatedAt) else it
            }
        }

        fun current(): List<SessionEntity> = items.value
    }

    private fun createManager(
        filesDir: File,
        projectDao: ProjectDao,
        sessionDao: SessionDao,
        nowMillis: () -> Long = { 1_000L },
        idGenerator: () -> String = { "${QuickChatWorkspace.ID_PREFIX}${java.util.UUID.randomUUID()}" }
    ): QuickChatWorkspaceManager = QuickChatWorkspaceManager.forTesting(
        filesRootDir = filesDir,
        projectDao = projectDao,
        sessionDao = sessionDao,
        nowMillis = nowMillis,
        idGenerator = idGenerator,
        fileUriBuilder = { file -> "file://${file.path}" }
    )

    @Test
    fun `createQuickChat creates isolated directories with quick_chat_ IDs and persists ProjectEntity`() = runTest {
        val filesDir = tempFolder.newFolder("files")
        val projectDao = FakeProjectDao()
        val sessionDao = FakeSessionDao()
        var seq = 0
        val manager = createManager(
            filesDir = filesDir,
            projectDao = projectDao,
            sessionDao = sessionDao,
            nowMillis = { 1_000L + seq },
            idGenerator = { "${QuickChatWorkspace.ID_PREFIX}${++seq}" }
        )

        val first = manager.createQuickChat()
        val second = manager.createQuickChat("  Prototype script  ")

        assertTrue(QuickChatWorkspace.isQuickChat(first))
        assertTrue(QuickChatWorkspace.isQuickChat(second))
        assertNotEquals(first.id, second.id)
        assertEquals(QuickChatWorkspace.DEFAULT_NAME, first.name)
        assertEquals("Prototype script", second.name)

        val firstDir = File(filesDir, "${QuickChatWorkspace.DIR_NAME}/${first.id}")
        val secondDir = File(filesDir, "${QuickChatWorkspace.DIR_NAME}/${second.id}")
        assertTrue(firstDir.exists() && firstDir.isDirectory)
        assertTrue(secondDir.exists() && secondDir.isDirectory)
        assertEquals("file://${firstDir.path}", first.treeUri)
        assertEquals("file://${secondDir.path}", second.treeUri)

        assertEquals(2, projectDao.current().size)
        assertNotNull(projectDao.getById(first.id))
        assertNotNull(projectDao.getById(second.id))
    }

    @Test
    fun `createQuickChat falls back to default name when initialName is blank`() = runTest {
        val filesDir = tempFolder.newFolder("files")
        val projectDao = FakeProjectDao()
        val manager = createManager(filesDir, projectDao, FakeSessionDao())

        val qc = manager.createQuickChat("   ")
        assertEquals(QuickChatWorkspace.DEFAULT_NAME, qc.name)
    }

    @Test
    fun `renameQuickChat updates name preserving id and treeUri and ignores non-quick-chat or blank titles`() = runTest {
        val filesDir = tempFolder.newFolder("files")
        val projectDao = FakeProjectDao()
        val manager = createManager(filesDir, projectDao, FakeSessionDao())

        val qc = manager.createQuickChat()
        val regular = ProjectEntity(
            id = "regular-project-1",
            name = "MyApp",
            treeUri = "file:///work/MyApp",
            lastOpened = 500L
        )
        projectDao.upsert(regular)

        manager.renameQuickChat(qc.id, "  Sort CSV helper  ")
        val updated = projectDao.getById(qc.id)
        assertNotNull(updated)
        assertEquals("Sort CSV helper", updated!!.name)
        assertEquals(qc.id, updated.id)
        assertEquals(qc.treeUri, updated.treeUri)

        manager.renameQuickChat(qc.id, "   ")
        assertEquals("Sort CSV helper", projectDao.getById(qc.id)?.name)

        manager.renameQuickChat(regular.id, "Should Not Rename")
        assertEquals("MyApp", projectDao.getById(regular.id)?.name)

        manager.renameQuickChat("${QuickChatWorkspace.ID_PREFIX}missing", "Ignored")
        assertNull(projectDao.getById("${QuickChatWorkspace.ID_PREFIX}missing"))
    }

    @Test
    fun `deleteQuickChat removes only target session, entity, and folder while sparing siblings`() = runTest {
        val filesDir = tempFolder.newFolder("files")
        val binDir = File(filesDir, "bin").apply { mkdirs() }
        val binFile = File(binDir, "tool").apply { writeText("keep") }
        val attachmentsDir = File(filesDir, "attachments").apply { mkdirs() }
        val attachmentFile = File(attachmentsDir, "img.png").apply { writeText("keep") }

        val projectDao = FakeProjectDao()
        val sessionDao = FakeSessionDao()
        var seq = 0
        val manager = createManager(
            filesDir = filesDir,
            projectDao = projectDao,
            sessionDao = sessionDao,
            idGenerator = { "${QuickChatWorkspace.ID_PREFIX}${++seq}" }
        )

        val target = manager.createQuickChat("Target")
        val sibling = manager.createQuickChat("Sibling")

        val targetDir = File(filesDir, "${QuickChatWorkspace.DIR_NAME}/${target.id}")
        val siblingDir = File(filesDir, "${QuickChatWorkspace.DIR_NAME}/${sibling.id}")
        File(targetDir, "scratch.py").writeText("print('bye')")
        val siblingFile = File(siblingDir, "keep.py").apply { writeText("print('keep')") }

        // Put a symlink inside targetDir pointing outside to a regular file; must NOT delete external file
        val externalDir = tempFolder.newFolder("external")
        val externalFile = File(externalDir, "precious.txt").apply { writeText("do not delete") }
        Files.createSymbolicLink(File(targetDir, "link_out").toPath(), externalDir.toPath())

        sessionDao.upsert(SessionEntity("s1", target.id, "Session 1", 10L, 20L))
        sessionDao.upsert(SessionEntity("s2", sibling.id, "Session 2", 30L, 40L))

        manager.deleteQuickChat(target)

        assertEquals(listOf(target.id), sessionDao.deletedProjectIds)
        assertNull(sessionDao.getById("s1"))
        assertNotNull(sessionDao.getById("s2"))
        assertNull(projectDao.getById(target.id))
        assertNotNull(projectDao.getById(sibling.id))

        assertFalse(targetDir.exists())
        assertTrue(siblingDir.exists())
        assertTrue(siblingFile.exists())
        assertTrue(binFile.exists())
        assertTrue(attachmentFile.exists())
        assertTrue(externalFile.exists())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `deleteQuickChat refuses non-quick-chat project IDs`() = runTest {
        val filesDir = tempFolder.newFolder("files")
        val manager = createManager(filesDir, FakeProjectDao(), FakeSessionDao())

        manager.deleteQuickChat(
            Project(
                id = "regular-project-id",
                name = "Real Project",
                treeUri = "file:///storage/emulated/0/RealProject",
                lastOpened = 100L
            )
        )
    }
}
