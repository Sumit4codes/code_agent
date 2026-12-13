package com.koda.dev.feature.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.provider.OpenableColumns
import com.koda.dev.core.model.AttachmentType
import com.koda.dev.core.model.ChatAttachment
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decodes a downsampled bitmap (longest edge <= [maxDimensionPx]) for thumbnail
 * chips, instead of materializing the full-resolution image on the heap.
 * Call from a background dispatcher.
 */
internal fun decodeSampledBitmap(file: File, maxDimensionPx: Int = 256): Bitmap? {
    if (!file.exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
    if (maxDim <= 0) return null
    var sampleSize = 1
    while (maxDim / (sampleSize * 2) >= maxDimensionPx) sampleSize *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return BitmapFactory.decodeFile(file.absolutePath, options)
}

sealed class AttachmentReadOutcome {
    data class Added(val attachment: ChatAttachment) : AttachmentReadOutcome()
    data class Rejected(val fileName: String, val reason: String) : AttachmentReadOutcome()
}

interface ChatAttachmentReader {
    suspend fun readUri(uri: Uri, existingAttachments: List<ChatAttachment>): AttachmentReadOutcome
}

/**
 * Resolves user-selected SAF URIs into size-bounded text attachments or normalized
 * (max 1024px) image attachments persisted under internal app storage.
 */
@Singleton
class AttachmentReader @Inject constructor(
    @ApplicationContext private val context: Context
) : ChatAttachmentReader {
    override suspend fun readUri(
        uri: Uri,
        existingAttachments: List<ChatAttachment>
    ): AttachmentReadOutcome = withContext(Dispatchers.IO) {
        if (existingAttachments.size >= MAX_ATTACHMENTS_PER_MESSAGE) {
            return@withContext AttachmentReadOutcome.Rejected(
                fileName = resolveDisplayName(uri),
                reason = "Maximum $MAX_ATTACHMENTS_PER_MESSAGE attachments per message reached."
            )
        }

        val resolver = context.contentResolver
        val fileName = resolveDisplayName(uri)
        val reportedSize = resolveFileSize(uri)
        val rawMime = resolver.getType(uri)?.lowercase()?.trim().orEmpty()

        if (isImageCandidate(fileName, rawMime)) {
            if (reportedSize != null && reportedSize > MAX_SOURCE_IMAGE_BYTES) {
                return@withContext AttachmentReadOutcome.Rejected(
                    fileName = fileName,
                    reason = "Image is too large (${reportedSize / (1024 * 1024)} MB). Max raw image size is 20 MB."
                )
            }
            return@withContext processImageUri(uri, fileName)
        }

        val blockReason = checkUnsupportedExtensionOrMime(fileName, rawMime)
        if (blockReason != null) {
            return@withContext AttachmentReadOutcome.Rejected(fileName, blockReason)
        }

        val currentTextBytes = existingAttachments
            .filter { it.type == AttachmentType.TEXT_FILE }
            .sumOf { it.textContent?.toByteArray(StandardCharsets.UTF_8)?.size ?: 0 }
        val remainingTotalBudget = (MAX_TOTAL_TEXT_BYTES - currentTextBytes).coerceAtLeast(0)
        if (remainingTotalBudget < 256) {
            return@withContext AttachmentReadOutcome.Rejected(
                fileName = fileName,
                reason = "Combined inline text limit (150 KB) reached for this message."
            )
        }

        val readBudget = minOf(MAX_TEXT_FILE_BYTES, remainingTotalBudget)
        val rawBytes = try {
            resolver.openInputStream(uri)?.use { input ->
                readBoundedBytes(input, readBudget + 1)
            }
        } catch (e: Exception) {
            return@withContext AttachmentReadOutcome.Rejected(
                fileName = fileName,
                reason = "Could not read file: ${e.message ?: "Access denied"}"
            )
        } ?: return@withContext AttachmentReadOutcome.Rejected(
            fileName = fileName,
            reason = "Unable to open selected file."
        )

        val inspection = inspectRawTextBytes(rawBytes, readBudget)
        if (inspection.isBinary) {
            return@withContext AttachmentReadOutcome.Rejected(
                fileName = fileName,
                reason = "Binary or non-text files cannot be attached inline. Only UTF-8 text files and images are supported."
            )
        }

        val text = inspection.text
        val actualSize = reportedSize ?: text.toByteArray(StandardCharsets.UTF_8).size.toLong()
        val effectiveMime = rawMime.ifBlank { "text/plain" }

        AttachmentReadOutcome.Added(
            ChatAttachment(
                id = UUID.randomUUID().toString(),
                name = fileName,
                mimeType = effectiveMime,
                sizeBytes = actualSize,
                type = AttachmentType.TEXT_FILE,
                textContent = text,
                isTruncated = inspection.isTruncated
            )
        )
    }

    private fun processImageUri(uri: Uri, fileName: String): AttachmentReadOutcome {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            resolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, bounds)
            }
        } catch (e: Exception) {
            return AttachmentReadOutcome.Rejected(fileName, "Failed to inspect image: ${e.message}")
        }

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return AttachmentReadOutcome.Rejected(fileName, "Corrupted or unsupported image format.")
        }

        val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_IMAGE_DIMENSION_PX)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val sampledBitmap = try {
            resolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, decodeOpts)
            }
        } catch (e: Exception) {
            return AttachmentReadOutcome.Rejected(fileName, "Failed to decode image: ${e.message}")
        } ?: return AttachmentReadOutcome.Rejected(fileName, "Could not decode image.")

        val scaledBitmap = scaleDownIfNeeded(sampledBitmap, MAX_IMAGE_DIMENSION_PX)
        if (scaledBitmap !== sampledBitmap) {
            sampledBitmap.recycle()
        }

        val (encodedBytes, outMime, outExt) = try {
            encodeNormalizedImage(scaledBitmap)
        } finally {
            scaledBitmap.recycle()
        }

        val attachmentId = UUID.randomUUID().toString()
        val dir = File(context.filesDir, "attachments").apply { mkdirs() }
        val outFile = File(dir, "$attachmentId.$outExt")
        outFile.writeBytes(encodedBytes)

        return AttachmentReadOutcome.Added(
            ChatAttachment(
                id = attachmentId,
                name = fileName,
                mimeType = outMime,
                sizeBytes = encodedBytes.size.toLong(),
                type = AttachmentType.IMAGE,
                localFilePath = outFile.absolutePath
            )
        )
    }

    private fun resolveDisplayName(uri: Uri): String {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (_: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "attachment" } ?: "attachment"
    }

    private fun resolveFileSize(uri: Uri): Long? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    data class TextInspectionResult(
        val text: String,
        val isBinary: Boolean,
        val isTruncated: Boolean
    )

    companion object {
        const val MAX_ATTACHMENTS_PER_MESSAGE = 5
        const val MAX_TEXT_FILE_BYTES = 50 * 1024
        const val MAX_TOTAL_TEXT_BYTES = 150 * 1024
        const val MAX_IMAGE_DIMENSION_PX = 1024
        const val JPEG_QUALITY = 85
        const val MAX_PNG_PRESERVE_BYTES = 512 * 1024
        const val MAX_SOURCE_IMAGE_BYTES = 20L * 1024 * 1024

        private val ARCHIVE_EXTENSIONS = setOf(
            "zip", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar", "jar", "war", "ear", "apk", "aab"
        )
        private val BINARY_EXTENSIONS = setOf(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "so", "dll", "exe", "bin",
            "class", "dex", "o", "a", "sqlite", "db", "mp3", "mp4", "mov", "avi", "mkv", "wav",
            "ttf", "otf", "woff", "woff2", "ico"
        )
        private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")
        private val BLOCKED_MIMES = setOf(
            "application/zip",
            "application/x-zip-compressed",
            "application/x-tar",
            "application/gzip",
            "application/x-gzip",
            "application/x-7z-compressed",
            "application/x-rar-compressed",
            "application/vnd.rar",
            "application/java-archive",
            "application/vnd.android.package-archive",
            "application/pdf"
        )

        fun isImageCandidate(fileName: String, mimeType: String): Boolean {
            if (mimeType.startsWith("image/")) return true
            val ext = fileName.substringAfterLast('.', "").lowercase()
            return ext in IMAGE_EXTENSIONS
        }

        fun checkUnsupportedExtensionOrMime(fileName: String, mimeType: String): String? {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            if (ext in ARCHIVE_EXTENSIONS || mimeType in BLOCKED_MIMES && ext != "pdf") {
                return "Compressed archives (.$ext) are not supported as chat attachments yet. Extract files or attach individual text files or images."
            }
            if (ext in BINARY_EXTENSIONS || mimeType == "application/pdf") {
                return "Binary or document files (.$ext) are not supported as inline chat attachments. Attach UTF-8 text/code files or images."
            }
            if (mimeType.startsWith("audio/") || mimeType.startsWith("video/")) {
                return "Audio and video files are not supported as chat attachments."
            }
            return null
        }

        fun calculateInSampleSize(width: Int, height: Int, maxDimension: Int): Int {
            var sample = 1
            val maxSide = maxOf(width, height)
            while (maxSide / (sample * 2) >= maxDimension) {
                sample *= 2
            }
            return sample
        }

        private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimension: Int): Bitmap {
            val maxSide = maxOf(bitmap.width, bitmap.height)
            if (maxSide <= maxDimension) return bitmap
            val scale = maxDimension.toFloat() / maxSide.toFloat()
            val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        }

        private fun encodeNormalizedImage(bitmap: Bitmap): Triple<ByteArray, String, String> {
            if (bitmap.hasAlpha()) {
                val pngOut = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, pngOut)
                val pngBytes = pngOut.toByteArray()
                if (pngBytes.size <= MAX_PNG_PRESERVE_BYTES) {
                    return Triple(pngBytes, "image/png", "png")
                }
                // Flatten transparent alpha onto white canvas before JPEG fallback to avoid black artifacts
                val flattened = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(flattened)
                    canvas.drawColor(Color.WHITE)
                    canvas.drawBitmap(bitmap, 0f, 0f, null)
                    val jpgOut = ByteArrayOutputStream()
                    flattened.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpgOut)
                    return Triple(jpgOut.toByteArray(), "image/jpeg", "jpg")
                } finally {
                    flattened.recycle()
                }
            }

            val jpgOut = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpgOut)
            return Triple(jpgOut.toByteArray(), "image/jpeg", "jpg")
        }

        fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var remaining = maxBytes
            while (remaining > 0) {
                val read = input.read(buf, 0, minOf(buf.size, remaining))
                if (read <= 0) break
                out.write(buf, 0, read)
                remaining -= read
            }
            return out.toByteArray()
        }

        fun inspectRawTextBytes(rawBytes: ByteArray, maxTextBytes: Int = MAX_TEXT_FILE_BYTES): TextInspectionResult {
            val sniffCount = minOf(rawBytes.size, 8192)
            for (i in 0 until sniffCount) {
                if (rawBytes[i].toInt() == 0) {
                    return TextInspectionResult("", isBinary = true, isTruncated = false)
                }
            }
            val truncated = rawBytes.size > maxTextBytes
            val bounded = if (truncated) rawBytes.copyOf(maxTextBytes) else rawBytes
            val text = String(bounded, StandardCharsets.UTF_8)
            return TextInspectionResult(text = text, isBinary = false, isTruncated = truncated)
        }
    }
}
