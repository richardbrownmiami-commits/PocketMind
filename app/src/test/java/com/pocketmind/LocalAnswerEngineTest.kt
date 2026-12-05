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

    @Test fun followUpModifiersReusePreviousDeviceDataIntent() = runBlocking {
        seedCalls()
        val allCalls = engine.answer("Who called me today?")
        assertTrue(allCalls.handled)

        val missedCalls = engine.answer("What about missed calls?", allCalls.nextContext)
        assertTrue(missedCalls.handled)
        assertTrue(missedCalls.response!!.contains("Alice"))
        assertFalse(missedCalls.response.contains("John"))

        val parser = LocalQuestionParser()
        val smsContext = LocalIntent(LocalIntentKind.SMS)
        assertTrue(parser.parse("and unread messages?", smsContext)!!.unreadOnly)
        val notificationContext = LocalIntent(LocalIntentKind.NOTIFICATIONS)
        assertTrue(parser.parse("what about unread notifications?", notificationContext)!!.unreadOnly)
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

    @Test fun ordinarySocialConversationGetsOfflineReplyWithoutDataIntent() {
        val parser = LocalQuestionParser()
        listOf("Hey!", "How are you?", "Thanks", "What can you do?", "Good night").forEach { question ->
            assertNotNull("Offline reply missing: $question", LocalConversationResponder.reply(question))
            assertNull("Conversation must not become a data query: $question", parser.parse(question))
        }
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
