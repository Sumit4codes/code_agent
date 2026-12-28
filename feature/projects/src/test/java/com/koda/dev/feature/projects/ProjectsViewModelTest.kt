package com.koda.dev.feature.projects

import android.net.FakeUri
import com.koda.dev.core.data.ProjectDao
import com.koda.dev.core.data.ProjectEntity
import com.koda.dev.core.data.QuickChatWorkspaceManager
import com.koda.dev.core.data.SessionDao
import com.koda.dev.core.data.SessionEntity
import com.koda.dev.core.model.Project
import com.koda.dev.core.model.QuickChatWorkspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ProjectsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var projectDao: FakeProjectDao
    private lateinit var sessionDao: FakeSessionDao
    private lateinit var quickChatManager: QuickChatWorkspaceManager
    private lateinit var viewModel: ProjectsViewModel
    private lateinit var fakeFilesDir: File
    private var fakeTime = 1_000L
    private var quickChatSeq = 0

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeSessionDao : SessionDao {
        private val items = MutableStateFlow<List<SessionEntity>>(emptyList())

        override fun getByProject(projectId: String): Flow<List<SessionEntity>> =
            items.map { list -> list.filter { it.projectId == projectId } }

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
            items.value = items.value.filterNot { it.projectId == projectId }
        }

        override suspend fun updateTitle(id: String, title: String, updatedAt: Long) {
            items.value = items.value.map {
                if (it.id == id) it.copy(title = title, updatedAt = updatedAt) else it
            }
        }
    }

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

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeTime = 1_000L
        quickChatSeq = 0
        fakeFilesDir = tempFolder.newFolder("files")
        projectDao = FakeProjectDao()
        sessionDao = FakeSessionDao()
        quickChatManager = QuickChatWorkspaceManager.forTesting(
            filesRootDir = fakeFilesDir,
            projectDao = projectDao,
            sessionDao = sessionDao,
            nowMillis = { fakeTime },
            idGenerator = { "${QuickChatWorkspace.ID_PREFIX}${++quickChatSeq}" },
            fileUriBuilder = { file -> "file://${file.path}" }
        )
        viewModel = ProjectsViewModel(projectDao, quickChatManager).apply {
            nowMillis = { fakeTime }
            fileUriBuilder = { file -> "file://${file.path}" }
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `addProject deduplicates same directory across raw path, trailing slash, and file URI while preserving ID`() = runTest {
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.projects.collect {}
        }

        fakeTime = 100L
        viewModel.addProject("/storage/emulated/0/MyApp", "MyApp")
        advanceUntilIdle()

        assertEquals(1, viewModel.projects.value.size)
        val originalId = viewModel.projects.value.first().id
        assertEquals("file:///storage/emulated/0/MyApp", viewModel.projects.value.first().treeUri)

        // Re-adding same directory with trailing slash and file:// URI updates recency without duplicating
        fakeTime = 500L
        viewModel.addProject("file:///storage/emulated/0/MyApp/", "")
        advanceUntilIdle()

        assertEquals(1, projectDao.current().size)
        val updated = viewModel.projects.value.single()
        assertEquals(originalId, updated.id)
        assertEquals("MyApp", updated.name)
        assertEquals(500L, updated.lastOpened)

        // Re-adding via Uri overload also deduplicates
        fakeTime = 900L
        viewModel.addProject(FakeUri("file:///storage/emulated/0/MyApp"), "MyApp Renamed")
        advanceUntilIdle()

        assertEquals(1, projectDao.current().size)
        assertEquals(originalId, viewModel.projects.value.single().id)
        assertEquals("MyApp Renamed", viewModel.projects.value.single().name)
        assertEquals(900L, viewModel.projects.value.single().lastOpened)

        collector.cancel()
    }

    @Test
    fun `markProjectOpened refreshes lastOpened and reorders recent projects`() = runTest {
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.projects.collect {}
        }

        fakeTime = 100L
        viewModel.addProject("/work/alpha", "Alpha")
        advanceUntilIdle()

        fakeTime = 200L
        viewModel.addProject("/work/beta", "Beta")
        advanceUntilIdle()

        assertEquals(listOf("Beta", "Alpha"), viewModel.projects.value.map { it.name })

        val alpha = viewModel.projects.value.first { it.name == "Alpha" }
        fakeTime = 300L
        viewModel.markProjectOpened(alpha)
        advanceUntilIdle()

        assertEquals(listOf("Alpha", "Beta"), viewModel.projects.value.map { it.name })
        assertEquals(300L, viewModel.projects.value.first().lastOpened)

        collector.cancel()
    }

    @Test
    fun `removeProject removes entry and fallback name uses folder name`() = runTest {
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.projects.collect {}
        }

        fakeTime = 100L
        viewModel.addProject("/work/sample_repo/", "")
        advanceUntilIdle()

        val project: Project = viewModel.projects.value.single()
        assertEquals("sample_repo", project.name)

        viewModel.removeProject(project)
        advanceUntilIdle()

        assertTrue(viewModel.projects.value.isEmpty())
        collector.cancel()
    }

    @Test
    fun `createProject creates directory on disk and registers project`() = runTest {
        val parent = tempFolder.newFolder("parent")
        val newDir = File(parent, "my_new_project")

        fakeTime = 100L
        val project = viewModel.createProject(newDir.absolutePath, "My New Project")
        advanceUntilIdle()

        assertNotNull(project)
        val created = project!!
        assertEquals("My New Project", created.name)
        assertEquals("file://${newDir.absolutePath}", created.treeUri)
        assertEquals(100L, created.lastOpened)
        assertTrue(newDir.exists())
        assertTrue(newDir.isDirectory)

        // Registered in DAO
        assertEquals(1, projectDao.current().size)
        assertEquals(created.id, projectDao.current().single().id)
    }

    @Test
    fun `createProject derives name from folder name when blank`() = runTest {
        val parent = tempFolder.newFolder("parent")
        val newDir = File(parent, "sample_repo")

        fakeTime = 100L
        val project = viewModel.createProject(newDir.absolutePath, "")
        advanceUntilIdle()

        assertNotNull(project)
        val created = project!!
        assertEquals("sample_repo", created.name)
        assertTrue(newDir.exists())
        assertTrue(newDir.isDirectory)
    }

    @Test
    fun `createProject fails when path is an existing file`() = runTest {
        val parent = tempFolder.newFolder("parent")
        val existingFile = File(parent, "existing_file.txt")
        existingFile.createNewFile()

        fakeTime = 100L
        val project = viewModel.createProject(existingFile.absolutePath, "Should Fail")
        advanceUntilIdle()

        assertNull(project)
        assertFalse(File(existingFile.absolutePath).isDirectory)
        assertTrue(projectDao.current().isEmpty())
    }

    @Test
    fun `createProject on already registered directory reuses id and refreshes recency`() = runTest {
        val projectDir = tempFolder.newFolder("existing_dir")

        fakeTime = 100L
        viewModel.addProject(projectDir.absolutePath, "Original")
        advanceUntilIdle()

        val originalId = projectDao.current().single().id

        fakeTime = 200L
        val project = viewModel.createProject(projectDir.absolutePath, "Renamed")
        advanceUntilIdle()

        assertNotNull(project)
        val created = project!!
        assertEquals(originalId, created.id)
        assertEquals("Renamed", created.name)
        assertEquals(200L, created.lastOpened)
        assertEquals(1, projectDao.current().size)
    }

    @Test
    fun `projects and quickChats flows partition regular workspaces from quick chats`() = runTest {
        val projectsCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.projects.collect {}
        }
        val quickChatsCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.quickChats.collect {}
        }

        fakeTime = 100L
        viewModel.addProject("/work/regular", "RegularApp")
        var createdQuickChat: Project? = null
        fakeTime = 200L
        viewModel.startQuickChat { createdQuickChat = it }
        advanceUntilIdle()

        assertNotNull(createdQuickChat)
        assertEquals(listOf("RegularApp"), viewModel.projects.value.map { it.name })
        assertEquals(listOf(createdQuickChat!!.id), viewModel.quickChats.value.map { it.id })
        assertTrue(viewModel.projects.value.none(QuickChatWorkspace::isQuickChat))
        assertTrue(viewModel.quickChats.value.all(QuickChatWorkspace::isQuickChat))

        projectsCollector.cancel()
        quickChatsCollector.cancel()
    }

    @Test
    fun `startQuickChat invokes onReady and removeQuickChat deletes workspace directory and sessions`() = runTest {
        val quickChatsCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.quickChats.collect {}
        }

        var readyProject: Project? = null
        viewModel.startQuickChat { readyProject = it }
        advanceUntilIdle()

        assertNotNull(readyProject)
        val qc = readyProject!!
        val qcDir = File(fakeFilesDir, "${QuickChatWorkspace.DIR_NAME}/${qc.id}")
        assertTrue(qcDir.exists() && qcDir.isDirectory)
        assertEquals(listOf(qc.id), viewModel.quickChats.value.map { it.id })

        sessionDao.upsert(SessionEntity("s-qc", qc.id, "Quick Chat", 10L, 10L))
        viewModel.removeQuickChat(qc)
        advanceUntilIdle()

        assertTrue(viewModel.quickChats.value.isEmpty())
        assertNull(sessionDao.getById("s-qc"))
        assertFalse(qcDir.exists())

        quickChatsCollector.cancel()
    }
}
