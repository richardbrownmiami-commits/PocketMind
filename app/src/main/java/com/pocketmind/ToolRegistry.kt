package com.pocketmind

import android.content.Context
import org.json.JSONObject
import java.time.Clock
import java.util.Locale

enum class ToolPermission { LOCAL_READ, LOCAL_WRITE }
data class ToolResult(val json: String, val succeeded: Boolean) {
    companion object {
        fun success(payload: JSONObject = JSONObject()) = ToolResult(JSONObject().put("ok", true).put("data", payload).toString(), true)
        fun failure(message: String) = ToolResult(JSONObject().put("ok", false).put("error", message.take(160)).toString(), false)
    }
}
interface PocketTool {
    val name: String
    val description: String
    val permission: ToolPermission
    val parameters: JSONObject get() = JSONObject().put("type", "object").put("properties", JSONObject()).put("additionalProperties", true)
    suspend fun execute(arguments: JSONObject): JSONObject
}

/** Tools that do not require a persistent event database. */
class ToolRegistry(
    private val context: Context? = null,
    private val webTools: WebToolService = WebToolService()
) {
    private val tools: Map<String, PocketTool> = listOf(
        object : PocketTool {
            override val name = "calculator"
            override val description = "Evaluate a bounded arithmetic expression."
            override val permission = ToolPermission.LOCAL_READ
            override suspend fun execute(arguments: JSONObject) =
                JSONObject().put("result", Calculator.evaluate(arguments.requiredString("expression", 256)))
        },
        object : PocketTool {
            override val name = "parse_time"
            override val description = "Parse a local natural-language time range into epoch milliseconds."
            override val permission = ToolPermission.LOCAL_READ
            override suspend fun execute(arguments: JSONObject): JSONObject {
                val range = LocalTimeParser.parse(arguments.requiredString("expression", 128), Clock.systemDefaultZone())
                return JSONObject().put("start_ms", range.startMillis).put("end_ms", range.endMillis)
            }
        },
        object : PocketTool {
            override val name = "web_search"
            override val description = "Search the public web and return untrusted result snippets."
            override val permission = ToolPermission.LOCAL_READ
            override val parameters = JSONObject().put("type", "object").put("properties", JSONObject().put("query", JSONObject().put("type", "string").put("maxLength", 200))).put("required", org.json.JSONArray().put("query")).put("additionalProperties", false)
            override suspend fun execute(arguments: JSONObject) = webTools.search(arguments.requiredString("query", 200))
        },
        object : PocketTool {
            override val name = "web_fetch"
            override val description = "Fetch a public HTTPS page and extract bounded plain text."
            override val permission = ToolPermission.LOCAL_READ
            override val parameters = JSONObject().put("type", "object").put("properties", JSONObject().put("url", JSONObject().put("type", "string").put("maxLength", 2048))).put("required", org.json.JSONArray().put("url")).put("additionalProperties", false)
            override suspend fun execute(arguments: JSONObject) = webTools.fetch(arguments.requiredString("url", 2048))
        }
    ).associateBy { it.name }

    fun definitions(): List<JSONObject> = tools.values.map { tool ->
        JSONObject().put("name", tool.name).put("description", tool.description)
            .put("permission", tool.permission.name.lowercase(Locale.ROOT))
            .put("requires_confirmation", false).put("parameters", tool.parameters)
    }
    fun permissionFor(name: String): ToolPermission? = tools[name]?.permission
    suspend fun execute(name: String, arguments: JSONObject, confirmed: Boolean = false): ToolResult {
        val tool = tools[name] ?: return ToolResult.failure("This feature was removed with the local database.")
        return runCatching { ToolResult.success(tool.execute(arguments)) }
            .getOrElse { ToolResult.failure(it.message ?: "Invalid tool arguments") }
    }
}
private fun JSONObject.requiredString(key: String, maxLength: Int): String {
    val value = optString(key, "").trim()
    require(value.isNotEmpty() && value.length <= maxLength) { "Invalid '$key' (maximum $maxLength characters)" }
    return value
}
