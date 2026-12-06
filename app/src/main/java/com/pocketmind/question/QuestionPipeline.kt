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
                          val sqlText: String = "", val argumentCount: Int = 0, val sections: List<FactSheet> = emptyList(), val sqlParameters: List<String> = emptyList())

class DeviceTimeParser(private val clock:Clock=Clock.systemDefaultZone()){
 private val days=mapOf("monday" to java.time.DayOfWeek.MONDAY,"tuesday" to java.time.DayOfWeek.TUESDAY,"wednesday" to java.time.DayOfWeek.WEDNESDAY,"thursday" to java.time.DayOfWeek.THURSDAY,"friday" to java.time.DayOfWeek.FRIDAY,"saturday" to java.time.DayOfWeek.SATURDAY,"sunday" to java.time.DayOfWeek.SUNDAY)
 fun bounds(text:String):Pair<Long?,Long?>{val q=text.lowercase().replace(Regex("\\s+")," ").trim();val now=java.time.ZonedDateTime.now(clock);val today=now.toLocalDate();val z=clock.zone
 fun st(d:java.time.LocalDate,t:java.time.LocalTime=java.time.LocalTime.MIDNIGHT)=d.atTime(t).atZone(z).toInstant().toEpochMilli()
 fun en(d:java.time.LocalDate,t:java.time.LocalTime=java.time.LocalTime.MAX)=d.atTime(t).atZone(z).toInstant().toEpochMilli()
 val r=Regex("\\b(?:last|past)\\s*(\\d{1,5})\\s*(hours?|hrs?|minutes?|mins?)\\b").find(q)
 if(r!=null){val n=r.groupValues[1].toLong().coerceIn(1,525600);val d=if(r.groupValues[2].startsWith("h"))java.time.Duration.ofHours(n)else java.time.Duration.ofMinutes(n);return (clock.millis()-d.toMillis()) to clock.millis()}
 val a=Regex("\\b(\\d{1,5})\\s*(hours?|hrs?|minutes?|mins?)\\s+ago\\b").find(q)
 if(a!=null){val n=a.groupValues[1].toLong().coerceIn(1,525600);val d=if(a.groupValues[2].startsWith("h"))java.time.Duration.ofHours(n)else java.time.Duration.ofMinutes(n);val p=clock.millis()-d.toMillis();return p to p+3599999L}
 val b=Regex("\\bbetween\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\s+and\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)\\b").find(q)
 if(b!=null){fun t(h:String,m:String,ap:String):java.time.LocalTime{var x=h.toInt();if(ap=="pm"&&x<12)x+=12;if(ap=="am"&&x==12)x=0;return java.time.LocalTime.of(x.coerceIn(0,23),m.ifBlank{"0"}.toInt().coerceIn(0,59))};val x=t(b.groupValues[1],b.groupValues[2],b.groupValues[3].ifBlank{b.groupValues[6]});val y=t(b.groupValues[4],b.groupValues[5],b.groupValues[6]);val d=if(y.isAfter(now.toLocalTime()))today.minusDays(1)else today;return st(d,x) to en(d,y)}
 val since=when{Regex("\\bsince (?:the )?morning\\b").containsMatchIn(q)->java.time.LocalTime.of(6,0);Regex("\\bsince (?:the )?noon\\b").containsMatchIn(q)->java.time.LocalTime.NOON;Regex("\\bsince (?:the )?evening\\b").containsMatchIn(q)->java.time.LocalTime.of(18,0);"after lunch" in q->java.time.LocalTime.of(13,0);else->null};if(since!=null)return st(today,since) to clock.millis()
 val d=when{"day before yesterday" in q->today.minusDays(2);"yesterday" in q||"last night" in q->today.minusDays(1);"tomorrow" in q->today.plusDays(1);"today" in q||"this morning" in q||"this afternoon" in q||"tonight" in q->today;else->null}
 if(d!=null){if("this morning" in q)return st(d,java.time.LocalTime.of(6,0)) to en(d,java.time.LocalTime.NOON);if("this afternoon" in q)return st(d,java.time.LocalTime.of(13,0)) to en(d,java.time.LocalTime.of(17,0));if("tonight" in q||"last night" in q)return st(d,java.time.LocalTime.of(18,0)) to en(d.plusDays(1),java.time.LocalTime.of(6,0));return st(d) to en(d)}
 days.entries.firstOrNull{Regex("\\b"+Regex.escape(it.key)+"\\b").containsMatchIn(q)}?.let{val date=today.with(java.time.temporal.TemporalAdjusters.previousOrSame(it.value));return st(date) to en(date)}
 if("this week" in q||"last week" in q){val mon=today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));val date=if("last week" in q)mon.minusWeeks(1)else mon;return st(date) to if("last week" in q)st(mon)-1 else clock.millis()}
 return null to null}
}

class QuestionClassifier{
 private val device=Regex("\\b(notifications?|notifs?|notif|alerts?|sms|texts?|text messages?|messages?|msgs?|miss ?calls?|calls?|ring|call log|call history|reminders?|todos?|tasks?|alarms?|timers?|countdowns?|inbox|phone)\\b",RegexOption.IGNORE_CASE)
 private val retrieval=Regex("\\b(my|mine|i got|i have|i received|did i|have i|any|last|latest|recent|how many|how long|show|check|read|list|find|count|who sent|who called)\\b",RegexOption.IGNORE_CASE)
 private val action=Regex("^(?:please\\s+)?(?:add|make|send|create|set|schedule|delete|remove|start|stop|cancel|mark|disable|enable|call|phone)\\b",RegexOption.IGNORE_CASE)
 private val social=Regex("^(?:hi|hello|hey|good morning|good afternoon|good evening|good night|how are you|how are you doing|how is your day|how are things|how's it going|how is everything|how have you been|how is your (?:evening|morning|afternoon)|what's up|whats up|what is up(?: today)?|what's happening|thanks|thank you|bye|goodbye|take care)\\b",RegexOption.IGNORE_CASE)
 private val advice=Regex("^(?:how do i|how can i|should i|what should i|who should i|when should i|where should i)\\b",RegexOption.IGNORE_CASE)
 private val knowledge=Regex("^(?:who is|what is|what even is|what are|what's|whats|why|how does|how do|how to|latest news|search the web|search for|explain|define|compare|meaning of|history of|can you explain|could you explain|difference between|where is|when was|what causes|tell me about|tell me why|do you think)\\b",RegexOption.IGNORE_CASE)
 private val dataNounQuestion=Regex("^what\\s+(?:notifications?|notifs?|alerts?|sms|texts?|messages?|calls?|reminders?|todos?|tasks?|alarms?|timers?|countdowns?)\\b",RegexOption.IGNORE_CASE)
 private val entityFilter=Regex("\\b(?:from|of|by|on)\\s+[a-z]\\w*",RegexOption.IGNORE_CASE)
 fun classify(text:String,state:ConversationState?=null):Classification{
  val q=text.trim();val has=device.containsMatchIn(q)
  if(social.containsMatchIn(q)||q.startsWith("i wonder ",true))return Classification(QuestionRoute.CONVERSATION,.98,listOf("social or reflective chat"))
  if(action.containsMatchIn(q)&&has)return Classification(QuestionRoute.DEVICE_ACTION,.98,listOf("device action cue"))
  if(has&&retrieval.containsMatchIn(q)&&!advice.containsMatchIn(q))return Classification(QuestionRoute.DEVICE_DATA,.96,listOf("device entity plus retrieval cue"))
  if(has&&dataNounQuestion.containsMatchIn(q))return Classification(QuestionRoute.DEVICE_DATA,.92,listOf("device noun retrieval question"))
  if(has&&Regex("\\btell me about\\b",RegexOption.IGNORE_CASE).containsMatchIn(q))return Classification(QuestionRoute.DEVICE_DATA,.9,listOf("device entity retrieval phrasing"))
  if(has&&entityFilter.containsMatchIn(q)&&!knowledge.containsMatchIn(q)&&!advice.containsMatchIn(q))return Classification(QuestionRoute.DEVICE_DATA,.9,listOf("device entity filter"))
  if(advice.containsMatchIn(q))return Classification(QuestionRoute.CONVERSATION,.9,listOf("advice request"))
  if(knowledge.containsMatchIn(q))return Classification(QuestionRoute.KNOWLEDGE,.9,listOf("knowledge question"))
  if(state!=null&&state.lastQuerySpecs.isNotEmpty()&&state.turnsSinceData<=5&&Regex("^(?:what about|how about|and|also|show those|which ones|more details|from them|since|today|yesterday|this morning|this afternoon|this week|last)\\b",RegexOption.IGNORE_CASE).containsMatchIn(q))return Classification(QuestionRoute.DEVICE_DATA,.82,listOf("follow-up context"))
  if(has)return Classification(QuestionRoute.CONVERSATION,.72,listOf("device term without retrieval intent"))
  if(Regex("^(who|what|where|when|why|how)\\b",RegexOption.IGNORE_CASE).containsMatchIn(q))return Classification(QuestionRoute.KNOWLEDGE,.75,listOf("general question"))
  return Classification(QuestionRoute.CONVERSATION,.65,listOf("default conversational route"))
 }
}

class SlotFiller(private val time:DeviceTimeParser=DeviceTimeParser()){
 private fun types(q:String)=DataSchema.eventTypes.filter{e->e.synonyms.any{s->Regex("(?<![a-z0-9])"+Regex.escape(s)+"(?![a-z0-9])",RegexOption.IGNORE_CASE).containsMatchIn(q)}}.map{it.id}.distinct()
 private fun status(q:String):String?=if(Regex("\\bmiss ?calls?\\b|\\bmisscall\\b|\\bmissed calls?\\b",RegexOption.IGNORE_CASE).containsMatchIn(q))"missed" else DataSchema.statuses.entries.firstOrNull{e->e.value.any{s->Regex("(?<![a-z0-9])"+Regex.escape(s)+"(?![a-z0-9])",RegexOption.IGNORE_CASE).containsMatchIn(q)}}?.key
 private fun person(q:String)=Regex("\\b(?:from|of|by|on)\\s+([a-z][a-z0-9 ._'-]{1,35}?)(?=\\s+(?:and|also|as well|plus|then|last|past|today|yesterday|since|between|after|monday|tuesday|wednesday|thursday|friday|saturday|sunday|\\d|with)\\b|[?.!,]|$)",RegexOption.IGNORE_CASE).find(q)?.groupValues?.get(1)?.trim()?.takeIf{it !in setOf("me","my phone","my device","monday","tuesday","wednesday","thursday","friday","saturday","sunday","app","application","sender","person","contact","type","status")}
 private fun textFilter(q:String):String?=Regex("""\bcontaining\s+["']?(.+?)["']?(?=\s+(?:from|unread|read|missed|latest|newest|today|yesterday|this|last|past|since|after|tonight|between|that|please)\b|[?.!,]|$)""",RegexOption.IGNORE_CASE).find(q)?.groupValues?.get(1)?.trim()?.replace(Regex("""^["']|["']$"""),"")?.takeIf{it.isNotBlank()}
 private fun agg(q:String):Pair<QueryAggregation,String?>{val g=when{Regex("\\bby (?:app|application)\\b").containsMatchIn(q)->"source";Regex("\\bby (?:sender|person|contact)\\b").containsMatchIn(q)->"actor";Regex("\\bby type\\b").containsMatchIn(q)->"event_type";Regex("\\bby status\\b").containsMatchIn(q)->"status";else->null};return (when{g!=null->QueryAggregation.GROUP_BY;"how long" in q||"total duration" in q->QueryAggregation.SUM_DURATION;"how many" in q||"count" in q->QueryAggregation.COUNT;"latest" in q->QueryAggregation.LATEST;"earliest" in q->QueryAggregation.EARLIEST;Regex("\\b(?:is there|does any exist)\\b").containsMatchIn(q)->QueryAggregation.EXISTS;else->QueryAggregation.LIST}) to g}
 fun fillMany(text:String,state:ConversationState):List<QuerySpec>{val q=text.lowercase();val global=time.bounds(q);val protected=Regex("\\bbetween (\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)?) and (\\d{1,2}(?::\\d{2})?\\s*(?:am|pm))").replace(q){it.value.replace(" and "," @ ")};val parts=Regex("\\s+(?:and|also|as well|plus|then)\\s+").split(protected).map{it.replace(" @ "," and ")}.filter{it.isNotBlank()}
 val partTypes=parts.map { types(it) }
 val parsed=parts.mapIndexed{i,p->
  val neighbor=partTypes.getOrNull(i-1)?.takeIf{it.isNotEmpty()}?:partTypes.getOrNull(i+1)?.takeIf{it.isNotEmpty()}
  val ts=partTypes[i].ifEmpty{neighbor?:emptyList()}
  val (a,g)=agg(p);val name=person(p);val alias=DataSchema.aliases.entries.firstOrNull{Regex("(?<![a-z0-9])"+Regex.escape(it.key)+"(?![a-z0-9])",RegexOption.IGNORE_CASE).containsMatchIn(p)}?.value;val (s,u)=time.bounds(p);QuerySpec(ts,if("notification" in ts)alias?:name else null,if(ts.any{it=="call"||it=="sms"})name else null,text=textFilter(p),status=status(p),since=s,until=u,aggregation=a,groupBy=g)}
 val valid=parsed.filter{it.eventTypes.isNotEmpty()};if(valid.size>1){val inheritedSince=valid.firstNotNullOfOrNull{it.since}?:global.first;val inheritedUntil=valid.firstNotNullOfOrNull{it.until}?:global.second;return valid.map{if(it.since==null||it.until==null)it.copy(since=it.since?:inheritedSince,until=it.until?:inheritedUntil)else it}}
 if(valid.isNotEmpty())return valid
 val prior=state.lastQuerySpecs.lastOrNull()?.let{runCatching{QuerySpec.fromJson(it)}.getOrNull()}?:return emptyList()
 return listOf(prior.copy(since=global.first?:prior.since,until=global.second?:prior.until,status=status(q)?:prior.status))}
 fun fill(text:String,state:ConversationState)=fillMany(text,state).firstOrNull()?:QuerySpec()
}

data class BuiltEventQuery(val query: SimpleSQLiteQuery,val sql: String,val argumentCount: Int,val arguments: List<Any>)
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
        return BuiltEventQuery(SimpleSQLiteQuery(sql,args.toTypedArray()),sql,args.size,args.toList())
    }
}

data class ResolvedEntity(val value:String,val confidence:Double)
class EntityResolver(private val dao:PocketMindDao){
 suspend fun resolveSource(input:String?):ResolvedEntity?=resolve(input,dao.distinctEventSources())
 suspend fun resolveActor(input:String?):ResolvedEntity?=resolve(input,dao.distinctEventActors())
 suspend fun closestSource(input:String?):List<String> = closest(input,dao.distinctEventSources())
 suspend fun closestActor(input:String?):List<String> = closest(input,dao.distinctEventActors())
 private fun resolve(input:String?,items:List<String>):ResolvedEntity?{if(input.isNullOrBlank())return null;val q=input.trim().lowercase();items.firstOrNull{it.equals(q,true)}?.let{return ResolvedEntity(it,1.0)};val ranked=items.map{it to similarity(q,it.lowercase())}.sortedByDescending{it.second};return ranked.firstOrNull()?.takeIf{it.second>=0.72}?.let{ResolvedEntity(it.first,it.second)}}
 private suspend fun closest(input:String?,items:List<String>):List<String>{if(input.isNullOrBlank())return emptyList();return items.map{it to similarity(input.lowercase(),it.lowercase())}.sortedByDescending{it.second}.take(3).map{it.first}}
 private fun similarity(a:String,b:String):Double{val d=IntArray(b.length+1){it};for(i in a.indices){var diag=d[0];d[0]=i+1;for(j in 1..b.length){val old=d[j];d[j]=minOf(d[j]+1,d[j-1]+1,diag+if(a[i]==b[j-1])0 else 1);diag=old}};return 1.0-d[b.length].toDouble()/maxOf(a.length,b.length,1)}
}

class FactSheetRenderer(private val clock:Clock=Clock.systemDefaultZone()){
 private fun relative(ts:Long):String{val d=(clock.millis()-ts).coerceAtLeast(0);return when{d<60000->"just now";d<3600000->"${d/60000}m ago";d<86400000->"${d/3600000}h ago";else->"${d/86400000}d ago"}}
 fun render(f:FactSheet):String{val filter=buildList{f.spec.source?.let{add("from $it")};f.spec.actor?.let{add("by $it")};f.spec.status?.let{add(it)};if(f.spec.since!=null&&f.spec.until!=null)add("between ${java.time.Instant.ofEpochMilli(f.spec.since).atZone(clock.zone).toLocalTime()} and ${java.time.Instant.ofEpochMilli(f.spec.until).atZone(clock.zone).toLocalTime()}")};val head="${f.spec.eventTypes.joinToString("/")} ${filter.joinToString(" ")}".trim()
 if(f.aggregation==QueryAggregation.COUNT)return "$head: ${f.count} total.";if(f.aggregation==QueryAggregation.SUM_DURATION)return "Combined call duration: ${f.count} seconds.";if(f.aggregation==QueryAggregation.GROUP_BY)return f.rows.joinToString("\n"){"${it.title?:"Unknown"}: ${it.eventId}"};if(f.aggregation==QueryAggregation.EXISTS)return if(f.count>0)"Yes, ${f.count} matching item(s)."else"No matching item was found.";if(f.rows.isEmpty())return "$head: 0 total."
 val rows=f.rows.take(10).map{r->(if(r.eventType=="call"||r.eventType=="sms")r.actor?.takeIf{it.isNotBlank()}?:r.source?.takeIf{it.isNotBlank()} else r.source?.takeIf{it.isNotBlank()}?:r.actor?.takeIf{it.isNotBlank()}?:r.eventType)+" • "+relative(r.ts)+(r.title?.takeIf{it.isNotBlank()}?.let{" • $it"}?:"")+(r.body?.takeIf{it.isNotBlank()}?.let{" — ${it.take(160)}"}?:"")};return "$head: ${f.count} total (showing ${rows.size}).\n"+rows.joinToString("\n")}
}

class QuestionPipeline(private val dao:PocketMindDao,private val clock:Clock=Clock.systemDefaultZone(),private val classifier:QuestionClassifier=QuestionClassifier(),private val slots:SlotFiller=SlotFiller(DeviceTimeParser(clock)),private val sql:SqlBuilder=SqlBuilder(),private val renderer:FactSheetRenderer=FactSheetRenderer(clock),private val resolver:EntityResolver=EntityResolver(dao),private val markNotificationsReported:Boolean=true){
 suspend fun handle(text:String,state:ConversationState):PipelineResult{val c=classifier.classify(text,state);state.lastRoute=c.route.name;if(c.route!=QuestionRoute.DEVICE_DATA){state.turnsSinceData=(state.turnsSinceData+1).coerceAtMost(5);state.pendingClarification=null;return PipelineResult(c.route,"",confidence=c.confidence)}
 val specs=slots.fillMany(text,state);if(specs.isEmpty()){val p="Which device data should I check: notifications, SMS, calls, reminders, alarms, or timers?";state.pendingClarification=p;return PipelineResult(c.route,p,clarification=p,confidence=c.confidence)}
 val facts=mutableListOf<FactSheet>();val answers=mutableListOf<String>();val sqls=mutableListOf<String>();val sqlParams=mutableListOf<String>();var argc=0
 for(spec0 in specs){val notif="notification" in spec0.eventTypes;val name=spec0.source?:spec0.actor;val resolved=if(notif)resolver.resolveSource(name)else resolver.resolveActor(name)
 if(name!=null&&resolved==null){val close=if(notif)resolver.closestSource(name)else resolver.closestActor(name);answers+="Unknown name '$name'. Closest captured names: ${close.joinToString(", ").ifBlank{"none"}}.";continue}
 val spec=spec0.copy(source=if(notif)resolved?.value?:spec0.source else null,actor=if(!notif)resolved?.value?:spec0.actor else null);if(spec.source!=null)state.lastResolvedEntities["source"]=spec.source;if(spec.actor!=null)state.lastResolvedEntities["actor"]=spec.actor;val built=sql.build(spec);sqls+=built.sql;sqlParams+=built.arguments.map { it?.toString() ?: "null" };argc+=built.argumentCount;val rows=dao.queryEvents(built.query)
 val aggregate=spec.aggregation in setOf(QueryAggregation.COUNT,QueryAggregation.EXISTS,QueryAggregation.SUM_DURATION,QueryAggregation.GROUP_BY)
 val count=when{spec.aggregation==QueryAggregation.GROUP_BY->rows.size;aggregate->rows.firstOrNull()?.eventId?.toInt()?:0;else->dao.queryEvents(sql.build(spec.copy(aggregation=QueryAggregation.COUNT)).query).firstOrNull()?.eventId?.toInt()?:0}
 val fact=FactSheet(spec.aggregation,if(aggregate&&spec.aggregation!=QueryAggregation.GROUP_BY)emptyList()else rows,count,spec);facts+=fact
 if(rows.isEmpty()){val baseline=dao.queryEvents(sql.build(spec.copy(source=null,actor=null,status=null,since=null,until=null,text=null,aggregation=QueryAggregation.COUNT)).query).firstOrNull()?.eventId?.toInt()?:0;answers+=if(baseline>0)"I looked at $baseline ${spec.eventTypes.joinToString("/")} records; none matched those filters."else"No ${spec.eventTypes.joinToString("/")} records are captured. Check permission and run PocketMind import/sync."}else answers+=renderer.render(fact)
 val ids=rows.filter{it.refTable=="notifications"}.map{it.refId};if(ids.isNotEmpty()&&markNotificationsReported)dao.markNotificationsReported(ids,clock.millis());state.rememberQuery(spec.toJson(),if(aggregate)emptyList()else rows.map{it.refId},"matched=$count")}
 state.pendingClarification=null;state.turnsSinceData=0;val answer=answers.mapIndexed{i,a->if(specs.size>1)"Section ${i+1}:\n$a"else a}.joinToString("\n\n")
 return PipelineResult(c.route,answer,facts.firstOrNull(),confidence=c.confidence,sqlText=sqls.joinToString("; "),argumentCount=argc,sections=facts,sqlParameters=sqlParams)}
}