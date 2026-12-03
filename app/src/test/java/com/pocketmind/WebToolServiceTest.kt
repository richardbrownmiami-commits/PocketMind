package com.pocketmind

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class WebToolServiceTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var service: WebToolService

    @Before fun setUp() {
        server = MockWebServer()
        val certificate = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.start()
        client = OkHttpClient.Builder()
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
            .readTimeout(3, TimeUnit.SECONDS).build()
        service = WebToolService(
            http = client, apiKeyProvider = { "test-web-key" }, providerProvider = { "BRAVE" },
            hostAllowed = { it == "localhost" },
            braveSearchEndpoint = server.url("/res/v1/web/search").toString(),
            tavilySearchEndpoint = server.url("/search").toString(),
            duckDuckGoSearchEndpoint = server.url("/html/").toString()
        )
    }

    @After fun tearDown() { server.shutdown() }

    @Test fun braveSearchUsesConfiguredKeyAndReturnsAtMostFiveResults() = runBlocking {
        val results = (0 until 6).joinToString(",") {
            """{"title":"Result $it","url":"https://example.com/$it","description":"Snippet $it"}"""
        }
        server.enqueue(MockResponse().addHeader("Content-Type", "application/json")
            .setBody("""{"web":{"results":[$results]}}"""))
        val data = service.search("android 11 armv7")
        assertEquals(5, data.getInt("count"))
        assertEquals("android 11 armv7", data.getString("query"))
        val request = server.takeRequest()
        assertEquals("test-web-key", request.getHeader("X-Subscription-Token"))
        assertEquals("android 11 armv7", request.requestUrl!!.queryParameter("q"))
    }

    @Test fun tavilySearchPostsKeyAndQuery() = runBlocking {
        val tavily = WebToolService(
            http = client, apiKeyProvider = { "tavily-key" }, providerProvider = { "TAVILY" },
            tavilySearchEndpoint = server.url("/search").toString()
        )
        server.enqueue(MockResponse().addHeader("Content-Type", "application/json")
            .setBody("""{"results":[{"title":"Docs","url":"https://example.com/docs","content":"Useful docs"}]}"""))
        val data = tavily.search("PocketMind")
        assertEquals(1, data.getInt("count"))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("tavily-key", JSONObject(request.body.readUtf8()).getString("api_key"))
    }

    @Test fun fetchExtractsTextAndRemovesScripts() = runBlocking {
        server.enqueue(MockResponse().addHeader("Content-Type", "text/html; charset=utf-8")
            .setBody("<html><head><title>Example &amp; Docs</title><script>steal secrets()</script></head><body><h1>Hello</h1><p>World &amp; Android</p></body></html>"))
        val result = service.fetch(server.url("/page").toString())
        assertEquals("Example & Docs", result.getString("title"))
        assertTrue(result.getString("content").contains("Hello"))
        assertTrue(result.getString("content").contains("World & Android"))
        assertFalse(result.getString("content").contains("steal secrets"))
    }

    @Test fun fetchRejectsInsecureAndPrivateHosts() = runBlocking {
        assertFalse(runCatching { service.fetch("http://example.com") }.isSuccess)
        val blocked = WebToolService(hostAllowed = { false })
        assertFalse(runCatching { blocked.fetch("https://127.0.0.1/private") }.isSuccess)
    }

    @Test fun selectedPaidProviderFallsBackToDuckDuckGoWithoutAKey() = runBlocking {
        server.enqueue(MockResponse().addHeader("Content-Type", "text/html")
            .setBody("""<div class="result"><a class="result__a" href="https://example.com/free">Free result</a></div>"""))
        val noKey = WebToolService(http = client, apiKeyProvider = { null }, providerProvider = { "BRAVE" },
            duckDuckGoSearchEndpoint = server.url("/html/").toString())
        val data = noKey.search("test")
        assertEquals("duckduckgo", data.getString("provider"))
        assertEquals(1, data.getInt("count"))
    }

    @Test fun duckDuckGoSearchWorksWithoutAnApiKey() = runBlocking {
        server.enqueue(MockResponse().addHeader("Content-Type", "text/html")
            .setBody("""<div class="result"><a class="result__a" href="https://example.com/docs">Example Docs</a><a class="result__snippet">Free result snippet</a></div>"""))
        val ddg = WebToolService(http = client, duckDuckGoSearchEndpoint = server.url("/html/").toString())
        val data = ddg.search("PocketMind")
        assertEquals("duckduckgo", data.getString("provider"))
        assertEquals("https://example.com/docs", data.getJSONArray("results").getJSONObject(0).getString("url"))
    }
}
