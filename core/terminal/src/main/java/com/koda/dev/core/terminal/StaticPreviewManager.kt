package com.koda.dev.core.terminal

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Snapshot of the embedded loopback static preview server.
 */
data class StaticPreviewState(
    val projectId: String,
    val rootPath: String,
    val baseUrl: String,
    val entryUrl: String,
    val port: Int,
    val spaFallback: Boolean
)

/**
 * Manages a singleton [LocalStaticDevServer] bound strictly to `127.0.0.1` for instant
 * zero-config preview of static HTML/CSS/JS/built web projects.
 */
@Singleton
class StaticPreviewManager @Inject constructor() {

    private var server: LocalStaticDevServer? = null
    private val _state = MutableStateFlow<StaticPreviewState?>(null)
    val state: StateFlow<StaticPreviewState?> = _state.asStateFlow()

    @Synchronized
    fun start(
        projectId: String,
        rootDir: File,
        entryRelativePath: String? = null,
        spaFallback: Boolean = false
    ): StaticPreviewState {
        val canonicalTarget = rootDir.canonicalFile
        val existing = server
        val port = if (existing != null && existing.isRunning && existing.rootDir.canonicalFile == canonicalTarget) {
            existing.spaFallback = spaFallback
            existing.port
        } else {
            existing?.stop()
            val newServer = LocalStaticDevServer(canonicalTarget, spaFallback = spaFallback)
            val assignedPort = newServer.start()
            server = newServer
            assignedPort
        }

        val baseUrl = "http://127.0.0.1:$port"
        val entryUrl = buildEntryUrl(baseUrl, entryRelativePath)
        val previewState = StaticPreviewState(
            projectId = projectId,
            rootPath = canonicalTarget.absolutePath,
            baseUrl = baseUrl,
            entryUrl = entryUrl,
            port = port,
            spaFallback = spaFallback
        )
        _state.value = previewState
        return previewState
    }

    @Synchronized
    fun setSpaFallback(enabled: Boolean) {
        server?.spaFallback = enabled
        _state.value = _state.value?.copy(spaFallback = enabled)
    }

    @Synchronized
    fun stop() {
        server?.stop()
        server = null
        _state.value = null
    }

    private fun buildEntryUrl(baseUrl: String, relativePath: String?): String {
        val clean = relativePath?.trim()?.removePrefix("./")?.removePrefix("/") ?: ""
        if (clean.isEmpty()) return "$baseUrl/"
        val encoded = clean.split('/').joinToString("/") { segment ->
            URLEncoder.encode(segment, StandardCharsets.UTF_8.name()).replace("+", "%20")
        }
        return "$baseUrl/$encoded"
    }
}
