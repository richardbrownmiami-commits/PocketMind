package com.pocketmind.catalog

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.core.app.NotificationManagerCompat
import com.pocketmind.LocalTimeParser
import com.pocketmind.data.PocketMindDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Clock
import java.util.Locale
import kotlin.math.abs

data class CatalogGroup(val words: List<String>, val weight: Double, val must: Boolean, val slot: Boolean)
data class CatalogTask(
    val id: String, val kind: String, val title: String, val examples: List<String>,
    val groups: List<CatalogGroup>, val notGroups: List<List<String>>, val slots: List<String>,
    val needs: List<String>, val sql: String?, val countSql: String?, val answer: String,
    val buttons: List<String>, val tool: String?, val confirm: Boolean
)
data class CatalogMatch(val task: CatalogTask, val score: Double, val matchedWeight: Double, val matchedGroups: Int, val band: String)
data class CatalogSlots(
    val since: Long? = null, val until: Long? = null, val timeText: String = "",
    val actor: String? = null, val source: String? = null, val text: String? = null,
    val durationMinutes: Long? = null, val missing: String? = null, val suggestions: List<String> = emptyList()
)
data class CatalogQueryResult(val rows: List<Map<String, Any?>>, val total: Long, val sql: String, val argCount: Int)
data class CatalogRouteResult(
    val handled: Boolean, val reply: String? = null, val match: CatalogMatch? = null,
    val suggestions: List<CatalogMatch> = emptyList(), val slots: CatalogSlots? = null,
    val query: CatalogQueryResult? = null, val unknown: Boolean = false
)

class TaskCatalog private constructor(
    val tasks: List<CatalogTask>, val globalNot: List<String>,
    val globalNotPenalty: Double, val autoRunThreshold: Double, val askThreshold: Double
) {
    private val byId = tasks.associateBy { it.id }
    fun task(id: String): CatalogTask? = byId[id]

    companion object {
        fun fromAssets(context: Context): TaskCatalog =
            context.assets.open("task_catalog.json").bufferedReader().use { fromJson(it.readText()) }

        fun fromJson(json: String): TaskCatalog {
            val root = JSONObject(json)
            require(root.optInt("version", -1) == 1) { "Unsupported task catalog JSON version" }
            val array = root.getJSONArray("tasks")
            val tasks = ArrayList<CatalogTask>(array.length())
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val groupArray = item.optJSONArray("groups") ?: JSONArray()
                val groups = (0 until groupArray.length()).map { g ->
                    val group = groupArray.getJSONObject(g)
                    CatalogGroup(group.strings("words"), group.optDouble("weight", 1.0), group.optBoolean("must"), group.optBoolean("slot"))
                }
                val notGroups = ArrayList<List<String>>()
                val not = item.optJSONArray("not") ?: JSONArray()
                for (n in 0 until not.length()) {
                    when (val entry = not.opt(n)) {
                        is JSONArray -> notGroups += entry.strings()
                        is String -> notGroups += listOf(entry)
                    }
                }
                val task = CatalogTask(
                    id = item.getString("id"), kind = item.getString("kind"),
                    title = item.optString("title", item.getString("id")),
                    examples = item.strings("examples"), groups = groups, notGroups = notGroups,
                    slots = item.strings("slots"), needs = item.strings("needs"),
                    sql = item.optString("sql").takeIf { it.isNotBlank() },
                    countSql = item.optString("count_sql").takeIf { it.isNotBlank() && it != "null" },
                    answer = item.optString("answer"), buttons = item.strings("buttons"),
                    tool = item.optString("tool").takeIf { it.isNotBlank() }, confirm = item.optBoolean("confirm")
                )
                require(task.id.matches(Regex("[a-z][a-z0-9_]{1,63}")))
                require(task.kind in setOf("sql", "tool", "web"))
                require(task.title.isNotBlank()) { task.id + " must define a title" }
                require(task.examples.size == 3 && task.examples.all { it.isNotBlank() }) {
                    task.id + " must have exactly 3 non-empty examples"
                }
                require(task.groups.isNotEmpty()) { task.id + " must define intent groups" }
                require(task.groups.all { group ->
                    group.words.isNotEmpty() && group.words.all(String::isNotBlank) &&
                        group.weight.isFinite() && group.weight > 0.0
                }) { task.id + " contains an invalid intent group" }
                require(task.slots.all { it in setOf("TIME", "ACTOR", "SOURCE", "TEXT", "DURATION") }) {
                    task.id + " contains an unsupported slot"
                }
                require(task.needs.all { it in task.slots }) { task.id + " requires a slot it does not declare" }
                require(task.answer.isNotBlank()) { task.id + " must define an answer template" }
                if (task.kind == "sql") {
                    require(!task.sql.isNullOrBlank())
                    require(!task.countSql.isNullOrBlank()) { task.id + " must define count_sql" }
                    validateSql(task.sql ?: error("Missing SQL"))
                    validateSql(task.countSql ?: error("Missing count SQL"))
                }
                if (task.kind == "tool") require(!task.tool.isNullOrBlank()) { task.id + " must define a tool" }
                tasks += task
            }
            require(tasks.size == 32) { "Catalog must contain exactly 32 tasks" }
            require(tasks.map { it.id }.distinct().size == tasks.size) { "Duplicate catalog task id" }
            require(tasks.count { it.kind == "sql" } == 24 && tasks.count { it.kind == "tool" } == 6 &&
                tasks.count { it.kind == "web" } == 2) { "Unexpected catalog task-kind counts" }
            val thresholds = root.optJSONObject("thresholds") ?: error("Catalog thresholds are missing")
            val auto = thresholds.optDouble("auto_run", Double.NaN)
            val ask = thresholds.optDouble("ask", Double.NaN)
            require(auto == 0.8 && ask == 0.5) { "Catalog thresholds must be 0.80/0.50" }
            require(thresholds.optBoolean("pick_highest_when_two_pass", false)) {
                "Catalog must explicitly enable highest-score selection when multiple tasks pass"
            }
            require(root.optJSONArray("global_not")?.length()?.let { it > 0 } == true) {
                "Catalog global_not list must not be empty"
            }
            return TaskCatalog(tasks, root.strings("global_not"), root.optDouble("global_not_penalty", 0.4), auto, ask)
        }

        private fun JSONObject.strings(key: String): List<String> = optJSONArray(key).strings()
        private fun JSONArray?.strings(): List<String> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf(String::isNotBlank) }

        private fun validateSql(sql: String) {
            require(!sql.contains(";") && !sql.contains("--") && !sql.contains("/*")) { "Unsafe SQL syntax" }
            require(Regex("(?is)^\\s*SELECT\\b.*\\bFROM\\s+events\\b").containsMatchIn(sql)) { "Catalog SQL must SELECT from events" }
            require(!Regex("(?is)\\b(?:INSERT|UPDATE|DELETE|REPLACE|DROP|ALTER|CREATE|PRAGMA|ATTACH|DETACH)\\b").containsMatchIn(sql))
            val tables = Regex("(?i)\\b(?:FROM|JOIN)\\s+([a-z_][a-z0-9_]*)").findAll(sql).map { it.groupValues[1].lowercase(Locale.ROOT) }
            require(tables.all { it == "events" }) { "Catalog SQL may read only events" }
            val params = Regex(":([a-zA-Z][a-zA-Z0-9_]*)").findAll(sql).map { it.groupValues[1] }
            require(params.all { it in setOf("since", "until", "actor", "source", "text") }) { "Unsupported SQL parameter" }
        }
    }
}

class TaskMatcher(private val catalog: TaskCatalog) {
    @Volatile private var learnedExamples: Map<String, List<String>> = emptyMap()
    @Volatile private var disabledTasks: Set<String> = emptySet()

    fun setDisabledTasks(taskIds: Set<String>) {
        disabledTasks = taskIds
    }

    fun isEnabled(taskId: String): Boolean = taskId !in disabledTasks

    fun setLearnedExamples(examples: Map<String, List<String>>) {
        learnedExamples = examples.mapValues { (_, values) -> values.distinct().take(100) }
    }

    fun normalize(raw: String): String {
        var value = raw.lowercase(Locale.ROOT).replace('’', '\'')
            .replace(Regex("\\bmis\\s+call\\b"), "misscall")
            .replace(Regex("\\bmiss\\s+calls\\b"), "misscalls")
            .replace(Regex("\\bmsgs?\\b"), "message")
            .replace(Regex("\\bnotifs?\\b"), "notification")
            .replace(Regex("\\b(\\d+)\\s*(hours?|hrs?|minutes?|mins?|days?)\\b"), "$1 $2")
            .replace("'", "").replace(Regex("[^a-z0-9%<> ]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        value = value.replace(Regex("\\b(?:last|past)\\s+\\d+\\s+(?:hours?|minutes?|days?)\\b"), "timewindow")
        return value.replace(Regex("\\b(?:last night|last week|last month|last year)\\b"), "timewindow")
    }

    fun normalizeForLearning(taskId: String, raw: String, slotsJson: String? = null): String {
        val task = catalog.task(taskId) ?: return normalize(raw)
        val slots = runCatching { JSONObject(slotsJson ?: "{}") }.getOrDefault(JSONObject())
        var value = raw
        fun replaceExact(key: String, placeholder: String) {
            val candidate = slots.optString(key).takeIf { it.isNotBlank() && it != "null" } ?: return
            val normalizedCandidate = normalize(candidate)
            if (normalizedCandidate.isNotBlank()) {
                val pattern = Regex("(?<![a-z0-9])" + Regex.escape(normalizedCandidate) + "(?![a-z0-9])")
                value = pattern.replace(value.lowercase(Locale.ROOT), placeholder)
            }
        }
        fun replaceCaptured(pattern: Regex, placeholder: String) {
            val match = pattern.find(value) ?: return
            val range = match.groups[1]?.range ?: return
            value = value.replaceRange(range, placeholder)
        }
        if ("ACTOR" in task.slots) {
            replaceExact("actor", "<actor>")
            replaceCaptured(Regex("(?i)\\b(?:from|by|with|via|on)\\s+([a-z][a-z0-9_' -]{0,35}?)(?=\\s+(?:today|yesterday|tonight|last|past|this|between|and|as well|plus|then)\\b|[?.!,]|$)"), "<actor>")
        }
        if ("SOURCE" in task.slots) {
            replaceExact("source", "<source>")
            replaceCaptured(Regex("(?i)\\b(?:from|by|with|via|on)\\s+([a-z][a-z0-9_' -]{0,35}?)(?=\\s+(?:today|yesterday|tonight|last|past|this|between|and|as well|plus|then)\\b|[?.!,]|$)"), "<source>")
        }
        if ("TEXT" in task.slots) {
            replaceExact("text", "<text>")
            replaceCaptured(Regex("(?i)\\b(?:containing|about|with the word|regarding|mention|search\\s+(?:my\\s+)?(?:sms|messages?)\\s+for|search\\s+for|find\\s+for)\\s+([a-z0-9][a-z0-9 _'-]{0,79}?)(?=\\s+(?:today|yesterday|tonight|last|past|this|between|and|as well|plus|then)\\b|[?.!,]|$)"), "<text>")
        }
        if (slots.has("timeText")) replaceExact("timeText", "<time>")
        if ("TIME" in task.slots) {
            val range = Regex("(?i)\\bbetween\\s+.+?\\s+and\\s+.+?(?=\\s+(?:and|also|plus|then|&)\\s+|[?.!,]|$)")
            value = range.replace(value, "<time>")
            val time = Regex("(?i)\\b(?:last|past)\\s*\\d+\\s*(?:hours?|hrs?|minutes?|mins?|days?)\\b|\\b(?:today|yesterday|tonight|last night|last week|last month|last year|this week|this month|since morning|since noon|since evening|this morning|this afternoon|this evening|yesterday morning|yesterday evening)\\b")
            value = time.replace(value, "<time>")
        }
        if ("DURATION" in task.slots) {
            val duration = slots.optLong("durationMinutes", 0L)
            val pattern = if (duration > 0L) Regex("(?i)\\b" + duration + "\\s*(?:minutes?|mins?)\\b")
                else Regex("(?i)\\b\\d+\\s*(?:seconds?|secs?|minutes?|mins?|hours?|hrs?)\\b")
            value = pattern.replace(value, "<duration>")
        }
        return normalize(value)
    }

    fun match(raw: String, limit: Int = 10): List<CatalogMatch> {
        val normalized = normalize(raw)
        if (normalized.isBlank()) return emptyList()
        val tokens = normalized.split(' ').filter(String::isNotBlank)
        return catalog.tasks.asSequence().filterNot { it.id in disabledTasks }.mapNotNull { task ->
            val phraseHits = task.groups.map { group -> group.words.any { phraseMatches(normalized, tokens, it) } }
            val slotResolved = task.slots.associateWith { hasCue(raw, it) }
            val slotGroupSlot = task.needs.firstOrNull { it in setOf("ACTOR", "SOURCE", "TEXT") }
                ?: task.slots.filter { it in setOf("ACTOR", "SOURCE", "TEXT") }.singleOrNull()
            val hits = task.groups.indices.map { index ->
                if (task.groups[index].slot) slotGroupSlot != null && slotResolved[slotGroupSlot] == true
                else phraseHits[index]
            }
            if (task.groups.indices.any { task.groups[it].must && !hits[it] }) return@mapNotNull null
            val matchedWeight = task.groups.indices.filter { hits[it] }.sumOf { task.groups[it].weight }
            val totalWeight = task.groups.sumOf { it.weight }.coerceAtLeast(0.0001)
            val learned = learnedExamples[task.id].orEmpty()
            val learningNormalized = normalizeForLearning(task.id, raw)
            val examples = task.examples.map { normalizeForLearning(task.id, it) } + learned.map { normalizeForLearning(task.id, it) }
            val exactLearned = learned.any { normalizeForLearning(task.id, it) == learningNormalized }
            var score = if (exactLearned) 1.0 else 0.85 * matchedWeight / totalWeight +
                0.15 * examples.maxOf { jaccard(learningNormalized, it) }
            score -= task.notGroups.count { group -> group.any { phraseMatches(normalized, tokens, it) } } * 0.3
            if (task.kind != "web" && catalog.globalNot.any { phraseMatches(normalized, tokens, it) }) score -= catalog.globalNotPenalty
            task.needs.forEach { need -> if (!hasCue(raw, need)) score *= 0.6 }
            val groups = hits.count { it }
            score = score.coerceIn(0.0, 1.0)
            CatalogMatch(task, score, matchedWeight, groups,
                if (score >= catalog.autoRunThreshold) "auto" else if (score >= catalog.askThreshold) "ask" else "unknown")
        }.sortedWith(compareByDescending<CatalogMatch> { it.score }.thenByDescending { it.matchedWeight }
            .thenByDescending { it.matchedGroups }.thenBy { it.task.id }).take(limit).toList()
    }

    private fun hasCue(raw: String, slot: String): Boolean = when (slot) {
        "TIME" -> Regex("(?i)\\b(today|yesterday|tonight|last|past|since|between|morning|evening|noon)\\b").containsMatchIn(raw)
        "ACTOR" -> Regex("(?i)\\b(from|by|with|of)\\s+\\w+|\\bdid\\s+(?!anyone|someone|somebody|anybody)\\w+\\s+(call|text|message|ring)\\b|\\bwho\\s+did\\s+i\\s+(call|phone|text)\\b").containsMatchIn(raw)
        "SOURCE" -> Regex("(?i)\\b(from|on|via)\\s+\\w+|\\b(?:show|check|list|read|any|what did|did)\\s+[a-z][a-z0-9._-]{1,30}\\s+(?:alerts?|notifications?)\\b|\\b(?:did|what did)\\s+[a-z][a-z0-9._-]{1,30}\\s+(?:notify|alert|message)\\b").containsMatchIn(raw)
        "TEXT" -> Regex("(?i)\\b(containing|about|with the word|regarding|mention|find|search)\\b").containsMatchIn(raw)
        "DURATION" -> Regex("(?i)\\b\\d+\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)\\b").containsMatchIn(raw)
        else -> false
    }

    private fun phraseMatches(text: String, tokens: List<String>, rawPhrase: String): Boolean {
        val phrase = normalize(rawPhrase)
        if (phrase == "<num>") return tokens.any { it.toDoubleOrNull() != null }
        if ((" " + text + " ").contains(" " + phrase + " ")) return true
        if (phrase.contains(' ') || phrase.length < 7) return false
        return tokens.any { it.length >= 6 && distanceOne(it, phrase) }
    }

    private fun jaccard(a: String, b: String): Double {
        val stop = setOf("the", "a", "an", "i", "me", "my", "do", "does", "did", "you", "is", "are", "to", "of", "in", "on", "for", "have", "what", "show", "please")
        val left = a.split(' ').filter { it.length > 1 && it !in stop }.toSet()
        val right = b.split(' ').filter { it.length > 1 && it !in stop }.toSet()
        return if (left.isEmpty() || right.isEmpty()) 0.0 else left.intersect(right).size.toDouble() / left.union(right).size
    }

    private fun distanceOne(a: String, b: String): Boolean {
        if (abs(a.length - b.length) > 1) return false
        var i = 0; var j = 0; var edits = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { i++; j++ } else {
                if (++edits > 1) return false
                if (a.length > b.length) i++ else if (b.length > a.length) j++ else { i++; j++ }
            }
        }
        if (i < a.length || j < b.length) edits++
        return edits <= 1
    }
}

internal fun isExactCatalogSource(candidate: String?, sources: List<String>): Boolean {
    if (candidate.isNullOrBlank()) return false
    fun key(value: String) = value.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
    val normalized = key(candidate)
    return normalized.isNotBlank() && sources.any { key(it) == normalized }
}

class SlotExtractor(private val dao: PocketMindDao, private val clock: Clock = Clock.systemDefaultZone()) {
    suspend fun extract(task: CatalogTask, raw: String): CatalogSlots {
        val normalized = raw.lowercase(Locale.ROOT).replace('’', '\'').replace(Regex("\\s+"), " ").trim()
        val time = Regex("(?i)\\bbetween\\s+.+?\\s+and\\s+.+?(?=\\s+(?:and|also|plus|then|&)\\s+|[?.!,]|$)|\\b\\d+\\s*(?:hours?|hrs?|minutes?|mins?|days?)\\s+ago\\b|\\b(?:last|past)\\s*\\d+\\s*(?:hours?|hrs?|minutes?|mins?|days?)\\b|\\b(?:last|past)\\s+(?:hour|day)\\b|\\b(?:day before yesterday|today|yesterday|tonight|last night|last week|last month|last year|this week|this month|since morning|since noon|since evening|this morning|this afternoon|this evening|yesterday morning|yesterday evening)\\b")
            .find(normalized)?.value?.replace(Regex("(\\d)(hours?|hrs?|minutes?|mins?|days?)", RegexOption.IGNORE_CASE), "$1 $2")
        val range = if (time != null && "TIME" in task.slots) runCatching { LocalTimeParser.parse(time, clock) }.getOrNull() else null
        val text = if ("TEXT" in task.slots) {
            Regex("(?i)\\b(?:containing|contains|about|with the word|regarding|mention(?:ing)?|find|search(?: for)?)\\s+(.+?)(?=\\s+(?:today|yesterday|last|past|this)\\b|[?.!,]|$)")
                .find(raw)?.groupValues?.get(1)?.trim()?.replace(96.toChar().toString(), "")?.trim('"', '\'')
                ?.takeIf { it.isNotBlank() && it.length <= 120 }
        } else null
        val actors = if ("ACTOR" in task.slots) runCatching { dao.distinctEventActors() }.getOrDefault(emptyList()) else emptyList()
        // A source name must never be fuzzily resolved as a contact (for example, Alive -> Alice).
        val sources = if ("SOURCE" in task.slots || "ACTOR" in task.slots)
            runCatching { dao.distinctEventSources() }.getOrDefault(emptyList()) else emptyList()
        val sourceCandidate = if ("SOURCE" in task.slots) {
            extractAfter(normalized, listOf("from ", "on ", "via "))
                ?: Regex("(?i)\\b(?:show|check|list|read|any|what did|did)\\s+([a-z][a-z0-9._-]{1,30})\\s+(?:alerts?|notifications?)\\b")
                    .find(normalized)?.groupValues?.get(1)
                ?: Regex("(?i)\\b(?:did|what did)\\s+([a-z][a-z0-9._-]{1,30})\\s+(?:notify|alert)\\b")
                    .find(normalized)?.groupValues?.get(1)
        } else null
        val source = resolve(sourceCandidate, sources)
        val actorCandidate = if ("ACTOR" in task.slots) {
            extractAfter(normalized, listOf("from ", "by ", "with ", "of "))
                ?: Regex("(?i)\\bdid\\s+([a-z][a-z0-9 .'-]{1,35}?)\\s+(?:call|text|message|ring)\\s+me\\b")
                    .find(normalized)?.groupValues?.get(1)?.trim()
                ?: Regex("(?i)\\bwho\\s+did\\s+i\\s+(?:call|phone|text)\\s+(.+?)(?=\\s+(?:today|yesterday|last|past|this)\\b|[?.!,]|$)")
                    .find(normalized)?.groupValues?.get(1)?.trim()
        } else null
        val actor = if (source != null && same(actorCandidate, source) || isExactCatalogSource(actorCandidate, sources)) null
            else resolve(actorCandidate, actors.filterNot { candidate -> same(candidate, source) || isExactCatalogSource(candidate, sources) })
        val duration = if ("DURATION" in task.slots) {
            val m = Regex("(?i)\\b(\\d+)\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)\\b").find(normalized)
            val n = m?.groupValues?.get(1)?.toLongOrNull()
            val unit = m?.groupValues?.get(2)?.lowercase(Locale.ROOT).orEmpty()
            n?.let { if (unit.startsWith("hour") || unit.startsWith("hr")) it * 60 else if (unit.startsWith("sec")) maxOf(1, it / 60) else it }?.takeIf { it in 1..10080 }
        } else null
        val missing = task.needs.firstOrNull { need ->
            when (need) { "ACTOR" -> actor == null; "SOURCE" -> source == null; "TEXT" -> text == null; "TIME" -> range == null; else -> false }
        }
        val candidates = when (missing) { "ACTOR" -> closest(actorCandidate, actors); "SOURCE" -> closest(sourceCandidate, sources); else -> emptyList() }
        return CatalogSlots(range?.startMillis, range?.endMillis, time?.let { " " + it } ?: "",
            actor, source, text, duration, missing, candidates)
    }

    private fun extractAfter(text: String, prefixes: List<String>): String? {
        val alternatives = prefixes.joinToString("|") { Regex.escape(it.trim()) }
        val candidate = Regex("(?i)\\b(?:$alternatives)\\s+(.+)$")
            .find(text)?.groupValues?.get(1) ?: return null
        return candidate
            .replace(Regex("(?i)\\s+(?:between\\s+.+\\s+and\\s+.+|\\d+\\s*(?:hours?|hrs?|minutes?|mins?|days?)\\s+ago|(?:last|past)\\s*\\d+\\s*(?:hours?|hrs?|minutes?|mins?|days?)|(?:today|yesterday|tonight|last night|last week|last month|last year|this week|this month|since morning|since noon|since evening|this morning|this afternoon|this evening|yesterday morning|yesterday evening))\\b.*$"), "")
            .substringBefore(" and ").substringBefore(" as well").trim().trimEnd('?', '.', ',', '!')
            .takeIf { it.isNotBlank() && it.length <= 60 }
    }

    private fun resolve(candidate: String?, names: List<String>): String? {
        if (candidate.isNullOrBlank()) return null
        names.firstOrNull { norm(it) == norm(candidate) }?.let { return it }
        return names.filter { candidateKey ->
            val candidateNorm = norm(candidate)
            val nameNorm = norm(candidateKey)
            candidateNorm.isNotBlank() && nameNorm.isNotBlank() &&
                distance(nameNorm, candidateNorm) <= 1
        }.minByOrNull { distance(norm(it), norm(candidate)) }
    }
    private fun closest(candidate: String?, names: List<String>): List<String> =
        if (candidate.isNullOrBlank()) names.take(3) else names.sortedBy { distance(norm(it), norm(candidate)) }.take(3)
    private fun same(a: String?, b: String?): Boolean = !a.isNullOrBlank() && !b.isNullOrBlank() && norm(a) == norm(b)
    private fun norm(value: String): String = value.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
    private fun distance(a: String, b: String): Int {
        val row = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            var previous = row[0]; row[0] = i + 1
            for (j in b.indices) {
                val old = row[j + 1]
                row[j + 1] = minOf(row[j + 1] + 1, row[j] + 1, previous + if (a[i] == b[j]) 0 else 1)
                previous = old
            }
        }
        return row[b.length]
    }
}

class TaskSqlRunner(private val dao: PocketMindDao) {
    /**
     * Executes every shipped SQL template against the real on-device events view using
     * null, bound parameters. This is a read-only settings diagnostic; it does not use
     * CI fixtures and never executes catalog-provided writes.
     */
    suspend fun validateCatalog(catalog: TaskCatalog): List<String> = withContext(Dispatchers.IO) {
        buildList {
            catalog.tasks.filter { it.kind == "sql" }.forEach { task ->
                listOf("sql" to task.sql, "count_sql" to task.countSql).forEach { (label, statement) ->
                    if (statement.isNullOrBlank()) {
                        add("${task.id}.$label is missing")
                    } else {
                        runCatching { execute(statement, CatalogSlots()) }
                            .onFailure { add("${task.id}.$label: ${it.message ?: it.javaClass.simpleName}") }
                    }
                }
            }
        }
    }

    suspend fun run(task: CatalogTask, slots: CatalogSlots): CatalogQueryResult = withContext(Dispatchers.IO) {
        require(task.kind == "sql" && task.sql != null)
        val main = execute(task.sql, slots)
        val total = task.countSql?.let { countSql ->
            execute(countSql, slots).rows.firstOrNull()?.get("total").asLong() ?: main.rows.size.toLong()
        } ?: main.rows.firstOrNull()?.get("total").asLong() ?: main.rows.size.toLong()
        main.copy(total = total)
    }

    private fun execute(sql: String, slots: CatalogSlots): CatalogQueryResult {
        validate(sql)
        val values = mapOf<String, Any?>(
            "since" to slots.since, "until" to slots.until, "actor" to clean(slots.actor),
            "source" to clean(slots.source), "text" to clean(slots.text)
        )
        val order = LinkedHashMap<String, Int>()
        val converted = Regex(":([a-zA-Z][a-zA-Z0-9_]*)").replace(sql) { m ->
            val name = m.groupValues[1]
            require(values.containsKey(name))
            "?" + order.getOrPut(name) { order.size + 1 }
        }
        val args = arrayOfNulls<Any>(order.size)
        order.forEach { (name, index) -> args[index - 1] = values[name] }
        val cursor = dao.executeCatalogQuery(SimpleSQLiteQuery(converted, args))
        val rows = cursor.use { readRows(it, 50) }
        return CatalogQueryResult(rows, rows.size.toLong(), sql, args.size)
    }

    private fun validate(sql: String) {
        require(!sql.contains(";") && !sql.contains("--") && !sql.contains("/*"))
        require(Regex("(?is)^\\s*SELECT\\b.*\\bFROM\\s+events\\b").containsMatchIn(sql))
        require(!Regex("(?is)\\b(?:INSERT|UPDATE|DELETE|REPLACE|DROP|ALTER|CREATE|PRAGMA|ATTACH|DETACH)\\b").containsMatchIn(sql))
        val tables = Regex("(?i)\\b(?:FROM|JOIN)\\s+([a-z_][a-z0-9_]*)").findAll(sql).map { it.groupValues[1].lowercase(Locale.ROOT) }
        require(tables.all { it == "events" })
        require(Regex(":([a-zA-Z][a-zA-Z0-9_]*)").findAll(sql).all { it.groupValues[1] in setOf("since", "until", "actor", "source", "text") })
    }
    private fun clean(value: String?): String? =
        value?.filter { it != '%' && it != '_' && it != '\\' && it != '"' && it != '\'' && it.code != 96 }?.take(120)
    private fun Any?.asLong(): Long? = (this as? Number)?.toLong()

    private fun readRows(cursor: Cursor, maxRows: Int): List<Map<String, Any?>> {
        val rows = ArrayList<Map<String, Any?>>(minOf(cursor.count, maxRows))
        while (cursor.moveToNext() && rows.size < maxRows) {
            val row = LinkedHashMap<String, Any?>()
            for (i in 0 until cursor.columnCount) row[cursor.getColumnName(i)] = when (cursor.getType(i)) {
                Cursor.FIELD_TYPE_NULL -> null
                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(i)
                else -> cursor.getString(i)
            }
            rows += row
        }
        return rows
    }
}

class AnswerRenderer(private val clock: Clock = Clock.systemDefaultZone()) {
    fun render(task: CatalogTask, slots: CatalogSlots, result: CatalogQueryResult, emptyExplanation: String? = null): String {
        if (result.total == 0L && result.rows.isEmpty()) {
            if (!emptyExplanation.isNullOrBlank()) return emptyExplanation
            val target = slots.actor ?: slots.source ?: slots.text
            return if (target != null) "I found no captured records matching " + target + slots.timeText + "."
            else "I found no captured " + task.title.lowercase(Locale.ROOT) + " records" + slots.timeText + "."
        }
        val first = result.rows.firstOrNull().orEmpty()
        val values = mapOf(
            "total" to result.total.toString(), "rows" to formatRows(result.rows.take(5)),
            "time_text" to slots.timeText, "actor" to (slots.actor ?: "that person"),
            "source" to (slots.source ?: "that app"), "time_rel" to relative(first["ts"]),
            "status" to (first["status"]?.toString() ?: ""), "body" to (first["body"]?.toString()?.take(240) ?: ""),
            "seconds" to (first["seconds"] ?: first["duration_s"] ?: "0").toString(), "calls" to (first["calls"]?.toString() ?: result.total.toString()),
            "longest" to (first["longest"] ?: first["duration_s"] ?: "0").toString(), "text" to (slots.text ?: "")
        )
        var answer = task.answer
        values.forEach { (key, value) -> answer = answer.replace("{" + key + "}", value) }
        return answer.replace(Regex("\\s+"), " ").trim()
    }
    private fun formatRows(rows: List<Map<String, Any?>>): String =
        if (rows.isEmpty()) "No rows" else rows.joinToString("; ") { row ->
            val who = row["actor"] ?: row["source"] ?: "Unknown"
            listOfNotNull(who.toString(), row["title"]?.toString()?.take(100), row["body"]?.toString()?.take(140),
                relative(row["ts"]).takeIf(String::isNotBlank)).joinToString(" — ")
        }
    private fun relative(value: Any?): String {
        val millis = (value as? Number)?.toLong() ?: return ""
        val minutes = abs(clock.millis() - millis) / 60000
        return when { minutes < 1 -> "just now"; minutes < 60 -> "$minutes min ago"; minutes < 1440 -> (minutes / 60).toString() + " hr ago"; else -> (minutes / 1440).toString() + " days ago" }
    }
}

object CatalogToolArguments {
    fun build(taskId: String, raw: String): Pair<JSONObject, String?> {
        val text = raw.trim()
        fun capture(pattern: String): String? =
            Regex(pattern, RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.trim()
                ?.trimEnd('?', '.', ',', '!')
        return when (taskId) {
            "calculator" -> {
                val expression = text.replace(Regex("(?i)^(?:please\\s+)?(?:calculate|compute|what is|how much is)\\s+"), "")
                    .replace(Regex("(?i)\\bplus\\b"), "+")
                    .replace(Regex("(?i)\\bminus\\b"), "-")
                    .replace(Regex("(?i)\\bpercent\\b"), "%")
                    .replace(Regex("(?i)\\b(?:times|multiplied by)\\b"), "*")
                    .replace(Regex("(?i)\\b(?:divided by|over)\\b"), "/")
                    .trim().trimEnd('?', '.', '!')
                if (expression.isBlank()) JSONObject() to "What expression should I calculate?"
                else JSONObject().put("expression", expression) to null
            }
            "reminder_create" -> {
                val whenText = capture("\\b(in\\s+\\d+\\s+(?:minutes?|hours?)|(?:today|tomorrow)\\s+at\\s+\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)|\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)|(?:on\\s+)?(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday))\\b")
                    ?.removePrefix("on ")
                val title = capture("\\bto\\s+(.+?)(?=\\s+(?:in\\s+\\d+|today|tomorrow|on\\s+(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday))\\b|$)")
                    ?: capture("\\breminder\\s+for\\s+(.+?)(?=\\s+(?:today|tomorrow)\\b|$)")
                if (title.isNullOrBlank()) JSONObject() to "What should I remind you about?"
                else if (whenText.isNullOrBlank()) JSONObject() to "When should I remind you?"
                else JSONObject().put("title", title.take(120)).put("when", whenText) to null
            }
            "alarm_create" -> {
                val date = capture("\\b(today|tomorrow)\\b")
                val time = capture("\\b(?:at|for)\\s+(\\d{1,2}(?::\\d{2})?\\s*(?:am|pm))\\b")
                val whenText = when {
                    date != null && time != null -> "$date at $time"
                    else -> time
                }
                if (whenText.isNullOrBlank()) JSONObject() to "What time should I set the alarm? Include AM or PM."
                else JSONObject().put("label", "Alarm").put("when", whenText) to null
            }
            "timer_create" -> {
                val duration = Regex("(?i)\\b(\\d{1,6})\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)\\b").find(text)
                val amount = duration?.groupValues?.get(1)?.toLongOrNull()
                val unit = duration?.groupValues?.get(2)?.lowercase().orEmpty()
                val minutes = amount?.let {
                    when {
                        unit.startsWith("hour") || unit.startsWith("hr") -> it * 60
                        unit.startsWith("sec") -> (it + 59) / 60
                        else -> it
                    }
                }
                if (minutes == null || minutes !in 1..10080) JSONObject() to "How many minutes should the timer run for?"
                else JSONObject().put("minutes", minutes.toInt()).put("label", "Timer") to null
            }
            "memory_save" -> {
                val value = capture("\\b(?:remember that|save this note|note that|keep in mind|make a note)\\s+(.+)")
                if (value.isNullOrBlank()) JSONObject() to "What should I remember?"
                else {
                    val key = value.split(Regex("\\s+(?:is|=|:|means)\\s+"), limit = 2).first().trim().take(80)
                        .ifBlank { value.take(80) }
                    JSONObject().put("key", key).put("value", value.take(500)) to null
                }
            }
            "memory_recall" -> {
                val key = capture("\\b(?:about|regarding)\\s+(.+)")
                    ?: capture("\\b(?:recall|remember)\\s+(.+)")
                if (key.isNullOrBlank()) JSONObject() to "Which saved note should I look up?"
                else JSONObject().put("key", key.take(80)) to null
            }
            else -> JSONObject() to "I can't safely prepare the details for that task yet."
        }
    }
}


data class CatalogFollowUp(val question: String, val taskId: String)

object CatalogFollowUpResolver {
    private val timePattern = Regex(
        "(?i)\\b(?:between\\s+.+?\\s+and\\s+.+?(?=\\s+(?:and|also|plus|then|&)\\s+|[?.!,]|$)|\\d+\\s*(?:hours?|hrs?|minutes?|mins?|days?)\\s+ago|(?:last|past)\\s*\\d+\\s*(?:hours?|hrs?|minutes?|mins?|days?)|last\\s+(?:hour|day|night|week|month|year)|past\\s+(?:hour|day)|today|yesterday|tonight|this\\s+(?:morning|afternoon|evening|week|month)|yesterday\\s+(?:morning|evening)|since\\s+(?:morning|noon|evening))\\b"
    )
    private val filterPattern = Regex(
        "(?i)\\s+(?:from|by|with)\\s+.+?(?=\\s+(?:today|yesterday|tonight|last|past|this|since|between)\\b|[?.!,]|$)"
    )

    fun expand(previousQuestion: String?, previousTask: String?, missingSlot: String?, raw: String): CatalogFollowUp? {
        val previous = previousQuestion?.trim().orEmpty()
        val task = previousTask?.trim().orEmpty()
        val input = raw.trim().trimEnd('?', '.', '!')
        if (previous.isBlank() || task.isBlank() || input.isBlank()) return null

        val timeOnly = Regex(
            "(?i)^(?:(?:and|only)\\s+|what\\s+about\\s+|for\\s+)?(today|yesterday|tonight|last\\s+night|last\\s+week|last\\s+month|last\\s+year|this\\s+week|this\\s+month|since\\s+morning|since\\s+noon|since\\s+evening|this\\s+morning|this\\s+afternoon|this\\s+evening|yesterday\\s+morning|yesterday\\s+evening|(?:last|past)\\s*\\d+\\s*(?:hours?|hrs?|minutes?|mins?|days?)|\\d+\\s*(?:hours?|hrs?|minutes?|mins?|days?)\\s+ago)$"
        ).matchEntire(input)
        if (timeOnly != null) {
            val base = timePattern.replace(previous, " ").replace(Regex("\\s+"), " ").trim().trimEnd('?', '.', ',')
            return CatalogFollowUp((base + " " + timeOnly.groupValues[1]).trim(), task)
        }

        val fromOnly = Regex("(?i)^(?:only|just)\\s+(?:from|by|with)\\s+(.+)$").matchEntire(input)
        if (fromOnly != null) {
            val base = filterPattern.replace(previous, " ").replace(Regex("\\s+"), " ").trim().trimEnd('?', '.', ',')
            return CatalogFollowUp((base + " from " + fromOnly.groupValues[1].trim()).trim(), task)
        }

        val inheritedFilter = filterPattern.find(previous)?.value?.trim().orEmpty()
        val inheritedTime = timePattern.find(previous)?.value.orEmpty()
        val missedOnly = Regex("(?i)^(?:(?:just|only)\\s+)?(?:missed|missed\\s+ones|missed\\s+calls?)$").matches(input)
        if (missedOnly && task.startsWith("calls_")) {
            val target = if (task == "calls_count" || task == "calls_missed_count") "calls_missed_count" else "calls_missed_list"
            return CatalogFollowUp(listOf("show missed calls", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), target)
        }
        when (input.lowercase(Locale.ROOT)) {
            "only unread", "unread only" -> when {
                task.startsWith("sms_") -> return CatalogFollowUp(listOf("show unread messages", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "sms_unread")
                task.startsWith("notif_") -> return CatalogFollowUp(listOf("show unread notifications", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "notif_unread")
            }
            "per app" -> if (task.startsWith("notif_") || task == "inbox_summary")
                return CatalogFollowUp(listOf("notifications per app", inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "notif_group_by_app")
            "total talk time" -> if (task.startsWith("calls_"))
                return CatalogFollowUp(listOf("total talk time calls", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "calls_duration")
            "count only" -> when {
                task in setOf("calls_missed_list", "calls_last") ->
                    return CatalogFollowUp(listOf("how many missed calls", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "calls_missed_count")
                task.startsWith("sms_") -> return CatalogFollowUp(listOf("how many messages", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "sms_count")
                task.startsWith("notif_") -> return CatalogFollowUp(listOf("how many notifications", inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "notif_count")
            }
            "show them", "show the list" -> when {
                task == "calls_missed_count" -> return CatalogFollowUp(listOf("show missed calls", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "calls_missed_list")
                task == "calls_count" -> return CatalogFollowUp(listOf("show last 5 calls", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "calls_last")
                task == "sms_count" -> return CatalogFollowUp(listOf("show last 5 messages", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "sms_last")
                task == "notif_count" -> return CatalogFollowUp(listOf("show last 5 notifications", inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "notif_last")
            }
            "last 5 calls" -> if (task.startsWith("calls_"))
                return CatalogFollowUp(listOf("show last 5 calls", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "calls_last")
            "last 5 messages" -> if (task.startsWith("sms_"))
                return CatalogFollowUp(listOf("show last 5 messages", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "sms_last")
            "last 5" -> if (task.startsWith("notif_"))
                return CatalogFollowUp(listOf("show last 5 notifications", inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "notif_last")
            "last missed call" -> if (task.startsWith("calls_"))
                return CatalogFollowUp(listOf("show missed calls", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "calls_missed_list")
            "only calls" -> when (task) {
                "activity_timeline" -> return CatalogFollowUp(listOf("show last 5 calls", inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "calls_last")
                "activity_from_person" -> return CatalogFollowUp(listOf("show calls", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "calls_by_person")
            }
            "only messages" -> when (task) {
                "activity_timeline" -> return CatalogFollowUp(listOf("show last 5 messages", inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "sms_last")
                "activity_from_person" -> return CatalogFollowUp(listOf("show messages", inheritedFilter, inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "sms_by_person")
            }
            "only notifications" -> if (task == "activity_timeline")
                return CatalogFollowUp(listOf("show last 5 notifications", inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "notif_last")
            "missed calls" -> if (task == "inbox_summary")
                return CatalogFollowUp(listOf("how many missed calls", inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "calls_missed_count")
            "unread messages" -> if (task == "inbox_summary")
                return CatalogFollowUp(listOf("show unread messages", inheritedTime).filter { it.isNotBlank() }.joinToString(" "), "sms_unread")
            "add a reminder" -> if (task == "reminders_pending")
                return CatalogFollowUp("remind me", "reminder_create")
            "set a new alarm" -> if (task == "alarms_enabled")
                return CatalogFollowUp("set an alarm", "alarm_create")
        }

        if (missingSlot in setOf("ACTOR", "SOURCE") && input.length <= 60 &&
            !Regex("(?i)\\b(?:calls?|texts?|messages?|notifications?|alerts?|reminders?|alarms?|timers?)\\b").containsMatchIn(input)
        ) {
            val base = filterPattern.replace(previous, " ").replace(Regex("\\s+"), " ").trim().trimEnd('?', '.', ',')
            return CatalogFollowUp((base + " from " + input).trim(), task)
        }
        if (missingSlot == "TEXT" && input.length <= 120) {
            return CatalogFollowUp((previous + " containing " + input).trim(), task)
        }

        if (Regex("(?i)^(?:and\\s+)?how\\s+many(?:\\s+more)?$").matches(input)) {
            val countTask = when (task) {
                "calls_missed_list" -> "calls_missed_count"
                "calls_count", "calls_missed_count" -> task
                "calls_by_person", "calls_incoming", "calls_outgoing" -> "calls_count"
                "sms_by_person", "sms_search", "sms_count", "sms_unread" -> "sms_count"
                "notif_by_app", "notif_last", "notif_search", "notif_count" -> "notif_count"
                else -> return null
            }
            val noun = when (countTask) {
                "calls_missed_count" -> "missed calls"
                "calls_count" -> "calls"
                "sms_count" -> "messages"
                else -> "notifications"
            }
            val filter = filterPattern.find(previous)?.value?.trim().orEmpty()
            val time = timePattern.find(previous)?.value.orEmpty()
            return CatalogFollowUp(listOf("how many", noun, filter, time).filter { it.isNotBlank() }.joinToString(" "), countTask)
        }
        return null
    }
}

object CatalogCompoundSplitter {
    private val timePattern = Regex(
        "(?i)\\b(?:between\\s+.+?\\s+and\\s+.+?(?=\\s+(?:and|also|plus|then|&)\\s+|[?.!,]|$)|\\d+\\s*(?:hours?|hrs?|minutes?|mins?|days?)\\s+ago|(?:last|past)\\s*\\d+\\s*(?:hours?|hrs?|minutes?|mins?|days?)|last\\s+(?:hour|day|night|week|month|year)|past\\s+(?:hour|day)|today|yesterday|tonight|this\\s+(?:morning|afternoon|evening|week|month)|yesterday\\s+(?:morning|evening)|since\\s+(?:morning|noon|evening))\\b"
    )
    private val typePattern = Regex(
        "(?i)\\b(?:calls?|missed\\s+calls?|miss\\s+calls?|misscall|phone|ring|sms|texts?|messages?|msgs?|notifications?|notifs?|alerts?|reminders?|alarms?|timers?|memories?|memory|calculator|calculate)\\b"
    )

    fun split(raw: String): List<String> {
        val connector = Regex("(?i)\\s+(?:and|also|plus|then|&)\\s+")
        val rawPieces = mutableListOf<String>()
        var segmentStart = 0
        connector.findAll(raw).forEach { match ->
            val left = raw.substring(segmentStart, match.range.first)
            val lastBetween = left.lastIndexOf("between", ignoreCase = true)
            val lastAnd = left.lastIndexOf("and", ignoreCase = true)
            if (lastBetween > lastAnd) return@forEach
            rawPieces += left
            segmentStart = match.range.last + 1
        }
        rawPieces += raw.substring(segmentStart)
        val pieces = rawPieces.map { it.trim().trimEnd('?', '.', ',', '!') }
            .filter { it.isNotBlank() && typePattern.containsMatchIn(it) }
        if (pieces.size < 2) return emptyList()
        val inheritedTime = timePattern.find(raw)?.value
        return pieces.map { part ->
            if (inheritedTime != null && !timePattern.containsMatchIn(part)) "$part $inheritedTime" else part
        }
    }
}

class CatalogEmptyResultDiagnoser(private val context: Context, private val dao: PocketMindDao) {
    suspend fun explain(task: CatalogTask, slots: CatalogSlots): String? {
        val domain = when {
            task.id.startsWith("notif_") -> "notifications"
            task.id.startsWith("sms_") -> "sms"
            task.id.startsWith("calls_") -> "calls"
            else -> return null
        }
        val count = when (domain) {
            "notifications" -> dao.countNotifications()
            "sms" -> dao.countSms()
            else -> dao.countCalls()
        }
        if (count > 0) {
            val filter = slots.actor ?: slots.source ?: slots.text
            return if (filter != null) "No captured " + domain + " match " + filter + slots.timeText + ". The device has other " + domain + " records."
                else "No captured " + domain + " match" + slots.timeText + "."
        }
        return when (domain) {
            "notifications" -> {
                val enabled = runCatching {
                    NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
                }.getOrDefault(false)
                if (!enabled) "Notification access is off. Open PocketMind → Setup → Notification access and enable PocketMind."
                else "No notifications have been captured yet. Keep PocketMind notification access enabled and wait for a new notification."
            }
            "sms" -> if (context.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED)
                "SMS access is not granted. Open PocketMind → Inbox → Fix permissions and allow SMS."
            else "No SMS has been imported yet. Open PocketMind → Inbox and tap Import now."
            else -> if (context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED)
                "Call-history access is not granted. Open PocketMind → Inbox → Fix permissions and allow Call history."
            else "No calls have been imported yet. Open PocketMind → Inbox and tap Import now."
        }
    }
}

class CatalogRouter(
    private val catalog: TaskCatalog, private val matcher: TaskMatcher,
    private val slots: SlotExtractor, private val runner: TaskSqlRunner,
    private val renderer: AnswerRenderer,
    private val emptyDiagnoser: CatalogEmptyResultDiagnoser? = null
) {
    suspend fun route(text: String, selectedTaskId: String? = null): CatalogRouteResult {
        val candidates = matcher.match(text, if (selectedTaskId == null) 3 else catalog.tasks.size)
        val best = if (selectedTaskId == null) candidates.firstOrNull()
            else candidates.firstOrNull { it.task.id == selectedTaskId }
                ?: catalog.task(selectedTaskId)?.takeIf { matcher.isEnabled(selectedTaskId) }
                    ?.let { CatalogMatch(it, 0.0, 0.0, 0, "selected") }
        if (best == null) return CatalogRouteResult(false, unknown = true)
        if (selectedTaskId == null && best.score < catalog.askThreshold) return CatalogRouteResult(false, unknown = true)
        if (selectedTaskId == null && best.score < catalog.autoRunThreshold) return CatalogRouteResult(false, suggestions = candidates)
        if (best.task.kind != "sql") return CatalogRouteResult(false, match = best)
        val extracted = slots.extract(best.task, text)
        if (extracted.missing != null) {
            val prompt = when (extracted.missing) {
                "ACTOR" -> "Which contact do you mean?"
                "SOURCE" -> "Which app do you mean?"
                "TEXT" -> "Which word or phrase should I search for?"
                "TIME" -> "What time range should I use?"
                else -> "I need one more detail."
            }
            return CatalogRouteResult(true, prompt, best, slots = extracted)
        }
        val result = runner.run(best.task, extracted)
        val emptyExplanation = if (result.total == 0L && result.rows.isEmpty())
            emptyDiagnoser?.explain(best.task, extracted) else null
        return CatalogRouteResult(true, renderer.render(best.task, extracted, result, emptyExplanation), best, slots = extracted, query = result)
    }
}
