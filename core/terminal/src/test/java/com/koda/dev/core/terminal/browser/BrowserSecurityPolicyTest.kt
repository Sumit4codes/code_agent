package com.koda.dev.core.terminal.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class BrowserSecurityPolicyTest {

    @Test
    fun `allows public https and normalizes 0_0_0_0 loopback in default mode`() {
        val httpsResult = BrowserSecurityPolicy.validateNavigationUrl(
            "https://example.com/docs?q=test",
            BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK
        )
        assertTrue(httpsResult is BrowserSecurityPolicy.UrlCheckResult.Allowed)
        assertEquals(
            "https://example.com/docs?q=test",
            (httpsResult as BrowserSecurityPolicy.UrlCheckResult.Allowed).normalizedUrl
        )

        val anyHostLoopback = BrowserSecurityPolicy.validateNavigationUrl(
            "http://0.0.0.0:5173/app",
            BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK
        )
        assertTrue(anyHostLoopback is BrowserSecurityPolicy.UrlCheckResult.Allowed)
        assertEquals(
            "http://127.0.0.1:5173/app",
            (anyHostLoopback as BrowserSecurityPolicy.UrlCheckResult.Allowed).normalizedUrl
        )

        val localhostResult = BrowserSecurityPolicy.validateNavigationUrl(
            "http://localhost:3000",
            BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK
        )
        assertTrue(localhostResult is BrowserSecurityPolicy.UrlCheckResult.Allowed)
    }

    @Test
    fun `loopback only mode allows localhost but blocks public https`() {
        val local = BrowserSecurityPolicy.validateNavigationUrl(
            "http://127.0.0.1:8080/health",
            BrowserSandboxMode.LOOPBACK_ONLY
        )
        assertTrue(local is BrowserSecurityPolicy.UrlCheckResult.Allowed)

        val publicHttps = BrowserSecurityPolicy.validateNavigationUrl(
            "https://example.com/",
            BrowserSandboxMode.LOOPBACK_ONLY
        )
        assertTrue(publicHttps is BrowserSecurityPolicy.UrlCheckResult.Blocked)
        assertFalse(
            BrowserSecurityPolicy.isSubresourceAllowed(
                "https://cdn.example.com/app.js",
                BrowserSandboxMode.LOOPBACK_ONLY
            )
        )
    }

    @Test
    fun `blocks non-loopback cleartext http and dangerous schemes`() {
        val cleartextPublic = BrowserSecurityPolicy.validateNavigationUrl(
            "http://example.com/login",
            BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK
        )
        assertTrue(cleartextPublic is BrowserSecurityPolicy.UrlCheckResult.Blocked)

        val dangerous = listOf(
            "file:///etc/passwd",
            "content://com.android.providers/files",
            "javascript:alert(1)",
            "intent://scan/#Intent;end"
        )
        for (url in dangerous) {
            val res = BrowserSecurityPolicy.validateNavigationUrl(
                url,
                BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK
            )
            assertTrue("Expected blocked navigation: $url", res is BrowserSecurityPolicy.UrlCheckResult.Blocked)
            assertFalse(
                "Expected blocked subresource: $url",
                BrowserSecurityPolicy.isSubresourceAllowed(url, BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK)
            )
        }
    }

    @Test
    fun `blocks private lan and cloud metadata addresses for navigation and subresources`() {
        val ssrfTargets = listOf(
            "https://169.254.169.254/latest/meta-data/",
            "http://169.254.169.254/latest/meta-data/",
            "https://192.168.1.1/",
            "https://10.0.0.1/admin",
            "https://172.16.0.10/metrics",
            "https://router.local/"
        )
        for (url in ssrfTargets) {
            val res = BrowserSecurityPolicy.validateNavigationUrl(
                url,
                BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK
            )
            assertTrue("Expected SSRF blocked navigation: $url", res is BrowserSecurityPolicy.UrlCheckResult.Blocked)
            assertFalse(
                "Expected SSRF blocked subresource: $url",
                BrowserSecurityPolicy.isSubresourceAllowed(url, BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK)
            )
        }
    }

    @Test
    fun `blocks alternative ipv4 notations non-dot1 loopback and dns-resolved private ips`() {
        val obfuscatedTargets = listOf(
            "https://2852039166/latest/meta-data/",
            "https://0xc0a80101/",
            "https://0251.0376.0251.0376/",
            "https://10.1/",
            "https://127.0.0.2/",
            "https://[::ffff:169.254.169.254]/"
        )
        for (url in obfuscatedTargets) {
            val nav = BrowserSecurityPolicy.validateNavigationUrl(url, BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK)
            assertTrue("Expected obfuscated IP blocked navigation: $url", nav is BrowserSecurityPolicy.UrlCheckResult.Blocked)
            assertFalse(
                "Expected obfuscated IP blocked subresource: $url",
                BrowserSecurityPolicy.isSubresourceAllowed(url, BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK)
            )
        }

        val originalResolver = BrowserSecurityPolicy.dnsResolver
        try {
            BrowserSecurityPolicy.dnsResolver = { host ->
                if (host == "rebind.evil.test") {
                    arrayOf(InetAddress.getByAddress(host, byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte())))
                } else {
                    arrayOf(InetAddress.getByAddress(host, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
                }
            }
            val blocked = BrowserSecurityPolicy.validateNavigationUrlWithDns(
                "https://rebind.evil.test/steal",
                BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK
            )
            assertTrue(blocked is BrowserSecurityPolicy.UrlCheckResult.Blocked)
            assertFalse(
                BrowserSecurityPolicy.isSubresourceAllowed(
                    "https://rebind.evil.test/sub.js",
                    BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK,
                    resolveDns = true
                )
            )

            val allowed = BrowserSecurityPolicy.validateNavigationUrlWithDns(
                "https://public.example.test/ok",
                BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK
            )
            assertTrue(allowed is BrowserSecurityPolicy.UrlCheckResult.Allowed)
        } finally {
            BrowserSecurityPolicy.dnsResolver = originalResolver
        }
    }

    @Test
    fun `blocks external pages from probing loopback subresources and blocks spa bridge spoofing`() {
        assertFalse(
            BrowserSecurityPolicy.isSubresourceAllowed(
                rawUrl = "http://127.0.0.1:5173/secret.js",
                mode = BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK,
                currentPageUrl = "https://evil.example/"
            )
        )
        assertTrue(
            BrowserSecurityPolicy.isSubresourceAllowed(
                rawUrl = "http://127.0.0.1:5173/app.js",
                mode = BrowserSandboxMode.PUBLIC_INTERNET_AND_LOOPBACK,
                currentPageUrl = "http://127.0.0.1:5173/index.html"
            )
        )

        assertFalse(
            SandboxedWebViewBrowser.isAllowedSpaNavUpdate(
                currentPageUrl = "https://evil.example/phish",
                sourceOrigin = "https://evil.example",
                reportedUrl = "https://github.com/login"
            )
        )
        assertFalse(
            SandboxedWebViewBrowser.isAllowedSpaNavUpdate(
                currentPageUrl = "https://evil.example/phish",
                sourceOrigin = "null",
                reportedUrl = "https://evil.example/next"
            )
        )
        assertTrue(
            SandboxedWebViewBrowser.isAllowedSpaNavUpdate(
                currentPageUrl = "https://app.example.com/home",
                sourceOrigin = "https://app.example.com",
                reportedUrl = "https://app.example.com/settings?tab=1"
            )
        )
    }
}
