package com.koda.dev.core.data.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

interface WebPageFetcher {
    suspend fun fetch(url: String, startLine: Int? = null, endLine: Int? = null): Result<String>
}

class DefaultWebPageFetcher(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val enforceSsrfDns: Boolean = true
) : WebPageFetcher {

    override suspend fun fetch(url: String, startLine: Int?, endLine: Int?): Result<String> = withContext(Dispatchers.IO) {
        val trimmedUrl = url.trim()

        // 1. Validate URL protocol and parse with OkHttp's HttpUrl so validation and request share one parser.
        if (!trimmedUrl.startsWith("http://", ignoreCase = true) && !trimmedUrl.startsWith("https://", ignoreCase = true)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid URL protocol. Only HTTP and HTTPS are supported: $url"))
        }
        val parsedUrl = trimmedUrl.toHttpUrlOrNull()
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid URL: $url"))

        // 2. SSRF Protection: Check host
        val ssrfError = WebSsrfGuard.validateSsrfSafety(parsedUrl)
        if (ssrfError != null) {
            return@withContext Result.failure(SecurityException(ssrfError))
        }

        // 3. HTTP Request
        val request = Request.Builder()
            .url(parsedUrl)
            .header("User-Agent", DefaultWebSearchClient.USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,text/plain,text/markdown;q=0.8,*/*;q=0.5")
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()

        try {
            val clientBuilder = httpClient.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
            if (enforceSsrfDns) {
                clientBuilder.dns(WebSsrfGuard.validatingDns(httpClient.dns))
            }
            val client = clientBuilder.build()

            WebSsrfGuard.executeWithValidatedRedirects(client, request).use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("HTTP request failed with status ${response.code}: ${response.message.ifBlank { "Error" }}"))
                }

                val body = response.body
                    ?: return@withContext Result.failure(Exception("Response body was empty"))

                // Limit download to MAX_DOWNLOAD_BYTES (5 MB)
                val contentType = response.header("Content-Type")?.lowercase() ?: ""
                val source = body.source()
                source.request(MAX_DOWNLOAD_BYTES.toLong())
                val buffer = source.buffer
                val bytesToRead = minOf(buffer.size, MAX_DOWNLOAD_BYTES.toLong())
                val rawContent = buffer.clone().readString(bytesToRead, Charsets.UTF_8)

                val markdownContent = if (contentType.contains("text/markdown") ||
                    contentType.contains("text/plain") ||
                    contentType.contains("application/json")) {
                    rawContent
                } else {
                    htmlToMarkdown(rawContent, trimmedUrl)
                }

                // 4. Line pagination and truncation (similar to read_file)
                val allLines = markdownContent.lines()
                val totalLines = allLines.size
                val effectiveStart = (startLine ?: 1).coerceAtLeast(1)

                if (effectiveStart > totalLines && totalLines > 0) {
                    return@withContext Result.success(
                        "[URL: $trimmedUrl]\n(0 lines shown of $totalLines total)\n[start_line $effectiveStart is beyond end of page ($totalLines lines total).]"
                    )
                }

                val maxAllowedEnd = effectiveStart + MAX_LINES_PER_READ - 1
                val targetEnd = endLine ?: if (startLine != null) totalLines else minOf(totalLines, MAX_LINES_PER_READ)

                var lineTruncated = false
                val effectiveEnd = if (targetEnd > maxAllowedEnd) {
                    lineTruncated = true
                    maxAllowedEnd.coerceAtMost(totalLines)
                } else {
                    targetEnd.coerceAtMost(totalLines)
                }

                if (endLine == null && startLine == null && totalLines > MAX_LINES_PER_READ) {
                    lineTruncated = true
                }

                val startIndex = (effectiveStart - 1).coerceIn(0, totalLines)
                val endIndex = effectiveEnd.coerceIn(startIndex, totalLines)
                val slicedLines = allLines.subList(startIndex, endIndex)
                val linesText = slicedLines.joinToString("\n")

                // 5. Byte limit: 45 KB
                var byteTruncated = false
                var outputText = linesText
                val utf8Bytes = linesText.toByteArray(Charsets.UTF_8)
                if (utf8Bytes.size > MAX_BYTES_PER_READ) {
                    byteTruncated = true
                    val truncatedString = String(utf8Bytes, 0, MAX_BYTES_PER_READ, Charsets.UTF_8)
                    val lastNewline = truncatedString.lastIndexOf('\n')
                    outputText = if (lastNewline > MAX_BYTES_PER_READ / 2) {
                        truncatedString.substring(0, lastNewline)
                    } else {
                        truncatedString
                    }
                }

                val displayedLineCount = outputText.lines().size
                val notice = buildString {
                    if (byteTruncated) {
                        append("\n\n[Content truncated at 45 KB limit. Showing lines $effectiveStart to ${effectiveStart + displayedLineCount - 1} of $totalLines total lines. Specify 'start_line' and 'end_line' to view subsequent lines.]")
                    } else if (lineTruncated) {
                        val nextStart = effectiveEnd + 1
                        append("\n\n[Showing lines $effectiveStart to $effectiveEnd of $totalLines total lines (capped at $MAX_LINES_PER_READ lines per read). Specify 'start_line=$nextStart' to view remaining lines.]")
                    } else if (effectiveStart > 1 || effectiveEnd < totalLines) {
                        val nextStart = effectiveEnd + 1
                        val moreHint = if (nextStart <= totalLines) " Specify 'start_line=$nextStart' to view remaining lines." else ""
                        append("\n\n[Showing lines $effectiveStart to $effectiveEnd of $totalLines total lines.$moreHint]")
                    }
                }

                Result.success(outputText + notice)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun htmlToMarkdown(html: String, baseUrl: String): String {
        val doc = Jsoup.parse(html, baseUrl)

        val pageTitle = doc.title().trim().ifBlank {
            doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim() ?: "Web Page"
        }
        val metaDesc = doc.selectFirst("meta[name=description]")?.attr("content")?.trim()
            ?: doc.selectFirst("meta[property=og:description]")?.attr("content")?.trim() ?: ""

        // Strip non-content / noise elements
        doc.select("script, style, noscript, svg, form, iframe, nav, footer, header, aside, .advertisement, .ad, [aria-hidden=true]").remove()

        // Target primary content container if present
        val contentRoot: Element = doc.selectFirst("article")
            ?: doc.selectFirst("main")
            ?: doc.selectFirst("[role=main]")
            ?: doc.selectFirst(".markdown-body")
            ?: doc.selectFirst(".content")
            ?: doc.selectFirst(".post-content")
            ?: doc.body()

        val mdBuilder = StringBuilder()

        // Metadata Header
        mdBuilder.appendLine("# $pageTitle")
        mdBuilder.appendLine("**URL**: $baseUrl")
        if (metaDesc.isNotBlank()) {
            mdBuilder.appendLine("**Summary**: $metaDesc")
        }
        mdBuilder.appendLine("\n---\n")

        renderElement(contentRoot, mdBuilder)

        // Clean up excessive blank lines (more than 2 consecutive newlines -> 2)
        return mdBuilder.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun renderElement(element: Element, sb: StringBuilder) {
        for (node in element.childNodes()) {
            renderNode(node, sb)
        }
    }

    private fun renderNode(node: Node, sb: StringBuilder) {
        when (node) {
            is TextNode -> {
                val text = node.text()
                if (text.isNotBlank()) {
                    sb.append(text)
                } else if (text.contains(" ")) {
                    sb.append(" ")
                }
            }
            is Element -> {
                val tag = node.tagName().lowercase()
                when (tag) {
                    "h1" -> {
                        sb.append("\n\n# ")
                        renderElement(node, sb)
                        sb.append("\n\n")
                    }
                    "h2" -> {
                        sb.append("\n\n## ")
                        renderElement(node, sb)
                        sb.append("\n\n")
                    }
                    "h3" -> {
                        sb.append("\n\n### ")
                        renderElement(node, sb)
                        sb.append("\n\n")
                    }
                    "h4" -> {
                        sb.append("\n\n#### ")
                        renderElement(node, sb)
                        sb.append("\n\n")
                    }
                    "h5", "h6" -> {
                        sb.append("\n\n##### ")
                        renderElement(node, sb)
                        sb.append("\n\n")
                    }
                    "p" -> {
                        sb.append("\n\n")
                        renderElement(node, sb)
                        sb.append("\n\n")
                    }
                    "pre" -> {
                        val codeElem = node.selectFirst("code")
                        val lang = codeElem?.className()?.substringAfter("language-")?.substringBefore(" ") ?: ""
                        val codeText = (codeElem ?: node).wholeText().trimEnd()
                        sb.append("\n\n```$lang\n")
                        sb.append(codeText)
                        sb.append("\n```\n\n")
                    }
                    "code" -> {
                        if (node.parent()?.tagName()?.lowercase() != "pre") {
                            sb.append("`").append(node.text().trim()).append("`")
                        }
                    }
                    "ul" -> {
                        sb.append("\n")
                        for (li in node.children()) {
                            if (li.tagName().equals("li", ignoreCase = true)) {
                                sb.append("\n- ")
                                renderElement(li, sb)
                            }
                        }
                        sb.append("\n")
                    }
                    "ol" -> {
                        sb.append("\n")
                        var counter = 1
                        for (li in node.children()) {
                            if (li.tagName().equals("li", ignoreCase = true)) {
                                sb.append("\n$counter. ")
                                renderElement(li, sb)
                                counter++
                            }
                        }
                        sb.append("\n")
                    }
                    "blockquote" -> {
                        sb.append("\n\n> ")
                        val text = node.text().trim()
                        sb.append(text.replace("\n", "\n> "))
                        sb.append("\n\n")
                    }
                    "a" -> {
                        val href = node.absUrl("href").ifBlank { node.attr("href") }
                        val text = node.text().trim()
                        if (href.isNotBlank() && text.isNotBlank()) {
                            sb.append("[$text]($href)")
                        } else if (text.isNotBlank()) {
                            sb.append(text)
                        }
                    }
                    "table" -> {
                        renderTable(node, sb)
                    }
                    "br" -> sb.append("\n")
                    "hr" -> sb.append("\n\n---\n\n")
                    else -> renderElement(node, sb)
                }
            }
        }
    }

    private fun renderTable(table: Element, sb: StringBuilder) {
        val rows = table.select("tr")
        if (rows.isEmpty()) return

        sb.append("\n\n")
        var headerRendered = false

        for (row in rows) {
            val ths = row.select("th")
            val tds = row.select("td")

            if (ths.isNotEmpty()) {
                val headerCells = ths.map { it.text().trim() }
                sb.append("| ").append(headerCells.joinToString(" | ")).append(" |\n")
                sb.append("| ").append(headerCells.joinToString(" | ") { "---" }).append(" |\n")
                headerRendered = true
            } else if (tds.isNotEmpty()) {
                val cells = tds.map { it.text().trim() }
                if (!headerRendered) {
                    sb.append("| ").append(cells.indices.joinToString(" | ") { "Col ${it + 1}" }).append(" |\n")
                    sb.append("| ").append(cells.indices.joinToString(" | ") { "---" }).append(" |\n")
                    headerRendered = true
                }
                sb.append("| ").append(cells.joinToString(" | ")).append(" |\n")
            }
        }
        sb.append("\n")
    }

    companion object {
        const val MAX_DOWNLOAD_BYTES = 5 * 1024 * 1024 // 5 MB
        const val MAX_LINES_PER_READ = 600
        const val MAX_BYTES_PER_READ = 46_080 // 45 KB

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            // Redirects are validated and followed manually in fetch().
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}

/**
 * Shared SSRF validation and redirect-following helpers for the web tools in this package
 * ([DefaultWebPageFetcher] and [DefaultWebSearchClient]).
 *
 * Every outbound hop (initial URL and each redirect target) is re-validated against the
 * loopback/private/metadata rules, and [validatingDns] re-checks resolved addresses at connect
 * time so a DNS answer cannot change between validation and connection (rebinding-safe).
 */
internal object WebSsrfGuard {

    const val MAX_REDIRECTS = 10

    fun blockedHostReason(host: String): String? {
        val lowerHost = host.lowercase()
        if (lowerHost == "169.254.169.254" || lowerHost.contains("metadata.google.internal")) {
            return "Access to cloud metadata endpoints is blocked for security: $host"
        }
        return null
    }

    fun validateSsrfSafety(url: HttpUrl): String? {
        val host = url.host
        val hostReason = blockedHostReason(host)
        if (hostReason != null) {
            return hostReason
        }

        // Resolve host IP; only defer UnknownHostException so parser/security checks never fail open.
        val addresses = try {
            InetAddress.getAllByName(host)
        } catch (_: UnknownHostException) {
            return null
        }

        for (addr in addresses) {
            val reason = blockedAddressReason(addr)
            if (reason != null) {
                return "Access to $reason ($host) is blocked: ${addr.hostAddress}"
            }
        }
        return null
    }

    fun blockedAddressReason(addr: InetAddress): String? {
        if (addr.isAnyLocalAddress) return "unspecified address"
        if (addr.isLoopbackAddress) return "loopback address"
        if (addr.isLinkLocalAddress) return "link-local address"
        if (addr.isSiteLocalAddress) return "private local network address"
        if (addr.isMulticastAddress) return "multicast address"

        val bytes = addr.address
        if (addr is Inet4Address && bytes.size == 4) {
            val first = bytes[0].toInt() and 0xFF
            val second = bytes[1].toInt() and 0xFF
            if (first == 0) return "reserved address"
            if (first == 100 && second in 64..127) return "carrier-grade NAT address"
        }
        if (addr is Inet6Address && bytes.size == 16) {
            val first = bytes[0].toInt() and 0xFF
            if ((first and 0xFE) == 0xFC) return "unique local address"
        }
        return null
    }

    fun validatingDns(delegate: Dns): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val blockedHostReason = blockedHostReason(hostname)
            if (blockedHostReason != null) {
                throw SecurityException(blockedHostReason)
            }
            val addresses = delegate.lookup(hostname)
            for (addr in addresses) {
                val reason = blockedAddressReason(addr)
                if (reason != null) {
                    throw SecurityException("Access to $reason ($hostname) is blocked: ${addr.hostAddress}")
                }
            }
            return addresses
        }
    }

    fun isFollowableRedirect(code: Int): Boolean =
        code == 301 || code == 302 || code == 303 || code == 307 || code == 308

    /**
     * Executes [initialRequest] against [client] (which must not follow redirects automatically),
     * following each hop only after re-validating its scheme and SSRF safety. 301/302/303 hops
     * switch to GET; 307/308 hops preserve the method and body. The caller owns the returned
     * response and must close it.
     */
    fun executeWithValidatedRedirects(client: OkHttpClient, initialRequest: Request): Response {
        var request = initialRequest
        var redirectCount = 0

        while (true) {
            val response = client.newCall(request).execute()
            if (!isFollowableRedirect(response.code)) return response

            val location = response.header("Location")
            if (location.isNullOrBlank()) return response

            try {
                if (redirectCount >= MAX_REDIRECTS) {
                    throw IOException("Too many redirects (max $MAX_REDIRECTS)")
                }

                val nextUrl = request.url.resolve(location)
                    ?: throw IOException("Invalid redirect location: $location")

                if (nextUrl.scheme != "http" && nextUrl.scheme != "https") {
                    throw SecurityException("Redirect to unsupported protocol blocked: $nextUrl")
                }

                val ssrfError = validateSsrfSafety(nextUrl)
                if (ssrfError != null) {
                    throw SecurityException(ssrfError)
                }

                request = if (response.code == 307 || response.code == 308) {
                    request.newBuilder().url(nextUrl).build()
                } else {
                    request.newBuilder().url(nextUrl).get().build()
                }
                redirectCount++
            } finally {
                response.close()
            }
        }
    }
}
