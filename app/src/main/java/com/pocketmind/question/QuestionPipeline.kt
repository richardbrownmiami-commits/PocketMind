package com.pocketmind.question

import androidx.sqlite.db.SimpleSQLiteQuery
import com.pocketmind.ConversationState
import com.pocketmind.data.DataSchema
import com.pocketmind.data.EventView
import com.pocketmind.data.PocketMindDao
import org.json.JSONArray
import org.json.JSONObject
import java.time.Clock
import java.time.LocalDate

enum class QuestionRoute { CONVERSATION, DEVICE_DATA, DEVICE_ACTION, KNOWLEDGE, UNSURE }
enum class QueryAggregation { LIST, COUNT, LATEST, EARLIEST, EXISTS, GROUP_BY, SUM_DURATION }

data class QuerySpec(
    val eventTypes: List<String> = emptyList(), val source: String? = null,
    val actor: String? = null, val text: String? = null, val status: String? = null,
    val since: Long? = null, val until: Long? = null,
    val aggregation: QueryAggregation = QueryAggregation.LIST, val limit: Int = 20, val groupBy: String? = null
) {
    fun toJson() = JSONObject().put("eventTypes", JSONArray(eventTypes)).put("source", source)
        .put("actor", actor).put("text", text).put("status", status).put("since", since)
        .put("until", until).put("aggregation", aggregation.name).put("limit", limit.coerceIn(1,100)).put("groupBy", groupBy).toString()
    companion object {
        fun fromJson(raw: String): QuerySpec {
            val j = JSONObject(raw); val a = j.optJSONArray("eventTypes") ?: JSONArray()
            return QuerySpec((0 until a.length()).map { a.optString(it) }.filter { t -> DataSchema.eventTypes.any { it.id == t } },
                j.optString("source").takeIf { it.isNotBlank() }, j.optString("actor").takeIf { it.isNotBlank() },
                j.optString("text").takeIf { it.isNotBlank() }, j.optString("status").takeIf { it.isNotBlank() },
                if (j.isNull("since")) null else j.optLong("since"), if (j.isNull("until")) null else j.optLong("until"),
                runCatching { QueryAggregation.valueOf(j.optString("aggregation")) }.getOrDefault(QueryAggregation.LIST),
                j.optInt("limit",20).coerceIn(1,100), j.optString("groupBy").takeIf { it in setOf("event_type","source","actor","status","direction") })
        }
    }
}

data class Classification(val route: QuestionRoute, val confidence: Double, val reasons: List<String>)
data class FactSheet(val aggregation: QueryAggregation, val rows: List<EventView>, val count: Int, val spec: QuerySpec)
data class PipelineResult(val route: QuestionRoute, val answer: String, val facts: FactSheet? = null,
                          val clarification: String? = null, val confidence: Double = 0.0,
                          val sqlText: String = "", val argumentCount: Int = 0)

class DeviceTimeParser(private val clock: Clock = Clock.systemDefaultZone()) {
    fun bounds(text: String): Pair<Long?,Long?> {
        val q=text.lowercase(); val today=LocalDate.now(clock); val zone=clock.zone
        val day=when { "day before yesterday" in q -> today.minusDays(2); "yesterday" in q || "last night" in q -> today.minusDays(1)
            "tomorrow" in q -> today.plusDays(1)
            "today" in q || "this morning" in q || "this afternoon" in q || "tonight" in q -> today; else -> null }
        if(day!=null) return day.atStartOfDay(zone).toInstant().toEpochMilli() to day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()-1
        val m=Regex("(?:last|past)\\s+(\\d{1,2})\\s+days?").find(q)
        if(m!=null) return today.minusDays(m.groupValues[1].toLong().coerceIn(1,90)-1).atStartOfDay(zone).toInstant().toEpochMilli() to clock.millis()
        if("this week" in q || "last week" in q) {
            val thisMonday = today.minusDays((today.dayOfWeek.value-1).toLong())
            val start = if ("last week" in q) thisMonday.minusWeeks(1) else thisMonday
            val end = if ("last week" in q) thisMonday.atStartOfDay(zone).toInstant().toEpochMilli()-1 else clock.millis()
            return start.atStartOfDay(zone).toInstant().toEpochMilli() to end
        }
        if("this month" in q || "last month" in q) {
            val thisMonth = today.withDayOfMonth(1)
            val start = if ("last month" in q) thisMonth.minusMonths(1) else thisMonth
            val end = if ("last month" in q) thisMonth.atStartOfDay(zone).toInstant().toEpochMilli()-1 else clock.millis()
            return start.atStartOfDay(zone).toInstant().toEpochMilli() to end
        }
        return null to null
    }
}

class QuestionClassifier {
    fun classify(text: String, state: ConversationState? = null): Classification {
        val q=text.lowercase()
        val vocab=mapOf(
            QuestionRoute.DEVICE_DATA to listOf("notification","notifications","alert","alerts","sms","text","texts","text message","messages","message","call","calls","reminder","reminders","task","tasks","todo","todos","alarm","alarms","timer","timers","countdown","countdowns","inbox","missed call","unread"),
            QuestionRoute.DEVICE_ACTION to listOf("send a message","send sms","create reminder","set reminder","set a reminder","set alarm","set an alarm","set a timer","start timer","delete reminder","mark as read"),
            QuestionRoute.KNOWLEDGE to listOf("who is","what is","explain","why does","how does","define","latest news","search the web","what are","where is","when was","how to","what causes","difference between","compare","meaning of","history of","can you explain"),
            QuestionRoute.CONVERSATION to listOf("hello","hi","hey","thank you","thanks","good morning","good night","good afternoon","good evening","how are you","how is your day","what is up","what's up","can we chat","i am bored","i'm bored","nice to meet you","see you","goodbye","bye","take care","no problem","you're welcome","great","awesome","cool","i appreciate it","well done","that helps","tell me a joke",
"i want to chat","i feel happy","i feel sad","i am excited","tell me a funny story","how are things","how's it going",
"i appreciate your help","that was helpful","sounds good","all right","nice work","much appreciated","i am grateful",
"i feel good","i am tired","let's chat","can we talk","just checking in","how is everything","how have you been",
"what's happening","what is up","glad to meet you","pleased to meet you","talk to you later","until next time",
"have a nice day","you're helpful","you made me smile","excellent work","fantastic","brilliant","wonderful","amazing",
"how is your evening","how is your morning","how is your afternoon","can you tell a joke","i would like a joke",
"tell me something funny","make me laugh","i need a laugh","i want to relax","i want to chat with you","let us talk",
"let's talk","i just want to talk","you are kind","you are funny","you are smart","i like this","i like talking",
"this is nice","that sounds nice","i feel okay","i am doing well","thanks for listening","appreciate that",
"no worries","you're the best","you did well","good job","nice one"))
        val scores=vocab.mapValues { (route, words) ->
            val weight = when (route) {
                QuestionRoute.DEVICE_ACTION -> 2.5
                QuestionRoute.KNOWLEDGE -> 1.5
                QuestionRoute.CONVERSATION -> 2.0
                else -> 1.0
            }
            words.count { feature -> Regex("(?<![a-z0-9])" + Regex.escape(feature) + "(?![a-z0-9])").containsMatchIn(q) }.toDouble() * weight
        }.toMutableMap()
        if (Regex("^(?:please\\s+)?(?:call|phone)\\s+[a-z]").containsMatchIn(q) ||
            (Regex("^(?:please\\s+)?(?:set|create|add|schedule|send|delete|remove|start|stop|cancel|mark|read|disable|enable)\\b").containsMatchIn(q) &&
                listOf("alarm","timer","countdown","reminder","sms","text","message","call","notification","alert").any { it in q })) {
            scores[QuestionRoute.DEVICE_ACTION] = (scores[QuestionRoute.DEVICE_ACTION] ?: 0.0) + 2.5
        }
        val followUpTurn = state != null && state.lastQuerySpecs.isNotEmpty() && state.turnsSinceData <= 5 &&
            Regex("^(?:what about|show those|which ones|more details|from them|and (?:today|yesterday|this morning|this afternoon|this week|last|read|unread|completed|pending|outgoing|incoming|missed|latest|earliest)\\b|and the (?:earliest|latest))").containsMatchIn(q)
        if (followUpTurn) scores[QuestionRoute.DEVICE_DATA] = (scores[QuestionRoute.DEVICE_DATA] ?: 0.0) + 2.0
        if(listOf("how many","show me","list","when did","who sent","did i get","have i received").any { feature ->
            Regex("(?<![a-z0-9])"+Regex.escape(feature)+"(?![a-z0-9])").containsMatchIn(q)
        })
            scores[QuestionRoute.DEVICE_DATA]=(scores[QuestionRoute.DEVICE_DATA] ?: 0.0)+1.5
        val best=scores.maxByOrNull { it.value } ?: return Classification(QuestionRoute.UNSURE,0.0,listOf("no features"))
        val total=scores.values.sum().coerceAtLeast(1.0)
        return if(best.value<1.0) Classification(QuestionRoute.UNSURE,0.0,listOf("no route features matched"))
        else Classification(best.key,best.value/total,listOf("matched " + best.key.name.lowercase() + " features"))
    }
}

class SlotFiller(private val time: DeviceTimeParser = DeviceTimeParser()) {
    private fun priorAggregation(state: ConversationState): QueryAggregation =
        state.lastQuerySpecs.lastOrNull()?.let { runCatching { QuerySpec.fromJson(it).aggregation }.getOrNull() } ?: QueryAggregation.LIST
    fun fill(text: String,state: ConversationState): QuerySpec {
        val q=text.lowercase()
        val types=DataSchema.eventTypes.filter { e -> e.synonyms.any { s -> Regex("(^|[^a-z0-9])"+Regex.escape(s)+"([^a-z0-9]|$)").containsMatchIn(q) } }.map { it.id }
        val status=DataSchema.statuses.entries.firstOrNull { it.value.any { s -> s in q } }?.key
        val (since,until)=time.bounds(q)
        val groupBy=when { "by app" in q || "by application" in q -> "source"; "by sender" in q || "by person" in q || "by contact" in q -> "actor"; "by type" in q -> "event_type"; "by status" in q -> "status"; else -> null }
        val parsedAggregation=when { groupBy != null -> QueryAggregation.GROUP_BY; "total duration" in q || "how long" in q || "sum duration" in q -> QueryAggregation.SUM_DURATION; "how many" in q || "count" in q || "number of" in q -> QueryAggregation.COUNT
            "latest" in q || "most recent" in q -> QueryAggregation.LATEST
            "earliest" in q || "first" in q -> QueryAggregation.EARLIEST
            "any " in q || "did i get" in q -> QueryAggregation.EXISTS
            else -> QueryAggregation.LIST }
        val follow=state.turnsSinceData <= 5 && listOf("what about","and ","show those","which ones","more details","from them").any { q.startsWith(it) }
        val aggregation=if(follow && parsedAggregation==QueryAggregation.LIST) priorAggregation(state) else parsedAggregation
        val prior=state.lastQuerySpecs.lastOrNull()?.let { runCatching { QuerySpec.fromJson(it) }.getOrNull() }
        val source=DataSchema.aliases.entries.firstOrNull { Regex("(?<![a-z0-9])"+Regex.escape(it.key)+"(?![a-z0-9])").containsMatchIn(q) }?.value
            ?: Regex("(?:on|via)\\s+([a-z][a-z0-9 ._-]{1,30})").find(q)?.groupValues?.get(1)?.trim()
        val actor=if ("notification" in types) null else Regex("""(?:from|by|with|called)\s+([a-z][a-z .'-]{1,25}?)(?=\s+(?:yesterday|today|this week|last|past|about|containing|saying)\b|[?.!,]|$)""").find(q)?.groupValues?.get(1)?.trim()
        val term=Regex("(?:about|containing|saying|mentions?)\\s+[\"']?(.+?)[\"']?$").find(text)?.groupValues?.get(1)?.trim()
        return QuerySpec(types.ifEmpty { if(follow) prior?.eventTypes.orEmpty() else emptyList() },
            source ?: if(follow) prior?.source else null, actor ?: if(follow) prior?.actor else null,
            term ?: if(follow) prior?.text else null, status ?: if(follow) prior?.status else null,
            since ?: if(follow) prior?.since else null, until ?: if(follow) prior?.until else null, aggregation, groupBy = groupBy ?: if(follow) prior?.groupBy else null)
    }
}

data class BuiltEventQuery(val query: SimpleSQLiteQuery,val sql: String,val argumentCount: Int)
class SqlValidator {
    fun validate(sql:String) {
        val s=sql.trim().lowercase()
        require(s.startsWith("select ") && Regex("\\bfrom\\s+events\\b").containsMatchIn(s)) { "Only SELECT from events is allowed" }
        require(!Regex("\\b(insert|update|delete|drop|alter|attach|pragma|union)\\b").containsMatchIn(s) && ';' !in s) { "Unsafe SQL" }
    }
}
class SqlBuilder(private val validator:SqlValidator=SqlValidator()) {
    fun build(spec:QuerySpec):BuiltEventQuery {
        val where=mutableListOf<String>(); val args=mutableListOf<Any>()
        if(spec.eventTypes.isNotEmpty()){where+="event_type IN ("+spec.eventTypes.joinToString(","){"?"}+")";args.addAll(spec.eventTypes)}
        fun like(col:String,v:String?){if(!v.isNullOrBlank()){where+=col+" LIKE ?";args+="%"+v+"%"}}
        like("source",spec.source); like("actor",spec.actor)
        if(!spec.text.isNullOrBlank()){where+="(COALESCE(title,'') LIKE ? OR COALESCE(body,'') LIKE ?)";args+="%"+spec.text+"%";args+="%"+spec.text+"%"}
        if(!spec.status.isNullOrBlank()){where+="(status = ? OR direction = ?)";args+=spec.status;args+=spec.status}
        if(spec.since!=null){where+="ts >= ?";args+=spec.since}; if(spec.until!=null){where+="ts <= ?";args+=spec.until}
        val countAggregate=spec.aggregation==QueryAggregation.COUNT || spec.aggregation==QueryAggregation.EXISTS
        val durationAggregate=spec.aggregation==QueryAggregation.SUM_DURATION
        val grouped=spec.aggregation==QueryAggregation.GROUP_BY
        val groupColumn=spec.groupBy?.takeIf { it in setOf("event_type","source","actor","status","direction") }
        require(!grouped || groupColumn != null) { "GROUP_BY requires an approved grouping column" }
        val projection=when {
            countAggregate -> "COUNT(*) AS event_id, 'aggregate' AS event_type, 0 AS ts, NULL AS source, NULL AS actor, NULL AS title, NULL AS body, NULL AS status, NULL AS direction, NULL AS duration_s, '' AS ref_table, 0 AS ref_id"
            durationAggregate -> "COALESCE(SUM(duration_s),0) AS event_id, 'aggregate' AS event_type, 0 AS ts, NULL AS source, NULL AS actor, NULL AS title, NULL AS body, NULL AS status, NULL AS direction, NULL AS duration_s, '' AS ref_table, 0 AS ref_id"
            grouped -> "COUNT(*) AS event_id, 'aggregate' AS event_type, 0 AS ts, NULL AS source, NULL AS actor, "+groupColumn+" AS title, NULL AS body, NULL AS status, NULL AS direction, NULL AS duration_s, '' AS ref_table, 0 AS ref_id"
            else -> "*"
        }
        val sql="SELECT "+projection+" FROM events"+(if(where.isEmpty()) "" else " WHERE "+where.joinToString(" AND "))+
            when {
                grouped -> " GROUP BY "+groupColumn+" ORDER BY event_id DESC LIMIT ?"
                countAggregate || durationAggregate -> ""
                else -> " ORDER BY ts "+(if(spec.aggregation==QueryAggregation.EARLIEST) "ASC" else "DESC")+" LIMIT ?"
            }
        if(!countAggregate && !durationAggregate) args+=spec.limit.coerceIn(1,100)
        validator.validate(sql)
        return BuiltEventQuery(SimpleSQLiteQuery(sql,args.toTypedArray()),sql,args.size)
    }
}

data class ResolvedEntity(val value: String, val confidence: Double)
class EntityResolver(private val dao: PocketMindDao) {
    suspend fun resolveSource(input: String?): ResolvedEntity? = resolve(input, dao.distinctEventSources())
    suspend fun resolveActor(input: String?): ResolvedEntity? = resolve(input, dao.distinctEventActors())
    private fun resolve(input: String?, candidates: List<String>): ResolvedEntity? {
        if (input.isNullOrBlank()) return null
        val q = input.trim().lowercase()
        val exact = candidates.firstOrNull { it.trim().equals(q, ignoreCase = true) }
        if (exact != null) return ResolvedEntity(exact, 1.0)
        val contains = candidates.firstOrNull { it.lowercase().contains(q) || q.contains(it.lowercase()) && it.length >= 3 }
        if (contains != null) return ResolvedEntity(contains, 0.88)
        val token = q.split(Regex("\\s+")).lastOrNull().orEmpty()
        if (token.length < 3) return null
        val fuzzy = candidates.map { it to similarity(token, it.lowercase()) }.maxByOrNull { it.second }
        return fuzzy?.takeIf { it.second >= 0.82 }?.let { ResolvedEntity(it.first, it.second) }
    }
    private fun similarity(a: String, b: String): Double {
        val prev = IntArray(b.length + 1) { it }
        var old = prev.copyOf()
        for (i in a.indices) {
            old[0] = i + 1
            for (j in b.indices) old[j + 1] = minOf(old[j] + 1, prev[j + 1] + 1, prev[j] + if (a[i] == b[j]) 0 else 1)
            for (j in prev.indices) prev[j] = old[j]
        }
        return 1.0 - old[b.length].toDouble() / maxOf(a.length, b.length, 1)
    }
}

class FactSheetRenderer {
    fun render(f:FactSheet):String {
        if(f.aggregation==QueryAggregation.COUNT) return "I found "+f.count+" matching item(s) in your on-device data."
        if(f.aggregation==QueryAggregation.SUM_DURATION) return "The matching calls have a combined duration of "+f.count+" seconds."
        if(f.aggregation==QueryAggregation.GROUP_BY) return if(f.rows.isEmpty()) "I couldn't find any groups to summarize." else f.rows.joinToString("\n") { (it.title ?: "Unknown") + ": " + it.eventId + " item(s)" }
        if(f.aggregation==QueryAggregation.EXISTS) return if(f.count>0) "Yes, I found a matching item." else "No matching item was found in your on-device data."
        if(f.rows.isEmpty()) return "I couldn't find any matching items in your on-device data."
        return f.rows.take(10).joinToString("\n"){r ->
            val title=r.title?.takeIf { it.isNotBlank() } ?: r.actor?.takeIf { it.isNotBlank() } ?: r.eventType
            title+(r.body?.takeIf { it.isNotBlank() }?.let { ": "+it.take(160) } ?: "")
        }
    }
}

class QuestionPipeline(private val dao:PocketMindDao,private val classifier:QuestionClassifier=QuestionClassifier(),
    private val slots:SlotFiller=SlotFiller(),private val sql:SqlBuilder=SqlBuilder(),private val renderer:FactSheetRenderer=FactSheetRenderer(),private val resolver:EntityResolver=EntityResolver(dao)) {
    suspend fun handle(text:String,state:ConversationState):PipelineResult {
        val c=classifier.classify(text,state); state.lastRoute=c.route.name
        if(c.route!=QuestionRoute.DEVICE_DATA) {
            state.turnsSinceData = (state.turnsSinceData + 1).coerceAtMost(5)
            val clarification=if(c.route==QuestionRoute.UNSURE) "Are you asking about device data, an action, general knowledge, or just chatting?" else null
            state.pendingClarification=clarification
            return PipelineResult(c.route,clarification.orEmpty(),clarification=clarification,confidence=c.confidence)
        }
        val spec=slots.fill(text,state)
        if(spec.eventTypes.isEmpty()) {
            val prompt="Which device data should I check: notifications, SMS, calls, reminders, alarms, or timers?"
            state.pendingClarification=prompt
            return PipelineResult(c.route,prompt,clarification=prompt,confidence=c.confidence)
        }
        state.pendingClarification=null
        val resolvedSource = resolver.resolveSource(spec.source)
        val resolvedActor = resolver.resolveActor(spec.actor)
        resolvedSource?.let { state.lastResolvedEntities["source"] = it.value }
        resolvedActor?.let { state.lastResolvedEntities["actor"] = it.value }
        val resolvedSpec = spec.copy(source = resolvedSource?.value ?: spec.source, actor = resolvedActor?.value ?: spec.actor)
        val built=sql.build(resolvedSpec); val rows=dao.queryEvents(built.query)
        val reportedNotificationIds = rows.filter { it.refTable == "notifications" }.map { it.refId }
        if (reportedNotificationIds.isNotEmpty()) dao.markNotificationsReported(reportedNotificationIds, System.currentTimeMillis())
        val aggregate=spec.aggregation in setOf(QueryAggregation.COUNT,QueryAggregation.EXISTS,QueryAggregation.SUM_DURATION,QueryAggregation.GROUP_BY)
        val count=if(aggregate && spec.aggregation != QueryAggregation.GROUP_BY) rows.firstOrNull()?.eventId?.toInt() ?: 0 else rows.size
        val facts=FactSheet(spec.aggregation,if(aggregate && spec.aggregation != QueryAggregation.GROUP_BY) emptyList() else rows,count,resolvedSpec)
        state.rememberQuery(resolvedSpec.toJson(),if (aggregate) emptyList() else rows.map { it.refId },"matched="+count+"; types="+spec.eventTypes.joinToString(","))
        return PipelineResult(c.route,renderer.render(facts),facts,confidence=c.confidence,sqlText=built.sql,argumentCount=built.argumentCount)
    }
}
