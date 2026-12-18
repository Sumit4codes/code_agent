package com.koda.dev.core.terminal

import kotlinx.coroutines.test.runTest
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPOutputStream

class AlpineBootstrapManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var rootDir: File
    private lateinit var manager: AlpineBootstrapManager

    @Before
    fun setup() {
        rootDir = tempFolder.newFolder("terminal_root")
        manager = AlpineBootstrapManager(rootDir)
    }

    @Test
    fun isInstalled_returnsFalse_whenNotConfigured() {
        assertFalse(manager.isInstalled())
    }

    @Test
    fun isInstalled_returnsTrue_whenMarkerAndShExist() {
        val alpineDir = File(rootDir, "alpine")
        val binDir = File(alpineDir, "bin")
        binDir.mkdirs()
        File(binDir, "sh").createNewFile()
        File(rootDir, ".configured").createNewFile()

        assertTrue(manager.isInstalled())
    }

    @Test
    fun architectureResolution_resolvesKnownAbis() {
        val arch = manager.resolveArchitecture()
        assertTrue(arch.detectedAbi.isNotBlank())
        assertTrue(arch.assetDir.isNotBlank())
        assertTrue(arch.alpineArch.isNotBlank())
        assertTrue(arch.filename.endsWith(".tar.gz"))
    }

    @Test
    fun extractTarGz_extractsFilesAndDirectoriesCorrectly() = runTest {
        // Create an in-memory tar.gz stream
        val byteOut = ByteArrayOutputStream()
        GZIPOutputStream(byteOut).use { gzOut ->
            TarArchiveOutputStream(gzOut).use { tarOut ->
                // Add directory
                val dirEntry = TarArchiveEntry("etc/")
                tarOut.putArchiveEntry(dirEntry)
                tarOut.closeArchiveEntry()

                // Add a text file
                val fileContent = "hello alpine linux".toByteArray()
                val fileEntry = TarArchiveEntry("etc/hello.txt").apply {
                    size = fileContent.size.toLong()
                }
                tarOut.putArchiveEntry(fileEntry)
                tarOut.write(fileContent)
                tarOut.closeArchiveEntry()

                // Add an executable file
                val execContent = "#!/bin/sh\necho hi".toByteArray()
                val execEntry = TarArchiveEntry("bin/mycmd").apply {
                    size = execContent.size.toLong()
                    mode = 0b111_101_101 // rwxr-xr-x
                }
                tarOut.putArchiveEntry(execEntry)
                tarOut.write(execContent)
                tarOut.closeArchiveEntry()
            }
        }

        val targetDir = File(rootDir, "alpine_test")
        targetDir.mkdirs()

        val inStream = ByteArrayInputStream(byteOut.toByteArray())
        manager.extractTarGz(inStream, targetDir)

        val helloFile = File(targetDir, "etc/hello.txt")
        assertTrue(helloFile.exists())
        assertEquals("hello alpine linux", helloFile.readText())

        val cmdFile = File(targetDir, "bin/mycmd")
        assertTrue(cmdFile.exists())
        assertTrue(cmdFile.canExecute())
    }

    @Test
    fun ensureGitConfigured_createsSystemAndUserGitConfigs() {
        manager.ensureGitConfigured()

        val sysConfig = File(manager.alpineDir, "etc/gitconfig")
        assertTrue(sysConfig.exists())
        val sysText = sysConfig.readText()
        assertTrue(sysText.contains("createObject = rename"))
        assertTrue(sysText.contains("filemode = false"))
        assertTrue(sysText.contains("symlinks = false"))
        assertTrue(sysText.contains("directory = *"))

        val userConfig = File(manager.publicDir, ".gitconfig")
        assertTrue(userConfig.exists())
        val userText = userConfig.readText()
        assertTrue(userText.contains("createObject = rename"))
        assertTrue(userText.contains("filemode = false"))
        assertTrue(userText.contains("symlinks = false"))
        assertTrue(userText.contains("directory = *"))
    }

    @Test
    fun ensureGitConfigured_isIdempotent() {
        manager.ensureGitConfigured()
        val sysConfig = File(manager.alpineDir, "etc/gitconfig")
        val initialContent = sysConfig.readText()

        // Call again
        manager.ensureGitConfigured()
        assertEquals(initialContent, sysConfig.readText())
    }

    @Test
    fun setupSupportingLibraries_createsBothTallocLinks() {
        val fakeNativeDir = tempFolder.newFolder("nativeLibDir")
        val tallocSource = File(fakeNativeDir, "libtalloc.so")
        tallocSource.writeText("fake talloc library content")

        manager.customNativeLibraryDir = fakeNativeDir
        manager.setupSupportingLibraries()

        val tallocLink2 = File(rootDir, "libtalloc.so.2")
        val tallocLink = File(rootDir, "libtalloc.so")
        assertTrue(tallocLink2.exists())
        assertTrue(tallocLink.exists())
    }

    @Test
    fun tarballCacheDir_fallsBackToRootDirWithoutContext() {
        // JVM/test construction has no Android Context: the tarball cache must stay
        // inside rootDir so pre-cached test archives keep working.
        assertEquals(rootDir, manager.tarballCacheDir)
    }

    @Test
    fun extractTarGz_abortsWhenEntryCapExceeded() {
        val targetDir = File(rootDir, "alpine_entry_cap").apply { mkdirs() }
        val tar = buildTinyFileTar(entryCount = 15)

        val error = assertThrows(IOException::class.java) {
            manager.extractTarGz(ByteArrayInputStream(tar), targetDir, maxEntries = 10)
        }
        assertTrue(error.message!!.contains("entry cap"))
        assertTrue((targetDir.listFiles()?.size ?: 0) <= 10)
    }

    @Test
    fun extractTarGz_abortsWhenDecompressedByteCapExceeded() {
        val targetDir = File(rootDir, "alpine_bytes_cap").apply { mkdirs() }
        // Single 100-byte entry against a 50-byte cumulative budget.
        val tar = buildTarWithSingleFile("bomb.bin", 100)

        val error = assertThrows(IOException::class.java) {
            manager.extractTarGz(ByteArrayInputStream(tar), targetDir, maxTotalDecompressedBytes = 50)
        }
        assertTrue(error.message!!.contains("decompressed cap"))
    }

    @Test
    fun extractTarGz_defaultCapsAllowNormalRootfsSizedExtraction() {
        val targetDir = File(rootDir, "alpine_default_caps").apply { mkdirs() }
        val tar = buildTinyFileTar(entryCount = 200)

        var finalCount = -1
        manager.extractTarGz(ByteArrayInputStream(tar), targetDir) { count, _ -> finalCount = count }

        assertEquals(200, finalCount)
        for (i in 0 until 200) {
            assertTrue(File(targetDir, "f$i.txt").exists())
        }
    }

    /** Builds a gzipped tar with [entryCount] tiny single-byte file entries. */
    private fun buildTinyFileTar(entryCount: Int): ByteArray {
        val byteOut = ByteArrayOutputStream()
        GZIPOutputStream(byteOut).use { gzOut ->
            TarArchiveOutputStream(gzOut).use { tarOut ->
                for (i in 0 until entryCount) {
                    val content = "x".toByteArray()
                    val entry = TarArchiveEntry("f$i.txt").apply {
                        size = content.size.toLong()
                    }
                    tarOut.putArchiveEntry(entry)
                    tarOut.write(content)
                    tarOut.closeArchiveEntry()
                }
            }
        }
        return byteOut.toByteArray()
    }

    /** Builds a gzipped tar containing one file entry of [size] bytes. */
    private fun buildTarWithSingleFile(name: String, size: Int): ByteArray {
        val byteOut = ByteArrayOutputStream()
        GZIPOutputStream(byteOut).use { gzOut ->
            TarArchiveOutputStream(gzOut).use { tarOut ->
                val content = ByteArray(size) { 'z'.code.toByte() }
                val entry = TarArchiveEntry(name).apply {
                    this.size = content.size.toLong()
                }
                tarOut.putArchiveEntry(entry)
                tarOut.write(content)
                tarOut.closeArchiveEntry()
            }
        }
        return byteOut.toByteArray()
    }
}
