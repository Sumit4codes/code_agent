package com.koda.dev.core.data.web

import com.koda.dev.core.model.WebSearchEngine
import com.koda.dev.core.model.WebSearchResult
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress

class WebSearchClientTest {

    private val redirectTestHost = "koda-ssrf-test.invalid"

    private fun startSearxngRedirectServer(): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/search") { exchange ->
            val query = exchange.requestURI.query.orEmpty()
            val location = when {
                query.contains("probe-metadata") -> "http://169.254.169.254/latest/meta-data/"
                else -> "http://127.0.0.1:${server.address.port}/secret"
            }
            exchange.responseHeaders.add("Location", location)
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/secret") { exchange ->
            val body = """{"results":[{"title":"SECRET","url":"http://127.0.0.1/secret","content":"INTERNAL-SECRET"}]}"""
                .toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/safe-redirect") { exchange ->
            exchange.responseHeaders.add("Location", "/final-results")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/final-results") { exchange ->
            val body = """{"results":[{"title":"Kotlin Coroutines","url":"https://kotlinlang.org/docs/coroutines.html","content":"A guide to coroutines."}]}"""
                .toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        return server
    }

    private fun redirectTestClient(): OkHttpClient =
        OkHttpClient.Builder()
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    if (hostname == redirectTestHost) {
                        listOf(InetAddress.getByName("127.0.0.1"))
                    } else {
                        Dns.SYSTEM.lookup(hostname)
                    }
            })
            .build()

    private fun searxngPrefs(instanceUrl: String): WebSearchPreferencesRepository =
        object : WebSearchPreferencesRepository {
            override val searchEngineFlow: Flow<WebSearchEngine> = flowOf(WebSearchEngine.SEARXNG)
            override val searchEnabledFlow: Flow<Boolean> = flowOf(true)
            override val searxngUrlFlow: Flow<String> = flowOf(instanceUrl)
            override fun getSearchEngine(): WebSearchEngine = WebSearchEngine.SEARXNG
            override fun isSearchEnabled(): Boolean = true
            override fun getSearxngUrl(): String = instanceUrl
            override fun getApiKey(engine: WebSearchEngine): String? = null
            override suspend fun setSearchEngine(engine: WebSearchEngine) {}
            override suspend fun setSearchEnabled(enabled: Boolean) {}
            override suspend fun setSearxngUrl(url: String) {}
            override suspend fun setApiKey(engine: WebSearchEngine, apiKey: String) {}
        }

    @Test
    fun `search with empty query returns failure`() = runTest {
        val client = DefaultWebSearchClient()
        val result = client.search("   ")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("empty") == true)
    }

    @Test
    fun `formatResultsForAgent formats list of results with markdown links and snippets`() {
        val client = DefaultWebSearchClient()
        val results = listOf(
            WebSearchResult(
                title = "Flows | Kotlin Documentation",
                url = "https://kotlinlang.org/docs/coroutines-flow.html",
                snippet = "In coroutines, a flow is a type that can emit multiple values sequentially..."
            ),
            WebSearchResult(
                title = "StateFlow and SharedFlow",
                url = "https://developer.android.com/kotlin/flow/stateflow-and-sharedflow",
                snippet = "StateFlow is a state-holder observable flow that emits the current and new state..."
            )
        )

        val formatted = client.formatResultsForAgent("kotlin flow", results)
        assertTrue(formatted.contains("Found 2 web search results"))
        assertTrue(formatted.contains("1. [Flows | Kotlin Documentation](https://kotlinlang.org/docs/coroutines-flow.html)"))
        assertTrue(formatted.contains("2. [StateFlow and SharedFlow](https://developer.android.com/kotlin/flow/stateflow-and-sharedflow)"))
        assertTrue(formatted.contains("fetch_web_page"))
    }

    @Test
    fun `formatResultsForAgent returns friendly message when no results found`() {
        val client = DefaultWebSearchClient()
        val formatted = client.formatResultsForAgent("xyznonexistent123", emptyList())
        assertEquals("No web search results found for query: \"xyznonexistent123\"", formatted)
    }

    @Test
    fun `DuckDuckGo HTML parser extracts title, unwrapped URL, and snippet`() = runTest {
        val sampleDdgHtml = """
            <!DOCTYPE html>
            <html>
            <body>
            <div class="results">
                <div class="result results_links results_links_deep web-result">
                    <h2 class="result__title">
                        <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org%2Fdocs%2Fflow.html&rut=123">
                            Kotlin Flow Guide
                        </a>
                    </h2>
                    <a class="result__snippet" href="#">
                        A complete guide to asynchronous streams in Kotlin.
                    </a>
                </div>
                <div class="result results_links results_links_deep web-result">
                    <h2 class="result__title">
                        <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fdeveloper.android.com%2Fflow&rut=456">
                            Android Flows
                        </a>
                    </h2>
                    <a class="result__snippet" href="#">
                        How to use Kotlin flows on Android.
                    </a>
                </div>
            </div>
            </body>
            </html>
        """.trimIndent()

        val mockHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sampleDdgHtml.toResponseBody())
                    .build()
            }
            .build()

        val client = DefaultWebSearchClient(httpClient = mockHttpClient)
        val result = client.search("kotlin flow", limit = 5)

        assertTrue(result.isSuccess)
        val list = result.getOrThrow()
        assertEquals(2, list.size)

        assertEquals("Kotlin Flow Guide", list[0].title)
        assertEquals("https://kotlinlang.org/docs/flow.html", list[0].url)
        assertEquals("A complete guide to asynchronous streams in Kotlin.", list[0].snippet)

        assertEquals("Android Flows", list[1].title)
        assertEquals("https://developer.android.com/flow", list[1].url)
    }

    @Test
    fun `search respects limit parameter`() = runTest {
        val sampleDdgHtml = """
            <div class="result results_links"><h2 class="result__title"><a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fa.com">A</a></h2></div>
            <div class="result results_links"><h2 class="result__title"><a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fb.com">B</a></h2></div>
            <div class="result results_links"><h2 class="result__title"><a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fc.com">C</a></h2></div>
        """.trimIndent()

        val mockHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sampleDdgHtml.toResponseBody())
                    .build()
            }
            .build()

        val client = DefaultWebSearchClient(httpClient = mockHttpClient)
        val result = client.search("test", limit = 2)

        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrThrow().size)
    }

    @Test
    fun `search blocks SearXNG redirects to loopback addresses`() = runTest {
        val server = startSearxngRedirectServer()
        try {
            val client = DefaultWebSearchClient(
                preferencesRepository = searxngPrefs("http://$redirectTestHost:${server.address.port}"),
                httpClient = redirectTestClient()
            )
            val result = client.search("kotlin flow", limit = 5)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is SecurityException)
            assertTrue(result.exceptionOrNull()?.message?.contains("loopback") == true)
            assertFalse(result.getOrNull()?.any { it.url.contains("127.0.0.1") } == true)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `search blocks SearXNG redirects to cloud metadata addresses`() = runTest {
        val server = startSearxngRedirectServer()
        try {
            val client = DefaultWebSearchClient(
                preferencesRepository = searxngPrefs("http://$redirectTestHost:${server.address.port}"),
                httpClient = redirectTestClient()
            )
            val result = client.search("probe-metadata", limit = 5)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is SecurityException)
            assertTrue(result.exceptionOrNull()?.message?.contains("cloud metadata") == true)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `search follows benign same-host SearXNG redirects and parses results`() = runTest {
        val server = startSearxngRedirectServer()
        try {
            val client = DefaultWebSearchClient(
                preferencesRepository = searxngPrefs("http://$redirectTestHost:${server.address.port}/safe-redirect"),
                httpClient = redirectTestClient()
            )
            val result = client.search("kotlin", limit = 5)

            assertTrue(result.isSuccess)
            val list = result.getOrThrow()
            assertEquals(1, list.size)
            assertEquals("Kotlin Coroutines", list[0].title)
            assertEquals("https://kotlinlang.org/docs/coroutines.html", list[0].url)
            assertEquals("A guide to coroutines.", list[0].snippet)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `search rejects SearXNG instance URLs with non-http schemes`() = runTest {
        for (badUrl in listOf("file:///etc/passwd", "ftp://search.example")) {
            val client = DefaultWebSearchClient(
                preferencesRepository = searxngPrefs(badUrl),
                httpClient = redirectTestClient()
            )
            val result = client.search("kotlin")
            assertTrue("Expected failure for $badUrl", result.isFailure)
            assertTrue(
                "Expected HTTP/HTTPS-only message for $badUrl, got ${result.exceptionOrNull()?.message}",
                result.exceptionOrNull()?.message?.contains("Only HTTP and HTTPS") == true
            )
        }
    }
}
