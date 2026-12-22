package com.koda.dev.core.agent

import android.content.Context
import com.koda.dev.core.model.AttachmentType
import com.koda.dev.core.model.ChatAttachment
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Base64
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists agent-produced images (browser screenshots, `show_image` tool outputs) into internal
 * app storage so they can be displayed inline in chat and reloaded across app restarts.
 */
interface AgentImageStore {
    suspend fun saveBase64Image(
        base64Data: String,
        mimeType: String,
        name: String,
        caption: String? = null
    ): ChatAttachment?
}

@Singleton
class FileAgentImageStore @Inject constructor(
    @ApplicationContext private val context: Context
) : AgentImageStore {

    override suspend fun saveBase64Image(
        base64Data: String,
        mimeType: String,
        name: String,
        caption: String?
    ): ChatAttachment? = withContext(Dispatchers.IO) {
        val ext = ALLOWED_MIME_EXTENSIONS[mimeType.lowercase().trim()] ?: return@withContext null
        if (base64Data.isBlank()) return@withContext null
        val bytes = runCatching { Base64.getDecoder().decode(base64Data) }.getOrNull() ?: return@withContext null
        if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return@withContext null

        runCatching {
            val id = UUID.randomUUID().toString()
            val dir = File(context.filesDir, "attachments").apply { mkdirs() }
            val outFile = File(dir, "$id.$ext")
            outFile.writeBytes(bytes)
            ChatAttachment(
                id = id,
                name = name.ifBlank { "image.$ext" },
                mimeType = mimeType.lowercase().trim(),
                sizeBytes = bytes.size.toLong(),
                type = AttachmentType.IMAGE,
                textContent = caption?.trim()?.takeIf { it.isNotEmpty() },
                localFilePath = outFile.absolutePath
            )
        }.getOrNull()
    }

    companion object {
        const val MAX_IMAGE_BYTES = 10 * 1024 * 1024 // 10 MB

        val ALLOWED_MIME_EXTENSIONS = mapOf(
            "image/jpeg" to "jpg",
            "image/jpg" to "jpg",
            "image/png" to "png",
            "image/webp" to "webp",
            "image/gif" to "gif"
        )
    }
}

class NoOpAgentImageStore : AgentImageStore {
    override suspend fun saveBase64Image(
        base64Data: String,
        mimeType: String,
        name: String,
        caption: String?
    ): ChatAttachment? = null
}
