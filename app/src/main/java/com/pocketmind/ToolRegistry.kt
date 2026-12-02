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
        TimerTool(dao, clock),
        RecentNotificationsTool(dao),
        RecentSmsTool(dao),
        RecentCallsTool(dao),
        InboxSummaryTool(dao),
        ToolLogReadTool(dao)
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


private class RecentNotificationsTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "recent_notifications"
    override val description = "Read up to 10 recently captured notifications with sensitive text redacted."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val limit = arguments.optInt("limit", 10).also { require(it in 1..10) { "Limit must be 1 to 10" } }
        val items = dao.recentNotifications(limit)
        val rows = org.json.JSONArray()
        items.forEach { item ->
            rows.put(JSONObject()
                .put("app", CaptureSanitizer.safeText(item.appName, 80))
                .put("title", CaptureSanitizer.safeText(item.title, 160))
                .put("body", CaptureSanitizer.safeText(item.body, 500))
                .put("received_at", item.receivedAt)
                .put("unread", !item.isRead))
        }
        return JSONObject().put("count", items.size).put("items", rows)
    }
}

private class RecentSmsTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "recent_sms"
    override val description = "Read up to 10 recent locally captured SMS messages with sensitive text redacted."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val limit = arguments.optInt("limit", 10).also { require(it in 1..10) { "Limit must be 1 to 10" } }
        val items = dao.recentSms(limit)
        val rows = org.json.JSONArray()
        items.forEach { item ->
            rows.put(JSONObject()
                .put("sender", CaptureSanitizer.safeText(item.contactName ?: item.address, 80))
                .put("body", CaptureSanitizer.safeText(item.body, 500))
                .put("received_at", item.receivedAt))
        }
        return JSONObject().put("count", items.size).put("items", rows)
    }
}

private class RecentCallsTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "recent_calls"
    override val description = "Read up to 10 recent locally captured call records."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val limit = arguments.optInt("limit", 10).also { require(it in 1..10) { "Limit must be 1 to 10" } }
        val items = dao.recentCalls(limit)
        val rows = org.json.JSONArray()
        items.forEach { item ->
            rows.put(JSONObject()
                .put("contact", CaptureSanitizer.safeText(item.contactName ?: item.number, 80))
                .put("date", item.date)
                .put("duration_seconds", item.durationSeconds.coerceAtLeast(0))
                .put("type", item.callType))
        }
        return JSONObject().put("count", items.size).put("items", rows)
    }
}

private class InboxSummaryTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "inbox_summary"
    override val description = "Return bounded counts and newest-item timestamps for captured notifications, SMS, and calls."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject = JSONObject()
        .put("notifications", dao.countNotifications())
        .put("unread_notifications", dao.countUnreadNotifications())
        .put("sms", dao.countSms())
        .put("calls", dao.countCalls())
        .put("latest_notification_at", dao.recentNotifications(1).firstOrNull()?.receivedAt ?: JSONObject.NULL)
        .put("latest_sms_at", dao.recentSms(1).firstOrNull()?.receivedAt ?: JSONObject.NULL)
        .put("latest_call_at", dao.recentCalls(1).firstOrNull()?.date ?: JSONObject.NULL)
}

private class ToolLogReadTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "recent_tool_log"
    override val description = "Read up to 10 recent tool execution records; arguments and results are redacted and bounded."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val limit = arguments.optInt("limit", 10).also { require(it in 1..10) { "Limit must be 1 to 10" } }
        val items = dao.recentToolLog(limit)
        val rows = org.json.JSONArray()
        items.forEach { item ->
            rows.put(JSONObject()
                .put("tool", item.toolName.take(64))
                .put("arguments", PrivacyRedactor.redact(item.arguments).take(300))
                .put("result", PrivacyRedactor.redact(item.resultSummary).take(300))
                .put("created_at", item.createdAt)
                .put("succeeded", item.succeeded))
        }
        return JSONObject().put("count", items.size).put("items", rows)
    }
}


private class RecentNotificationsTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "recent_notifications"
    override val description = "Read up to 10 recently captured notifications, with privacy redaction."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val rows = dao.recentNotifications(arguments.optInt("limit", 5).coerceIn(1, 10))
        val items = org.json.JSONArray()
        rows.forEach { row -> items.put(JSONObject().put("app", PrivacyRedactor.redact(row.appName).take(80))
            .put("title", PrivacyRedactor.redact(row.title).take(240)).put("body", PrivacyRedactor.redact(row.body).take(500))
            .put("received_at", row.receivedAt).put("unread", !row.isRead)) }
        return JSONObject().put("count", rows.size).put("items", items)
    }
}
private class RecentSmsTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "recent_sms"
    override val description = "Read up to 10 recently captured SMS messages, with privacy redaction."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val rows = dao.recentSms(arguments.optInt("limit", 5).coerceIn(1, 10))
        val items = org.json.JSONArray()
        rows.forEach { row -> items.put(JSONObject().put("sender", PrivacyRedactor.redact(row.contactName ?: row.address).take(80))
            .put("body", PrivacyRedactor.redact(row.body).take(500)).put("received_at", row.receivedAt)) }
        return JSONObject().put("count", rows.size).put("items", items)
    }
}
private class RecentCallsTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "recent_calls"
    override val description = "Read up to 10 recent call-log entries, with privacy redaction."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val rows = dao.recentCalls(arguments.optInt("limit", 5).coerceIn(1, 10))
        val items = org.json.JSONArray()
        rows.forEach { row -> items.put(JSONObject().put("contact", PrivacyRedactor.redact(row.contactName ?: row.number).take(80))
            .put("date", row.date).put("duration_seconds", row.durationSeconds.coerceIn(0, 86400)).put("type", row.callType)) }
        return JSONObject().put("count", rows.size).put("items", items)
    }
}
private class InboxSummaryTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "inbox_summary"
    override val description = "Summarize recent locally captured notifications, SMS messages, and calls."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val notifications = dao.recentNotifications(5); val sms = dao.recentSms(5); val calls = dao.recentCalls(5)
        return JSONObject().put("notifications", notifications.size).put("sms", sms.size).put("calls", calls.size)
            .put("latest_notification", notifications.firstOrNull()?.let { PrivacyRedactor.redact(it.appName + ": " + it.title).take(160) } ?: JSONObject.NULL)
            .put("latest_sms", sms.firstOrNull()?.let { PrivacyRedactor.redact(it.body).take(160) } ?: JSONObject.NULL)
            .put("latest_call", calls.firstOrNull()?.let { PrivacyRedactor.redact(it.contactName ?: it.number).take(80) } ?: JSONObject.NULL)
    }
}
private class RecentToolLogTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "recent_tool_log"
    override val description = "Read up to 20 recent tool execution records; arguments and results are redacted."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val rows = dao.recentToolLog(arguments.optInt("limit", 10).coerceIn(1, 20))
        val items = org.json.JSONArray()
        rows.forEach { row -> items.put(JSONObject().put("tool", row.toolName.take(64))
            .put("arguments", PrivacyRedactor.redact(row.arguments).take(240))
            .put("result", PrivacyRedactor.redact(row.resultSummary).take(240))
            .put("succeeded", row.succeeded).put("created_at", row.createdAt)) }
        return JSONObject().put("count", rows.size).put("items", items)
    }
}
