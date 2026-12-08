package com.pocketmind

import org.json.JSONObject
import java.time.Clock
import java.util.Locale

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
    val searchText: String? = null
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

    fun parse(text: String, previous: LocalIntent? = null): LocalIntent? {
        if (text.isBlank() || text.length > 4000) return null
        val normalized = text.lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace(Regex("[\\t\\r\\n]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        parseCalculation(normalized)?.let {
            return LocalIntent(LocalIntentKind.CALCULATION, expression = it)
        }

        val followUp = Regex("^(?:and |what about |how about |since )?(earlier today|day before yesterday|yesterday evening|yesterday morning|today|yesterday|this morning|this afternoon|this evening|last night|last week|this week|last month|this month|last hour|past hour|since morning|since noon|since evening|(?:last|past)\\s+\\d{1,5}\\s+(?:hours?|minutes?|days?))\\??$")
            .matchEntire(normalized)
        if (previous != null && previous.kind != LocalIntentKind.CALCULATION && followUp != null) {
            return previous.copy(datePhrase = followUp.groupValues[1])
        }

        // Prefer the combined Inbox entity before matching its component words.
        val kind = when {
            Regex("\\b(?:inbox|messages and calls)\\b").containsMatchIn(normalized) -> LocalIntentKind.INBOX_SUMMARY
            Regex("\\b(?:calls?|called|calling|rang|ring|call log|call history|phone calls?)\\b").containsMatchIn(normalized) ||
                Regex("\\b(?:tried reaching me|tried to reach me|trying to reach me|tried to call me|trying to call me|attempt to reach me|attempted to reach me|attempting to reach me|rang me|get hold of me|phone me|contact me|try calling me)\\b").containsMatchIn(normalized) -> LocalIntentKind.CALLS
            Regex("\\b(?:sms|texts?|text messages?|messages?|messaged|texted|texted me|messaged me|sent me (?:a )?(?:text|message)|wrote to me)\\b").containsMatchIn(normalized) -> LocalIntentKind.SMS
            Regex("\\b(?:notifications?|alerts?|push notifications?|phone alerts?|app alerts?)\\b").containsMatchIn(normalized) -> LocalIntentKind.NOTIFICATIONS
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
            "\\b(?:called|calling|call|rang|texted|messaged|sent|received|got|missed|notifications?|alerts?|calls?|texts?|sms|text messages?|messages?|reach(?:ed|ing)?|phone|contact|wrote|pinged)\\b"
        ).containsMatchIn(normalized)
        val questionLead = Regex(
            "^(?:did|does|do|has|have|any|is there|are there|was there any|were there any|how many|who|what|which|when|where)\\b"
        ).containsMatchIn(normalized)
        val inboxQuestion = kind == LocalIntentKind.INBOX_SUMMARY && Regex(
            "^(?:what(?:'s| is)\\s+(?:in|inside|my)\\b|how many\\b|any\\b|do i have\\b|is there\\b|are there\\b|can you show\\b|could you show\\b)"
        ).containsMatchIn(normalized)
        val indirectReachRequest = Regex(
            "^(?:i want to know|i would like to know|i'd like to know|tell me whether|wondering whether)\\b.*\\b(?:tried reaching me|tried to reach me|trying to reach me|tried to call me|trying to call me|called me|rang me|get hold of me|phone me|contact me|texted me|messaged me|wrote to me|sent me (?:a )?(?:text|message))\\b"
        ).containsMatchIn(normalized)
        val conversationalRetrievalRequest = Regex(
            "^(?:(?:can|could|would) you (?:please )?(?:tell me|let me know)\\\\b|" +
                "(?:tell me|let me know)\\\\s+(?:who|what|when|which)\\\\b|" +
                "(?:i'd like to|i would like to|i want to|i need to)\\\\s+(?:see|know|find out)\\\\b)"
        ).containsMatchIn(normalized) && eventQuestion &&
            !Regex("\\\\bhow\\\\b.*\\\\bworks?\\\\b").containsMatchIn(normalized)
        val questionIntent = (questionLead && eventQuestion) || inboxQuestion ||
            indirectReachRequest || conversationalRetrievalRequest
        val latestIntent = Regex("\\b(?:latest|recent|last)\\b").containsMatchIn(normalized) &&
            Regex("\\b(?:my|me|i|mine)\\b").containsMatchIn(normalized)
        if (!explicitAction && !questionIntent && !latestIntent) return null

        val durationPhrase = Regex("\\b(?:last|past)\\s+\\d{1,5}\\s+(?:hours?|minutes?|days?)\\b").find(normalized)?.value
        val date = if (Regex("\\bearlier today\\b").containsMatchIn(normalized)) "today" else durationPhrase ?: datePhrases.firstOrNull {
            Regex("\\b" + Regex.escape(it) + "\\b").containsMatchIn(normalized)
        }
        val missed = Regex("\\bmissed\\b|\\bdidn't answer\\b|\\bdid not answer\\b|\\btried reaching me\\b|\\btried to reach me\\b|\\btrying to reach me\\b|\\btried to call me\\b|\\btry to call me\\b|\\btry calling me\\b|\\btrying to call me\\b|\\battempt(?:s|ed|ing)? to (?:call|reach|contact) me\\b").containsMatchIn(normalized)
        val contact = extractPerson(normalized, kind)
        val source = if (kind == LocalIntentKind.NOTIFICATIONS) extractSource(normalized) else null
        val action = when {
            Regex("\\b(?:how many|count|number of)\\b").containsMatchIn(normalized) -> LocalQueryAction.COUNT
            Regex("\\b(?:latest|newest|most recent)\\b|\\b(?:last|latest)\\s+(?:calls?|texts?|messages?|sms|notifications?|alerts?)\\b").containsMatchIn(normalized) -> LocalQueryAction.LATEST
            kind == LocalIntentKind.SMS && (
                Regex("\\b(?:search|containing)\\b").containsMatchIn(normalized) ||
                Regex("\\bfind\\b.*\\b(?:for|containing|about)\\b").containsMatchIn(normalized)
            ) -> LocalQueryAction.SEARCH
            else -> LocalQueryAction.LIST
        }
        val searchText = if (action == LocalQueryAction.SEARCH && kind == LocalIntentKind.SMS) {
            Regex("\\b(?:for|containing|about)\\s+(.+?)(?:\\s+(?:today|yesterday|this morning|last night))?\\??$")
                .find(normalized)?.groupValues?.get(1)?.trim()?.trimEnd('.', ',', '!', '?', ';', ':')?.trim()?.takeIf { it.length in 1..100 && it.split(Regex("\\s+")).size <= 10 }
        } else null
        if (action == LocalQueryAction.SEARCH && searchText == null) return null

        return LocalIntent(
            kind = kind,
            datePhrase = date,
            contact = contact,
            callType = when {
                kind != LocalIntentKind.CALLS -> null
                missed -> android.provider.CallLog.Calls.MISSED_TYPE
                Regex("\\b(?:incoming|receive|received)\\b").containsMatchIn(normalized) ->
                    android.provider.CallLog.Calls.INCOMING_TYPE
                else -> null
            },
            source = source,
            unreadOnly = Regex("\\bunread\\b|\\bnot read\\b|\\bhaven't read\\b|\\bhave not read\\b").containsMatchIn(normalized),
            action = action,
            searchText = searchText
        )
    }

    private fun extractPerson(text: String, kind: LocalIntentKind): String? {
        if (kind == LocalIntentKind.NOTIFICATIONS || kind == LocalIntentKind.INBOX_SUMMARY) return null
        val patterns = listOf(
            Regex("\\b(?:from|by|with)\\s+([a-z][a-z0-9_' -]{1,35}?)(?=\\s+(?:today|yesterday|this|last|on|at|in)\\b|[?.!,]|$)"),
            Regex("\\b(?:did|does|has|have|was|were)\\s+([a-z][a-z'-]{1,25})\\s+(?:(?:try|tries|tried|trying)\\s+(?:to\\s+)?|attempt(?:ed|ing)?\\s+to\\s+)?(?:call(?:ed|ing)?|ring|rang|text(?:ed|ing)?|messag(?:e|ed|ing)|send|sent)\\b"),
            Regex("\\b(?:if|whether)\\s+([a-z][a-z'-]{1,25})\\s+(?:(?:has|had)\\s+)?(?:called|rang|texted|messaged|tried|attempted)\\b"),
            Regex("\\b([a-z][a-z'-]{1,25})\\s+(?:(?:try|tries|tried|is trying|has tried|trying)\\s+(?:to\\s+)?(?:call|reach|contact)|(?:attempt|attempts|attempted|attempting)\\s+to\\s+(?:call|reach|contact))\\s+me\\b")
        )
        return patterns.firstNotNullOfOrNull { pattern ->
            pattern.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it !in setOf("me", "i", "my", "anyone", "someone", "somebody", "anybody") }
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
        val query = parser.parse(text, previous) ?: return LocalEngineResult(handled = false)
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
                LocalIntentKind.INBOX_SUMMARY -> answerSummary(query)
            }
            LocalEngineResult(true, response, query.takeIf { it.kind != LocalIntentKind.CALCULATION })
        } catch (_: Exception) {
            LocalEngineResult(true, "I couldn't complete that local lookup. Please try asking in a different way.")
        }
    }

    private suspend fun answerCalls(query: LocalIntent): String {
        val args = JSONObject().put("limit", if (query.action == LocalQueryAction.LATEST) 1 else 20)
        query.callType?.let { args.put("type", it) }
        query.contact?.let { args.put("contact", it) }
        addDateRange(args, query.datePhrase)
        val data = toolData("recent_calls", args)
        val rows = data.optJSONArray("items")
        val count = data.optInt("total_count", rows?.length() ?: 0)
        val dateLabel = query.datePhrase?.let { " $it" }.orEmpty()
        val typeLabel = if (query.callType == android.provider.CallLog.Calls.MISSED_TYPE) "missed call" else "call"
        if (count == 0) return emptyLookup(data, "I couldn't find any $typeLabel records$dateLabel in PocketMind's captured call history.")
        if (query.action == LocalQueryAction.COUNT) {
            val noun = if (count == 1) "call" else "calls"
            val qualifier = if (query.callType == android.provider.CallLog.Calls.MISSED_TYPE) "missed " else ""
            return "You have $count $qualifier$noun$dateLabel."
        }
        if (query.action == LocalQueryAction.LATEST) {
            val latest = rows?.optJSONObject(0)
            return "Your latest $typeLabel$dateLabel is ${latest?.optString("contact", "Unknown caller") ?: "unknown"}."
        }
        val shown = rows?.length() ?: 0
        val names = (0 until shown).map { rows!!.getJSONObject(it).optString("contact", "Unknown caller") }
        val people = names.joinToString(", ")
        val suffix = if (count > shown) " Showing $shown of $count captured records (maximum 20)." else ""
        return "You have $count $typeLabel${if (count == 1) "" else "s"}$dateLabel: $people.$suffix"
    }

    private suspend fun answerSms(query: LocalIntent): String {
        val args = JSONObject().put("limit", if (query.action == LocalQueryAction.LATEST) 1 else 20)
        query.contact?.let { args.put("sender", it) }
        if (query.unreadOnly) args.put("unread", true)
        query.searchText?.let { args.put("q", it) }
        addDateRange(args, query.datePhrase)
        val data = toolData("recent_sms", args)
        val rows = data.optJSONArray("items")
        val count = data.optInt("total_count", rows?.length() ?: 0)
        if (count == 0) return emptyLookup(data, "I couldn't find any captured text messages.")
        if (query.action == LocalQueryAction.COUNT) {
            val noun = if (count == 1) "text message" else "text messages"
            val dateLabel = query.datePhrase?.let { " $it" }.orEmpty()
            return "You have $count" + (if (query.unreadOnly) " unread" else "") + " $noun$dateLabel."
        }
        val latest = rows!!.getJSONObject(0)
        val sender = latest.optString("sender", "Unknown sender")
        val body = latest.optString("body").take(240)
        if (query.action == LocalQueryAction.SEARCH) {
            return if (count == 1) "I found 1 text matching ‘${query.searchText}’ from $sender: “$body”"
            else "I found $count texts matching ‘${query.searchText}’. The latest match is from $sender: “$body”"
        }
        if (query.action == LocalQueryAction.LATEST) {
            return "Your latest text is from $sender: “$body”"
        }
        val items = (0 until rows.length()).map { index ->
            val item = rows.getJSONObject(index)
            "${item.optString("sender", "Unknown sender")}: “${item.optString("body").take(240)}”"
        }.joinToString("; ")
        val suffix = if (count > rows.length()) " Showing ${rows.length()} of $count captured messages (maximum 20)." else ""
        return "I found $count text message${if (count == 1) "" else "s"}: $items.$suffix"
    }

    private suspend fun answerNotifications(query: LocalIntent): String {
        val args = JSONObject().put("limit", if (query.action == LocalQueryAction.LATEST) 1 else 20)
        query.source?.let { args.put("app", it) }
        if (query.unreadOnly) args.put("unread", true)
        addDateRange(args, query.datePhrase)
        val data = toolData("recent_notifications", args)
        val rows = data.optJSONArray("items")
        val count = data.optInt("total_count", rows?.length() ?: 0)
        if (count == 0) return emptyLookup(data, "I couldn't find any captured notifications.")
        if (query.action == LocalQueryAction.COUNT) {
            val noun = if (count == 1) "notification" else "notifications"
            val dateLabel = query.datePhrase?.let { " $it" }.orEmpty()
            return "You received $count" + (if (query.unreadOnly) " unread" else "") + " $noun$dateLabel."
        }
        if (query.action == LocalQueryAction.LATEST) {
            val latest = rows!!.getJSONObject(0)
            return "Your latest notification is from ${latest.optString("app", "App")}: ${latest.optString("title", "Notification")}."
        }
        val items = (0 until rows!!.length()).map { index ->
            val item = rows.getJSONObject(index)
            "${item.optString("app", "App")} — ${item.optString("title", "Notification")}"
        }.joinToString("; ")
        val suffix = if (count > rows.length()) " Showing ${rows.length()} of $count captured notifications (maximum 20)." else ""
        return "You received $count notification${if (count == 1) "" else "s"}${query.datePhrase?.let { " $it" }.orEmpty()}: $items.$suffix"
    }

    private suspend fun answerSummary(query: LocalIntent): String {
        val args = JSONObject()
        addDateRange(args, query.datePhrase)
        val data = toolData("inbox_summary", args)
        val dateLabel = query.datePhrase?.let { " $it" }.orEmpty()
        val calls = data.optInt("calls")
        val sms = data.optInt("sms")
        val unreadSms = data.optInt("unread_sms")
        val notifications = data.optInt("notifications")
        val unreadNotifications = data.optInt("unread_notifications")
        return "Your PocketMind Inbox$dateLabel has $calls ${if (calls == 1) "call" else "calls"}, " +
            "$sms ${if (sms == 1) "text message" else "text messages"} ($unreadSms unread), and " +
            "$notifications ${if (notifications == 1) "notification" else "notifications"} ($unreadNotifications unread)."
    }

    private suspend fun toolData(name: String, args: JSONObject): JSONObject {
        val result = registry.execute(name, args)
        check(result.succeeded) { "Local tool failed" }
        return JSONObject(result.json).getJSONObject("data")
    }

    private fun addDateRange(args: JSONObject, phrase: String?) {
        if (phrase == null) return
        val range = LocalTimeParser.parse(phrase, clock)
        args.put("since", range.startMillis).put("until", range.endMillis)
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
