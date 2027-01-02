package com.pocketmind.reply

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Android call-log type numbers, copied so these rules stay plain Kotlin (testable without a phone). */
object CallTypes {
    const val INCOMING = 1
    const val OUTGOING = 2
    const val MISSED = 3
    const val VOICEMAIL = 4
    const val REJECTED = 5
    const val BLOCKED = 6
}

/** One row a question found, in a shape the wording and insight rules share. */
data class EventRow(
    val who: String,
    val text: String,
    val time: Long,
    val callType: Int? = null,
    val durationSec: Long = 0,
    val unread: Boolean = false
)

/** How times and periods are said, in English and Hinglish. */
object Say {
    fun time(ms: Long, now: Long, zone: ZoneId, hinglish: Boolean = false): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val clock = t.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))
        return when (t.toLocalDate()) {
            today -> clock
            today.minusDays(1) -> if (hinglish) "kal $clock" else "yesterday $clock"
            else -> t.format(DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH))
        }
    }

    private val lastN = Regex("^(?:last|past) (\\d{1,5}) (hours?|minutes?|days?)$")

    /** "today", "in the last 3 days", "in all saved history"... null phrase means every saved item. */
    fun period(phrase: String?): String {
        val p = phrase?.trim()?.lowercase(Locale.ROOT) ?: return "in all saved history"
        return when {
            lastN.matches(p) -> "in the $p"
            p.startsWith("since ") || p in RELATIVE -> p
            else -> "for $p"
        }
    }

    fun periodHi(phrase: String?): String {
        val p = phrase?.trim()?.lowercase(Locale.ROOT) ?: return "ab tak ki saved history mein"
        lastN.matchEntire(p)?.let { m ->
            val unit = when { m.groupValues[2].startsWith("hour") -> "ghante"; m.groupValues[2].startsWith("minute") -> "minute"; else -> "din" }
            return "pichle ${m.groupValues[1]} $unit mein"
        }
        return when (p) {
            "today" -> "aaj"
            "yesterday" -> "kal"
            "day before yesterday" -> "parso"
            "this morning" -> "aaj subah"
            "this afternoon" -> "aaj dopahar"
            "this evening", "tonight" -> "aaj shaam"
            "last night" -> "kal raat"
            "yesterday morning" -> "kal subah"
            "yesterday evening" -> "kal shaam"
            "this week" -> "is hafte"
            "last week" -> "pichle hafte"
            "this month" -> "is mahine"
            "last month" -> "pichle mahine"
            "last hour", "past hour" -> "pichle ek ghante mein"
            "since morning" -> "subah se"
            "since noon" -> "dopahar se"
            "since evening" -> "shaam se"
            else -> "$p ko"
        }
    }

    /** Phrases that are worked out again from "now" each time, so a question using them can be re-asked later. */
    val RELATIVE = setOf(
        "day before yesterday", "yesterday evening", "yesterday morning", "this morning", "this afternoon",
        "last night", "last week", "this week", "last month", "this month", "yesterday", "today", "tonight",
        "last hour", "past hour", "this evening", "since morning", "since noon", "since evening"
    )

    fun isRelative(phrase: String?): Boolean = phrase == null || phrase.lowercase(Locale.ROOT) in RELATIVE ||
        lastN.matches(phrase.lowercase(Locale.ROOT))

    fun plural(n: Int, word: String): String = "$n $word" + if (n == 1) "" else "s"

    /** "Ravi ×2, Mom ×1" for the most frequent names, at most [max]. */
    fun topNames(counts: List<Pair<String, Int>>, max: Int = 3): String {
        val top = counts.filter { it.first.isNotBlank() }.sortedByDescending { it.second }.take(max)
        val rest = counts.size - top.size
        return top.joinToString(", ") { "${it.first} ×${it.second}" } + if (rest > 0) " +$rest more" else ""
    }

    fun preview(text: String, max: Int = 60): String = text.replace(Regex("\\s+"), " ").trim().let {
        if (it.length > max) it.take(max).trimEnd() + "…" else it
    }
}

/**
 * Turns the facts a lookup found into one natural first line, in English or Hinglish, with varied wording.
 * Every name, number and time comes from the facts; nothing is made up.
 */
object NaturalAnswer {
    data class CallFacts(
        val total: Int,
        val callType: Int?,
        val period: String?,
        val contact: String?,
        val byCaller: List<Pair<String, Int>>,
        val latest: EventRow?,
        val yesNo: Boolean,
        val latestOnly: Boolean
    )

    data class MessageFacts(
        val total: Int,
        val unreadOnly: Boolean,
        val period: String?,
        val filter: String?,
        val byName: List<Pair<String, Int>>,
        val latest: EventRow?,
        val latestOnly: Boolean,
        val searchText: String? = null
    )

    private fun callWord(type: Int?, hinglish: Boolean): String = when (type) {
        CallTypes.MISSED -> "missed call"
        CallTypes.INCOMING -> if (hinglish) "incoming call" else "received call"
        CallTypes.OUTGOING -> if (hinglish) "outgoing call" else "outgoing call"
        CallTypes.REJECTED -> "rejected call"
        CallTypes.BLOCKED -> "blocked call"
        else -> "call"
    }

    fun calls(f: CallFacts, now: Long, zone: ZoneId, p: Phrasing): String {
        val hi = p.hinglish
        val word = callWord(f.callType, hi)
        val period = Say.period(f.period)
        val periodHi = Say.periodHi(f.period)
        val from = f.contact?.let { " from $it" } ?: ""
        val fromHi = f.contact?.let { " $it se" } ?: ""
        if (f.total == 0) {
            return p.pick("calls.none",
                listOf("No ${word}s$from $period.", "Nothing here: no ${word}s$from $period.", "I checked: there are no ${word}s$from $period."),
                listOf("$periodHi$fromHi koi $word nahi hai.", "Dekh liya, $periodHi$fromHi koi $word nahi mila.", "$periodHi$fromHi ek bhi $word nahi."))
                .let { if (f.yesNo && !hi) "No. $it" else if (f.yesNo) "Nahi. $it" else it }
        }
        val latest = f.latest
        val lastAt = latest?.let { Say.time(it.time, now, zone, hi) }
        if (f.latestOnly && latest != null) {
            val who = latest.who.ifBlank { "Unknown caller" }
            val kind = callWord(latest.callType, hi)
            return p.pick("calls.latest",
                listOf("Your latest $kind was with $who at $lastAt.", "Most recent: $kind with $who, $lastAt.", "Last one was a $kind with $who at $lastAt."),
                listOf("Sabse latest $kind $who ke saath tha, $lastAt pe.", "Last $kind: $who, $lastAt.", "Aakhri $kind $who ka tha, $lastAt baje."))
        }
        val names = if (f.contact == null) Say.topNames(f.byCaller) else ""
        val namesEn = if (names.isNotBlank()) ": $names" else ""
        val lastEn = lastAt?.let { if (f.contact == null) " Last one at $it." else " Last one at $it." } ?: ""
        val lastHi = lastAt?.let { " Last wala $it pe." } ?: ""
        val countEn = Say.plural(f.total, word)
        val body = if (f.callType == CallTypes.MISSED) p.pick("calls.missed",
            listOf("You missed $countEn$from $period$namesEn.$lastEn", "$countEn$from $period$namesEn.$lastEn", "There ${if (f.total == 1) "was" else "were"} $countEn$from $period$namesEn.$lastEn"),
            listOf("$periodHi$fromHi ${f.total} $word aaye$namesEn.$lastHi", "$periodHi$fromHi aapke ${f.total} $word hue$namesEn.$lastHi", "${f.total} $word$fromHi, $periodHi$namesEn.$lastHi"))
        else p.pick("calls.some",
            listOf("You have $countEn$from $period$namesEn.$lastEn", "$countEn$from $period$namesEn.$lastEn", "I found $countEn$from $period$namesEn.$lastEn"),
            listOf("$periodHi$fromHi ${f.total} $word hain$namesEn.$lastHi", "$periodHi$fromHi kul ${f.total} $word mile$namesEn.$lastHi", "${f.total} $word$fromHi, $periodHi$namesEn.$lastHi"))
        return if (f.yesNo) (if (hi) "Haan. " else "Yes. ") + body else body
    }

    /** [kind] is "text message" or "notification"; [filter] is the sender or app the user asked about. */
    fun messages(kind: String, f: MessageFacts, now: Long, zone: ZoneId, p: Phrasing): String {
        val hi = p.hinglish
        val word = (if (f.unreadOnly) "unread " else "") + kind
        val period = Say.period(f.period)
        val periodHi = Say.periodHi(f.period)
        val from = f.filter?.let { " from $it" } ?: ""
        val fromHi = f.filter?.let { " $it se" } ?: ""
        val about = f.searchText?.let { " about “$it”" } ?: ""
        val aboutHi = f.searchText?.let { " “$it” wale" } ?: ""
        if (f.total == 0) return p.pick("$kind.none",
            listOf("No ${word}s$from$about $period.", "Nothing found: no ${word}s$from$about $period.", "I checked, there are no ${word}s$from$about $period."),
            listOf("$periodHi$fromHi$aboutHi koi $word nahi hai.", "Dekh liya, $periodHi$fromHi$aboutHi koi $word nahi mila.", "$periodHi$fromHi$aboutHi ek bhi $word nahi."))
        val latest = f.latest
        val lastAt = latest?.let { Say.time(it.time, now, zone, hi) }
        val preview = latest?.text?.takeIf { it.isNotBlank() }?.let { " “${Say.preview(it)}”" } ?: ""
        if (f.latestOnly && latest != null) return p.pick("$kind.latest",
            listOf("Latest $kind is from ${latest.who} at $lastAt:$preview", "Most recent: ${latest.who}, $lastAt:$preview", "The newest one is from ${latest.who} ($lastAt):$preview"),
            listOf("Sabse naya $kind ${latest.who} ka hai, $lastAt:$preview", "Latest: ${latest.who}, $lastAt:$preview", "Aakhri $kind ${latest.who} se aaya, $lastAt:$preview"))
        val names = if (f.filter == null) Say.topNames(f.byName) else ""
        val mostlyEn = if (names.isNotBlank()) " Mostly from $names." else ""
        val mostlyHi = if (names.isNotBlank()) " Zyada tar $names." else ""
        val lastEn = latest?.let { " Latest from ${it.who} at $lastAt:$preview" } ?: ""
        val lastHi = latest?.let { " Latest ${it.who} ka, $lastAt:$preview" } ?: ""
        val countEn = Say.plural(f.total, word)
        return p.pick("$kind.some",
            listOf("You have $countEn$from$about $period.$mostlyEn$lastEn", "$countEn$from$about $period.$mostlyEn$lastEn", "I found $countEn$from$about $period.$mostlyEn$lastEn"),
            listOf("$periodHi$fromHi$aboutHi ${f.total} $word hain.$mostlyHi$lastHi", "$periodHi$fromHi$aboutHi kul ${f.total} $word mile.$mostlyHi$lastHi", "${f.total} $word$fromHi$aboutHi, $periodHi.$mostlyHi$lastHi"))
    }
}

enum class InsightLevel { URGENT, ATTENTION, SUGGESTION }

/** One thing worth pointing out in the found data. [rule] names the fixed rule, for the reply log. */
data class Insight(val level: InsightLevel, val rule: String, val english: String, val hinglish: String) {
    fun text(hinglish: Boolean) = if (hinglish) this.hinglish else english
}

/** What the bill/action check found in one message. [bill] false means "action needed". */
data class Flag(val bill: Boolean, val amount: String?, val dueAt: Long?)

/**
 * The "important and suggestions" layer. Fixed rules only (no AI), run over rows a question already found:
 * - missed calls from a saved contact not called back (3 within 2 hours = urgent);
 * - bills, payments due and "action required" messages, using PocketMind's attention word lists;
 * - money that left a bank account in the last 24 hours.
 * Names, amounts and times are copied from the rows, never made up.
 */
object InsightRules {
    const val HOUR = 3_600_000L
    const val MAX = 3
    private val NUMBER_ONLY = Regex("[+()\\d\\s-]+")
    private val MONEY_OUT = Regex("\\b(debited|spent|paid|withdrawn|sent)\\b", RegexOption.IGNORE_CASE)
    private val MONEY_IN = Regex("\\b(credited|received|refund(ed)?)\\b", RegexOption.IGNORE_CASE)
    private val AMOUNT = Regex("(?:₹|rs\\.?|inr)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
    private val OTP = Regex("\\b(otp|one time password|verification code)\\b", RegexOption.IGNORE_CASE)

    private fun named(who: String) = who.isNotBlank() && !who.matches(NUMBER_ONLY) &&
        !who.equals("unknown", true) && !who.equals("unknown caller", true)

    /** Oldest recent missed call in [calls]; the caller fetches every call since then to see who was called back. */
    fun missedSince(calls: List<EventRow>, now: Long): Long? =
        calls.filter { it.callType == CallTypes.MISSED && it.time >= now - 48 * HOUR && named(it.who) }.minOfOrNull { it.time }

    fun forCalls(calls: List<EventRow>, laterCalls: List<EventRow>, now: Long, zone: ZoneId): List<Insight> {
        val missed = calls.filter { it.callType == CallTypes.MISSED && it.time >= now - 48 * HOUR && named(it.who) }
        return missed.groupBy { it.who.trim() }.mapNotNull { (who, rows) ->
            val last = rows.maxOf { it.time }
            val spoke = (laterCalls + calls).any { c ->
                c.who.trim().equals(who, true) && c.time > last &&
                    (c.callType == CallTypes.OUTGOING || (c.callType == CallTypes.INCOMING && c.durationSec > 0))
            }
            if (spoke) return@mapNotNull null
            val n = rows.size
            val burst = rows.count { it.time >= last - 2 * HOUR }
            val t = Say.time(last, now, zone)
            val tHi = Say.time(last, now, zone, true)
            if (n >= 2) Insight(
                if (burst >= 3) InsightLevel.URGENT else InsightLevel.ATTENTION, "missed_call_no_callback",
                "$who called $n times (last at $t) and you haven't called back. Call back?",
                "$who ne $n baar call kiya (last $tHi), aapne abhi tak call back nahi kiya. Call back karein?"
            ) else Insight(
                InsightLevel.ATTENTION, "missed_call_no_callback",
                "You missed $who's call at $t and haven't called back yet. Call back?",
                "$who ki call $tHi pe miss hui, abhi tak call back nahi kiya. Call back karein?"
            )
        }.sortedBy { it.level.ordinal }.take(MAX)
    }

    /** [detect] is PocketMind's bill/action check; [isSms] turns on the money-out rule. */
    fun forMessages(rows: List<EventRow>, isSms: Boolean, now: Long, zone: ZoneId, detect: (EventRow) -> Flag?): List<Insight> {
        val out = mutableListOf<Insight>()
        val startToday = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val seen = mutableSetOf<String>()
        rows.asSequence()
            .filter { it.time >= now - 7 * 24 * HOUR && !OTP.containsMatchIn(it.text) }
            .mapNotNull { row ->
                val f = detect(row) ?: return@mapNotNull null
                if (f.dueAt != null && f.dueAt < startToday) return@mapNotNull null          // already past
                if (f.dueAt == null && row.time < now - 3 * 24 * HOUR) return@mapNotNull null  // old, no date
                if (!seen.add("${row.who}|${f.amount}|${f.bill}")) return@mapNotNull null
                val amount = f.amount?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                if (f.bill) {
                    val soon = f.dueAt != null && f.dueAt < startToday + 2 * 24 * HOUR
                    val day = f.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)) }
                    Insight(if (soon) InsightLevel.URGENT else InsightLevel.ATTENTION, "bill_due",
                        "Bill or payment from ${row.who}$amount${day?.let { " — due $it" } ?: ""}.",
                        "${row.who} ka bill/payment$amount${day?.let { " — $it tak bharna hai" } ?: ""}.")
                } else Insight(InsightLevel.ATTENTION, "action_needed",
                    "${row.who} says you need to act: “${Say.preview(row.text)}”",
                    "${row.who} ke hisaab se kuch karna hai: “${Say.preview(row.text)}”")
            }.take(2).forEach { out += it }
        if (isSms) moneyOut(rows, now)?.let { out += it }
        return out.sortedBy { it.level.ordinal }.take(MAX)
    }

    private fun moneyOut(rows: List<EventRow>, now: Long): Insight? {
        val spent = rows.filter {
            it.time >= now - 24 * HOUR && MONEY_OUT.containsMatchIn(it.text) && !MONEY_IN.containsMatchIn(it.text) &&
                AMOUNT.containsMatchIn(it.text) && !OTP.containsMatchIn(it.text)
        }
        if (spent.isEmpty()) return null
        val total = spent.mapNotNull { AMOUNT.find(it.text)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull() }.sum()
        val amount = String.format(Locale.ENGLISH, "%,.0f", total)
        val n = spent.size
        return Insight(InsightLevel.SUGGESTION, "money_left_account",
            "₹$amount left your account in ${Say.plural(n, "payment")} in the last 24 h. Check ${if (n == 1) "it's" else "they're all"} yours.",
            "Pichle 24 ghante mein $n payment se ₹$amount account se gaye. Check kar lo sab aapke hi hain.")
    }
}

/** Puts the answer and the insights together: urgent first, then the answer, then attention and suggestions. */
object AnswerComposer {
    fun compose(answer: String, insights: List<Insight>, hinglish: Boolean, opener: String? = null): String = buildString {
        opener?.let { append(it).append('\n') }
        val urgent = insights.filter { it.level == InsightLevel.URGENT }
        val attention = insights.filter { it.level == InsightLevel.ATTENTION }
        val suggest = insights.filter { it.level == InsightLevel.SUGGESTION }
        urgent.forEach { append("🚨 ").append(it.text(hinglish)).append('\n') }
        if (urgent.isNotEmpty()) append('\n')
        append(answer)
        if (attention.isNotEmpty()) {
            append("\n\n").append(if (hinglish) "⚠ Dhyan dein:" else "⚠ Needs attention:")
            attention.forEach { append("\n• ").append(it.text(hinglish)) }
        }
        if (suggest.isNotEmpty()) {
            append("\n\n").append(if (hinglish) "💡 Sujhav:" else "💡 Suggestion:")
            suggest.forEach { append("\n• ").append(it.text(hinglish)) }
        }
    }
}

/** Everyday replies (hello, thanks, "I can't do that offline") with varied English or Hinglish wording. */
object SmallTalk {
    val OFFLINE_EXAMPLES = listOf("show missed calls today", "how many texts from bank yesterday", "aaj ke whatsapp notifications dikhao")

    fun restyle(reply: String, p: Phrasing): String {
        if (p.variety.fixed) return reply
        return when {
            reply.startsWith("Hi! I'm here.") -> p.pick("hello",
                listOf(reply, "Hello! Ask me about your calls, texts or notifications.", "Hey! What do you want to check?", "Hi there! How can I help today?"),
                listOf("Namaste! Batao, kya dekhna hai?", "Hello ji! Calls, SMS ya notifications, kuch bhi poochho.", "Haan ji, boliye. Kya madad karun?"))
            reply.startsWith("You're welcome!") -> p.pick("thanks",
                listOf(reply, "Anytime!", "Glad I could help!", "No problem at all."),
                listOf("Koi baat nahi!", "Aapka swagat hai!", "Kabhi bhi, bas bolo!"))
            reply.startsWith("I'm doing well") -> p.pick("howareyou",
                listOf(reply, "All good here! What can I check for you?", "Doing great, thanks! What do you need?"),
                listOf("Main badhiya hoon, aap batao?", "Sab theek! Kya dekhna hai?", "Mast hoon! Bolo, kya madad karun?"))
            reply.startsWith("Take care!") -> p.pick("bye",
                listOf(reply, "Bye! I'm here when you need me.", "See you soon!"),
                listOf("Chalo, phir milte hain!", "Bye! Zarurat ho to bula lena.", "Take care, phir baat karte hain!"))
            else -> reply
        }
    }

    /** Reply when "offline only" is on and the fixed rules don't understand the question. */
    fun notUnderstood(p: Phrasing): String {
        val lead = p.pick("unknown",
            listOf("I couldn't understand that with my offline rules.", "Hmm, that one isn't covered by my offline rules yet.", "Sorry, I can't answer that on this phone offline."),
            listOf("Ye mujhe offline rules se samajh nahi aaya.", "Sorry, ye wala abhi offline nahi kar sakta.", "Hmm, iska jawab mere offline rules mein nahi hai."))
        val tryThese = if (p.hinglish) "Aise poochh ke dekho:" else "Try asking like this:"
        return lead + "\n" + tryThese + OFFLINE_EXAMPLES.joinToString("") { "\n• $it" }
    }
}
