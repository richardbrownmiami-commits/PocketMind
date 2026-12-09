package com.pocketmind

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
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
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class ToolRegistryTest {
    private lateinit var database: PocketMindDatabase
    private lateinit var registry: ToolRegistry
    private val clock = Clock.fixed(Instant.parse("2026-12-02T15:30:00Z"), ZoneId.of("America/New_York"))

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, PocketMindDatabase::class.java).allowMainThreadQueries().build()
        registry = ToolRegistry(database.dao(), clock)
    }

    @After fun tearDown() { database.close() }

    private fun call(name: String, args: String) = runBlocking {
        registry.execute(name, JSONObject(args))
    }

    @Test fun registryExposesPermissionAndRejectsUnknownTool() = runBlocking {
        assertEquals(ToolPermission.LOCAL_READ, registry.permissionFor("parse_time"))
        assertEquals(ToolPermission.LOCAL_WRITE, registry.permissionFor("set_reminder"))
        assertEquals(17, registry.definitions().size)
        assertEquals(ToolPermission.LOCAL_READ, registry.permissionFor("get_sms"))
        assertEquals(ToolPermission.LOCAL_READ, registry.permissionFor("get_calls"))
        assertEquals(ToolPermission.LOCAL_READ, registry.permissionFor("get_notifications"))
        assertTrue(registry.definitions().first { it.getString("name") == "set_reminder" }
            .getBoolean("requires_confirmation"))
        assertFalse(registry.definitions().first { it.getString("name") == "parse_time" }
            .getBoolean("requires_confirmation"))
        assertFalse(registry.execute("missing", JSONObject()).succeeded)
    }

    @Test fun calculatorAndTimeToolsReturnSmallStructuredResults() = runBlocking {
        val calc = registry.execute("calculator", JSONObject().put("expression", "6 * 7"), confirmed = true)
        assertTrue(calc.succeeded)
        assertEquals("42", JSONObject(calc.json).getJSONObject("data").getString("result"))
        val parsed = registry.execute("parse_time", JSONObject().put("expression", "tomorrow"))
        assertTrue(parsed.succeeded)
        assertTrue(JSONObject(parsed.json).getJSONObject("data").getLong("start_ms") > clock.millis())
        assertEquals("42", database.dao().recentCalcHistory().first().result)
    }

    @Test fun memorySaveRedactsAndRecallReadsLatestValue() = runBlocking {
        assertTrue(registry.execute("memory_save", JSONObject().put("key", "wifi").put("value", "OTP 123456"), confirmed = true).succeeded)
        assertTrue(registry.execute("memory_save", JSONObject().put("key", "wifi").put("value", "new network"), confirmed = true).succeeded)
        val recalled = registry.execute("memory_recall", JSONObject().put("key", "wifi"))
        assertEquals("new network", JSONObject(recalled.json).getJSONObject("data").getString("value"))
        assertEquals("new network", database.dao().findMemory("wifi")!!.value)
    }

    @Test fun reminderAlarmAndTimerPersistFutureScheduleRows() = runBlocking {
        val reminder = registry.execute("set_reminder", JSONObject().put("title", "Call home").put("when", "tomorrow"), confirmed = true)
        assertTrue(reminder.json, reminder.succeeded)
        assertEquals(1, database.dao().pendingReminders().size)
        val alarm = registry.execute("set_alarm", JSONObject().put("label", "Wake up").put("when", "tomorrow"), confirmed = true)
        assertTrue(alarm.succeeded)
        assertEquals(1, database.dao().enabledAlarms().size)
        val timer = registry.execute("set_timer", JSONObject().put("minutes", 15), confirmed = true)
        assertTrue(timer.succeeded)
        assertEquals(2, database.dao().enabledAlarms().size)
        assertTrue(database.dao().enabledAlarms().any { it.isTimer })
    }

    @Test fun scheduledActionsAcceptExplicitLocalClockTimes() = runBlocking {
        val reminder = registry.execute(
            "set_reminder",
            JSONObject().put("title", "Call mom").put("when", "tomorrow at 7 pm"),
            confirmed = true
        )
        assertTrue(reminder.json, reminder.succeeded)
        val expectedReminder = LocalDateTime.of(2026, 12, 3, 19, 0)
            .atZone(clock.zone).toInstant().toEpochMilli()
        assertEquals(expectedReminder, database.dao().pendingReminders().single().triggerAt)

        val alarm = registry.execute(
            "set_alarm",
            JSONObject().put("label", "Wake up").put("when", "7 am"),
            confirmed = true
        )
        assertTrue(alarm.json, alarm.succeeded)
        val expectedAlarm = LocalDateTime.of(2026, 12, 3, 7, 0)
            .atZone(clock.zone).toInstant().toEpochMilli()
        assertEquals(expectedAlarm, database.dao().enabledAlarms().single().triggerAt)
    }

    @Test fun localWritesAreBlockedUntilExplicitlyConfirmed() = runBlocking {
        val args = JSONObject().put("key", "private").put("value", "do not save")
        val denied = registry.execute("memory_save", args)
        assertFalse(denied.succeeded)
        assertTrue(denied.json.contains("Confirmation required"))
        assertNull(database.dao().findMemory("private"))
        assertTrue(registry.execute("memory_save", args, confirmed = true).succeeded)
        assertEquals("do not save", database.dao().findMemory("private")!!.value)
        assertEquals(2, database.dao().recentToolLog().size)
    }

    @Test fun inboxToolsReturnRedactedBoundedLocalData() = runBlocking {
        val dao = database.dao()
        dao.insertNotification(com.pocketmind.data.NotificationEntity(
            packageName = "com.example", appName = "Example",
            title = "Verification OTP 123456", body = "Your code is 654321",
            receivedAt = clock.millis()
        ))
        dao.insertSms(com.pocketmind.data.SmsEntity(
            address = "+15551234567", contactName = "Alice",
            body = "OTP 987654", receivedAt = clock.millis() - 1000
        ))
        dao.insertCall(com.pocketmind.data.CallEntity(
            number = "+15557654321", contactName = "Bob",
            date = clock.millis() - 2000, durationSeconds = 42, callType = 1
        ))
        val summary = registry.execute("inbox_summary", JSONObject())
        assertTrue(summary.succeeded)
        val counts = JSONObject(summary.json).getJSONObject("data")
        assertEquals(1, counts.getInt("notifications"))
        assertEquals(1, counts.getInt("unread_notifications"))
        assertEquals(1, counts.getInt("sms"))
        assertEquals(1, counts.getInt("calls"))

        val notifications = registry.execute("recent_notifications", JSONObject().put("limit", 1))
        val notificationText = notifications.json
        assertTrue(notificationText.contains("[REDACTED CODE]"))
        assertFalse(notificationText.contains("123456"))
        assertFalse(notificationText.contains("654321"))
        val sms = registry.execute("recent_sms", JSONObject())
        assertFalse(sms.json.contains("987654"))
        val calls = registry.execute("recent_calls", JSONObject())
        assertTrue(calls.json.contains("Bob"))
        val invalidLimit = registry.execute("recent_notifications", JSONObject().put("limit", 21))
        assertFalse("A 21-row request must be rejected; actual result=${invalidLimit.json}", invalidLimit.succeeded)
        listOf("recent_notifications", "recent_sms", "recent_calls", "inbox_summary", "recent_tool_log", "web_search", "web_fetch")
            .forEach { assertEquals(ToolPermission.LOCAL_READ, registry.permissionFor(it)) }
    }

    @Test fun toolLogsNeverPersistMemoryValuesOrRawSearchArguments() = runBlocking {
        registry.execute("memory_save", JSONObject().put("key", "wifi").put("value", "secret network phrase"), confirmed = true)
        val recalled = registry.execute("memory_recall", JSONObject().put("key", "wifi"))
        assertTrue(recalled.succeeded)
        val log = database.dao().recentToolLog(2)
        assertTrue(log.isNotEmpty())
        assertFalse(log.joinToString { it.arguments + it.resultSummary }.contains("secret network phrase"))
        assertFalse(log.joinToString { it.arguments + it.resultSummary }.contains("wifi"))
        assertTrue(log.any { it.resultSummary.contains("found") })
    }

    @Test fun toolLogReaderIsBoundedAndRedactsStoredArguments() = runBlocking {
        repeat(12) { index ->
            registry.execute("memory_save", JSONObject().put("key", "k$index").put("value", "OTP 123456"), confirmed = true)
        }
        val result = registry.execute("recent_tool_log", JSONObject().put("limit", 3))
        assertTrue(result.succeeded)
        val data = JSONObject(result.json).getJSONObject("data")
        assertEquals(3, data.getInt("count"))
        assertFalse(result.json.contains("123456"))
        assertFalse(registry.execute("recent_tool_log", JSONObject().put("limit", 0)).succeeded)
    }

    @Test fun invalidArgumentsAreRejectedAndAllAttemptsLogged() = runBlocking {
        assertFalse(registry.execute("set_timer", JSONObject().put("minutes", 0), confirmed = true).succeeded)
        assertFalse(registry.execute("calculator", JSONObject().put("expression", "1 / 0"), confirmed = true).succeeded)
        assertEquals(2, database.dao().recentToolLog().size)
        assertTrue(database.dao().recentToolLog().all { !it.succeeded })
    }

    @Test fun emptyInboxToolsReturnActionableReasonsWithoutRunningDeviceImport() = runBlocking {
        val sms = registry.execute("recent_sms", JSONObject())
        val smsData = JSONObject(sms.json).getJSONObject("data")
        assertEquals("permission_missing:READ_SMS", smsData.getString("reason"))
        assertTrue(smsData.getString("fix").contains("allow SMS"))
        val calls = registry.execute("recent_calls", JSONObject())
        assertEquals("permission_missing:READ_CALL_LOG", JSONObject(calls.json).getJSONObject("data").getString("reason"))
        val notifications = registry.execute("recent_notifications", JSONObject())
        assertEquals("notification_access_off", JSONObject(notifications.json).getJSONObject("data").getString("reason"))
        val summary = registry.execute("inbox_summary", JSONObject())
        assertEquals("nothing_imported_yet", JSONObject(summary.json).getJSONObject("data").getString("reason"))

    }
}
