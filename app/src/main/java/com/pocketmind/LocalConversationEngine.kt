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
    val nextContext: LocalIntent? = null,
    /** How many saved items matched (for the reply log). */
    val found: Int = 0,
    /** Names of the heads-up rules that fired (for the reply log). */
    val rules: List<String> = emptyList(),
    /** The natural-language answer text alone, without the card data. */
    val plainText: String? = null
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

/**
 * Executes only typed, whitelisted Room-backed queries and answers in natural language.
 * The first line is built from the facts the lookup found ([com.pocketmind.reply.NaturalAnswer]), followed by
 * heads-ups from fixed rules ([com.pocketmind.reply.InsightRules]). The matching items stay in the card,
 * behind the ⓘ Details button. A question without a date searches all saved history.
 */
class LocalAnswerEngine(
    private val registry: ToolRegistry,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val parser: LocalQuestionParser = LocalQuestionParser(),
    private val phrasing: com.pocketmind.reply.Phrasing = com.pocketmind.reply.Phrasing.FIXED,
    private val insightsEnabled: Boolean = true,
    private val flagMessage: (com.pocketmind.reply.EventRow) -> com.pocketmind.reply.Flag? = ::attentionFlag
) {
    suspend fun answer(text: String, previous: LocalIntent? = null): LocalEngineResult {
        val needsCallerNames = Regex("\\b(?:calls?|called|calling|rang|ring|call log|call history)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val callerNames = if (needsCallerNames) registry.knownCallerNames() else emptyList()
        val query = parser.parse(text, previous, callerNames) ?: return LocalEngineResult(handled = false)
        return answerPlanned(query)
    }

    private data class Answer(val response: String, val plain: String, val found: Int, val rules: List<String>)

    /** Execute only a validated intent produced by the question rules (or a learned/usual question). */
    suspend fun answerPlanned(query: LocalIntent): LocalEngineResult {
        return try {
            val a = when (query.kind) {
                LocalIntentKind.CALCULATION -> "The answer is ${Calculator.evaluate(query.expression!!)}.".let { Answer(it, it, 0, emptyList()) }
                LocalIntentKind.CALLS -> answerCalls(query)
                LocalIntentKind.SMS -> answerMessages(query, sms = true)
                LocalIntentKind.NOTIFICATIONS -> answerMessages(query, sms = false)
                LocalIntentKind.INBOX_SUMMARY -> answerSummary()
            }
            LocalEngineResult(true, a.response, query.takeIf { it.kind != LocalIntentKind.CALCULATION }, a.found, a.rules, a.plain)
        } catch (_: Exception) {
            val msg = phrasing.pick("lookup.failed",
                listOf("I couldn't complete that local lookup. Please try asking in a different way."),
                listOf("Ye local lookup poora nahi ho paya. Thoda alag tarike se poochh ke dekho."))
            LocalEngineResult(true, msg, plainText = msg)
        }
    }

    private val zone get() = clock.zone
    private fun stamp(ms: Long): String = java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy, h:mm:ss a", Locale.getDefault())
        .withZone(clock.zone).format(java.time.Instant.ofEpochMilli(ms))

    private fun compose(lead: String, insights: List<com.pocketmind.reply.Insight>): String =
        com.pocketmind.reply.AnswerComposer.compose(lead, insights, phrasing.hinglish, phrasing.moodOpener())

    private fun periodLabel(query: LocalIntent): String = query.datePhrase ?: "All saved history"

    private fun callTag(type: Int, durationSeconds: Long): String = when (type) {
        android.provider.CallLog.Calls.INCOMING_TYPE -> if (durationSeconds > 0) "ANSWERED · INCOMING" else "INCOMING"
        android.provider.CallLog.Calls.OUTGOING_TYPE -> if (durationSeconds > 0) "ANSWERED · OUTGOING" else "OUTGOING"
        android.provider.CallLog.Calls.MISSED_TYPE -> "MISSED"
        android.provider.CallLog.Calls.REJECTED_TYPE -> "REJECTED"
        android.provider.CallLog.Calls.VOICEMAIL_TYPE -> "VOICEMAIL"
        android.provider.CallLog.Calls.BLOCKED_TYPE -> "BLOCKED"
        else -> "OTHER"
    }

    private fun duration(seconds: Long): String {
        val safe = seconds.coerceAtLeast(0)
        return if (safe / 60 > 0) "${safe / 60}m ${safe % 60}s" else "${safe % 60}s"
    }

    private fun callRows(data: JSONObject): List<com.pocketmind.reply.EventRow> {
        val rows = data.optJSONArray("items") ?: return emptyList()
        return (0 until rows.length()).map { i ->
            val r = rows.getJSONObject(i)
            com.pocketmind.reply.EventRow(
                who = r.optString("contact", "Unknown caller").ifBlank { "Unknown caller" },
                text = r.optString("number"), time = r.optLong("date"), callType = r.optInt("type"),
                durationSec = r.optLong("duration_seconds").coerceAtLeast(0)
            )
        }
    }

    private suspend fun answerCalls(query: LocalIntent): Answer {
        val now = clock.millis()
        val args = JSONObject().put("limit", 20)
        query.callType?.let { args.put("type", it) }
        query.contact?.let { args.put("contact", it) }
        addDateRange(args, query.datePhrase)
        val data = toolData("recent_calls", args)
        val rows = data.optJSONArray("items")
        val count = data.optInt("total_count", rows?.length() ?: 0)
        val found = callRows(data)

        val byCaller = linkedMapOf<String, Int>()
        val groups = data.optJSONArray("caller_breakdown")
        for (i in 0 until (groups?.length() ?: 0)) {
            val g = groups!!.getJSONObject(i)
            val name = g.optString("caller").ifBlank { "Unknown caller" }
            byCaller[name] = (byCaller[name] ?: 0) + g.optInt("count")
        }
        val lead = com.pocketmind.reply.NaturalAnswer.calls(
            com.pocketmind.reply.NaturalAnswer.CallFacts(
                total = count, callType = query.callType, period = query.datePhrase, contact = query.contact,
                byCaller = byCaller.entries.map { it.key to it.value }, latest = found.firstOrNull(),
                yesNo = query.yesNoQuestion, latestOnly = query.action == LocalQueryAction.LATEST
            ), now, zone, phrasing
        )
        val insights = if (!insightsEnabled || found.isEmpty()) emptyList() else {
            val since = com.pocketmind.reply.InsightRules.missedSince(found, now)
            val later = if (since == null) emptyList() else runCatching {
                callRows(toolData("recent_calls", JSONObject().put("limit", 20).put("since", since).put("until", now + 1)))
            }.getOrDefault(emptyList())
            com.pocketmind.reply.InsightRules.forCalls(found, later, now, zone)
        }
        val reply = if (count == 0) withFix(data, lead) else lead
        val text = compose(reply, insights)
        if (count == 0 || query.action == LocalQueryAction.COUNT) return Answer(text, text, count, insights.map { it.rule })

        val displayed = if (query.action == LocalQueryAction.LATEST) minOf(found.size, 1) else minOf(found.size, 20)
        val eventRows = org.json.JSONArray()
        for (i in 0 until displayed) {
            val row = rows!!.getJSONObject(i)
            val seconds = row.optLong("duration_seconds").coerceAtLeast(0)
            val detailParts = mutableListOf<String>()
            row.optString("number").takeIf { it.isNotBlank() }?.let { detailParts += it }
            if (seconds > 0) detailParts += "Duration: " + duration(seconds)
            row.optString("category").takeIf { it.isNotBlank() }?.let { detailParts += it }
            eventRows.put(JSONObject().put("title", row.optString("contact", "Unknown caller"))
                .put("timestamp", stamp(row.optLong("date")))
                .put("status", callTag(row.optInt("type"), seconds))
                .put("detail", detailParts.joinToString(" · ")))
        }
        val shownNote = if (count > displayed) " (showing the latest $displayed of $count)" else ""
        return Answer(structuredEventResponse("Call history", text, periodLabel(query) + shownNote, eventRows), text, count, insights.map { it.rule })
    }

    private suspend fun answerMessages(query: LocalIntent, sms: Boolean): Answer {
        val now = clock.millis()
        val args = JSONObject().put("limit", 20)
        if (sms) {
            query.contact?.let { args.put("sender", it) }
            query.searchText?.let { args.put("q", it) }
        } else {
            query.source?.let { args.put("app", it) }
        }
        if (query.unreadOnly) args.put("unread", true)
        addDateRange(args, query.datePhrase)
        val data = toolData(if (sms) "recent_sms" else "recent_notifications", args)
        val rows = data.optJSONArray("items")
        val count = data.optInt("total_count", rows?.length() ?: 0)
        val found = (0 until (rows?.length() ?: 0)).map { i ->
            val r = rows!!.getJSONObject(i)
            if (sms) com.pocketmind.reply.EventRow(r.optString("sender", "Unknown sender").ifBlank { "Unknown sender" }, r.optString("body"), r.optLong("received_at"), unread = r.optBoolean("unread"))
            else com.pocketmind.reply.EventRow(r.optString("app", "App").ifBlank { "App" },
                listOf(r.optString("title"), r.optString("body")).filter { it.isNotBlank() }.joinToString(" — "), r.optLong("received_at"), unread = r.optBoolean("unread"))
        }
        val byName = found.groupingBy { it.who }.eachCount().entries.map { it.key to it.value }
        val lead = com.pocketmind.reply.NaturalAnswer.messages(
            if (sms) "text message" else "notification",
            com.pocketmind.reply.NaturalAnswer.MessageFacts(
                total = count, unreadOnly = query.unreadOnly, period = query.datePhrase,
                filter = if (sms) query.contact else query.source, byName = byName, latest = found.firstOrNull(),
                latestOnly = query.action == LocalQueryAction.LATEST, searchText = query.searchText
            ), now, zone, phrasing
        )
        val insights = if (!insightsEnabled || found.isEmpty()) emptyList()
            else com.pocketmind.reply.InsightRules.forMessages(found, sms, now, zone, flagMessage)
        val reply = if (count == 0) withFix(data, lead) else lead
        val text = compose(reply, insights)
        if (count == 0 || query.action == LocalQueryAction.COUNT) return Answer(text, text, count, insights.map { it.rule })

        val limit = if (query.action == LocalQueryAction.LATEST) minOf(found.size, 1) else minOf(found.size, 20)
        val events = org.json.JSONArray()
        for (i in 0 until limit) {
            val row = found[i]
            events.put(JSONObject().put("title", row.who)
                .put("timestamp", stamp(row.time))
                .put("status", if (row.unread) "UNREAD" else "READ")
                .put("detail", row.text.take(500)))
        }
        val shownNote = if (count > limit) " (showing the latest $limit of $count)" else ""
        return Answer(structuredEventResponse(if (sms) "Text messages" else "Notifications", text, periodLabel(query) + shownNote, events),
            text, count, insights.map { it.rule })
    }

    private suspend fun answerSummary(): Answer {
        val data = toolData("inbox_summary", JSONObject())
        val calls = data.optInt("calls"); val sms = data.optInt("sms"); val unreadSms = data.optInt("unread_sms")
        val notes = data.optInt("notifications"); val unreadNotes = data.optInt("unread_notifications")
        val summary = phrasing.pick("inbox",
            listOf("Your PocketMind Inbox has $calls calls, $sms text messages ($unreadSms unread), and $notes notifications ($unreadNotes unread).",
                "Inbox right now: $calls calls, $sms texts ($unreadSms unread) and $notes notifications ($unreadNotes unread).",
                "You've got $calls calls, $sms texts ($unreadSms unread) and $notes notifications ($unreadNotes unread) saved."),
            listOf("Inbox mein $calls calls, $sms SMS ($unreadSms unread) aur $notes notifications ($unreadNotes unread) hain.",
                "Abhi tak: $calls calls, $sms SMS ($unreadSms bina padhe) aur $notes notifications ($unreadNotes bina padhe)."))
        val text = compose(withFix(data, summary), emptyList())
        return Answer(text, text, calls + sms + notes, emptyList())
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

    private fun withFix(data: JSONObject, text: String): String {
        val fix = data.optString("fix")
        return if (fix.isNotBlank()) "$text $fix" else text
    }
}

/** PocketMind's own bill / action-needed check, used by the heads-up rules. */
internal fun attentionFlag(row: com.pocketmind.reply.EventRow): com.pocketmind.reply.Flag? {
    val d = com.pocketmind.attention.AttentionClassifier.detect(row.who, row.text, row.time) ?: return null
    return when (d.category) {
        com.pocketmind.data.AttentionItemEntity.CATEGORY_BILL -> com.pocketmind.reply.Flag(true, d.amount, d.dueAt)
        com.pocketmind.data.AttentionItemEntity.CATEGORY_ACTION -> com.pocketmind.reply.Flag(false, d.amount, d.dueAt)
        else -> null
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
