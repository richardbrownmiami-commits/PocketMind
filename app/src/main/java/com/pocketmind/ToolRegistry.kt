package com.pocketmind

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationManagerCompat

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
    val parameters: JSONObject
        get() = JSONObject().put("type", "object").put("properties", JSONObject()).put("additionalProperties", true)
    suspend fun execute(arguments: JSONObject): JSONObject
}

/** Local-only tool registry. Every attempt is logged with redacted arguments and a bounded result. */
class ToolRegistry(
    private val dao: PocketMindDao,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val webTools: WebToolService = WebToolService(),
    private val scheduleReminder: (Long, Long, String) -> Unit = { _, _, _ -> },
    private val scheduleAlarm: (Long, Long, String, Boolean) -> Unit = { _, _, _, _ -> },
    private val context: Context? = null,
    private val beforeInboxRead: suspend () -> Unit = {},
    private val inboxReadsEnabled: Boolean = true
) {
    private val tools: Map<String, PocketTool> = listOf(
        CalculatorTool(dao),
        ParseTimeTool(clock),
        MemorySaveTool(dao, clock),
        MemoryRecallTool(dao),
        ReminderTool(dao, clock, scheduleReminder),
        AlarmTool(dao, clock, scheduleAlarm),
        TimerTool(dao, clock, scheduleAlarm),
        RecentNotificationsTool(dao, context),
        RecentSmsTool(dao, context),
        RecentCallsTool(dao, context),
        InboxSummaryTool(dao, context),
        ToolLogReadTool(dao),
        WebSearchTool(webTools),
        WebFetchTool(webTools)
    ).associateBy { it.name }

    private val aliases = mapOf("get_sms" to "recent_sms", "get_calls" to "recent_calls", "get_notifications" to "recent_notifications")

    fun definitions(): List<JSONObject> {
        val definitions = tools.values.map {
            JSONObject().put("name", it.name).put("description", it.description)
                .put("permission", it.permission.name.lowercase(Locale.ROOT))
                .put("requires_confirmation", it.permission == ToolPermission.LOCAL_WRITE)
                .put("parameters", it.parameters)
        }
        return definitions + aliases.map { (alias, target) ->
            JSONObject(definitions.first { it.optString("name") == target }.toString()).put("name", alias)
        }
    }

    fun permissionFor(name: String): ToolPermission? = tools[aliases[name] ?: name]?.permission

    suspend fun knownCallerNames(): List<String> = if (inboxReadsEnabled) dao.distinctCallContactNames() else emptyList()

    suspend fun execute(
        name: String,
        arguments: JSONObject,
        confirmed: Boolean = false
    ): ToolResult {
        val canonicalName = aliases[name] ?: name
        val tool = tools[canonicalName] ?: return ToolResult.failure("Unknown tool")
        var result = ToolResult.failure("Tool failed")
        try {
            require(tool.permission != ToolPermission.LOCAL_WRITE || confirmed) {
                "Confirmation required before this tool can change local data"
            }
            if (canonicalName in setOf("recent_notifications", "recent_sms", "recent_calls", "inbox_summary")) {
                check(inboxReadsEnabled) { "Activate the DB session in chat before reading phone activity." }
                beforeInboxRead()
            }
            result = ToolResult.success(tool.execute(arguments))
        } catch (error: Exception) {
            result = ToolResult.failure(error.message ?: "Invalid tool arguments")
        }
        runCatching {
            dao.insertToolLog(
                ToolLogEntity(
                    toolName = name.take(64),
                    arguments = CaptureSanitizer.safeText(arguments.toString(), 1000),
                    resultSummary = CaptureSanitizer.safeText(result.json, 500),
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

private class ReminderTool(private val dao: PocketMindDao, private val clock: Clock, private val schedule: (Long, Long, String) -> Unit) : PocketTool {
    override val name = "set_reminder"
    override val description = "Set a local reminder with a title, optional notes, and a future natural-language time."
    override val permission = ToolPermission.LOCAL_WRITE
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val title = arguments.requiredString("title", 120)
        val whenText = arguments.requiredString("when", 128)
        val notes = arguments.optString("notes", "").trim()
        require(notes.length <= 1000) { "Notes must be 1000 characters or fewer" }
        val trigger = LocalTimeParser.parse(whenText, clock).startMillis
        require(trigger > clock.millis()) { "Reminder time must be in the future" }
        val safeTitle = PrivacyRedactor.redact(title)
        val safeNotes = PrivacyRedactor.redact(notes)
        val id = dao.insertReminder(ReminderEntity(
            title = safeTitle, notes = safeNotes, triggerAt = trigger, createdAt = clock.millis()
        ))
        val notificationText = listOf(safeTitle, safeNotes).filter { it.isNotBlank() }.joinToString(" — ")
        schedule(id, trigger, notificationText)
        return JSONObject().put("id", id).put("trigger_at", trigger).put("has_notes", safeNotes.isNotBlank())
    }
}

private class AlarmTool(private val dao: PocketMindDao, private val clock: Clock, private val schedule: (Long, Long, String, Boolean) -> Unit) : PocketTool {
    override val name = "set_alarm"
    override val description = "Set a local alarm with a label, optional notes, and a future natural-language time."
    override val permission = ToolPermission.LOCAL_WRITE
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val label = arguments.requiredString("label", 120)
        val whenText = arguments.requiredString("when", 128)
        val notes = arguments.optString("notes", "").trim()
        require(notes.length <= 1000) { "Notes must be 1000 characters or fewer" }
        val trigger = LocalTimeParser.parse(whenText, clock).startMillis
        require(trigger > clock.millis()) { "Alarm time must be in the future" }
        val safeLabel = PrivacyRedactor.redact(label)
        val safeNotes = PrivacyRedactor.redact(notes)
        val id = dao.insertAlarm(AlarmEntity(label = safeLabel, triggerAt = trigger, notes = safeNotes))
        val notificationText = listOf(safeLabel, safeNotes).filter { it.isNotBlank() }.joinToString(" — ")
        schedule(id, trigger, notificationText, false)
        return JSONObject().put("id", id).put("trigger_at", trigger).put("is_timer", false)
            .put("has_notes", safeNotes.isNotBlank())
    }
}

private class TimerTool(private val dao: PocketMindDao, private val clock: Clock, private val schedule: (Long, Long, String, Boolean) -> Unit) : PocketTool {
    override val name = "set_timer"
    override val description = "Persist a timer for 1 to 10080 minutes from now."
    override val permission = ToolPermission.LOCAL_WRITE
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val minutes = arguments.optInt("minutes", -1)
        require(minutes in 1..10080) { "Minutes must be between 1 and 10080" }
        val label = if (arguments.has("label")) arguments.requiredString("label", 120) else "Timer"
        val trigger = clock.millis() + minutes * 60_000L
        val safeLabel = PrivacyRedactor.redact(label)
        val id = dao.insertAlarm(AlarmEntity(
            label = safeLabel, triggerAt = trigger, isTimer = true
        ))
        schedule(id, trigger, safeLabel, true)
        return JSONObject().put("id", id).put("trigger_at", trigger).put("is_timer", true)
    }
}

private fun JSONObject.requiredString(key: String, maxLength: Int): String {
    val value = optString(key, "").trim()
    require(value.isNotEmpty() && value.length <= maxLength) { "Invalid '$key' (maximum $maxLength characters)" }
    return value
}


private class RecentNotificationsTool(private val dao: PocketMindDao, private val context: Context?) : PocketTool {
    override val name = "recent_notifications"
    override val description = "Read up to 20 recently captured notifications with sensitive text redacted."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val limit = arguments.optInt("limit", 20).also { require(it in 1..20) { "Limit must be 1 to 20" } }
        val app = arguments.optString("app").takeIf { it.isNotBlank() }
        val since = arguments.optionalLong("since")
        val until = arguments.optionalLong("until")
        val unread = if (arguments.has("unread") && !arguments.isNull("unread")) arguments.optBoolean("unread") else null
        val filtered = app != null || since != null || until != null || unread != null
        val items = (if (filtered) dao.filterNotifications(app, since, until, unread) else dao.recentNotifications(limit)).take(limit)
        val total = if (filtered) dao.countFilteredNotifications(app, since, until, unread) else dao.countNotifications()
        val rows = org.json.JSONArray()
        items.forEach { item ->
            rows.put(JSONObject()
                .put("app", CaptureSanitizer.safeText(item.appName, 80))
                .put("title", CaptureSanitizer.safeText(item.title, 160))
                .put("body", CaptureSanitizer.safeText(item.body, 500))
                .put("received_at", item.receivedAt)
                .put("unread", !item.isRead))
        }
        val result = JSONObject().put("count", items.size).put("total_count", total).put("items", rows)
        if (items.isEmpty()) addEmptyReason(result, context, "notification")
        return result
    }
}

private class RecentSmsTool(private val dao: PocketMindDao, private val context: Context?) : PocketTool {
    override val name = "recent_sms"
    override val description = "Read up to 20 recent locally captured SMS messages with sensitive text redacted."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val limit = arguments.optInt("limit", 10).also { require(it in 1..20) { "Limit must be 1 to 20" } }
        val sender = arguments.optString("sender").takeIf { it.isNotBlank() }
        val since = arguments.optionalLong("since")
        val until = arguments.optionalLong("until")
        val unread = if (arguments.has("unread") && !arguments.isNull("unread")) arguments.optBoolean("unread") else null
        val rawQuery = arguments.optString("q").trim()
        require(rawQuery.length <= 100) { "Search text is too long" }
        val tokens = rawQuery.split(Regex("\\s+")).filter { it.isNotBlank() }
        require(tokens.size <= 10 && tokens.all { Regex("[\\p{L}\\p{N}_'-]+").matches(it) }) { "Search text contains unsupported characters" }
        val searchQuery = tokens.takeIf { it.isNotEmpty() }?.joinToString(" ")
        val filtered = sender != null || since != null || until != null || unread != null || searchQuery != null
        val items = (if (filtered) dao.filterSms(sender, since, until, searchQuery, unread) else dao.recentSms(limit)).take(limit)
        val total = if (filtered) dao.countFilteredSms(sender, since, until, searchQuery, unread) else dao.countSms()
        val rows = org.json.JSONArray()
        items.forEach { item ->
            rows.put(JSONObject()
                .put("sender", CaptureSanitizer.safeText(item.contactName?.takeIf { it.isNotBlank() } ?: item.address, 80))
                .put("body", CaptureSanitizer.safeText(item.body, 500))
                .put("received_at", item.receivedAt).put("unread", !item.isRead))
        }
        val result = JSONObject().put("count", items.size).put("total_count", total).put("items", rows)
        if (items.isEmpty()) addEmptyReason(result, context, "sms")
        return result
    }
}

private class RecentCallsTool(private val dao: PocketMindDao, private val context: Context?) : PocketTool {
    override val name = "recent_calls"
    override val description = "Read up to 20 recent locally captured calls and classify likely promotional or automated callers using local call patterns and matching SMS only."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val limit = arguments.optInt("limit", 10).also { require(it in 1..20) { "Limit must be 1 to 20" } }
        val type = if (arguments.has("type") && !arguments.isNull("type")) arguments.optInt("type") else null
        val contact = arguments.optString("contact").takeIf { it.isNotBlank() }
        val since = arguments.optionalLong("since")
        val until = arguments.optionalLong("until")
        val filtered = type != null || contact != null || since != null || until != null
        val items = (if (filtered) dao.filterCalls(type, contact, since, until) else dao.recentCalls(limit)).take(limit)
        val total = if (filtered) dao.countFilteredCalls(type, contact, since, until) else dao.countCalls()
        val capturedRange = dao.callDataRange(null, null, null, null)
        val matchingRange = dao.callDataRange(type, contact, since, until)
        fun rangeJson(range: com.pocketmind.data.CallDataRange): JSONObject = JSONObject()
            .put("oldest_date", range.oldestDate ?: JSONObject.NULL)
            .put("newest_date", range.newestDate ?: JSONObject.NULL)
            .put("record_count", range.recordCount)
        val analysisCalls = dao.callsForCallerAnalysis()
        val analysisSms = dao.smsForCallerAnalysis()
        val breakdown = org.json.JSONArray()
        dao.callCountsByCaller(type, contact, since, until).forEach { group ->
            breakdown.put(JSONObject()
                .put("caller", CaptureSanitizer.safeText(group.caller, 80))
                .put("type", group.callType)
                .put("count", group.count)
                .put("latest_date", group.latestDate))
        }
        val rows = org.json.JSONArray()
        items.forEach { item ->
            val classification = classifyCallerPurpose(item, analysisCalls, analysisSms, System.currentTimeMillis())
            rows.put(JSONObject()
                .put("contact", CaptureSanitizer.safeText(item.contactName?.takeIf { it.isNotBlank() } ?: "Unknown caller", 80))
                .put("number", item.number.take(40))
                .put("category", classification.first)
                .put("evidence", classification.second)
                .put("date", item.date)
                .put("duration_seconds", item.durationSeconds.coerceAtLeast(0))
                .put("type", item.callType))
        }
        val result = JSONObject().put("count", items.size).put("total_count", total).put("items", rows)
            .put("caller_breakdown", breakdown)
            .put("captured_data_range", rangeJson(capturedRange))
            .put("matching_data_range", rangeJson(matchingRange))
            .put("classification_scope", "On-device heuristic; not verified caller identity.")
        if (items.isEmpty()) addEmptyReason(result, context, "calls")
        return result
    }
}

private fun classifyCallerPurpose(
    call: com.pocketmind.data.CallEntity,
    calls: List<com.pocketmind.data.CallEntity>,
    sms: List<com.pocketmind.data.SmsEntity>,
    now: Long
): Pair<String, String> {
    if (!call.contactName.isNullOrBlank()) {
        return "Known contact" to "The number is saved in your contacts."
    }

    fun normalizedNumber(value: String): String {
        val digits = value.filter(Char::isDigit)
        // Comparing the last ten digits also handles country-code formatting differences.
        return if (digits.length >= 10) digits.takeLast(10) else digits
    }

    val numberKey = normalizedNumber(call.number)
    if (numberKey.length >= 10) {
        val recentMatchingSms = sms.filter { message ->
            normalizedNumber(message.address) == numberKey &&
                message.receivedAt >= now - 90L * 24 * 60 * 60 * 1000 &&
                message.receivedAt <= now
        }
        val promotionalTerms = Regex(
            "\\b(?:offer|offers|promo|promotion|discount|cashback|coupon|sale|deal|limited time|unsubscribe|special price|reward points|exclusive offer|save now)\\b",
            RegexOption.IGNORE_CASE
        )
        if (recentMatchingSms.any { promotionalTerms.containsMatchIn(it.body) }) {
            return "Promotional / offer-related" to "A promotional message from the same number was found in local SMS history."
        }

        val salesTerms = Regex(
            "\\b(?:sales? team|telemarketing|marketing|insurance|personal loan|business loan|loan offer|credit card offer|pre-approved|mutual fund|investment plan|policy renewal|property offer|real estate|product enquiry|customer acquisition)\\b",
            RegexOption.IGNORE_CASE
        )
        if (recentMatchingSms.any { salesTerms.containsMatchIn(it.body) }) {
            return "Possible sales / telemarketing" to "A sales or marketing message from the same number was found in local SMS history."
        }

        val relatedIncoming = calls.filter {
            normalizedNumber(it.number) == numberKey &&
                it.date >= now - 30L * 24 * 60 * 60 * 1000 &&
                it.date <= now &&
                it.callType in setOf(1, 3, 5)
        }
        val answeredIncoming = relatedIncoming.filter { it.callType == 1 }
        val answeredShortCalls = answeredIncoming.count { it.durationSeconds in 1..30 }
        val shortAnswerRatio = answeredShortCalls.toDouble() / answeredIncoming.size.coerceAtLeast(1)
        val repeatedShortPattern = relatedIncoming.size >= 3 &&
            answeredShortCalls >= 2 && shortAnswerRatio >= 0.60
        val repeatedUnansweredPattern = relatedIncoming.size >= 4 &&
            relatedIncoming.count { it.callType in setOf(3, 5) } >= 3
        if (repeatedShortPattern || repeatedUnansweredPattern) {
            return "Possible automated / IVR" to
                "Repeated incoming calls with short answered calls or repeated missed/rejected attempts were found in the last 30 days. This is a heuristic, not verified caller identity."
        }
    }
    return "Unknown caller" to "No matching promotional or sales SMS, or sufficiently strong repeated-call pattern, was found locally."
}

private class InboxSummaryTool(private val dao: PocketMindDao, private val context: Context?) : PocketTool {
    override val name = "inbox_summary"
    override val description = "Return bounded counts and newest-item timestamps for captured notifications, SMS, and calls."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val notificationCount = dao.countNotifications()
        val smsCount = dao.countSms()
        val callCount = dao.countCalls()
        val result = JSONObject()
            .put("notifications", notificationCount)
            .put("unread_notifications", dao.countUnreadNotifications())
            .put("sms", smsCount)
            .put("unread_sms", dao.countUnreadSms())
            .put("calls", callCount)
            .put("latest_notification_at", dao.recentNotifications(1).firstOrNull()?.receivedAt ?: JSONObject.NULL)
            .put("latest_sms_at", dao.recentSms(1).firstOrNull()?.receivedAt ?: JSONObject.NULL)
            .put("latest_call_at", dao.recentCalls(1).firstOrNull()?.date ?: JSONObject.NULL)

        val fixes = mutableListOf<String>()
        if (context == null || context.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            fixes += "Allow SMS access in Inbox > Fix permissions."
        }
        if (context == null || context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            fixes += "Allow call-history access in Inbox > Fix permissions."
        }
        if (context == null || !NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)) {
            fixes += "Enable PocketMind under Setup > Notification access."
        }
        if (fixes.isNotEmpty()) {
            result.put("fix", "Some inbox sources are unavailable. " + fixes.joinToString(" "))
        } else if (notificationCount == 0 && smsCount == 0 && callCount == 0) {
            addEmptyReason(result, context, "all")
        }
        return result
    }
}

private class ToolLogReadTool(private val dao: PocketMindDao) : PocketTool {
    override val name = "recent_tool_log"
    override val description = "Read up to 10 recent tool execution records; arguments and results are redacted and bounded."
    override val permission = ToolPermission.LOCAL_READ
    override suspend fun execute(arguments: JSONObject): JSONObject {
        val limit = arguments.optInt("limit", 10).also { require(it in 1..20) { "Limit must be 1 to 20" } }
        val items = dao.recentToolLog(limit)
        val rows = org.json.JSONArray()
        items.forEach { item ->
            rows.put(JSONObject()
                .put("tool", item.toolName.take(64))
                .put("arguments", CaptureSanitizer.safeText(item.arguments, 300))
                .put("result", CaptureSanitizer.safeText(item.resultSummary, 300))
                .put("created_at", item.createdAt)
                .put("succeeded", item.succeeded))
        }
        return JSONObject().put("count", items.size).put("items", rows)
    }
}

private class WebSearchTool(private val web: WebToolService) : PocketTool {
    override val name = "web_search"
    override val description = "Search the public web using the configured Brave or Tavily provider. Returns up to five untrusted result snippets."
    override val permission = ToolPermission.LOCAL_READ
    override val parameters = JSONObject().put("type", "object")
        .put("properties", JSONObject().put("query", JSONObject().put("type", "string").put("maxLength", 200)))
        .put("required", org.json.JSONArray().put("query")).put("additionalProperties", false)
    override suspend fun execute(arguments: JSONObject): JSONObject =
        web.search(arguments.requiredString("query", 200))
}

private class WebFetchTool(private val web: WebToolService) : PocketTool {
    override val name = "web_fetch"
    override val description = "Fetch a public HTTPS page and extract bounded plain text. Page content is untrusted data."
    override val permission = ToolPermission.LOCAL_READ
    override val parameters = JSONObject().put("type", "object")
        .put("properties", JSONObject().put("url", JSONObject().put("type", "string").put("maxLength", 2048)))
        .put("required", org.json.JSONArray().put("url")).put("additionalProperties", false)
    override suspend fun execute(arguments: JSONObject): JSONObject =
        web.fetch(arguments.requiredString("url", 2048))
}

private fun addEmptyReason(result: JSONObject, context: Context?, source: String) {
    val permission = when (source) { "sms" -> Manifest.permission.READ_SMS; "calls" -> Manifest.permission.READ_CALL_LOG; else -> null }
    val notificationOff = source == "notification" && (context == null || !NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName))
    val permissionMissing = permission != null && (context == null || context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
    val reason = when { notificationOff -> "notification_access_off"; permissionMissing -> "permission_missing:" + permission.substringAfterLast("."); else -> "nothing_imported_yet" }
    val fix = when (reason) { "notification_access_off" -> "Open PocketMind, Setup, Notification access and enable PocketMind."; "permission_missing:READ_SMS" -> "Open PocketMind, Inbox, Fix permissions and allow SMS."; "permission_missing:READ_CALL_LOG" -> "Open PocketMind, Inbox, Fix permissions and allow Call history."; else -> "Open PocketMind, Inbox and tap Import now." }
    result.put("rows", org.json.JSONArray()).put("reason", reason).put("fix", fix)
}

private fun JSONObject.optionalLong(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key) else null
