package com.pocketmind.reply

import com.pocketmind.LocalIntent
import com.pocketmind.LocalIntentKind
import com.pocketmind.LocalQueryAction
import java.util.Base64
import java.util.Locale

/** Where the engine keeps its counts and log. The app uses encrypted storage; tests use memory. */
interface TextStore {
    fun read(): String?
    fun write(value: String)
}

class MemoryTextStore(private var value: String? = null) : TextStore {
    override fun read(): String? = value
    override fun write(value: String) { this.value = value }
}

/**
 * What a data question means, without its exact words: "missed calls today" and "aaj kitne miss call aaye"
 * give the same shape, so they count as the same question. Built only from what the fixed rules understood.
 */
object QuestionShape {
    private val ENC = Base64.getUrlEncoder().withoutPadding()
    private val DEC = Base64.getUrlDecoder()
    fun b64(s: String): String = ENC.encodeToString(s.toByteArray(Charsets.UTF_8))
    fun unb64(s: String): String = runCatching { String(DEC.decode(s), Charsets.UTF_8) }.getOrDefault("")

    /** Only data lookups with a relative time (or no time) can be answered again by themselves later. */
    fun autoEligible(i: LocalIntent): Boolean = i.kind != LocalIntentKind.CALCULATION && Say.isRelative(i.datePhrase)

    /** Stable text for counting: same meaning, same key. Also enough to rebuild the question. */
    fun key(i: LocalIntent): String = listOf(
        i.kind.name, i.action.name, i.callType?.toString().orEmpty(), i.contact?.lowercase(Locale.ROOT).orEmpty(),
        i.source?.lowercase(Locale.ROOT).orEmpty(), if (i.unreadOnly) "unread" else "", i.searchText?.lowercase(Locale.ROOT).orEmpty(),
        i.datePhrase?.lowercase(Locale.ROOT).orEmpty(), if (i.yesNoQuestion) "yn" else ""
    ).joinToString("|")

    fun fromKey(key: String): LocalIntent? {
        val p = key.split('|')
        if (p.size != 9) return null
        val kind = runCatching { LocalIntentKind.valueOf(p[0]) }.getOrNull() ?: return null
        val action = runCatching { LocalQueryAction.valueOf(p[1]) }.getOrNull() ?: return null
        return LocalIntent(kind = kind, action = action, callType = p[2].toIntOrNull(), contact = p[3].ifBlank { null },
            source = p[4].ifBlank { null }, unreadOnly = p[5] == "unread", searchText = p[6].ifBlank { null },
            datePhrase = p[7].ifBlank { null }, yesNoQuestion = p[8] == "yn")
    }

    /** Plain words for the question, e.g. "How many · missed calls · from papa · today". */
    fun label(i: LocalIntent): String {
        val what = when (i.kind) {
            LocalIntentKind.CALLS -> (when (i.callType) {
                CallTypes.MISSED -> "missed "; CallTypes.INCOMING -> "received "; CallTypes.OUTGOING -> "outgoing "
                CallTypes.REJECTED -> "rejected "; CallTypes.BLOCKED -> "blocked "; else -> ""
            }) + "calls"
            LocalIntentKind.SMS -> (if (i.unreadOnly) "unread " else "") + "texts"
            LocalIntentKind.NOTIFICATIONS -> (if (i.unreadOnly) "unread " else "") + "notifications"
            LocalIntentKind.INBOX_SUMMARY -> "inbox summary"
            LocalIntentKind.CALCULATION -> "calculation"
        }
        val how = when (i.action) {
            LocalQueryAction.COUNT -> "How many"; LocalQueryAction.LATEST -> "Latest"
            LocalQueryAction.SEARCH -> "Search"; LocalQueryAction.LIST -> "Show"
        }
        return buildList {
            add(how); add(what)
            i.contact?.let { add("from $it") }
            i.source?.let { add("from $it") }
            i.searchText?.let { add("about ‘$it’") }
            add(i.datePhrase ?: "all history")
        }.joinToString(" · ")
    }
}

/**
 * Counts how often each question (by meaning, see [QuestionShape]) is asked. A question asked [threshold] times
 * in the last [windowDays] days is a "usual question": the app answers it by itself when a data session starts.
 * Counts are only cleared by "Reset question counts" (typed YES).
 */
class QuestionStats(private val store: TextStore, val threshold: Int = 10, val windowDays: Int = 30) {
    data class Entry(val key: String, val times: List<Long>, val total: Int) {
        fun recent(now: Long, windowMs: Long) = times.count { it >= now - windowMs }
    }
    data class Habit(val intent: LocalIntent, val count: Int)

    private val windowMs get() = windowDays * 24L * 3_600_000L
    private var entries: MutableMap<String, Entry>? = null
    private var greetedAt = 0L

    @Synchronized private fun load(): MutableMap<String, Entry> {
        entries?.let { return it }
        val map = LinkedHashMap<String, Entry>()
        store.read()?.lineSequence()?.forEach { line ->
            val p = line.split('\t')
            when {
                p.size == 2 && p[0] == "G" -> greetedAt = p[1].toLongOrNull() ?: 0L
                p.size == 4 && p[0] == "Q" -> {
                    val key = QuestionShape.unb64(p[1])
                    if (key.isNotBlank()) map[key] = Entry(key, p[3].split(' ').mapNotNull { it.toLongOrNull() }, p[2].toIntOrNull() ?: 0)
                }
            }
        }
        entries = map
        return map
    }

    @Synchronized private fun save() {
        val map = entries ?: return
        store.write(buildString {
            append("G\t").append(greetedAt).append('\n')
            map.values.forEach { e -> append("Q\t").append(QuestionShape.b64(e.key)).append('\t').append(e.total).append('\t').append(e.times.joinToString(" ")).append('\n') }
        })
    }

    /** Adds one ask. Returns how many times it was asked in the last [windowDays] days, this one included. */
    @Synchronized fun record(intent: LocalIntent, now: Long): Int {
        val map = load()
        val key = QuestionShape.key(intent)
        val old = map[key]
        val times = ((old?.times ?: emptyList()).filter { it >= now - windowMs } + now).takeLast(500)
        map[key] = Entry(key, times, (old?.total ?: 0) + 1)
        save()
        return times.size
    }

    /** Usual questions, most asked first, at most [limit]. */
    @Synchronized fun habits(now: Long, limit: Int = 3): List<Habit> = load().values
        .mapNotNull { e -> QuestionShape.fromKey(e.key)?.takeIf(QuestionShape::autoEligible)?.let { Habit(it, e.recent(now, windowMs)) } }
        .filter { it.count >= threshold }
        .sortedByDescending { it.count }
        .take(limit)

    /** Every counted question with its count in the window, most asked first. */
    @Synchronized fun all(now: Long): List<Triple<String, Int, Int>> = load().values
        .map { e -> Triple(QuestionShape.fromKey(e.key)?.let(QuestionShape::label) ?: e.key, e.recent(now, windowMs), e.total) }
        .sortedWith(compareByDescending<Triple<String, Int, Int>> { it.second }.thenByDescending { it.third })

    @Synchronized fun lastGreetedAt(): Long { load(); return greetedAt }
    @Synchronized fun markGreeted(now: Long) { load(); greetedAt = now; save() }

    @Synchronized fun reset() {
        entries = LinkedHashMap()
        greetedAt = 0L
        save()
    }
}

/** One line of the reply log: how one message was understood and answered. */
data class EngineLogEntry(
    val at: Long,
    val question: String,
    val understood: String,
    val source: String,
    val found: Int,
    val rules: String,
    val reply: String,
    val millis: Long,
    val askedTimes: Int = 0
)

/** The reply log: the newest [max] answers, so you can see how each question was understood and answered. */
class EngineLog(private val store: TextStore, val max: Int = 200) {
    private var rows: ArrayDeque<EngineLogEntry>? = null

    @Synchronized private fun load(): ArrayDeque<EngineLogEntry> {
        rows?.let { return it }
        val list = ArrayDeque<EngineLogEntry>()
        store.read()?.lineSequence()?.forEach { line ->
            val p = line.split('\t')
            if (p.size >= 8) runCatching {
                list.addLast(EngineLogEntry(p[0].toLong(), QuestionShape.unb64(p[1]), QuestionShape.unb64(p[2]), QuestionShape.unb64(p[3]),
                    p[4].toInt(), QuestionShape.unb64(p[5]), QuestionShape.unb64(p[6]), p[7].toLong(), p.getOrNull(8)?.toIntOrNull() ?: 0))
            }
        }
        rows = list
        return list
    }

    @Synchronized fun add(entry: EngineLogEntry) {
        val list = load()
        list.addLast(entry.copy(question = entry.question.take(300), reply = entry.reply.take(400), understood = entry.understood.take(200)))
        while (list.size > max) list.removeFirst()
        store.write(list.joinToString("\n") { e ->
            listOf(e.at.toString(), QuestionShape.b64(e.question), QuestionShape.b64(e.understood), QuestionShape.b64(e.source), e.found.toString(),
                QuestionShape.b64(e.rules), QuestionShape.b64(e.reply), e.millis.toString(), e.askedTimes.toString()).joinToString("\t")
        })
    }

    /** Newest first. */
    @Synchronized fun entries(): List<EngineLogEntry> = load().toList().asReversed()

    @Synchronized fun clear() { rows = ArrayDeque(); store.write("") }
}
