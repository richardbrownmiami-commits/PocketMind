package com.pocketmind

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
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
class ToolActionQuestionTest {
    private lateinit var database: PocketMindDatabase
    private lateinit var server: MockWebServer
    private lateinit var registry: ToolRegistry
    private val clock = Clock.fixed(
        Instant.parse("2026-12-02T15:30:00Z"),
        ZoneId.of("America/New_York")
    )
    private val scheduledReminders = mutableListOf<Triple<Long, Long, String>>()
    private val scheduledAlarms = mutableListOf<List<Any>>()

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, PocketMindDatabase::class.java)
            .allowMainThreadQueries().build()

        server = MockWebServer()
        val certificate = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder()
            .addTrustedCertificate(certificate.certificate).build()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.start()
        val client = OkHttpClient.Builder()
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
            .build()
        val web = WebToolService(
            http = client,
            apiKeyProvider = { "test-web-key" },
            providerProvider = { "BRAVE" },
            hostAllowed = { it == "localhost" },
            braveSearchEndpoint = server.url("/res/v1/web/search").toString()
        )
        registry = ToolRegistry(
            dao = database.dao(),
            clock = clock,
            webTools = web,
            scheduleReminder = { id, at, title -> scheduledReminders += Triple(id, at, title) },
            scheduleAlarm = { id, at, title, isTimer ->
                scheduledAlarms += listOf(id, at, title, isTimer)
            }
        )
    }

    @After fun tearDown() {
        server.shutdown()
        database.close()
    }

    @Test fun oneHundredAlarmAndReminderToolCallsPersistAndReachSchedulers() = runBlocking {
        val denied = registry.execute(
            "set_alarm",
            JSONObject().put("label", "Must confirm").put("when", "tomorrow at 6 am")
        )
        assertFalse("Alarm creation must require confirmation", denied.succeeded)
        assertTrue(database.dao().enabledAlarms().isEmpty())

        repeat(100) { index ->
            val title = "Reminder task $index"
            val reminder = registry.execute(
                "set_reminder",
                JSONObject().put("title", title).put("when", "tomorrow at 7 pm"),
                confirmed = true
            )
            assertTrue("Reminder $index failed: ${reminder.json}", reminder.succeeded)
            val reminderData = JSONObject(reminder.json).getJSONObject("data")
            assertTrue(reminderData.getLong("trigger_at") > clock.millis())

            val label = "Alarm $index"
            val alarm = registry.execute(
                "set_alarm",
                JSONObject().put("label", label).put("when", "tomorrow at 6 am"),
                confirmed = true
            )
            assertTrue("Alarm $index failed: ${alarm.json}", alarm.succeeded)
            val alarmData = JSONObject(alarm.json).getJSONObject("data")
            assertFalse(alarmData.getBoolean("is_timer"))
            assertTrue(alarmData.getLong("trigger_at") > clock.millis())
        }

        fun tableCount(table: String): Int {
            val cursor = database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table")
            return cursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }
        assertEquals(100, tableCount("reminders"))
        assertEquals(100, tableCount("alarms"))
        assertEquals(100, scheduledReminders.size)
        assertEquals(100, scheduledAlarms.size)
        assertTrue(scheduledReminders.all { it.second > clock.millis() })
        assertTrue(scheduledAlarms.all { (it[1] as Long) > clock.millis() && it[3] == false })
        assertTrue(database.dao().recentToolLog(50).all { it.succeeded })
    }

    @Test fun oneHundredWebSearchToolCallsReturnTheMatchingSearchResults() = runBlocking {
        repeat(100) { index ->
            server.enqueue(
                MockResponse()
                    .addHeader("Content-Type", "application/json")
                    .setBody(
                        """{"web":{"results":[{"title":"Search result $index","url":"https://example.com/$index","description":"Verified snippet $index"}]}}"""
                    )
            )
        }

        repeat(100) { index ->
            val query = "PocketMind web search question $index"
            val result = registry.execute("web_search", JSONObject().put("query", query))
            assertTrue("Search $index failed: ${result.json}", result.succeeded)
            val data = JSONObject(result.json).getJSONObject("data")
            assertEquals("brave", data.getString("provider"))
            assertEquals(query, data.getString("query"))
            assertEquals(1, data.getInt("count"))
            assertEquals(
                "Search result $index",
                data.getJSONArray("results").getJSONObject(0).getString("title")
            )
            val request = server.takeRequest()
            assertEquals("test-web-key", request.getHeader("X-Subscription-Token"))
            assertEquals(query, request.requestUrl!!.queryParameter("q"))
        }

        assertEquals(50, database.dao().recentToolLog(100).size)
        assertTrue(database.dao().recentToolLog(100).all { it.succeeded })
    }
}
