package com.pocketmind

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Explicitly selected only by the manual live-provider workflow. Never runs in normal CI.
 * Configure model overrides with OPENROUTER_MODEL, GEMINI_MODEL, and GROQ_MODEL if needed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class LiveProviderSmokeTest {
    private data class Target(val label: String, val key: String, val kind: ProviderKind, val model: String)

    @Test
    fun eachConfiguredProviderCompletesChatAndReturnsAFunctionCall() = runBlocking {
        // Ordinary push/PR CI has no provider secrets; the manual workflow enforces all three.
        assumeTrue("Live provider credentials are configured only in manual workflow_dispatch",
            listOf("OPENROUTER_API_KEY", "GEMINI_API_KEY", "GROQ_API_KEY").all { !System.getenv(it).isNullOrBlank() })
        val targets = listOf(
            Target("OpenRouter", "OPENROUTER_API_KEY", ProviderKind.OPENROUTER,
                System.getenv("OPENROUTER_MODEL") ?: "openai/gpt-4o-mini"),
            Target("Gemini", "GEMINI_API_KEY", ProviderKind.GEMINI,
                System.getenv("GEMINI_MODEL") ?: "gemini-2.5-flash"),
            Target("Groq", "GROQ_API_KEY", ProviderKind.GROQ,
                System.getenv("GROQ_MODEL") ?: "llama-3.3-70b-versatile")
        )
        val client = ProviderClient()
        val tools = JSONArray().put(JSONObject()
            .put("type", "function")
            .put("function", JSONObject()
                .put("name", "report_status")
                .put("description", "Report a short status string.")
                .put("parameters", JSONObject()
                    .put("type", "object")
                    .put("properties", JSONObject().put("status", JSONObject().put("type", "string")))
                    .put("required", JSONArray().put("status"))
                    .put("additionalProperties", false))))
        for (target in targets) {
            val key = System.getenv(target.key).orEmpty()
            assertFalse("${target.label}: missing ${target.key}", key.isBlank())
            val config = ProviderConfig(target.kind, model = target.model, apiKey = key)
            val chat = client.complete(config, JSONArray().put(
                JSONObject().put("role", "user").put("content", "Reply with the single word READY.")
            ))
            assertTrue("${target.label}: chat response was empty", chat.content.isNotBlank())

            val toolReply = client.complete(config, JSONArray().put(
                JSONObject().put("role", "user").put("content",
                    "You must call report_status exactly once with status set to ready. Do not reply with plain text.")
            ), tools, emptyList())
            assertTrue("${target.label}: expected report_status tool call, received ${toolReply.toolCalls.map { it.name }}",
                toolReply.toolCalls.any { it.name == "report_status" })
            val call = toolReply.toolCalls.first { it.name == "report_status" }
            assertTrue("${target.label}: tool status argument missing",
                call.arguments.optString("status").isNotBlank())
        }
    }
}
