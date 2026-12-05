package com.koda.dev.core.terminal.browser

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException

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

    internal var dnsResolver: (String) -> Array<InetAddress> = { host ->
        InetAddress.getAllByName(host)
    }

    fun validateNavigationUrl(rawUrl: String, mode: BrowserSandboxMode): UrlCheckResult {
        return validateNavigationUrlInternal(rawUrl, mode, resolveDns = false)
    }

    fun validateNavigationUrlWithDns(rawUrl: String, mode: BrowserSandboxMode): UrlCheckResult {
        return validateNavigationUrlInternal(rawUrl, mode, resolveDns = true)
    }

    private fun validateNavigationUrlInternal(
        rawUrl: String,
        mode: BrowserSandboxMode,
        resolveDns: Boolean
    ): UrlCheckResult {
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

        if (resolveDns && !isLoopback && resolvesToPrivateOrMetadata(normalizedHost)) {
            return UrlCheckResult.Blocked(
                "Blocked host '$cleanHost' resolving to private LAN, loopback, or metadata IP."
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

    fun isSubresourceAllowed(
        rawUrl: String,
        mode: BrowserSandboxMode,
        currentPageUrl: String? = null,
        resolveDns: Boolean = false
    ): Boolean {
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
        val isLoopback = isLoopbackHost(host)
        if (isLoopback) {
            // Prevent external internet pages from probing or attacking loopback dev servers.
            if (!currentPageUrl.isNullOrBlank()) {
                val pageHost = runCatching { URI(currentPageUrl).host?.lowercase()?.removeSurrounding("[", "]") }.getOrNull()
                if (pageHost != null && !isLoopbackHost(pageHost)) {
                    return false
                }
            }
            return true
        }
        if (mode == BrowserSandboxMode.LOOPBACK_ONLY) return false
        if (scheme == "http") return false
        if (isPrivateOrMetadataAddress(host)) return false
        if (resolveDns && resolvesToPrivateOrMetadata(host)) return false
        return true
    }

    fun isLoopbackHost(host: String): Boolean {
        val clean = host.lowercase().removeSurrounding("[", "]").trimEnd('.')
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
        val clean = host.lowercase().removeSurrounding("[", "]").trimEnd('.')
        if (isLoopbackHost(clean)) return false
        if (clean == "metadata.google.internal" || clean.endsWith(".local") || clean.endsWith(".internal")) {
            return true
        }

        // Handle standard and alternative IPv4 notations (decimal integer, hex, octal, shortened)
        parseFlexibleIpv4ToBytes(clean)?.let { bytes ->
            return isBlockedIpv4Bytes(bytes)
        }

        // IPv6 literals (including IPv4-mapped ::ffff:a.b.c.d / ::ffff:a9fe:a9fe)
        if (clean.contains(':')) {
            return try {
                val addr = InetAddress.getByName(clean)
                isBlockedInetAddress(addr)
            } catch (_: Exception) {
                true
            }
        }
        return false
    }

    private fun resolvesToPrivateOrMetadata(host: String): Boolean {
        val clean = host.lowercase().removeSurrounding("[", "]")
        if (isLoopbackHost(clean)) return false
        val addresses = try {
            dnsResolver(clean)
        } catch (_: UnknownHostException) {
            return false
        } catch (_: Exception) {
            return true
        }
        return addresses.any { isBlockedInetAddress(it) }
    }

    private fun isBlockedInetAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        val bytes = addr.address
        if (addr is Inet4Address && bytes.size == 4) {
            return isBlockedIpv4Bytes(bytes)
        }
        if (addr is Inet6Address && bytes.size == 16) {
            val first = bytes[0].toInt() and 0xFF
            if ((first and 0xFE) == 0xFC) return true // IPv6 ULA fc00::/7
        }
        return false
    }

    private fun isBlockedIpv4Bytes(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return true
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        if (a == 0) return true
        if (a == 10) return true
        if (a == 127) return true
        if (a == 169 && b == 254) return true
        if (a == 172 && b in 16..31) return true
        if (a == 192 && b == 168) return true
        if (a == 100 && b in 64..127) return true
        if (a >= 224) return true
        return false
    }

    private fun parseFlexibleIpv4ToBytes(host: String): ByteArray? {
        if (host.isEmpty()) return null
        val parts = host.split('.')
        if (parts.size > 4 || parts.any { it.isEmpty() }) return null
        val nums = LongArray(parts.size)
        for (i in parts.indices) {
            val v = parseIpv4Part(parts[i]) ?: return null
            nums[i] = v
        }
        val maxLast = (1L shl (8 * (5 - parts.size))) - 1L
        for (i in 0 until parts.size - 1) {
            if (nums[i] !in 0L..255L) return null
        }
        if (nums.last() !in 0L..maxLast) return null

        var ip32 = 0L
        for (i in 0 until parts.size - 1) {
            ip32 = ip32 or (nums[i] shl (8 * (3 - i)))
        }
        ip32 = ip32 or nums.last()
        return byteArrayOf(
            ((ip32 ushr 24) and 0xFF).toByte(),
            ((ip32 ushr 16) and 0xFF).toByte(),
            ((ip32 ushr 8) and 0xFF).toByte(),
            (ip32 and 0xFF).toByte()
        )
    }

    private fun parseIpv4Part(part: String): Long? {
        if (part.startsWith("0x")) {
            val hex = part.substring(2)
            if (hex.isEmpty() || !hex.all { it in '0'..'9' || it in 'a'..'f' }) return null
            return hex.toLongOrNull(16)
        }
        if (part.length > 1 && part.startsWith("0")) {
            if (!part.all { it in '0'..'7' }) return null
            return part.toLongOrNull(8)
        }
        if (!part.all { it in '0'..'9' }) return null
        return part.toLongOrNull(10)
    }
}
