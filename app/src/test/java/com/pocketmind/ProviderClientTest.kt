package com.pocketmind

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class ProviderClientTest {
    @Test fun parsesStructuredToolCallsWithoutExecutingThem() {
        val body = JSONObject().put("choices", JSONArray().put(JSONObject().put("message",
            JSONObject().put("content", "working").put("tool_calls", JSONArray().put(
                JSONObject().put("id", "c1").put("function", JSONObject()
                    .put("name", "calculator").put("arguments", "{\"expression\":\"2+2\"}"))
            ))
        )))
        val reply = ProviderToolCallParser.parse(body)
        assertEquals("working", reply.content)
        assertEquals("calculator", reply.toolCalls.single().name)
        assertEquals("2+2", reply.toolCalls.single().arguments.getString("expression"))
    }

    @Test fun rejectsInvalidToolNamesAndMalformedArguments() {
        val invalid = JSONObject("""{"choices":[{"message":{"tool_calls":[{"function":{"name":"bad name","arguments":"{}"}}]}}]}""")
        assertTrue(runCatching { ProviderToolCallParser.parse(invalid) }.isFailure)
        val malformed = JSONObject("""{"choices":[{"message":{"tool_calls":[{"function":{"name":"safe","arguments":"not-json"}}]}}]}""")
        assertTrue(runCatching { ProviderToolCallParser.parse(malformed) }.isFailure)
    }

    @Test fun retries429AndUsesFallbackAfterPrimaryFailure() = runBlocking {
        val server = MockWebServer()
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverCertificates = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientCertificates = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server.useHttps(serverCertificates.sslSocketFactory(), false)
        server.enqueue(MockResponse().setResponseCode(429).setBody("rate limited"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"primary ok"}}]}"""))
        server.enqueue(MockResponse().setResponseCode(503).setBody("primary down"))
        server.enqueue(MockResponse().setResponseCode(503).setBody("first fallback down"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"last fallback ok"}}]}"""))
        server.start()
        try {
            val http = OkHttpClient.Builder().sslSocketFactory(clientCertificates.sslSocketFactory(), clientCertificates.trustManager).build()
            val client = ProviderClient(http, pause = {})
            val messages = JSONArray().put(JSONObject().put("role", "user").put("content", "hello"))
            val config = ProviderConfig(ProviderKind.CUSTOM, server.url("/v1/").toString(), "model", "key")
            assertEquals("primary ok", client.complete(config, messages).content)
            val fallbackReply = client.complete(config.copy(model = "primary"), messages, null,
                listOf(config.copy(model = "fallback-1"), config.copy(model = "fallback-2")))
            assertEquals("last fallback ok", fallbackReply.content)
            assertEquals(5, server.requestCount)
            val requests = (0 until 5).map { server.takeRequest(1, TimeUnit.SECONDS)!! }
            assertEquals("Bearer key", requests.first().getHeader("Authorization"))
            assertTrue(requests.all { it.getHeader("Authorization") == "Bearer key" })
        } finally { server.shutdown() }
    }

    @Test fun encryptedStoreRoundTripsAndDeletesKey() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val testKey: SecretKey = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
        val store = EncryptedProviderKeyStore(context) { testKey }
        store.delete("openrouter")
        store.save("openrouter", "sk-test-not-a-real-secret")
        assertEquals("sk-test-not-a-real-secret", store.read("openrouter"))
        store.delete("openrouter")
        assertNull(store.read("openrouter"))
    }

    @Test fun validatesHttpsAndProviderEndpoints() {
        assertEquals("https://openrouter.ai/api/v1/", ProviderConfig(ProviderKind.OPENROUTER, model = "test", apiKey = "key").validated().baseUrl)
        assertTrue(runCatching { ProviderConfig(ProviderKind.CUSTOM, "http://localhost", "m", "k").validated() }.isFailure)
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/",
            ProviderConfig(ProviderKind.GEMINI, model = "gemini-2.0-flash", apiKey = "k").validated().baseUrl)
    }
}
