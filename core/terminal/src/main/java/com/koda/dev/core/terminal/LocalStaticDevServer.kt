package com.koda.dev.core.terminal

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Embedded pure-Kotlin HTTP/1.1 static preview server bound strictly to `127.0.0.1`.
 * Enforces canonical root-directory containment and blocks sensitive dotfiles (.git, .env, etc.)
 * while permitting built output directories like `dist/` and `build/`.
 *
 * Security notes:
 * - Requests must carry a loopback `Host` header (127.0.0.1, localhost, or [::1], port
 *   ignored); anything else is rejected with 400. This specifically kills the DNS-rebinding
 *   vector: a rebinding attacker controls DNS but not the `Host` header their browser sends,
 *   so their requests arrive as `Host: attacker.example` and never match.
 * - No authentication token is added: on Android, loopback is shared across apps on the
 *   device, so co-resident-app access to a running preview remains possible BY DESIGN
 *   (an auth token would break the agent's detected-URL preview flow, which opens
 *   `http://127.0.0.1:<port>/...` from outside this process). The static content served is
 *   the user's own project preview, and the Host check removes the cross-site vector.
 */
class LocalStaticDevServer(
    val rootDir: File,
    @Volatile var spaFallback: Boolean = false
) {
    private val canonicalRoot: File = rootDir.canonicalFile
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    val port: Int
        get() = serverSocket?.localPort ?: -1

    val baseUrl: String
        get() = "http://127.0.0.1:$port"

    val isRunning: Boolean
        get() = running.get() && serverSocket?.isClosed == false

    @Synchronized
    fun start(): Int {
        if (isRunning) return port
        val socket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        running.set(true)
        val pool = Executors.newFixedThreadPool(4) { runnable ->
            Thread(runnable, "KodaStaticPreview-Worker").apply { isDaemon = true }
        }
        workerPool = pool

        acceptThread = Thread({
            while (running.get() && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    pool.execute { handleClient(client) }
                } catch (_: Exception) {
                    if (!running.get()) break
                }
            }
        }, "KodaStaticPreview-Accept").apply {
            isDaemon = true
            start()
        }
        return socket.localPort
    }

    @Synchronized
    fun stop() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        } finally {
            serverSocket = null
        }
        workerPool?.shutdownNow()
        workerPool = null
        acceptThread = null
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 5_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
            val out = BufferedOutputStream(socket.getOutputStream())

            val requestLine = reader.readLine() ?: return
            // Drain remaining request headers cleanly before replying, capturing Host
            // for the loopback check below.
            var hostHeader: String? = null
            while (true) {
                val headerLine = reader.readLine() ?: break
                if (headerLine.isEmpty()) break
                if (hostHeader == null && headerLine.startsWith("Host:", ignoreCase = true)) {
                    hostHeader = headerLine.substringAfter(':').trim()
                }
            }

            // Loopback Host validation: reject DNS-rebinding / cross-site requests whose
            // Host header names a non-loopback host (see class KDoc). Missing Host is
            // also rejected — every browser we care about sends one for HTTP/1.1.
            if (!isAllowedHost(hostHeader)) {
                writeTextResponse(out, 400, "Bad Request", "Host header must be 127.0.0.1, localhost or [::1]")
                return
            }

            val parts = requestLine.trim().split(' ')
            if (parts.size < 2) {
                writeTextResponse(out, 400, "Bad Request", "Invalid HTTP request line")
                return
            }

            val method = parts[0].uppercase()
            if (method != "GET" && method != "HEAD") {
                writeTextResponse(out, 405, "Method Not Allowed", "Only GET and HEAD are supported")
                return
            }

            val headOnly = method == "HEAD"
            val rawTarget = parts[1].substringBefore('#').substringBefore('?')
            val resolution = resolveSafeFile(rawTarget)
            when (resolution) {
                is FileResolution.Forbidden -> writeTextResponse(out, 403, "Forbidden", resolution.reason)
                is FileResolution.NotFound -> writeTextResponse(out, 404, "Not Found", "Not found: $rawTarget")
                is FileResolution.Ok -> writeFileResponse(out, resolution.file, headOnly)
            }
        }
    }

    private sealed class FileResolution {
        data class Ok(val file: File) : FileResolution()
        data class Forbidden(val reason: String) : FileResolution()
        data object NotFound : FileResolution()
    }

    /**
     * Validates the Host header: it must be present and its hostname (port ignored,
     * IPv6 literals bracketed) must be a loopback name. Hostnames are case-insensitive,
     * so the value is normalized before comparison.
     */
    private fun isAllowedHost(hostHeader: String?): Boolean {
        if (hostHeader.isNullOrBlank()) return false
        val normalized = hostHeader.trim().lowercase()
        val hostname = when {
            normalized.startsWith("[") -> normalized.substringBefore(']').removePrefix("[")
            normalized.contains(':') -> normalized.substringBeforeLast(':')
            else -> normalized
        }
        return hostname in LOOPBACK_HOSTS
    }

    private fun resolveSafeFile(rawPath: String): FileResolution {
        if (rawPath.contains('\u0000') || rawPath.contains('\\')) {
            return FileResolution.Forbidden("Invalid path")
        }
        if (rawPath.contains("%2e", ignoreCase = true) || rawPath.contains("%2f", ignoreCase = true)) {
            return FileResolution.Forbidden("Encoded traversal rejected")
        }

        val decoded = try {
            URLDecoder.decode(rawPath, StandardCharsets.UTF_8.name())
        } catch (_: Exception) {
            return FileResolution.Forbidden("Malformed URL path")
        }

        if (decoded.contains('\u0000') || decoded.contains('\\')) {
            return FileResolution.Forbidden("Invalid decoded path")
        }

        val normalizedRel = decoded.removePrefix("/").trimEnd('/')
        val segments = if (normalizedRel.isEmpty()) emptyList() else normalizedRel.split('/')
        for (segment in segments) {
            if (segment.isEmpty() || segment == "." || segment == "..") {
                return FileResolution.Forbidden("Traversal segment rejected")
            }
            if (isSensitiveSegment(segment)) {
                return FileResolution.Forbidden("Access to sensitive path denied")
            }
        }

        val candidate = if (normalizedRel.isEmpty()) canonicalRoot else File(canonicalRoot, normalizedRel)
        val canonicalCandidate = try {
            candidate.canonicalFile
        } catch (_: Exception) {
            return FileResolution.Forbidden("Path resolution failed")
        }

        val rootPath = canonicalRoot.path
        val candidatePath = canonicalCandidate.path
        val isInsideRoot = candidatePath == rootPath || candidatePath.startsWith(rootPath + File.separator)
        if (!isInsideRoot) {
            return FileResolution.Forbidden("Outside workspace root")
        }

        val resolvedFile = if (canonicalCandidate.isDirectory) {
            File(canonicalCandidate, "index.html")
        } else {
            canonicalCandidate
        }

        val finalCanonical = try {
            resolvedFile.canonicalFile
        } catch (_: Exception) {
            return FileResolution.Forbidden("File resolution failed")
        }
        if (finalCanonical.path != rootPath && !finalCanonical.path.startsWith(rootPath + File.separator)) {
            return FileResolution.Forbidden("Symlink target outside workspace root")
        }

        if (finalCanonical.isFile && finalCanonical.canRead()) {
            return FileResolution.Ok(finalCanonical)
        }

        if (spaFallback && !looksLikeStaticAsset(normalizedRel)) {
            val fallbackIndex = File(canonicalRoot, "index.html")
            if (fallbackIndex.isFile && fallbackIndex.canRead()) {
                return FileResolution.Ok(fallbackIndex)
            }
        }

        return FileResolution.NotFound
    }

    private fun writeFileResponse(out: BufferedOutputStream, file: File, headOnly: Boolean) {
        val length = file.length()
        val mime = mimeTypeFor(file.name)
        val headers = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: ").append(mime).append("\r\n")
            append("Content-Length: ").append(length).append("\r\n")
            append("Cache-Control: no-store, no-cache, must-revalidate\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(StandardCharsets.US_ASCII))
        if (!headOnly) {
            BufferedInputStream(FileInputStream(file)).use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                }
            }
        }
        out.flush()
    }

    private fun writeTextResponse(out: BufferedOutputStream, status: Int, reason: String, bodyText: String) {
        val safeReason = escapeHtml(reason)
        val safeBody = escapeHtml(bodyText)
        val html = "<!doctype html><html><body><h3>$status $safeReason</h3><p>$safeBody</p></body></html>"
        val bodyBytes = html.toByteArray(StandardCharsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(StandardCharsets.US_ASCII))
        out.write(bodyBytes)
        out.flush()
    }

    companion object {
        /** Hostnames accepted in the Host header (brackets stripped; port ignored). */
        private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")

        private val SENSITIVE_EXACT = setOf(
            ".git", ".git-credentials", ".ssh", ".gradle", ".idea", ".ds_store", "thumbs.db",
            "local.properties", "release.keystore", ".koda-cacerts.crt", ".npmrc", ".pypirc", ".netrc"
        )

        private fun escapeHtml(text: String): String = buildString(text.length) {
            for (ch in text) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(ch)
                }
            }
        }

        private fun isSensitiveSegment(segment: String): Boolean {
            val lower = segment.lowercase()
            return lower in SENSITIVE_EXACT || lower == ".env" || lower.startsWith(".env.")
        }

        private fun looksLikeStaticAsset(path: String): Boolean {
            val last = path.substringAfterLast('/')
            val ext = last.substringAfterLast('.', "").lowercase()
            return ext.isNotEmpty() && ext != "html" && ext != "htm"
        }

        fun mimeTypeFor(fileName: String): String {
            return when (fileName.substringAfterLast('.', "").lowercase()) {
                "html", "htm" -> "text/html; charset=utf-8"
                "css" -> "text/css; charset=utf-8"
                "js", "mjs", "cjs" -> "application/javascript; charset=utf-8"
                "json", "map" -> "application/json; charset=utf-8"
                "svg" -> "image/svg+xml"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "ico" -> "image/x-icon"
                "woff2" -> "font/woff2"
                "woff" -> "font/woff"
                "ttf" -> "font/ttf"
                "wasm" -> "application/wasm"
                "txt", "md", "xml" -> "text/plain; charset=utf-8"
                else -> "application/octet-stream"
            }
        }
    }
}
