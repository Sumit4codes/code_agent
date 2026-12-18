package com.koda.dev.core.files

import android.net.FakeUri
import android.net.Uri
import com.koda.dev.core.common.DefaultAppDispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileProjectFileSystemTest {

    private lateinit var tempDir: File
    private lateinit var fileSystem: FileProjectFileSystem
    private lateinit var rootUri: Uri

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("kodadev-test").toFile()
        fileSystem = FileProjectFileSystem(
            dispatchers = DefaultAppDispatchers,
            uriFactory = { FakeUri("file://" + it.absolutePath) }
        )
        rootUri = FakeUri("file://" + tempDir.absolutePath)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `creates file, writes text and reads text successfully`() = runBlocking {
        val fileUri = fileSystem.createFile(rootUri, "hello.txt", "text/plain")
        assertNotNull(fileUri)
        assertTrue(fileSystem.exists(fileUri!!))

        fileSystem.writeTextFile(fileUri, "Hello KodaDev!")
        val content = fileSystem.readTextFile(fileUri)
        assertEquals("Hello KodaDev!", content)

        val size = fileSystem.fileSize(fileUri)
        assertEquals(14L, size)

        val lastMod = fileSystem.lastModified(fileUri)
        assertNotNull(lastMod)
        assertTrue(lastMod!! > 0)
    }

    @Test
    fun `creates directory and lists children`() = runBlocking {
        val subDirUri = fileSystem.createDirectory(rootUri, "src")
        assertNotNull(subDirUri)
        assertTrue(fileSystem.exists(subDirUri!!))

        val child1 = fileSystem.createFile(subDirUri, "A.kt", "text/plain")
        val child2 = fileSystem.createFile(subDirUri, "B.kt", "text/plain")
        assertNotNull(child1)
        assertNotNull(child2)

        val children = fileSystem.listChildren(subDirUri)
        assertEquals(2, children.size)
        val names = children.map { it.name }.toSet()
        assertTrue(names.contains("A.kt"))
        assertTrue(names.contains("B.kt"))
        assertFalse(children.first { it.name == "A.kt" }.isDirectory)
    }

    @Test
    fun `deletes file and directories recursively`() = runBlocking {
        val subDirUri = fileSystem.createDirectory(rootUri, "to_delete")
        assertNotNull(subDirUri)
        fileSystem.createFile(subDirUri!!, "temp.txt", "text/plain")

        val deleted = fileSystem.deleteFile(subDirUri)
        assertTrue(deleted)
        assertFalse(fileSystem.exists(subDirUri))
    }

    @Test
    fun `resolves relative paths with relative, leading slash, and dot-slash`() = runBlocking {
        val subDir = fileSystem.createDirectory(rootUri, "sub")
        val file = fileSystem.createFile(subDir!!, "target.txt", "text/plain")
        assertNotNull(file)

        // Standard relative path
        val resolved1 = fileSystem.resolveRelativeUri(rootUri, "sub/target.txt")
        assertNotNull(resolved1)
        assertEquals(file.toString(), resolved1.toString())

        // Path with leading slash
        val resolved2 = fileSystem.resolveRelativeUri(rootUri, "/sub/target.txt")
        assertNotNull(resolved2)
        assertEquals(file.toString(), resolved2.toString())

        // Path with ./
        val resolved3 = fileSystem.resolveRelativeUri(rootUri, "./sub/target.txt")
        assertNotNull(resolved3)
        assertEquals(file.toString(), resolved3.toString())

        // Full absolute path within project root
        val absPath = File(tempDir, "sub/target.txt").absolutePath
        val resolved4 = fileSystem.resolveRelativeUri(rootUri, absPath)
        assertNotNull(resolved4)
        assertEquals(file.toString(), resolved4.toString())
    }

    @Test
    fun `rejects path traversal outside root directory`() = runBlocking {
        val traversal1 = fileSystem.resolveRelativeUri(rootUri, "../../etc/passwd")
        assertNull(traversal1)

        val traversal2 = fileSystem.resolveRelativeUri(rootUri, "../other")
        assertNull(traversal2)
    }

    @Test
    fun `returns null on non-existent file read`() = runBlocking {
        val nonExistent = FakeUri("file://" + File(tempDir, "does_not_exist.txt").absolutePath)
        val content = fileSystem.readTextFile(nonExistent)
        assertNull(content)
        assertFalse(fileSystem.exists(nonExistent))
    }

    @Test
    fun `renames file and directory successfully and prevents overwriting existing`() = runBlocking {
        val fileUri = fileSystem.createFile(rootUri, "old_name.txt", "text/plain")
        assertNotNull(fileUri)
        fileSystem.writeTextFile(fileUri!!, "Content inside old file")

        // Rename file
        val renamedUri = fileSystem.rename(fileUri, "new_name.txt")
        assertNotNull(renamedUri)
        assertTrue(fileSystem.exists(renamedUri!!))
        assertFalse(fileSystem.exists(fileUri))
        assertEquals("Content inside old file", fileSystem.readTextFile(renamedUri))

        // Rename directory
        val dirUri = fileSystem.createDirectory(rootUri, "old_dir")
        assertNotNull(dirUri)
        fileSystem.createFile(dirUri!!, "child.txt", "text/plain")

        val renamedDirUri = fileSystem.rename(dirUri, "new_dir")
        assertNotNull(renamedDirUri)
        assertTrue(fileSystem.exists(renamedDirUri!!))
        assertFalse(fileSystem.exists(dirUri))

        // Collision: try renaming to an already existing file
        val collision = fileSystem.rename(renamedUri, "new_dir")
        assertNull(collision)
        assertTrue(fileSystem.exists(renamedUri))
    }

    @Test
    fun safDocumentIdToFilePathMapsVolumes() {
        assertEquals(
            "/storage/emulated/0/Download/code_agent",
            FileProjectFileSystem.safDocumentIdToFilePath("primary:Download/code_agent")
        )
        assertEquals(
            "/storage/emulated/0/Documents/notes.txt",
            FileProjectFileSystem.safDocumentIdToFilePath("home:notes.txt")
        )
        assertEquals(
            "/data/media/0/DCIM/x.jpg",
            FileProjectFileSystem.safDocumentIdToFilePath("raw:/data/media/0/DCIM/x.jpg")
        )
        assertEquals(
            "/storage/1234-ABCD/Music/song.mp3",
            FileProjectFileSystem.safDocumentIdToFilePath("1234-ABCD:Music/song.mp3")
        )
        assertEquals(
            "/storage/emulated/0/Android/data",
            FileProjectFileSystem.safDocumentIdToFilePath("primary:/Android/data")
        )
        assertEquals(
            "/already/absolute/path",
            FileProjectFileSystem.safDocumentIdToFilePath("/already/absolute/path")
        )
    }

    @Test
    fun `deletes directory containing symlinked dir by unlinking the symlink, never following it`() = runBlocking {
        val outsideDir = Files.createTempDirectory("outside-delete-target").toFile()
        try {
            val outsideFile = File(outsideDir, "keep.txt").apply { writeText("KEEP") }
            val outsideNested = File(outsideDir, "nested").apply { mkdirs() }
            File(outsideNested, "deep.txt").writeText("DEEP")

            // Project directory containing a symlink that points at the outside directory.
            val projectDir = File(tempDir, "project").apply { mkdirs() }
            File(projectDir, "inner.txt").writeText("inner")
            Files.createSymbolicLink(File(projectDir, "link_to_outside").toPath(), outsideDir.toPath())

            val deleted = fileSystem.deleteFile(FakeUri("file://" + projectDir.absolutePath))

            assertTrue(deleted)
            assertFalse(projectDir.exists())
            // The outside target must be untouched: the symlink was unlinked, never followed.
            assertTrue(outsideDir.exists())
            assertEquals("KEEP", outsideFile.readText())
            assertEquals("DEEP", File(outsideNested, "deep.txt").readText())
        } finally {
            outsideDir.deleteRecursively()
        }
    }

    @Test
    fun `deletes symlink-to-file by unlinking the link without touching the target`() = runBlocking {
        val outsideDir = Files.createTempDirectory("outside-link-target").toFile()
        try {
            val outsideFile = File(outsideDir, "target.txt").apply { writeText("KEEP") }
            val link = File(tempDir, "link.txt")
            Files.createSymbolicLink(link.toPath(), outsideFile.toPath())

            val deleted = fileSystem.deleteFile(FakeUri("file://" + link.absolutePath))

            assertTrue(deleted)
            assertFalse(link.exists())
            assertFalse(Files.isSymbolicLink(link.toPath()))
            assertEquals("KEEP", outsideFile.readText())
        } finally {
            outsideDir.deleteRecursively()
        }
    }

    @Test
    fun `deletes broken symlink without failing`() = runBlocking {
        val link = File(tempDir, "broken_link.txt")
        Files.createSymbolicLink(link.toPath(), File(tempDir, "missing_target.txt").toPath())

        val deleted = fileSystem.deleteFile(FakeUri("file://" + link.absolutePath))

        assertTrue(deleted)
        assertFalse(link.exists())
    }
}
