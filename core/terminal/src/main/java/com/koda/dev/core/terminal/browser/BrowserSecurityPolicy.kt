package com.koda.dev.core.terminal.browser

import java.net.InetAddress
import java.net.URI

/**
 * Enforces URL scheme, loopback, and private-LAN/metadata SSRF boundaries for the sandboxed
 * in-app WebView browser.
 */
object BrowserSecurityPolicy {

    sealed class UrlCheckResult {
        data class Allowed(val normalizedUrl: String) : UrlCheckResult()
        data class Blocked(val reason: String) : UrlCheckResult()
    }

    private val BLOCKED_SCHEMES = setOf(
        "file", "content", "javascript", "vbscript", "intent", "market", "tel", "mailto", "sms"
    )

    fun validateNavigationUrl(rawUrl: String, mode: BrowserSandboxMode): UrlCheckResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return UrlCheckResult.Blocked("URL cannot be empty.")
        }

        val lowerTrimmed = trimmed.lowercase()
        val explicitScheme = trimmed.substringBefore("://", "").takeIf { trimmed.contains("://") }?.lowercase()
        val colonPrefix = if (!trimmed.contains("://") && trimmed.contains(':')) {
            val prefix = trimmed.substringBefore(':').lowercase()
            if (prefix in BLOCKED_SCHEMES || prefix == "data" || prefix == "about") prefix else null
        } else null

        val preScheme = explicitScheme ?: colonPrefix
        if (preScheme != null && preScheme in BLOCKED_SCHEMES) {
            return UrlCheckResult.Blocked("Blocked unsafe URL scheme '$preScheme://' in sandboxed browser.")
        }
        if (preScheme == "data") {
            return UrlCheckResult.Blocked("Top-level data: URLs are blocked in sandboxed browser.")
        }
        if (lowerTrimmed == "about:blank") {
            return UrlCheckResult.Blocked("Direct navigation to about:blank is ignored.")
        }

        val withScheme = when {
            trimmed.contains("://") -> trimmed
            looksLikeLoopbackInput(trimmed) -> "http://$trimmed"
            else -> "https://$trimmed"
        }

        val uri = try {
            URI(withScheme)
        } catch (_: Exception) {
            return UrlCheckResult.Blocked("Malformed URL: $trimmed")
        }

        val scheme = uri.scheme?.lowercase() ?: return UrlCheckResult.Blocked("Missing URL scheme.")
        if (scheme != "http" && scheme != "https") {
            return UrlCheckResult.Blocked("Only http/https URLs are permitted (got '$scheme').")
        }

        val rawHost = uri.host?.lowercase()?.trim()
            ?: return UrlCheckResult.Blocked("URL is missing a host: $trimmed")
        val cleanHost = rawHost.removeSurrounding("[", "]")

        val isZeroWildcard = cleanHost == "0.0.0.0" || cleanHost == "::"
        val normalizedHost = if (isZeroWildcard) "127.0.0.1" else cleanHost
        val isLoopback = isLoopbackHost(normalizedHost)

        if (!isLoopback && isPrivateOrMetadataAddress(normalizedHost)) {
            return UrlCheckResult.Blocked(
                "Blocked private LAN or metadata host '$cleanHost' by sandbox SSRF policy."
            )
        }

        if (mode == BrowserSandboxMode.LOOPBACK_ONLY && !isLoopback) {
            return UrlCheckResult.Blocked(
                "Sandbox is locked to Localhost Only mode. Switch to Internet + Localhost to open '$cleanHost'."
            )
        }

        if (!isLoopback && scheme == "http") {
            return UrlCheckResult.Blocked(
                "External cleartext http:// is blocked by Android network security policy. Use https:// for external sites (http:// is allowed on localhost/127.0.0.1)."
            )
        }

        val formattedHost = if (normalizedHost.contains(":") && !normalizedHost.startsWith("[")) {
            "[$normalizedHost]"
        } else {
            normalizedHost
        }
        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        val pathPart = uri.rawPath.orEmpty().ifEmpty { "/" }
        val queryPart = uri.rawQuery?.let { "?$it" }.orEmpty()
        val fragmentPart = uri.rawFragment?.let { "#$it" }.orEmpty()
        return UrlCheckResult.Allowed("$scheme://$formattedHost$portPart$pathPart$queryPart$fragmentPart")
    }

    fun isSubresourceAllowed(rawUrl: String, mode: BrowserSandboxMode): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase()
        if (lower.startsWith("data:") || lower.startsWith("blob:") || lower == "about:blank") {
            return true
        }
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase()?.removeSurrounding("[", "]") ?: return false
        if (isLoopbackHost(host)) return true
        if (isPrivateOrMetadataAddress(host)) return false
        if (mode == BrowserSandboxMode.LOOPBACK_ONLY) return false
        return true
    }

    fun isLoopbackHost(host: String): Boolean {
        val clean = host.lowercase().removeSurrounding("[", "]")
        return clean == "localhost" || clean == "127.0.0.1" || clean == "::1" || clean.endsWith(".localhost")
    }

    private fun looksLikeLoopbackInput(raw: String): Boolean {
        val hostPart = raw.substringBefore('/').substringBefore('?').lowercase()
        return hostPart.startsWith("localhost") ||
            hostPart.startsWith("127.0.0.1") ||
            hostPart.startsWith("0.0.0.0") ||
            hostPart.startsWith("[::1]") ||
            hostPart.startsWith("[::]")
    }

    fun isPrivateOrMetadataAddress(host: String): Boolean {
        val clean = host.lowercase().removeSurrounding("[", "]")
        if (isLoopbackHost(clean)) return false
        if (clean == "metadata.google.internal" || clean.endsWith(".local") || clean.endsWith(".internal")) {
            return true
        }

        // Fast numeric IPv4 check before InetAddress lookup (works cleanly offline too)
        val ipv4Parts = clean.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { it.toIntOrNull() in 0..255 }) {
            val a = ipv4Parts[0].toInt()
            val b = ipv4Parts[1].toInt()
            if (a == 0) return true
            if (a == 10) return true
            if (a == 127) return false
            if (a == 169 && b == 254) return true
            if (a == 172 && b in 16..31) return true
            if (a == 192 && b == 168) return true
            if (a == 100 && b in 64..127) return true
            if (a >= 224) return true
            return false
        }

        // IPv6 ULA (fc00::/7) and link-local (fe80::/10)
        if (clean.contains(':')) {
            return try {
                val addr = InetAddress.getByName(clean)
                addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isMulticastAddress || addr.isAnyLocalAddress
            } catch (_: Exception) {
                true
            }
        }
        return false
    }
}
