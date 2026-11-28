package com.koda.dev.core.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevServerUrlDetectorTest {

    @Test
    fun `extracts and normalizes ANSI colored Vite and NextJS banners`() {
        val viteLine = "  \u001B[32m➜\u001B[39m  \u001B[1mLocal\u001B[22m:   \u001B[36mhttp://localhost:\u001B[1m5173\u001B[22m/\u001B[39m"
        assertEquals(listOf("http://localhost:5173/"), DevServerUrlDetector.extractUrls(viteLine))

        val pythonLine = "Serving HTTP on 0.0.0.0 port 8000 (http://0.0.0.0:8000/) ..."
        assertEquals(listOf("http://127.0.0.1:8000/"), DevServerUrlDetector.extractUrls(pythonLine))

        val ipv6Line = "Listening on http://[::]:8080/app?tab=home."
        assertEquals(listOf("http://127.0.0.1:8080/app?tab=home"), DevServerUrlDetector.extractUrls(ipv6Line))
    }

    @Test
    fun `ignores non-loopback and out-of-range ports`() {
        assertTrue(DevServerUrlDetector.extractUrls("https://example.com:8443/docs").isEmpty())
        assertTrue(DevServerUrlDetector.extractUrls("http://192.168.1.25:3000/").isEmpty())
        assertTrue(DevServerUrlDetector.extractUrls("http://localhost:99999/").isEmpty())
        assertTrue(DevServerUrlDetector.extractUrls("plain text without url").isEmpty())
    }

    @Test
    fun `isLoopbackHttpUrl permits only http or https loopback hosts`() {
        assertTrue(DevServerUrlDetector.isLoopbackHttpUrl("http://localhost:5173/"))
        assertTrue(DevServerUrlDetector.isLoopbackHttpUrl("http://127.0.0.1:8000/index.html"))
        assertTrue(DevServerUrlDetector.isLoopbackHttpUrl("https://localhost:3443"))

        assertFalse(DevServerUrlDetector.isLoopbackHttpUrl("http://example.com"))
        assertFalse(DevServerUrlDetector.isLoopbackHttpUrl("https://github.com/test"))
        assertFalse(DevServerUrlDetector.isLoopbackHttpUrl("file:///etc/passwd"))
        assertFalse(DevServerUrlDetector.isLoopbackHttpUrl("javascript:alert(1)"))
    }

    @Test
    fun `extractUrlsFromCommand infers python and dev-server ports immediately`() {
        assertEquals(
            listOf("http://127.0.0.1:8001/"),
            DevServerUrlDetector.extractUrlsFromCommand("python3 -m http.server 8001")
        )
        assertEquals(
            listOf("http://127.0.0.1:8000/"),
            DevServerUrlDetector.extractUrlsFromCommand("python -m http.server")
        )
        assertEquals(
            listOf("http://127.0.0.1:4173/"),
            DevServerUrlDetector.extractUrlsFromCommand("npx vite --port 4173")
        )
        assertEquals(
            listOf("http://127.0.0.1:8080/"),
            DevServerUrlDetector.extractUrlsFromCommand("php -S 0.0.0.0:8080")
        )
    }

    @Test
    fun `normalizeLoopbackUrl adds default http scheme and rewrites wildcard hosts`() {
        assertEquals(
            "http://localhost:8001/calculator.html",
            DevServerUrlDetector.normalizeLoopbackUrl("localhost:8001/calculator.html")
        )
        assertEquals(
            "http://127.0.0.1:8001/",
            DevServerUrlDetector.normalizeLoopbackUrl("http://0.0.0.0:8001")
        )
        assertEquals(null, DevServerUrlDetector.normalizeLoopbackUrl("https://example.com/"))
        assertEquals(null, DevServerUrlDetector.normalizeLoopbackUrl("file:///etc/passwd"))
    }
}
