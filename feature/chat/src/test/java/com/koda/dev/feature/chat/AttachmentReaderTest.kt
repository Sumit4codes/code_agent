package com.koda.dev.feature.chat

import com.koda.dev.core.agent.service.AgentWorkManager
import com.koda.dev.core.model.AttachmentType
import com.koda.dev.core.model.ChatAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class AttachmentReaderTest {

    @Test
    fun `blocks compressed archives and binary documents with clear messages`() {
        val zipMsg = AttachmentReader.checkUnsupportedExtensionOrMime("bundle.zip", "application/zip")
        assertNotNull(zipMsg)
        assertTrue(zipMsg!!.contains("Compressed archives"))

        val tgzMsg = AttachmentReader.checkUnsupportedExtensionOrMime("src.tar.gz", "application/gzip")
        assertNotNull(tgzMsg)
        assertTrue(tgzMsg!!.contains("Compressed archives"))

        val pdfMsg = AttachmentReader.checkUnsupportedExtensionOrMime("spec.pdf", "application/pdf")
        assertNotNull(pdfMsg)

        assertNull(AttachmentReader.checkUnsupportedExtensionOrMime("Main.kt", "text/plain"))
        assertNull(AttachmentReader.checkUnsupportedExtensionOrMime("config.json", "application/json"))
    }

    @Test
    fun `inspectRawTextBytes detects null-byte binary files and truncates over 50 KB`() {
        val binary = byteArrayOf(0x4B, 0x03, 0x00, 0x14)
        val binRes = AttachmentReader.inspectRawTextBytes(binary, maxTextBytes = 50 * 1024)
        assertTrue(binRes.isBinary)

        val largeText = "A".repeat(60 * 1024).toByteArray(StandardCharsets.UTF_8)
        val textRes = AttachmentReader.inspectRawTextBytes(largeText, maxTextBytes = 50 * 1024)
        assertFalse(textRes.isBinary)
        assertTrue(textRes.isTruncated)
        assertEquals(50 * 1024, textRes.text.length)
    }

    @Test
    fun `calculateInSampleSize scales oversized dimensions cleanly`() {
        assertEquals(1, AttachmentReader.calculateInSampleSize(800, 600, 1024))
        assertEquals(2, AttachmentReader.calculateInSampleSize(4032, 3024, 1024))
    }

    @Test
    fun `formatPromptWithAttachments wraps text files cleanly and provides default prompt for image-only sends`() {
        val textAtt = ChatAttachment(
            id = "a1",
            name = "notes.txt",
            mimeType = "text/plain",
            sizeBytes = 12,
            type = AttachmentType.TEXT_FILE,
            textContent = "hello world\n"
        )
        val formatted = AgentWorkManager.formatPromptWithAttachments("Check this", listOf(textAtt))
        assertTrue(formatted.contains("<attached_files>"))
        assertTrue(formatted.contains("""<file name="notes.txt" size="12" truncated="false">"""))
        assertTrue(formatted.contains("hello world"))

        val imgOnlyAtt = ChatAttachment(
            id = "img1",
            name = "screen.png",
            mimeType = "image/jpeg",
            sizeBytes = 4200,
            type = AttachmentType.IMAGE,
            localFilePath = "/tmp/screen.jpg"
        )
        assertEquals(
            "Please analyze the attached image(s).",
            AgentWorkManager.formatPromptWithAttachments("", listOf(imgOnlyAtt))
        )
    }
}
