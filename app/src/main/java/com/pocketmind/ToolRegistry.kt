package com.pocketmind

import com.pocketmind.data.AlarmEntity
import com.pocketmind.data.CalcHistoryEntity
import com.pocketmind.data.MemoryEntity
import com.pocketmind.data.PocketMindDao
import com.pocketmind.data.ReminderEntity
import com.pocketmind.data.ToolLogEntity
import org.json.JSONObject
import java.time.Clock
import java.util.Locale

enum class ToolPermission { LOCAL_READ, LOCAL_WRITE }

data class ToolResult(val json: String, val succeeded: Boolean) {
    companion object {
        fun success(payload: JSONObject = JSONObject()): ToolResult =
            ToolResult(JSONObject().put("ok", true).put("data", payload).toString(), true)
        fun failure(message: String): ToolResult =
            ToolResult(JSONObject().put("ok", false).put("error", message.take(160)).toString(), false)
    }
}

interface PocketTool {
    val name: String
    val description: String
    val permission: ToolPermission
    suspend fun execute(arguments: JSONObject): JSONObject
}

/** Local-only tool registry. Every attempt is logged with redacted arguments and a bounded result. */
class ToolRegistry(
    private val dao: PocketMindDao,
    private val clock: Clock = Clock.systemDefaultZone()
) {
    private val tools: Map<String, PocketTool> = listOf(
        CalculatorTool(dao),
        ParseTimeTool(clock),
        MemorySaveTool(dao, clock),
        MemoryRecallTool(dao),
        ReminderTool(dao, clock),
        AlarmTool(dao, clock),
        TimerTool(dao, clock)
    ).associateBy { it.name }

    fun definitions(): List<JSONObject> = tools.values.map {
        JSONObject()
            .put("name", it.name)
            .put("description", it.description)
            .put("permission", it.permission.name.lowercase(Locale.ROOT))
            .put("requires_confirmation", it.permission == ToolPermission.LOCAL_WRITE)
    }

    fun permissionFor(name: String): ToolPermission? = tools[name]?.permission

    suspend fun execute(
        name: String,
        arguments: JSONObject,
        confirmed: Boolean = false
    ): ToolResult {
        val tool = tools[name] ?: return ToolResult.failure("Unknown tool")
        var result = ToolResult.failure("Tool failed")
        try {
            require(tool.permission != ToolPermission.LOCAL_WRITE || confirmed) {
                "Confirmation required before this tool can change local data"
            }
            result = ToolResult.success(tool.execute(arguments))
        } catch (error: Exception) {
            result = ToolResult.failure(error.message ?: "Invalid tool arguments")
        }
        runCatching {
            dao.insertToolLog(
                ToolLogEntity(
                    toolName = name.take(64),
                    arguments = PrivacyRedactor.redact(arguments.toString()).take(1000),
                    resultSummary = PrivacyRedactor.redact(result.json).take(500),
                    createdAt = clock.millis(),
                    succeeded = result.succeeded
                )
            )
        }
        return result
    }
}

private class CalculatorTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "calculator"
    override val description = "Evaluate a bounded arithmetic expression."
    override val permission = ToolPermission.LOCAL_WRITE
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val expression = arguments.requiredString("expression", 256)
        val answer = Calculator.evaluate(expression)
        dao.insertCalc(CalcHistoryEntity(expression = PrivacyRedactor.redact(expression), result = answer))
        return JSONObject().put("result", answer)
    }
}

private class ParseTimeTool(private val clock: Clock) : PocketTool {
    override val name = "parse_time"
    override val description = "Parse a local natural-language time range into epoch milliseconds."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val range = LocalTimeParser.parse(arguments.requiredString("expression", 128), clock)
        return JSONObject().put("start_ms", range.startMillis).put("end_ms", range.endMillis)
    }
}

private class MemorySaveTool(private val dao: PocketMindDao, private val clock: Clock) : PocketTool {
    override val name = "memory_save"
    override val description = "Save or replace a short local memory by key."
    override val permission = ToolPermission.LOCAL_WRITE
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val key = arguments.requiredString("key", 80)
        val value = PrivacyRedactor.redact(arguments.requiredString("value", 500))
        require(key.isNotBlank() && value.isNotBlank()) { "Key and value are required" }
        val existing = dao.findMemory(key)
        if (existing == null) dao.insertMemory(MemoryEntity(key = key, value = value, updatedAt = clock.millis()))
        else dao.updateMemory(existing.copy(value = value, updatedAt = clock.millis()))
        return JSONObject().put("saved", true).put("key", key)
    }
}

private class MemoryRecallTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "memory_recall"
    override val description = "Recall a local memory by exact key."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val key = arguments.requiredString("key", 80)
        val item = dao.findMemory(key)
        return JSONObject().put("found", item != null).put("key", key)
            .put("value", item?.value ?: JSONObject.NULL)
    }
}

private class ReminderTool(private val dao: PocketMindDao, private val clock: Clock) : PocketTool {
    override val name = "set_reminder"
    override val description = "Persist a reminder title and future natural-language time."
    override val permission = ToolPermission.LOCAL_WRITE
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val title = arguments.requiredString("title", 120)
        val whenText = arguments.requiredString("when", 128)
        val trigger = LocalTimeParser.parse(whenText, clock).startMillis
        require(trigger > clock.millis()) { "Reminder time must be in the future" }
        val id = dao.insertReminder(ReminderEntity(
            title = PrivacyRedactor.redact(title), triggerAt = trigger, createdAt = clock.millis()
        ))
        return JSONObject().put("id", id).put("trigger_at", trigger)
    }
}

private class AlarmTool(private val dao: PocketMindDao, private val clock: Clock) : PocketTool {
    override val name = "set_alarm"
    override val description = "Persist an alarm label and future natural-language time."
    override val permission = ToolPermission.LOCAL_WRITE
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val label = arguments.requiredString("label", 120)
        val whenText = arguments.requiredString("when", 128)
        val trigger = LocalTimeParser.parse(whenText, clock).startMillis
        require(trigger > clock.millis()) { "Alarm time must be in the future" }
        val id = dao.insertAlarm(AlarmEntity(label = PrivacyRedactor.redact(label), triggerAt = trigger))
        return JSONObject().put("id", id).put("trigger_at", trigger).put("is_timer", false)
    }
}

private class TimerTool(private val dao: PocketMindDao, private val clock: Clock) : PocketTool {
    override val name = "set_timer"
    override val description = "Persist a timer for 1 to 10080 minutes from now."
    override val permission = ToolPermission.LOCAL_WRITE
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val minutes = arguments.optInt("minutes", -1)
        require(minutes in 1..10080) { "Minutes must be between 1 and 10080" }
        val label = if (arguments.has("label")) arguments.requiredString("label", 120) else "Timer"
        val trigger = clock.millis() + minutes * 60_000L
        val id = dao.insertAlarm(AlarmEntity(
            label = PrivacyRedactor.redact(label), triggerAt = trigger, isTimer = true
        ))
        return JSONObject().put("id", id).put("trigger_at", trigger).put("is_timer", true)
    }
}

private fun JSONObject.requiredString(key: String, maxLength: Int): String {
    val value = optString(key, "").trim()
    require(value.isNotEmpty() && value.length <= maxLength) { "Invalid '$key' (maximum $maxLength characters)" }
    return value
}
