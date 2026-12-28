package com.koda.dev.core.data

import android.content.Context
import android.net.Uri
import com.koda.dev.core.model.Project
import com.koda.dev.core.model.QuickChatWorkspace
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.Files
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages per-session Quick Chat workspaces stored under `<filesDir>/quick_chats/<id>/`.
 *
 * Files live inside `filesDir` (rather than `noBackupFilesDir`) because `filesDir` is bind-mounted
 * into the PRoot Linux container, allowing Terminal, JGit, Editor, Diff Review, and AI file tools
 * to operate on Quick Chat files with zero external-storage permission.
 */
@Singleton
class QuickChatWorkspaceManager private constructor(
    private val filesRootDir: File,
    private val projectDao: ProjectDao,
    private val sessionDao: SessionDao,
    private val nowMillis: () -> Long,
    private val idGenerator: () -> String,
    private val fileUriBuilder: (File) -> String
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        projectDao: ProjectDao,
        sessionDao: SessionDao
    ) : this(
        filesRootDir = context.filesDir,
        projectDao = projectDao,
        sessionDao = sessionDao,
        nowMillis = { System.currentTimeMillis() },
        idGenerator = { "${QuickChatWorkspace.ID_PREFIX}${UUID.randomUUID()}" },
        fileUriBuilder = { file -> Uri.fromFile(file).toString() }
    )

    companion object {
        fun forTesting(
            filesRootDir: File,
            projectDao: ProjectDao,
            sessionDao: SessionDao,
            nowMillis: () -> Long = { System.currentTimeMillis() },
            idGenerator: () -> String = { "${QuickChatWorkspace.ID_PREFIX}${UUID.randomUUID()}" },
            fileUriBuilder: (File) -> String = { file -> "file://${file.path}" }
        ): QuickChatWorkspaceManager = QuickChatWorkspaceManager(
            filesRootDir = filesRootDir,
            projectDao = projectDao,
            sessionDao = sessionDao,
            nowMillis = nowMillis,
            idGenerator = idGenerator,
            fileUriBuilder = fileUriBuilder
        )
    }

    private fun quickChatsRoot(): File = File(filesRootDir, QuickChatWorkspace.DIR_NAME)

    /**
     * Creates a new isolated Quick Chat workspace directory and persists its [ProjectEntity].
     */
    suspend fun createQuickChat(initialName: String = QuickChatWorkspace.DEFAULT_NAME): Project {
        val id = idGenerator()
        val root = quickChatsRoot().apply { mkdirs() }
        val dir = File(root, id).apply { mkdirs() }
        val timestamp = nowMillis()
        val name = initialName.trim().ifBlank { QuickChatWorkspace.DEFAULT_NAME }
        val treeUri = fileUriBuilder(dir)
        projectDao.upsert(
            ProjectEntity(
                id = id,
                name = name,
                treeUri = treeUri,
                lastOpened = timestamp
            )
        )
        return Project(id = id, name = name, treeUri = treeUri, lastOpened = timestamp)
    }

    /**
     * Keeps a Quick Chat card name synced with its session title when auto-titled or renamed.
     */
    suspend fun renameQuickChat(projectId: String, title: String) {
        if (!QuickChatWorkspace.isQuickChat(projectId)) return
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return
        val existing = projectDao.getById(projectId) ?: return
        if (existing.name == cleanTitle) return
        projectDao.upsert(existing.copy(name = cleanTitle))
    }

    /**
     * Deletes a Quick Chat project row, all its sessions (cascading to messages and pending diffs),
     * and its isolated scratch directory (symlink-safe, strictly scoped to `filesDir/quick_chats/`).
     */
    suspend fun deleteQuickChat(project: Project) {
        require(QuickChatWorkspace.isQuickChat(project.id)) {
            "Refusing to delete non-Quick-Chat project '${project.id}' via QuickChatWorkspaceManager"
        }
        sessionDao.deleteByProject(project.id)
        projectDao.delete(
            ProjectEntity(
                id = project.id,
                name = project.name,
                treeUri = project.treeUri,
                lastOpened = project.lastOpened
            )
        )
        deleteWorkspaceDirectorySafely(project.id)
    }

    private fun deleteWorkspaceDirectorySafely(projectId: String) {
        val root = quickChatsRoot()
        if (!root.exists()) return
        val target = File(root, projectId)
        if (!target.exists() && !Files.isSymbolicLink(target.toPath())) return

        val rootCanonical = runCatching { root.canonicalFile }.getOrNull() ?: return
        val targetParentCanonical = runCatching { target.parentFile?.canonicalFile }.getOrNull() ?: return
        if (targetParentCanonical != rootCanonical) return

        deleteRecursivelySymlinkSafe(target)
    }

    private fun deleteRecursivelySymlinkSafe(file: File): Boolean {
        val path = file.toPath()
        if (Files.isSymbolicLink(path)) {
            return runCatching { Files.deleteIfExists(path) }.getOrDefault(false)
        }
        if (file.isDirectory) {
            file.listFiles()?.forEach { child ->
                deleteRecursivelySymlinkSafe(child)
            }
        }
        return runCatching { file.delete() }.getOrDefault(false)
    }
}
