package com.koda.dev.core.files

import android.net.Uri
import com.koda.dev.core.common.AppDispatchers
import com.koda.dev.core.common.DefaultAppDispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Direct file-based implementation of [ProjectFileSystem] utilizing full device storage access.
 * Replaces the previous Storage Access Framework (SAF) implementation, providing standard POSIX
 * file operations and direct path compatibility with JGit, VirtualShell, and AI agents.
 */
@Singleton
class FileProjectFileSystem(
    private val dispatchers: AppDispatchers,
    private val uriFactory: (File) -> Uri
) : ProjectFileSystem {

    @Inject
    constructor() : this(
        dispatchers = DefaultAppDispatchers,
        uriFactory = { Uri.fromFile(it) }
    )

    private fun fileToUri(file: File): Uri = uriFactory(file)

    override suspend fun listChildren(uri: Uri): List<FileNode> = withContext(dispatchers.io) {
        val dir = uriToFile(uri)
        if (!dir.exists() || !dir.isDirectory) return@withContext emptyList()
        val files = dir.listFiles() ?: return@withContext emptyList()
        files.map { file ->
            FileNode(
                uri = fileToUri(file),
                name = file.name,
                isDirectory = file.isDirectory,
                size = if (file.isFile) file.length() else null,
                lastModified = if (file.exists()) file.lastModified() else null
            )
        }
    }

    override suspend fun readTextFile(uri: Uri): String? = withContext(dispatchers.io) {
        try {
            val file = uriToFile(uri)
            if (file.exists() && file.isFile) {
                file.readText()
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun readBytes(uri: Uri): ByteArray? = withContext(dispatchers.io) {
        try {
            val file = uriToFile(uri)
            if (file.exists() && file.isFile) {
                file.readBytes()
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun writeTextFile(uri: Uri, content: String) = withContext(dispatchers.io) {
        val file = uriToFile(uri)
        file.parentFile?.mkdirs()
        file.writeText(content)
    }

    override suspend fun createFile(parentUri: Uri, name: String, mimeType: String): Uri? =
        withContext(dispatchers.io) {
            try {
                val parent = uriToFile(parentUri)
                parent.mkdirs()
                val file = File(parent, name)
                if (Files.isSymbolicLink(file.toPath())) {
                    return@withContext null
                }
                if (!file.exists()) {
                    val created = file.createNewFile()
                    if (!created && !file.exists()) return@withContext null
                }
                fileToUri(file)
            } catch (e: Exception) {
                android.util.Log.e("FileProjectFileSystem", "Failed to create file $name in $parentUri", e)
                null
            }
        }

    override suspend fun createDirectory(parentUri: Uri, name: String): Uri? =
        withContext(dispatchers.io) {
            try {
                val parent = uriToFile(parentUri)
                val dir = File(parent, name)
                if (dir.mkdirs() || dir.exists()) {
                    fileToUri(dir)
                } else {
                    null
                }
            } catch (e: Exception) {
                android.util.Log.e("FileProjectFileSystem", "Failed to create directory $name in $parentUri", e)
                null
            }
        }

    override suspend fun deleteFile(uri: Uri): Boolean = withContext(dispatchers.io) {
        try {
            val file = uriToFile(uri)
            val path = file.toPath()
            // Symlink-safe deletion: a symlink (file or directory) is unlinked, never followed.
            // File.deleteRecursively() follows directory symlinks on some platforms, which would
            // delete data outside the project through a link planted inside it.
            if (Files.isSymbolicLink(path)) {
                return@withContext Files.deleteIfExists(path)
            }
            if (!file.exists()) return@withContext true
            deleteRecursivelySymlinkSafe(file)
        } catch (e: Exception) {
            android.util.Log.e("FileProjectFileSystem", "Failed to delete $uri", e)
            false
        }
    }

    /**
     * Recursively deletes [dir] without following symlinks: symlinked children (files or
     * directories) are unlinked, never descended into, and [dir] itself is removed only once
     * all children are gone. Returns true only when [dir] itself was deleted.
     */
    private fun deleteRecursivelySymlinkSafe(dir: File): Boolean {
        val children = dir.listFiles()
        if (children != null) {
            var allChildrenDeleted = true
            for (child in children) {
                val childPath = child.toPath()
                val deleted = when {
                    Files.isSymbolicLink(childPath) -> Files.deleteIfExists(childPath)
                    child.isDirectory -> deleteRecursivelySymlinkSafe(child)
                    else -> child.delete()
                }
                if (!deleted) allChildrenDeleted = false
            }
            if (!allChildrenDeleted) return false
        }
        return dir.delete()
    }

    override suspend fun rename(uri: Uri, newName: String): Uri? = withContext(dispatchers.io) {
        try {
            val cleanName = newName.trim()
            if (cleanName.isBlank() || cleanName.contains("/") || cleanName.contains("\\")) {
                return@withContext null
            }
            val file = uriToFile(uri)
            if (!file.exists()) return@withContext null
            val parent = file.parentFile ?: return@withContext null
            val target = File(parent, cleanName)
            if (target.exists()) return@withContext null
            if (file.renameTo(target)) {
                fileToUri(target)
            } else {
                null
            }
        } catch (e: Exception) {
            android.util.Log.e("FileProjectFileSystem", "Failed to rename $uri to $newName", e)
            null
        }
    }

    override suspend fun exists(uri: Uri): Boolean = withContext(dispatchers.io) {
        try {
            uriToFile(uri).exists()
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun fileSize(uri: Uri): Long? = withContext(dispatchers.io) {
        try {
            val file = uriToFile(uri)
            if (file.exists() && file.isFile) file.length() else null
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun lastModified(uri: Uri): Long? = withContext(dispatchers.io) {
        try {
            val file = uriToFile(uri)
            if (file.exists()) file.lastModified() else null
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun isSymbolicLink(uri: Uri): Boolean = withContext(dispatchers.io) {
        try {
            Files.isSymbolicLink(uriToFile(uri).toPath())
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun resolveRelativeUri(rootUri: Uri, relPath: String): Uri? =
        withContext(dispatchers.io) {
            try {
                val rootFile = uriToFile(rootUri).canonicalFile
                val trimmed = relPath.trim()
                if (trimmed.isEmpty() || trimmed == ".") {
                    return@withContext fileToUri(rootFile)
                }

                val resolvedFile = if (trimmed.startsWith(rootFile.absolutePath) || trimmed.startsWith(rootFile.canonicalPath)) {
                    File(trimmed).canonicalFile
                } else {
                    val cleanRel = trimmed.removePrefix("./").removePrefix("/")
                    File(rootFile, cleanRel).canonicalFile
                }

                val rootCanonical = rootFile.canonicalPath
                val resolvedCanonical = resolvedFile.canonicalPath

                // Security check: ensure target is within root directory boundary
                if (resolvedCanonical == rootCanonical || resolvedCanonical.startsWith(rootCanonical + File.separator)) {
                    fileToUri(resolvedFile)
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
        }

    companion object {
        fun uriToFile(uri: Uri): File {
            val path = try {
                uri.path
            } catch (_: RuntimeException) {
                null
            }
            // SAF content:// tree/document URIs: derive the on-disk path from the
            // document id (e.g. "primary:Download/code_agent"), otherwise uri.path
            // yields a bogus "/tree/primary:Download/code_agent" file.
            val scheme = try {
                uri.scheme
            } catch (_: RuntimeException) {
                null
            }
            if (scheme == "content" && path != null) {
                val marker = when {
                    path.contains("/tree/") -> "/tree/"
                    path.contains("/document/") -> "/document/"
                    else -> null
                }
                if (marker != null) {
                    val documentId = path.substringAfter(marker)
                    if (documentId.isNotBlank()) {
                        return File(safDocumentIdToFilePath(documentId))
                    }
                }
            }
            val raw = path ?: uri.toString()
            val clean = when {
                raw.startsWith("file://") -> raw.removePrefix("file://")
                else -> raw
            }
            return File(clean)
        }

        /**
         * Maps a decoded SAF document id to an absolute file path.
         * Handles `primary:` (internal shared storage), `home:` (Documents),
         * `raw:` (already an absolute path), and `<volume>:<path>` generally.
         * Pure string logic (input must already be URL-decoded) for unit testing.
         */
        fun safDocumentIdToFilePath(documentId: String): String {
            val id = documentId.trim()
            return when {
                id.startsWith("raw:") -> id.removePrefix("raw:")
                id.startsWith("primary:") ->
                    "/storage/emulated/0/" + id.removePrefix("primary:").trimStart('/')
                id.startsWith("home:") ->
                    "/storage/emulated/0/Documents/" + id.removePrefix("home:").trimStart('/')
                id.contains(':') -> {
                    val volume = id.substringBefore(':')
                    val rest = id.substringAfter(':').trimStart('/')
                    if (rest.isEmpty()) "/storage/$volume" else "/storage/$volume/$rest"
                }
                id.startsWith("/") -> id
                else -> "/storage/emulated/0/$id"
            }
        }
    }
}
