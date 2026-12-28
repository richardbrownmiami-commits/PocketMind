package com.pocketmind

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Manually dispatched live smoke test; credentials are read only from Actions secrets. */
class LiveProviderSmokeTest {
    @Test fun eachProviderCompletesChatAndReturnsAFunctionCall() = runBlocking {
        val providers = listOf(
            Triple(ProviderKind.OPENROUTER, "OPENROUTER_API_KEY", "OPENROUTER_MODEL" to "meta-llama/llama-3.3-70b-instruct:free"),
            Triple(ProviderKind.GEMINI, "GEMINI_API_KEY", "GEMINI_MODEL" to "gemini-2.0-flash"),
            Triple(ProviderKind.GROQ, "GROQ_API_KEY", "GROQ_MODEL" to "llama-3.3-70b-versatile")
        )
        assumeTrue("Live provider credentials are supplied only by the manual workflow",
            providers.all { !System.getenv(it.second).isNullOrBlank() })

        val client = ProviderClient()
        val functionTools = JSONArray().put(
            JSONObject().put("type", "function").put(
                "function",
                JSONObject()
                    .put("name", "report_status")
                    .put("description", "Report the requested smoke-test status.")
                    .put("parameters", JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject().put("value", JSONObject().put("type", "string")))
                        .put("required", JSONArray().put("value"))
                        .put("additionalProperties", false))
            )
        )

        for ((kind, keyName, modelSetting) in providers) {
            val key = System.getenv(keyName).orEmpty()
            val model = System.getenv(modelSetting.first)?.takeIf { it.isNotBlank() } ?: modelSetting.second
            val config = ProviderConfig(kind = kind, model = model, apiKey = key)

            val chat = client.complete(
                config,
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", "Reply with a short provider smoke-test confirmation."))
                    .put(JSONObject().put("role", "user").put("content", "Confirm that you are responding."))
            )
            assertFalse("$kind returned an empty chat response", chat.content.isBlank() && chat.toolCalls.isEmpty())

            val functionReply = client.complete(
                config,
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", "You must call report_status exactly once with value ready. Do not answer in natural language."))
                    .put(JSONObject().put("role", "user").put("content", "Call report_status with value ready now.")),
                functionTools,
                emptyList()
            )
            assertTrue("$kind did not return the requested function call",
                functionReply.toolCalls.any { it.name == "report_status" &&
                    it.arguments.optString("value") == "ready" })
        }
    }
}
