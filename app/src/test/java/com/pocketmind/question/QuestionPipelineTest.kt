package com.pocketmind.question

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.ConversationState
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.PocketMindDatabase
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class QuestionPipelineTest {
    private lateinit var db: PocketMindDatabase
    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), PocketMindDatabase::class.java)
            .allowMainThreadQueries().build()
    }
    @After fun tearDown() { db.close() }

    @Test fun classifierSeparatesFiveRoutes() {
        val c = QuestionClassifier()
        assertEquals(QuestionRoute.DEVICE_DATA, c.classify("show my notifications").route)
        assertEquals(QuestionRoute.DEVICE_ACTION, c.classify("set an alarm for 7 am").route)
        assertEquals(QuestionRoute.KNOWLEDGE, c.classify("what is photosynthesis").route)
        assertEquals(QuestionRoute.CONVERSATION, c.classify("hello there").route)
        assertEquals(QuestionRoute.UNSURE, c.classify("blue maybe later").route)
    }

    @Test fun injectedClockParsesYesterday() {
        val clock = Clock.fixed(Instant.parse("2025-03-18T12:00:00Z"), ZoneId.of("UTC"))
        val bounds = DeviceTimeParser(clock).bounds("notifications yesterday")
        assertEquals(Instant.parse("2025-03-17T00:00:00Z").toEpochMilli(), bounds.first)
        assertEquals(Instant.parse("2025-03-17T23:59:59.999Z").toEpochMilli(), bounds.second)
    }

    @Test fun sqlBuilderBindsText() {
        val built = SqlBuilder().build(QuerySpec(eventTypes=listOf("sms"), text="' OR 1=1 --", limit=9))
        assertFalse(built.sql.contains("OR 1=1"))
        assertTrue(built.sql.contains("FROM events"))
        assertEquals(4, built.argumentCount)
    }

    @Test fun productionPipelineQueriesRoomEventsView() = runBlocking {
        db.dao().insertNotification(NotificationEntity(packageName="mail", appName="Mail", title="Invoice arrived",
            body="Your invoice is ready", receivedAt=System.currentTimeMillis()))
        val state = ConversationState()
        val result = QuestionPipeline(db.dao()).handle("show my notifications today", state)
        assertEquals(QuestionRoute.DEVICE_DATA, result.route)
        assertTrue(result.answer.contains("Invoice arrived"))
        assertEquals(1, result.facts?.count)
        assertEquals(1, state.lastQuerySpecs.size)
    }

    @Test fun groupedAggregationUsesOnlyWhitelistedColumns() = runBlocking {
        db.dao().insertNotification(NotificationEntity(packageName="mail", appName="Mail", title="One", body="x", receivedAt=1))
        db.dao().insertNotification(NotificationEntity(packageName="chat", appName="Chat", title="Two", body="y", receivedAt=2))
        val result = QuestionPipeline(db.dao()).handle("show notifications by app", ConversationState())
        assertEquals(QueryAggregation.GROUP_BY, result.facts?.aggregation)
        assertEquals(2, result.facts?.rows?.size)
        assertTrue(result.answer.contains("Mail"))
    }

    @Test fun sumDurationAggregationUsesCallRows() = runBlocking {
        db.dao().insertCall(com.pocketmind.data.CallEntity(number="1", contactName="Alice", date=1, durationSeconds=45, callType=1))
        db.dao().insertCall(com.pocketmind.data.CallEntity(number="2", contactName="Bob", date=2, durationSeconds=30, callType=1))
        val result = QuestionPipeline(db.dao()).handle("how long were my calls", ConversationState())
        assertEquals(QueryAggregation.SUM_DURATION, result.facts?.aggregation)
        assertEquals(75, result.facts?.count)
        assertTrue(result.answer.contains("75 seconds"))
    }

    @Test fun sqlResultsMatchIndependentOracleForSeededRows() = runBlocking {
        val seed = listOf(
            Triple("notification", "Mail", "unread"),
            Triple("notification", "Chat", "read"),
            Triple("sms", "SMS", "incoming"),
            Triple("call", "Phone", "missed")
        )
        db.dao().insertNotification(NotificationEntity(packageName="mail", appName="Mail", title="Invoice", body="paid", receivedAt=100))
        db.dao().insertNotification(NotificationEntity(packageName="chat", appName="Chat", title="Welcome", body="hello", receivedAt=200, isRead=true))
        db.dao().insertSms(com.pocketmind.data.SmsEntity(address="Alice", contactName="Alice", body="meeting", receivedAt=300))
        db.dao().insertCall(com.pocketmind.data.CallEntity(number="555", contactName="Bob", date=400, durationSeconds=12, callType=3))
        val questions = listOf("how many notifications", "how many SMS", "how many calls")
        questions.forEach { question ->
            val result = QuestionPipeline(db.dao()).handle(question, ConversationState())
            val type = when { "notifications" in question -> "notification"; "SMS" in question -> "sms"; else -> "call" }
            val oracle = seed.count { it.first == type }
            assertEquals("independent oracle for $question", oracle, result.facts?.count)
        }
    }

    @Test fun localAppLogExportContainsOnlyRedactedFields() {
        val row = com.pocketmind.data.AppLogEntity(
            timestamp=1, questionHash="hash", redactedText="call Alice [number]", route="DEVICE_DATA",
            confidence=0.9, reasons="local", querySpecsJson="""{"eventTypes":["sms"],"actor":"Alice","aggregation":"LIST","limit":20}""", sqlText="SELECT * FROM events",
            argCount=0, resultCount=1, answerSource="local", elapsedMs=2
        )
        val exported = com.pocketmind.data.AppLogExporter().toJsonLines(listOf(row))
        assertFalse(exported.contains("Alice"))
        assertFalse(exported.contains("5551234567"))
        assertTrue(exported.contains("DEVICE_DATA"))
    }

    @Test fun countUsesTheSameEventsView() = runBlocking {
        db.dao().insertNotification(NotificationEntity(packageName="mail", appName="Mail", title="One", body="first", receivedAt=10))
        db.dao().insertNotification(NotificationEntity(packageName="mail", appName="Mail", title="Two", body="second", receivedAt=20))
        val result = QuestionPipeline(db.dao()).handle("how many notifications", ConversationState())
        assertEquals(2, result.facts?.count)
        assertTrue(result.answer.contains("2 matching"))
    }
}
