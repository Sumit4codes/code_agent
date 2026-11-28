package com.koda.dev.core.terminal

import java.net.URI

/**
 * Extracts and normalizes local dev-server URLs from terminal/process stdout and stderr lines.
 */
object DevServerUrlDetector {
    private val ANSI_ESCAPE_REGEX = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]""")
    private val LOOPBACK_URL_REGEX = Regex(
        """(https?)://(localhost|127\.0\.0\.1|0\.0\.0\.0|\[::]):(\d{1,5})(/[^\s"'<>)\]]*)?""",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_PUNCTUATION = charArrayOf('.', ',', ';', ':', '!', '?')

    private val PYTHON_HTTP_SERVER_REGEX = Regex(
        """\bpython(?:\d(?:\.\d+)?)?\b[^;&|\n]*?-m\s+http\.server(?:\s+(?:--bind|-b)\s+\S+)*(?:\s+(\d{2,5}))?""",
        RegexOption.IGNORE_CASE
    )
    private val FLAG_PORT_SERVER_REGEX = Regex(
        """\b(?:uvicorn|flask|vite|http-server|live-server|serve)\b[^;&|\n]*?(?:--port|-p)(?:=|\s+)(\d{2,5})""",
        RegexOption.IGNORE_CASE
    )
    private val PHP_SERVER_REGEX = Regex(
        """\bphp\s+-S\s+(?:localhost|127\.0\.0\.1|0\.0\.0\.0):(\d{2,5})""",
        RegexOption.IGNORE_CASE
    )

    fun stripAnsi(line: String): String = ANSI_ESCAPE_REGEX.replace(line, "")

    /**
     * Infers expected local preview URLs directly from known dev-server CLI commands (e.g.
     * `python3 -m http.server 8001`), so servers remain discoverable even if stdout is buffered.
     */
    fun extractUrlsFromCommand(command: String): List<String> {
        if (command.isBlank()) return emptyList()
        val urls = mutableListOf<String>()
        PYTHON_HTTP_SERVER_REGEX.findAll(command).forEach { match ->
            val port = match.groupValues[1].toIntOrNull() ?: 8000
            if (port in 1..65535) {
                val url = "http://127.0.0.1:$port/"
                if (url !in urls) urls.add(url)
            }
        }
        FLAG_PORT_SERVER_REGEX.findAll(command).forEach { match ->
            val port = match.groupValues[1].toIntOrNull()
            if (port != null && port in 1..65535) {
                val url = "http://127.0.0.1:$port/"
                if (url !in urls) urls.add(url)
            }
        }
        PHP_SERVER_REGEX.findAll(command).forEach { match ->
            val port = match.groupValues[1].toIntOrNull()
            if (port != null && port in 1..65535) {
                val url = "http://127.0.0.1:$port/"
                if (url !in urls) urls.add(url)
            }
        }
        return urls
    }

    /**
     * Normalizes a user/markdown loopback URL input (adding `http://` when omitted and
     * rewriting `0.0.0.0` / `[::]` to `127.0.0.1`). Returns null if not a loopback HTTP(S) URL.
     */
    fun normalizeLoopbackUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val withScheme = if (trimmed.contains("://")) trimmed else "http://$trimmed"
        return try {
            val uri = URI(withScheme)
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val rawHost = uri.host?.lowercase() ?: return null
            val host = when (rawHost) {
                "0.0.0.0", "[::]", "::" -> "127.0.0.1"
                else -> rawHost
            }
            val normalized = run {
                val portPart = if (uri.port > 0) ":${uri.port}" else ""
                val pathPart = uri.rawPath.orEmpty().ifEmpty { "/" }
                val queryPart = uri.rawQuery?.let { "?$it" }.orEmpty()
                "$scheme://$host$portPart$pathPart$queryPart"
            }
            if (isLoopbackHttpUrl(normalized)) normalized else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Scans a single line of process output and returns normalized loopback URLs (with `0.0.0.0`
     * and `[::]` rewritten to `127.0.0.1` so Android WebView can reach them directly).
     */
    fun extractUrls(line: String): List<String> {
        if (line.isBlank()) return emptyList()
        val clean = stripAnsi(line)
        val matches = LOOPBACK_URL_REGEX.findAll(clean)
        val results = mutableListOf<String>()
        for (match in matches) {
            val scheme = match.groupValues[1].lowercase()
            val rawHost = match.groupValues[2].lowercase()
            val portStr = match.groupValues[3]
            val port = portStr.toIntOrNull() ?: continue
            if (port !in 1..65535) continue

            val host = when (rawHost) {
                "0.0.0.0", "[::]" -> "127.0.0.1"
                else -> rawHost
            }
            val rawPath = match.groupValues[4].trimEnd(*TRAILING_PUNCTUATION)
            val path = if (rawPath.isEmpty()) "/" else rawPath
            val normalized = "$scheme://$host:$port$path"
            if (normalized !in results) {
                results.add(normalized)
            }
        }
        return results
    }

    /**
     * Returns true only if [rawUrl] is an HTTP or HTTPS URL targeting local loopback (`localhost`,
     * `127.0.0.1`, or `[::1]`). Used by in-app WebView navigation checks.
     */
    fun isLoopbackHttpUrl(rawUrl: String): Boolean {
        return try {
            val uri = URI(rawUrl.trim())
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val host = uri.host?.lowercase() ?: return false
            host == "localhost" || host == "127.0.0.1" || host == "[::1]" || host == "::1"
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Extracts `:port` display badge text (e.g. `:5173`) from a normalized loopback URL.
     */
    fun formatPortLabel(rawUrl: String): String {
        return try {
            val uri = URI(rawUrl)
            if (uri.port > 0) ":${uri.port}" else uri.host ?: rawUrl
        } catch (_: Exception) {
            rawUrl
        }
    }
}
