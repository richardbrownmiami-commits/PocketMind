package com.pocketmind

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.CallEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.data.SmsEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class LocalAnswerEngineTest {
    private lateinit var database: PocketMindDatabase
    private lateinit var engine: LocalAnswerEngine
    private val clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC)

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, PocketMindDatabase::class.java)
            .allowMainThreadQueries().build()
        engine = LocalAnswerEngine(ToolRegistry(database.dao(), clock), clock)
    }

    @After fun tearDown() { database.close() }

    @Test fun personalStatementsAndConversationDoNotTriggerLocalLookups() = runBlocking {
        listOf(
            "I missed a call yesterday.",
            "I wonder who called me.",
            "I'm worried because John hasn't called.",
            "Why do people keep calling me?",
            "Tell me about missed calls."
        ).forEach { text ->
            assertFalse("Must remain conversation: $text", engine.answer(text).handled)
            assertTrue(database.dao().recentToolLog().isEmpty())
        }
    }

    @Test fun clearNaturalLanguageRequestsAreHandledLocallyWithoutProvider() = runBlocking {
        seedCalls()
        val result = engine.answer("Any missed calls today?")
        assertTrue(result.handled)
        assertTrue(result.response!!.contains("1 missed call today: Alice"))
        assertTrue(database.dao().recentToolLog().any { it.toolName == "recent_calls" && it.succeeded })
    }

    @Test fun callLookupExtractsContactAndDateAndDoesNotIncludeOtherDaysOrCallTypes() = runBlocking {
        seedCalls()
        val result = engine.answer("Did John call me today?")
        assertTrue(result.handled)
        assertTrue(result.response!!.contains("John"))
        assertFalse(result.response.contains("Alice"))
    }

    @Test fun followUpDateReusesPreviousLocalIntent() = runBlocking {
        seedCalls()
        val yesterday = engine.answer("Who called me yesterday?")
        assertTrue(yesterday.handled)
        val today = engine.answer("What about today?", yesterday.nextContext)
        assertTrue(today.handled)
        assertTrue(today.response!!.contains("Alice"))
        assertFalse(today.response.contains("Yesterday"))
    }

    @Test fun smsAndNotificationRequestsUseLocalCapturedRows() = runBlocking {
        val now = clock.millis()
        database.dao().insertSms(SmsEntity(address = "+15550002", contactName = "Bob",
            body = "Package arrives tomorrow.", receivedAt = now))
        database.dao().insertNotification(NotificationEntity(packageName = "com.example.mail",
            appName = "Mail", title = "Package update", body = "Shipped.", receivedAt = now))
        val sms = engine.answer("Read my latest SMS")
        assertTrue(sms.handled)
        assertTrue(sms.response!!.contains("Bob"))
        val notifications = engine.answer("What notifications did I get today?")
        assertTrue(notifications.handled)
        assertTrue(notifications.response!!.contains("Mail"))
    }

    @Test fun arithmeticQuestionIsAnsweredLocally() = runBlocking {
        val result = engine.answer("What is 15% of 2400?")
        assertTrue(result.handled)
        assertEquals("The answer is 360.", result.response)
    }

    @Test fun oneHundredNaturalLanguageQuestionsRouteAndReturnLocalAnswers() = runBlocking {
        seedCalls()
        val now = clock.millis()
        database.dao().insertSms(SmsEntity(address = "+15550002", contactName = "Bob",
            body = "Package arrives tomorrow.", receivedAt = now))
        database.dao().insertNotification(NotificationEntity(packageName = "com.google.android.gm",
            appName = "Gmail", title = "Package update", body = "Shipped.", receivedAt = now))

        val calls = listOf(
            "Show my calls", "Show call history", "List my calls", "Check my call log",
            "Find my calls", "Read my call history", "Open my call log", "Get my calls",
            "Fetch recent calls", "Display my calls", "Retrieve my call history",
            "Search my calls", "Count my calls", "How many calls do I have?",
            "Who called me?", "Who rang me?", "Did Alice call me?", "Did anyone call me?",
            "Any missed calls?", "Are there any calls?", "Have I received any calls?",
            "Show missed calls", "Show calls from Alice", "Show calls today", "Show calls yesterday"
        )
        val sms = listOf(
            "Show my SMS", "Show my latest SMS", "List my texts", "Check my SMS",
            "Find SMS from Bob", "Read my texts", "Open my SMS", "Get my latest text",
            "Fetch recent SMS", "Display text messages", "Retrieve my SMS",
            "Search texts from Bob", "Count my SMS", "How many texts today?",
            "Who texted me?", "Who messaged me?", "Did Bob text me?",
            "Did anyone send me an SMS?", "Any new texts?", "Are there any SMS messages?",
            "Have I received any SMS?", "Show text messages from Bob", "Show SMS today",
            "Show texts yesterday", "Read my latest text message"
        )
        val notifications = listOf(
            "Show my notifications", "Show latest notifications", "List notifications",
            "Check alerts", "Find notifications from Gmail", "Read my notifications",
            "Open notifications", "Get recent notifications", "Fetch my alerts",
            "Display notifications", "Retrieve alerts", "Search notifications from Gmail",
            "Count notifications", "How many notifications today?", "Who sent notifications?",
            "Did I get notifications today?", "Any new notifications?", "Are there any alerts?",
            "Have I received any notifications?", "Show notifications from Gmail",
            "Show alerts today", "Show notifications yesterday", "Read latest alerts",
            "Check recent notifications", "List my alerts"
        )
        val inbox = listOf(
            "Show my inbox", "Check my inbox", "List my inbox", "Find inbox items",
            "Read my inbox", "Open my inbox", "Get my inbox", "Fetch my inbox",
            "Display my inbox", "Retrieve my inbox", "Summarize my inbox",
            "Give me an inbox overview", "How many items are in my inbox?",
            "What's in my inbox?", "Show me messages and calls", "Count items in my inbox",
            "Get an inbox summary", "Provide an inbox summary", "Can you show my inbox?",
            "I need an inbox overview", "What's my inbox summary?", "Show all inbox data",
            "Show me my inbox contents", "How many things are in my inbox?",
            "Give me a summary of my inbox"
        )

        val cases = calls.map { it to "recent_calls" } +
            sms.map { it to "recent_sms" } +
            notifications.map { it to "recent_notifications" } +
            inbox.map { it to "inbox_summary" }
        assertEquals("The regression bank must contain 100 distinct questions", 100, cases.toSet().size)
        assertEquals(100, cases.size)

        cases.forEach { (question, expectedTool) ->
            val result = engine.answer(question)
            assertTrue("Should route locally: $question", result.handled)
            assertTrue("Should return a non-empty answer: $question", !result.response.isNullOrBlank())
            val latestLog = database.dao().recentToolLog(1).first()
            assertEquals("Wrong database tool for: $question", expectedTool, latestLog.toolName)
            assertTrue("Database tool failed for: $question", latestLog.succeeded)
            when (expectedTool) {
                "recent_calls" -> assertTrue("Call answer should use seeded call rows: $question", result.response!!.contains("Alice") || result.response.contains("call"))
                "recent_sms" -> assertTrue("SMS answer should use seeded SMS row: $question", result.response!!.contains("Bob"))
                "recent_notifications" -> assertTrue("Notification answer should use seeded notification row: $question", result.response!!.contains("Gmail"))
                "inbox_summary" -> {
                    assertTrue(result.response!!.contains("calls"))
                    assertTrue(result.response.contains("text messages"))
                    assertTrue(result.response.contains("notifications"))
                }
            }
        }
    }

    @Test fun adviceAndHowToQuestionsDoNotReadDeviceData() = runBlocking {
        val questions = listOf(
            "Who should I call?", "What should I text Bob?", "How do I send an SMS?",
            "How can I turn off notifications?", "Where can I find my call settings?",
            "When should I call Alice?", "Why do calls go to voicemail?",
            "How do notifications work?", "What is an SMS?", "What are call logs?",
            "I missed a call yesterday.", "I sent a text to Bob.", "I received a notification.",
            "My inbox is empty.", "I need to call Alice.", "I love text messages.",
            "Can you explain SMS?", "Why am I getting so many notifications?",
            "Tell me about missed calls.", "I'm worried because John hasn't called."
        )
        questions.forEach { question ->
            val result = engine.answer(question)
            assertFalse("Should stay conversational: $question", result.handled)
        }
        assertTrue(database.dao().recentToolLog().isEmpty())
    }

    private suspend fun seedCalls() {
        val now = clock.millis()
        database.dao().insertCall(CallEntity(number = "+15550001", contactName = "Alice",
            date = now - 60 * 60 * 1000L, durationSeconds = 0,
            callType = android.provider.CallLog.Calls.MISSED_TYPE))
        database.dao().insertCall(CallEntity(number = "+15550002", contactName = "John",
            date = now - 2 * 60 * 60 * 1000L, durationSeconds = 60,
            callType = android.provider.CallLog.Calls.INCOMING_TYPE))
        database.dao().insertCall(CallEntity(number = "+15550003", contactName = "Yesterday",
            date = now - 24 * 60 * 60 * 1000L, durationSeconds = 0,
            callType = android.provider.CallLog.Calls.MISSED_TYPE))
    }
}
