package com.pocketmind

import org.json.JSONObject
import java.time.Clock
import java.util.Locale

private const val STRUCTURED_EVENT_PREFIX = "PM_EVENT_V1:"
private fun structuredEventResponse(title: String, summary: String, period: String, events: org.json.JSONArray): String =
    STRUCTURED_EVENT_PREFIX + JSONObject().put("title", title).put("summary", summary).put("period", period).put("events", events).toString()

enum class LocalIntentKind { CALLS, SMS, NOTIFICATIONS, INBOX_SUMMARY, CALCULATION }
enum class LocalQueryAction { LIST, COUNT, LATEST, SEARCH }

data class LocalIntent(
    val kind: LocalIntentKind,
    val datePhrase: String? = null,
    val contact: String? = null,
    val callType: Int? = null,
    val expression: String? = null,
    val source: String? = null,
    val unreadOnly: Boolean = false,
    val action: LocalQueryAction = LocalQueryAction.LIST,
    val searchText: String? = null,
    val yesNoQuestion: Boolean = false
)

data class LocalEngineResult(
    val handled: Boolean,
    val response: String? = null,
    val nextContext: LocalIntent? = null
)

/**
 * The only conversation-vs-device-data routing layer.
 *
 * It first recognizes a stored-data entity (calls, SMS, notifications, Inbox), then extracts
 * query intent and available slots (person/sender, app/source, time, call type). It does not
 * recognize complete question phrases and never creates SQL from user text.
 */
class LocalQuestionParser {
    private val datePhrases = listOf(
        "day before yesterday", "yesterday evening", "yesterday morning", "this morning",
        "this afternoon", "last night", "last week", "this week", "last month", "this month",
        "yesterday", "today", "tonight", "last hour", "past hour", "this evening",
        "since morning", "since noon", "since evening"
    )

    fun parse(text: String, previous: LocalIntent? = null, knownCallerNames: List<String> = emptyList()): LocalIntent? {
        if (text.isBlank() || text.length > 4000) return null
        val normalized = text.lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace(Regex("[\\t\\r\\n]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        parseCalculation(normalized)?.let {
            return LocalIntent(LocalIntentKind.CALCULATION, expression = it)
        }

        // Notification-only conversational follow-ups. This context is supplied by ChatViewModel
        // only while the DB session is active; unrelated chat must never inherit device-query state.
        if (previous?.kind == LocalIntentKind.NOTIFICATIONS) {
            val appFollowUp = Regex("^(?:what about|how about)\\s+([a-z][a-z0-9 ._-]{1,35})[?.!]*$")
                .matchEntire(normalized)
            if (appFollowUp != null && appFollowUp.groupValues[1].trim() !in datePhrases) {
                return previous.copy(source = appFollowUp.groupValues[1].trim(), action = LocalQueryAction.LIST)
            }
            if (Regex("^(?:only\\s+)?(?:the\\s+)?unread(?:\\s+ones|\\s+notifications?)?[?.!]*$").matches(normalized)) {
                return previous.copy(unreadOnly = true, action = LocalQueryAction.LIST)
            }
            if (Regex("^(?:(?:show|list)\\s+)?(?:all|everything)(?:\\s+notifications?)?[?.!]*$").matches(normalized)) {
                return previous.copy(unreadOnly = false, action = LocalQueryAction.LIST)
            }
            if (Regex("^(?:(?:show|get|give me)\\s+)?(?:the\\s+)?(?:latest|newest|most recent)(?:\\s+one|\\s+notification)?[?.!]*$").matches(normalized)) {
                return previous.copy(action = LocalQueryAction.LATEST)
            }
            if (Regex("^(?:how many|count)(?:\\s+(?:of\\s+)?(?:them|those|these|notifications?))?[?.!]*$").matches(normalized)) {
                return previous.copy(action = LocalQueryAction.COUNT)
            }
            if (Regex("^(?:show|list|display)\\s+(?:me\\s+)?(?:the\\s+)?(?:notifications?|them|those)[?.!]*$").matches(normalized)) {
                return previous.copy(action = LocalQueryAction.LIST)
            }
        }

        val followUp = Regex("^(?:and |what about |how about |since )?(day before yesterday|yesterday evening|yesterday morning|today|yesterday|this morning|this afternoon|this evening|last night|last week|this week|last month|this month|since morning|since noon|since evening)\\??$")
            .matchEntire(normalized)
        if (previous != null && previous.kind != LocalIntentKind.CALCULATION && followUp != null) {
            return previous.copy(datePhrase = followUp.groupValues[1])
        }

        // Prefer the combined Inbox entity before matching its component words.
        val kind = when {
            Regex("\\b(?:inbox|messages and calls)\\b").containsMatchIn(normalized) -> LocalIntentKind.INBOX_SUMMARY
            Regex("\\b(?:calls?|called|calling|rang|ring|call log|call history)\\b").containsMatchIn(normalized) -> LocalIntentKind.CALLS
            Regex("\\b(?:sms|texts?|text messages?|messages?|messaged|texted)\\b").containsMatchIn(normalized) -> LocalIntentKind.SMS
            Regex("\\b(?:notifications?|alerts?)\\b").containsMatchIn(normalized) -> LocalIntentKind.NOTIFICATIONS
            else -> return null
        }

        // Definitions, explanations, advice, and statements are conversational even when
        // they mention a local-data entity. Only retrieval-shaped requests reach the DB layer.
        val conceptualDefinition =
            Regex("^(?:what is|what's|whats)\\s+(?:(?:a|an|the)\\s+)?(?:sms|text messages?|texts?|calls?|call logs?|call history|notifications?|alerts?|inbox)\\b")
                .containsMatchIn(normalized) ||
            Regex("^what are\\s+(?:sms|text messages?|texts?|calls?|call logs?|call history|notifications?|alerts?|inboxes)\\b")
                .containsMatchIn(normalized)
        val explanationRequest = Regex(
            "^(?:why\\b|how do\\b|how does\\b|can you explain\\b|could you explain\\b|explain\\b|tell me about\\b)"
        ).containsMatchIn(normalized)
        if (conceptualDefinition || explanationRequest) return null

        val adviceRequest = Regex(
            "^(?:how do i\\b|how can i\\b|where can i\\b|where do i\\b|what should i\\b|who should i\\b|when should i\\b|should i\\b|can i\\b|could i\\b|where should i\\b)"
        ).containsMatchIn(normalized)
        if (adviceRequest) return null

        val explicitAction = Regex(
            "^(?:please\\s+)?(?:show|check|list|find|read|open|get|fetch|display|retrieve|search|count|summari[sz]e|overview|give me)\\b"
        ).containsMatchIn(normalized) || Regex(
            "^(?:can|could|would) you (?:please )?(?:show|check|list|find|read|open|get|fetch|display|retrieve|search|count|summari[sz]e)\\b"
        ).containsMatchIn(normalized)

        val eventQuestion = Regex(
            "\\b(?:called|call|rang|texted|messaged|sent|received|got|missed|notifications?|alerts?|calls?|texts?|sms|text messages?|messages?)\\b"
        ).containsMatchIn(normalized)
        val questionLead = Regex(
            "^(?:did|does|do|has|have|was|were|any|is there|are there|how many|who|what|which|when|where)\\b"
        ).containsMatchIn(normalized)
        val inboxQuestion = kind == LocalIntentKind.INBOX_SUMMARY && Regex(
            "^(?:what(?:'s| is)\\s+(?:in|inside|my)\\b|how many\\b|any\\b|do i have\\b|is there\\b|are there\\b|can you show\\b|could you show\\b)"
        ).containsMatchIn(normalized)
        val questionIntent = (questionLead && eventQuestion) || inboxQuestion
        val latestIntent = Regex("\\b(?:latest|recent|last)\\b").containsMatchIn(normalized) &&
            Regex("\\b(?:my|me|i|mine)\\b").containsMatchIn(normalized)
        if (!explicitAction && !questionIntent && !latestIntent) return null

        val durationPhrase = Regex("\\b(?:last|past)\\s+\\d{1,5}\\s+(?:hours?|minutes?|days?)\\b").find(normalized)?.value
        val date = durationPhrase
            ?: LocalDateRangeParser.extractExpression(normalized)
            ?: datePhrases.firstOrNull {
                Regex("\\b" + Regex.escape(it) + "\\b").containsMatchIn(normalized)
            }
        val missed = Regex("\\bmissed\\b|\\bdidn't answer\\b|\\bdid not answer\\b").containsMatchIn(normalized)
        val contact = extractPerson(normalized, kind, knownCallerNames)
        val source = if (kind == LocalIntentKind.NOTIFICATIONS) extractSource(normalized) else null
        val action = when {
            Regex("\\b(?:how many|count|number of)\\b").containsMatchIn(normalized) -> LocalQueryAction.COUNT
            Regex("\\b(?:latest|newest|most recent)\\b").containsMatchIn(normalized) -> LocalQueryAction.LATEST
            Regex("\\b(?:search|find|containing)\\b").containsMatchIn(normalized) -> LocalQueryAction.SEARCH
            else -> LocalQueryAction.LIST
        }
        val searchText = if (action == LocalQueryAction.SEARCH && kind == LocalIntentKind.SMS) {
            Regex("\\b(?:for|containing|about)\\s+(.+?)(?:\\s+(?:today|yesterday|this morning|last night))?\\??$")
                .find(normalized)?.groupValues?.get(1)?.trim()?.takeIf { it.length in 1..100 && it.split(Regex("\\s+")).size <= 10 }
        } else null
        if (action == LocalQueryAction.SEARCH && searchText == null) return null
        if (action == LocalQueryAction.SEARCH && kind != LocalIntentKind.SMS) return null

        return LocalIntent(
            kind = kind,
            datePhrase = date,
            contact = contact,
            callType = if (kind != LocalIntentKind.CALLS) null else when {
                missed -> android.provider.CallLog.Calls.MISSED_TYPE
                Regex("\\b(?:rejected|declined)\\b").containsMatchIn(normalized) -> android.provider.CallLog.Calls.REJECTED_TYPE
                Regex("\\bblocked\\b").containsMatchIn(normalized) -> android.provider.CallLog.Calls.BLOCKED_TYPE
                Regex("\\b(?:received|incoming|answered)\\b").containsMatchIn(normalized) -> android.provider.CallLog.Calls.INCOMING_TYPE
                Regex("\\b(?:outgoing|dialled|dialed|placed)\\b").containsMatchIn(normalized) -> android.provider.CallLog.Calls.OUTGOING_TYPE
                else -> null
            },
            source = source,
            unreadOnly = Regex("\\bunread\\b|\\bnot read\\b|\\bhaven't read\\b|\\bhave not read\\b").containsMatchIn(normalized),
            action = action,
            searchText = searchText,
            yesNoQuestion = kind == LocalIntentKind.CALLS && Regex("^(?:did|does|do|has|have|was|were|is there|are there|any)\\b").containsMatchIn(normalized)
        )
    }

    private fun extractPerson(text: String, kind: LocalIntentKind, knownCallerNames: List<String>): String? {
        if (kind == LocalIntentKind.NOTIFICATIONS || kind == LocalIntentKind.INBOX_SUMMARY) return null
        if (kind == LocalIntentKind.CALLS) {
            val matchedName = knownCallerNames.asSequence()
                .map { it.trim() }
                .filter { it.length >= 2 }
                .sortedByDescending { it.length }
                .firstOrNull { name ->
                    Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(name.lowercase(Locale.ROOT)) + "(?![\\p{L}\\p{N}])")
                        .containsMatchIn(text)
                }
            if (matchedName != null) return matchedName
        }
        val patterns = listOf(
            Regex("\\b(?:from|by|with)\\s+([a-z][a-z0-9_' -]{1,35}?)(?=\\s+(?:today|yesterday|this|last|on|at|in)\\b|[?.!,]|$)"),
            Regex("\\b(?:did|does|has|have)\\s+(.+?)\\s+(?:try to )?(?:call|ring)\\b")
        )
        return patterns.firstNotNullOfOrNull { pattern ->
            pattern.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it !in setOf("me", "i", "my", "anyone", "someone", "anybody", "somebody") }
        }
    }

    private fun extractSource(text: String): String? {
        val match = Regex("\\b(?:from|on|via)\\s+([a-z][a-z0-9 ._-]{1,35}?)(?=\\s+(?:today|yesterday|this|last|with|and)\\b|[?.!,]|$)")
            .find(text) ?: return null
        return match.groupValues[1].trim().takeIf { it !in setOf("me", "my phone", "my device") }
    }

    private fun parseCalculation(text: String): String? {
        val prefix = Regex("^(?:what is|what's|whats|calculate|compute|work out|how much is)\\s+")
        var expression = prefix.replaceFirst(text.removeSuffix("?").trim(), "")
        expression = expression
            .replace(Regex("\\bpercent(?:age)?\\b"), "%")
            .replace(Regex("\\bplus\\b"), "+")
            .replace(Regex("\\bminus\\b"), "-")
            .replace(Regex("\\b(?:times|multiplied by)\\b"), "*")
            .replace(Regex("\\b(?:divided by)\\b"), "/")
            .trim()
        if (!Regex("^[0-9\\s().+*/×÷%^%-]+(?:of[0-9\\s().+*/×÷%^%-]+)?$", RegexOption.IGNORE_CASE).matches(expression)) return null
        if (Regex("\\d").findAll(expression).count() < 2) return null
        if (!Regex("[+*/×÷%^%-]|\\bof\\b").containsMatchIn(expression)) return null
        return expression.takeIf { it.length <= 256 }
    }
}

/** Executes only typed, whitelisted Room-backed queries and formats their local results. */
class LocalAnswerEngine(
    private val registry: ToolRegistry,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val parser: LocalQuestionParser = LocalQuestionParser()
) {
    suspend fun answer(text: String, previous: LocalIntent? = null): LocalEngineResult {
        val needsCallerNames = Regex("\\b(?:calls?|called|calling|rang|ring|call log|call history)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val callerNames = if (needsCallerNames) registry.knownCallerNames() else emptyList()
        val query = parser.parse(text, previous, callerNames) ?: return LocalEngineResult(handled = false)
        return answerPlanned(query)
    }

    /** Execute only a validated intent produced by the embedded Python planner. */
    suspend fun answerPlanned(query: LocalIntent): LocalEngineResult {
        return try {
            val response = when (query.kind) {
                LocalIntentKind.CALCULATION -> "The answer is ${Calculator.evaluate(query.expression!!)}."
                LocalIntentKind.CALLS -> answerCalls(query)
                LocalIntentKind.SMS -> answerSms(query)
                LocalIntentKind.NOTIFICATIONS -> answerNotifications(query)
                LocalIntentKind.INBOX_SUMMARY -> answerSummary()
            }
            LocalEngineResult(true, response, query.takeIf { it.kind != LocalIntentKind.CALCULATION })
        } catch (_: Exception) {
            LocalEngineResult(true, "I couldn't complete that local lookup. Please try asking in a different way.")
        }
    }

    private suspend fun answerCalls(query: LocalIntent): String {
        val nowMillis = clock.millis()
        val defaultWindowMillis = java.time.Duration.ofHours(48).toMillis()
        val windowStart = if (query.datePhrase == null) nowMillis - defaultWindowMillis else null
        val args = JSONObject().put("limit", 20)
        query.callType?.let { args.put("type", it) }
        query.contact?.let { args.put("contact", it) }
        if (query.datePhrase == null) {
            // A call question without an explicit date always means the previous 48 hours.
            args.put("since", windowStart!!).put("until", nowMillis)
        } else {
            addDateRange(args, query.datePhrase)
        }

        val data = toolData("recent_calls", args)
        val rows = data.optJSONArray("items")
        val count = data.optInt("total_count", rows?.length() ?: 0)
        val periodLabel = query.datePhrase?.let { "for $it" } ?: "in the last 48 hours"

        fun callTime(timestamp: Long): String =
            java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy, h:mm:ss a", Locale.getDefault())
                .withZone(clock.zone)
                .format(java.time.Instant.ofEpochMilli(timestamp))

        fun describeRange(key: String): String {
            val range = data.optJSONObject(key) ?: return ""
            val records = range.optInt("record_count")
            val oldest = if (range.isNull("oldest_date")) null else range.optLong("oldest_date")
            val newest = if (range.isNull("newest_date")) null else range.optLong("newest_date")
            return if (records <= 0 || oldest == null || newest == null) {
                ""
            } else {
                " Stored call history contains $records captured records from ${callTime(oldest)} through ${callTime(newest)}."
            }
        }

        val coverage = describeRange("captured_data_range")
        val windowDescription = if (windowStart != null) {
            "Time range: ${callTime(windowStart)} – ${callTime(nowMillis)}."
        } else {
            "Time range: $periodLabel."
        }

        if (count == 0) {
            val opening = if (query.yesNoQuestion) "No — " else ""
            val fallback = opening + "I couldn't find any calls $periodLabel in PocketMind's captured call history. $windowDescription" + coverage
            return emptyLookup(data, fallback)
        }

        fun callTypeName(type: Int): String = when (type) {
            android.provider.CallLog.Calls.INCOMING_TYPE -> "Incoming"
            android.provider.CallLog.Calls.OUTGOING_TYPE -> "Outgoing"
            android.provider.CallLog.Calls.MISSED_TYPE -> "Missed"
            android.provider.CallLog.Calls.REJECTED_TYPE -> "Rejected"
            android.provider.CallLog.Calls.VOICEMAIL_TYPE -> "Voicemail"
            android.provider.CallLog.Calls.BLOCKED_TYPE -> "Blocked"
            else -> "Other"
        }

        fun duration(seconds: Long): String {
            val safe = seconds.coerceAtLeast(0)
            val minutes = safe / 60
            val remainder = safe % 60
            return if (minutes > 0) "${minutes}m ${remainder}s" else "${remainder}s"
        }

        fun callTag(type: Int, durationSeconds: Long): String = when (type) {
            android.provider.CallLog.Calls.INCOMING_TYPE ->
                if (durationSeconds > 0) "[ANSWERED · INCOMING]" else "[INCOMING]"
            android.provider.CallLog.Calls.OUTGOING_TYPE ->
                if (durationSeconds > 0) "[ANSWERED · OUTGOING]" else "[OUTGOING]"
            android.provider.CallLog.Calls.MISSED_TYPE -> "[MISSED]"
            android.provider.CallLog.Calls.REJECTED_TYPE -> "[REJECTED]"
            android.provider.CallLog.Calls.VOICEMAIL_TYPE -> "[VOICEMAIL]"
            android.provider.CallLog.Calls.BLOCKED_TYPE -> "[BLOCKED]"
            else -> "[OTHER]"
        }

        val shown = rows?.length() ?: 0
        val descriptions = (0 until shown).mapIndexed { index, rowIndex ->
            val row = rows!!.getJSONObject(rowIndex)
            val caller = row.optString("contact", "Unknown caller")
                .takeIf { it.isNotBlank() } ?: "Unknown caller"
            val type = row.optInt("type")
            val timestamp = row.optLong("date")
            val callDuration = row.optLong("duration_seconds").coerceAtLeast(0)
            val tag = callTag(type, callDuration)
            val durationLabel = if (
                callDuration > 0 &&
                type in setOf(
                    android.provider.CallLog.Calls.INCOMING_TYPE,
                    android.provider.CallLog.Calls.OUTGOING_TYPE
                )
            ) " · Duration: ${duration(callDuration)}" else ""
            "${index + 1}. $tag $caller — ${callTime(timestamp)}$durationLabel"
        }

        if (query.action == LocalQueryAction.COUNT) {
            val groups = data.optJSONArray("caller_breakdown")
            val typeCounts = linkedMapOf<Int, Int>()
            (0 until (groups?.length() ?: 0)).forEach { index ->
                val group = groups!!.getJSONObject(index)
                val type = group.optInt("type")
                typeCounts[type] = (typeCounts[type] ?: 0) + group.optInt("count")
            }
            val breakdown = typeCounts.entries
                .sortedBy { it.key }
                .joinToString(" · ") { "[${callTypeName(it.key).uppercase(Locale.ROOT)}] ${it.value}" }
            val latestTime = rows?.takeIf { it.length() > 0 }
                ?.getJSONObject(0)?.optLong("date")?.let(::callTime)
            return "You have $count call${if (count == 1) "" else "s"} $periodLabel. " +
                (if (breakdown.isNotBlank()) "Breakdown: $breakdown. " else "") +
                (latestTime?.let { "Most recent: $it. " } ?: "") +
                windowDescription + coverage
        }

        val displayed = if (query.action == LocalQueryAction.LATEST) minOf(shown, 1) else minOf(shown, 8)
        val eventRows = org.json.JSONArray()
        for (i in 0 until displayed) {
            val row = rows!!.getJSONObject(i)
            val type = row.optInt("type")
            val seconds = row.optLong("duration_seconds").coerceAtLeast(0)
            val status = callTag(type, seconds).removePrefix("[").removeSuffix("]")
            val detailParts = mutableListOf<String>()
            row.optString("number").takeIf { it.isNotBlank() }?.let { detailParts += it }
            if (seconds > 0) detailParts += "Duration: " + duration(seconds)
            row.optString("category").takeIf { it.isNotBlank() }?.let { detailParts += it }
            eventRows.put(JSONObject().put("title", row.optString("contact", "Unknown caller"))
                .put("timestamp", callTime(row.optLong("date")))
                .put("status", status)
                .put("detail", detailParts.joinToString(" · ")))
        }
        // Keep the structured event card so all caller numbers, timestamps, statuses and
        // durations remain visible, while making the opening sentence conversational.
        val summary = when {
            query.callType == android.provider.CallLog.Calls.MISSED_TYPE ->
                "You missed $count call${if (count == 1) "" else "s"} $periodLabel."
            query.yesNoQuestion ->
                "Yes — I found $count call${if (count == 1) "" else "s"} $periodLabel."
            else ->
                "I found $count call${if (count == 1) "" else "s"} $periodLabel."
        }
        val suffix = if (count > displayed) "I am showing $displayed of the $count matching calls." else ""
        return structuredEventResponse("Call history", summary + if (suffix.isNotBlank()) " $suffix" else "", windowDescription + coverage, eventRows)
    }

    private suspend fun answerSms(query: LocalIntent): String {
        val now = clock.millis()
        val since = if (query.datePhrase == null) now - java.time.Duration.ofHours(48).toMillis() else null
        val args = JSONObject().put("limit", 20)
        query.contact?.let { args.put("sender", it) }
        if (query.unreadOnly) args.put("unread", true)
        query.searchText?.let { args.put("q", it) }
        if (since != null) args.put("since", since).put("until", now) else addDateRange(args, query.datePhrase)
        val data = toolData("recent_sms", args)
        val rows = data.optJSONArray("items")
        val count = data.optInt("total_count", rows?.length() ?: 0)
        val period = query.datePhrase?.let { "for " + it } ?: "in the last 48 hours"
        if (count == 0) return emptyLookup(data, "I couldn't find any captured text messages " + period + ".")
        if (query.action == LocalQueryAction.COUNT) return "You have " + count + (if (query.unreadOnly) " unread" else "") + " text message(s) " + period + "."
        val formatter = java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy, h:mm:ss a", Locale.getDefault()).withZone(clock.zone)
        val events = org.json.JSONArray()
        val limit = if (query.action == LocalQueryAction.LATEST) 1 else minOf(rows?.length() ?: 0, 8)
        for (i in 0 until limit) {
            val row = rows!!.getJSONObject(i)
            events.put(JSONObject().put("title", row.optString("sender", "Unknown sender"))
                .put("timestamp", formatter.format(java.time.Instant.ofEpochMilli(row.optLong("received_at"))))
                .put("status", if (row.optBoolean("unread")) "UNREAD" else "READ")
                .put("detail", row.optString("body").take(500)))
        }
        val suffix = if (count > limit) " Showing " + limit + " of " + count + " matching messages." else ""
        return structuredEventResponse("Text messages", "Found " + count + " captured text message(s)." + suffix, period, events)
    }

    private suspend fun answerNotifications(query: LocalIntent): String {
        val now = clock.millis()
        val since = if (query.datePhrase == null) now - java.time.Duration.ofHours(48).toMillis() else null
        val args = JSONObject().put("limit", 20)
        query.source?.let { args.put("app", it) }
        if (query.unreadOnly) args.put("unread", true)
        if (since != null) args.put("since", since).put("until", now) else addDateRange(args, query.datePhrase)
        val data = toolData("recent_notifications", args)
        val rows = data.optJSONArray("items")
        val count = data.optInt("total_count", rows?.length() ?: 0)
        val period = query.datePhrase?.let { "for " + it } ?: "in the last 48 hours"
        if (count == 0) return emptyLookup(data, "I couldn't find any captured notifications " + period + ".")
        if (query.action == LocalQueryAction.COUNT) return "You received " + count + (if (query.unreadOnly) " unread" else "") + " notification(s) " + period + "."
        val formatter = java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy, h:mm:ss a", Locale.getDefault()).withZone(clock.zone)
        val events = org.json.JSONArray()
        val limit = if (query.action == LocalQueryAction.LATEST) 1 else minOf(rows?.length() ?: 0, 8)
        for (i in 0 until limit) {
            val row = rows!!.getJSONObject(i)
            val detail = listOf(row.optString("title"), row.optString("body")).filter { it.isNotBlank() }.joinToString(" — ")
            events.put(JSONObject().put("title", row.optString("app", "App"))
                .put("timestamp", formatter.format(java.time.Instant.ofEpochMilli(row.optLong("received_at"))))
                .put("status", if (row.optBoolean("unread")) "UNREAD" else "READ")
                .put("detail", detail))
        }
        val suffix = if (count > limit) " Showing " + limit + " of " + count + " matching notifications." else ""
        return structuredEventResponse("Notifications", "Received " + count + " captured notification(s)." + suffix, period, events)
    }
    private suspend fun answerSummary(): String {
        val data = toolData("inbox_summary", JSONObject())
        val summary = "Your PocketMind Inbox has ${data.optInt("calls")} calls, ${data.optInt("sms")} text messages (${data.optInt("unread_sms")} unread), and ${data.optInt("notifications")} notifications (${data.optInt("unread_notifications")} unread)."
        val fix = data.optString("fix").takeIf { it.isNotBlank() }
        return if (fix != null) "$summary $fix" else summary
    }

    private suspend fun toolData(name: String, args: JSONObject): JSONObject {
        val result = registry.execute(name, args)
        check(result.succeeded) { "Local tool failed" }
        return JSONObject(result.json).getJSONObject("data")
    }

    private fun addDateRange(args: JSONObject, phrase: String?) {
        if (phrase == null) return
        val bounds = LocalDateRangeParser.resolve(phrase, clock)
            ?: LocalTimeParser.parse(phrase, clock).let { it.startMillis to it.endMillis }
        args.put("since", bounds.first).put("until", bounds.second)
    }

    private fun emptyLookup(data: JSONObject, fallback: String): String {
        val fix = data.optString("fix")
        return if (fix.isNotBlank()) "$fallback $fix" else fallback
    }
}


/** Offline replies for everyday social chat; never invoke SQL or web search. */
object LocalConversationResponder {
    fun reply(raw: String): String? {
        val text = raw.trim().lowercase(Locale.ROOT).replace(Regex("[.!?]+$"), "").trim()
        return when {
            Regex("^(hi|hello|hey|good morning|good afternoon|good evening|howdy)( there)?$").matches(text) -> "Hi! I'm here. You can chat with me or ask about calls, messages and notifications captured by PocketMind."
            Regex("^(thanks|thank you|thx|cheers)( so much)?$").matches(text) -> "You're welcome! Let me know if you'd like help with anything else."
            Regex("^(how are you|how are you doing|what's up|whats up)$").matches(text) -> "I'm doing well and ready to help. What would you like to work on?"
            Regex("^(who are you|what are you)$").matches(text) -> "I'm PocketMind, your assistant for everyday chat, reminders and locally captured phone activity."
            Regex("^(what can you do|help|what can you help me with)$").matches(text) -> "I can answer questions about SMS, calls and notifications in PocketMind's local database, help with calculations and reminders, and chat normally. Device-data answers depend on permissions and successful imports."
            Regex("^(good night|bye|goodbye|see you)$").matches(text) -> "Take care! I'll be here when you need me."
            else -> null
        }
    }
}
