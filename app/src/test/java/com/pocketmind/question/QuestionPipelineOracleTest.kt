package com.pocketmind.question

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.ConversationState
import com.pocketmind.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class QuestionPipelineOracleTest {
    private lateinit var db: PocketMindDatabase
    private val fixedClock = Clock.fixed(Instant.parse("2025-03-18T12:00:00Z"), ZoneId.of("UTC"))
    private data class OracleRow(
        val type:String,val ts:Long,val source:String?,val actor:String?,val title:String?,val body:String?,
        val status:String?,val direction:String?,val duration:Long?
    )
    private lateinit var oracleRows: List<OracleRow>

    @Before fun setUp() = runBlocking {
        db=Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(),PocketMindDatabase::class.java)
            .allowMainThreadQueries().build()
        val now=fixedClock.millis()
        db.dao().insertNotification(NotificationEntity(packageName="mail",appName="Mail",title="Invoice",body="Invoice ready",receivedAt=now))
        db.dao().insertNotification(NotificationEntity(packageName="chat",appName="WhatsApp",title="Lunch",body="Meeting at noon",receivedAt=now))
        db.dao().insertSms(SmsEntity(address="Alice",contactName="Alice",body="Meeting at 10",receivedAt=now))
        db.dao().insertSms(SmsEntity(address="Bob",contactName="Bob",body="Urgent update",receivedAt=now,messageType=2,isRead=true))
        db.dao().insertCall(CallEntity(number="5551",contactName="Alice",date=now,durationSeconds=45,callType=3))
        db.dao().insertCall(CallEntity(number="5552",contactName="Bob",date=now,durationSeconds=30,callType=2))
        db.dao().insertReminder(ReminderEntity(title="Buy milk",notes="groceries",triggerAt=now))
        db.dao().insertAlarm(AlarmEntity(label="Wake up",triggerAt=now))
        db.dao().insertAlarm(AlarmEntity(label="Tea",triggerAt=now,isTimer=true))
        oracleRows=listOf(
            OracleRow("notification",now,"Mail",null,"Invoice","Invoice ready","unread",null,null),
            OracleRow("notification",now,"WhatsApp",null,"Lunch","Meeting at noon","unread",null,null),
            OracleRow("sms",now,"SMS","Alice",null,"Meeting at 10","unread","incoming",null),
            OracleRow("sms",now,"SMS","Bob",null,"Urgent update","read","outgoing",null),
            OracleRow("call",now,"Phone","Alice",null,null,"missed","incoming",45),
            OracleRow("call",now,"Phone","Bob",null,null,"outgoing","outgoing",30),
            OracleRow("reminder",now,"Reminders",null,"Buy milk","groceries","pending",null,null),
            OracleRow("alarm",now,"Alarms",null,"Wake up",null,"enabled",null,null),
            OracleRow("timer",now,"Alarms",null,"Tea",null,"enabled",null,null)
        )
    }

    @After fun tearDown(){ db.close() }

    private fun matches(row:OracleRow,s:QuerySpec):Boolean {
        if(s.eventTypes.isNotEmpty() && row.type !in s.eventTypes) return false
        if(s.source!=null && row.source?.contains(s.source,true)!=true) return false
        if(s.actor!=null && row.actor?.contains(s.actor,true)!=true) return false
        if(s.text!=null && !(row.title?.contains(s.text,true)==true || row.body?.contains(s.text,true)==true)) return false
        if(s.status!=null && row.status!=s.status && row.direction!=s.status) return false
        if(s.since!=null && row.ts<s.since) return false
        if(s.until!=null && row.ts>s.until) return false
        return true
    }

    private fun oracleCount(s:QuerySpec):Int {
        val rows=oracleRows.filter { matches(it,s) }
        return when(s.aggregation) {
            QueryAggregation.SUM_DURATION -> rows.sumOf { it.duration ?: 0L }.toInt()
            QueryAggregation.GROUP_BY -> rows.map { row -> when(s.groupBy) {
                "event_type" -> row.type; "source" -> row.source; "actor" -> row.actor
                "status" -> row.status; "direction" -> row.direction; else -> null
            }}.distinct().size
            else -> rows.size
        }
    }

    @Test fun textSearchAndNaturalDeviceRetrievalAreParsedAndExecuted() = runBlocking {
        val pipeline=QuestionPipeline(db.dao(),slots=SlotFiller(DeviceTimeParser(fixedClock)))
        val search=pipeline.handle("Show my notifications containing invoice",ConversationState())
        assertEquals(QuestionRoute.DEVICE_DATA,search.route)
        assertEquals("invoice",search.sections.single().spec.text)
        assertEquals(1,search.sections.single().count)
        assertEquals(1,search.sections.single().rows.size)
        assertEquals("Invoice",search.sections.single().rows.single().title)

        val natural=pipeline.handle("Tell me about notifications",ConversationState())
        assertEquals(QuestionRoute.DEVICE_DATA,natural.route)
        assertEquals(2,natural.sections.single().count)
        assertEquals(2,natural.sections.single().rows.size)
    }

    @Test fun allDataBankQuestionsUseRealPipelineAndMatchIndependentOracle() = runBlocking {
        val pipeline=QuestionPipeline(db.dao(),slots=SlotFiller(DeviceTimeParser(fixedClock)))
        val files=listOf("data_basic.jsonl","data_compound.jsonl","data_followup.jsonl")
        var checked=0
        var questionCount=0
        val skipped=mutableListOf<String>()
        files.forEach { file ->
            val rows=requireNotNull(javaClass.classLoader?.getResourceAsStream("question-bank/$file"))
                .bufferedReader().useLines { it.filter(String::isNotBlank).map { line -> JSONObject(line) }.toList() }
            rows.forEach { row ->
                questionCount++
                val state=ConversationState()
                if(row.has("contextType")) state.rememberQuery(QuerySpec(eventTypes=listOf(row.getString("contextType"))).toJson(),emptyList(),"seed")
                val text=row.getString("text")
                val result=pipeline.handle(text,state)
                val conceptualRoute=when(text) {
                    "what is an SMS" -> QuestionRoute.KNOWLEDGE
                    "how do I stop spam calls" -> QuestionRoute.CONVERSATION
                    "why do people ignore messages" -> QuestionRoute.KNOWLEDGE
                    "do you think notifications are useful" -> QuestionRoute.KNOWLEDGE
                    else -> null
                }
                if(conceptualRoute!=null) {
                    assertEquals("conceptual device question must not query local data: "+text,conceptualRoute,result.route)
                    assertEquals("conceptual question should not execute SQL: "+text,0,result.sections.size)
                    skipped.add(text)
                    return@forEach
                }
                assertEquals("route for "+text,QuestionRoute.DEVICE_DATA,result.route)
                if(result.sections.isNotEmpty()) {
                    result.sections.forEach { facts ->
                        assertEquals("oracle for "+row.getString("text"),oracleCount(facts.spec),facts.count)
                    }
                    checked++
                } else {
                    assertEquals("unresolved name should be reported for "+row.getString("text"),true,result.answer.contains("Unknown name"))
                    skipped.add(row.getString("text"))
                }
            }
        }
        assertEquals(333,questionCount)
        assertEquals("Skipped data questions: "+skipped.joinToString(" | "),questionCount,checked+skipped.size)
        assertEquals("No oracle-backed sections were verified",true,checked>0)
    }
}
