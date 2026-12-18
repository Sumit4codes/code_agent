package com.koda.dev.core.terminal

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets

class LocalStaticDevServerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var rootDir: File
    private lateinit var server: LocalStaticDevServer

    @Before
    fun setUp() {
        rootDir = tempFolder.newFolder("webapp")
        File(rootDir, "index.html").writeText("<h1>Hello Koda</h1>")
        File(rootDir, "style.css").writeText("body { color: white; }")
        File(rootDir, "app.js").writeText("console.log('ready');")
        File(rootDir, "dist").mkdirs()
        File(rootDir, "dist/bundle.js").writeText("// bundle")
        File(rootDir, ".env").writeText("SECRET=top_secret")
        File(rootDir, ".git").mkdirs()
        File(rootDir, ".git/config").writeText("[core]")

        server = LocalStaticDevServer(rootDir)
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun `serves root index html, css, js, and dist bundle over loopback`() {
        val (rootCode, rootContentType, rootBody) = httpGet("${server.baseUrl}/")
        assertEquals(200, rootCode)
        assertTrue(rootContentType.startsWith("text/html"))
        assertEquals("<h1>Hello Koda</h1>", rootBody)

        val (cssCode, cssContentType, cssBody) = httpGet("${server.baseUrl}/style.css")
        assertEquals(200, cssCode)
        assertTrue(cssContentType.startsWith("text/css"))
        assertEquals("body { color: white; }", cssBody)

        val (distCode, jsContentType, distBody) = httpGet("${server.baseUrl}/dist/bundle.js")
        assertEquals(200, distCode)
        assertTrue(jsContentType.startsWith("application/javascript"))
        assertEquals("// bundle", distBody)
    }

    @Test
    fun `blocks traversal and sensitive dotfiles`() {
        assertEquals(403, httpGet("${server.baseUrl}/../secret.txt").first)
        assertEquals(403, httpGet("${server.baseUrl}/%2e%2e/secret.txt").first)
        assertEquals(403, httpGet("${server.baseUrl}/.env").first)
        assertEquals(403, httpGet("${server.baseUrl}/.git/config").first)
        assertEquals(404, httpGet("${server.baseUrl}/does-not-exist.html").first)
    }

    @Test
    fun `spa fallback resolves extensionless routes to index html when enabled`() {
        assertEquals(404, httpGet("${server.baseUrl}/dashboard/settings").first)

        server.spaFallback = true
        val (spaCode, _, spaBody) = httpGet("${server.baseUrl}/dashboard/settings")
        assertEquals(200, spaCode)
        assertEquals("<h1>Hello Koda</h1>", spaBody)

        // Missing asset extensions still return 404 even in SPA mode
        assertEquals(404, httpGet("${server.baseUrl}/missing.png").first)
    }

    @Test
    fun `escapes html in 404 responses and blocks credential dotfiles`() {
        val xssResp = httpGet("${server.baseUrl}/<svg/onload=alert(1)>")
        assertEquals(404, xssResp.first)
        assertFalse("Raw HTML tag must not be reflected", xssResp.third.contains("<svg"))
        assertTrue(xssResp.third.contains("&lt;svg/onload=alert(1)&gt;"))

        File(rootDir, ".git-credentials").writeText("https://user:secret@github.com\n")
        File(rootDir, ".npmrc").writeText("//registry.npmjs.org/:_authToken=secret\n")
        assertEquals(403, httpGet("${server.baseUrl}/.git-credentials").first)
        assertEquals(403, httpGet("${server.baseUrl}/.npmrc").first)
    }

    @Test
    fun `rejects requests with missing or non-loopback Host header`() {
        // DNS-rebinding vector: attacker-controlled hostname in Host must be refused.
        assertEquals(400, rawStatus("GET / HTTP/1.1\r\nHost: evil.com\r\n\r\n"))
        assertEquals(400, rawStatus("GET / HTTP/1.1\r\nHost: evil.com:8080\r\n\r\n"))
        assertEquals(400, rawStatus("GET / HTTP/1.1\r\nHost: 127.0.0.1.evil.com\r\n\r\n"))
        // Missing Host header is rejected as well.
        assertEquals(400, rawStatus("GET / HTTP/1.1\r\nAccept: */*\r\n\r\n"))
        // Sanity: the same raw flow succeeds with a loopback Host.
        assertEquals(200, rawStatus("GET / HTTP/1.1\r\nHost: 127.0.0.1:${server.port}\r\n\r\n"))
    }

    @Test
    fun `serves loopback Host variants with explicit port and case-insensitive name`() {
        assertEquals(200, rawStatus("GET / HTTP/1.1\r\nHost: 127.0.0.1:${server.port}\r\n\r\n"))
        assertEquals(200, rawStatus("GET / HTTP/1.1\r\nHost: localhost\r\n\r\n"))
        assertEquals(200, rawStatus("GET / HTTP/1.1\r\nHost: LOCALHOST:${server.port}\r\n\r\n"))
        assertEquals(200, rawStatus("GET / HTTP/1.1\r\nHost: [::1]:${server.port}\r\n\r\n"))
        assertEquals(200, rawStatus("GET / HTTP/1.1\r\nhost: 127.0.0.1:${server.port}\r\n\r\n"))
    }

    private fun httpGet(rawUrl: String): Triple<Int, String, String> {
        val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 2000
            readTimeout = 2000
        }
        return try {
            val code = conn.responseCode
            val contentType = conn.contentType.orEmpty()
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            val body = stream?.bufferedReader()?.readText().orEmpty()
            Triple(code, contentType, body)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Sends a raw HTTP request over a plain socket (so the Host header can be fully
     * controlled) and returns the numeric status code of the first response line.
     */
    private fun rawStatus(rawRequest: String): Int {
        Socket("127.0.0.1", server.port).use { socket ->
            socket.soTimeout = 3_000
            socket.getOutputStream().write(rawRequest.toByteArray(StandardCharsets.US_ASCII))
            socket.getOutputStream().flush()
            val response = socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII).readText()
            val statusLine = response.lineSequence().firstOrNull().orEmpty()
            return statusLine.substringAfter(' ').substringBefore(' ').toIntOrNull() ?: -1
        }
    }
}
