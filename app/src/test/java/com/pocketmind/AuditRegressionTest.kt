package com.pocketmind

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.AlarmEntity
import com.pocketmind.data.ReminderEntity
import com.pocketmind.data.CallEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.SmsEntity
import com.pocketmind.ui.SettingsUiState
import com.pocketmind.ui.selectProviderState
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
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
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class AuditRegressionTest {
    private lateinit var context: Context
    private lateinit var database: PocketMindDatabase
    private lateinit var dao: com.pocketmind.data.PocketMindDao

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = PocketMindDatabase.inMemory(context)
        dao = database.dao()
    }

    @After fun tearDown() {
        database.close()
    }

    @Test fun nativeClockAlarmIntentsUseStablePocketMindIdentifier() {
        // Clock intents use the device's local timezone. Build a near-future local
        // time so this regression test is stable on runners in any timezone.
        val target = java.time.ZonedDateTime.now(java.time.ZoneId.systemDefault()).plusMinutes(5)
        val triggerAt = target.toInstant().toEpochMilli()
        val create = ReminderAlarmScheduler.buildClockAlarmIntent(42L, triggerAt, "Morning alarm")
        assertNotNull(create)
        assertEquals(android.provider.AlarmClock.ACTION_SET_ALARM, create!!.action)
        assertEquals("Morning alarm [PocketMind:42]", create.getStringExtra(android.provider.AlarmClock.EXTRA_MESSAGE))
        assertEquals(target.hour, create.getIntExtra(android.provider.AlarmClock.EXTRA_HOUR, -1))
        assertEquals(target.minute, create.getIntExtra(android.provider.AlarmClock.EXTRA_MINUTES, -1))

        val dismiss = ReminderAlarmScheduler.buildDismissClockAlarmIntent(42L)
        assertEquals(android.provider.AlarmClock.ACTION_DISMISS_ALARM, dismiss.action)
        assertEquals(android.provider.AlarmClock.ALARM_SEARCH_MODE_LABEL,
            dismiss.getStringExtra(android.provider.AlarmClock.EXTRA_ALARM_SEARCH_MODE))
        assertEquals("[PocketMind:42]", dismiss.getStringExtra(android.provider.AlarmClock.EXTRA_MESSAGE))
    }

    @Test fun switchingProvidersPreservesCustomEndpointAndKey() {
        val configured = SettingsUiState(
            provider = ProviderKind.CUSTOM,
            apiKey = "custom-secret",
            customApiKey = "custom-secret",
            baseUrl = "https://llm.example/v1",
            customBaseUrl = "https://llm.example/v1"
        )
        val switchedAway = selectProviderState(configured, ProviderKind.GROQ)
        assertEquals(ProviderKind.GROQ.endpoint, switchedAway.baseUrl)
        val switchedBack = selectProviderState(switchedAway, ProviderKind.CUSTOM)
        assertEquals("https://llm.example/v1", switchedBack.baseUrl)
        assertEquals("custom-secret", switchedBack.apiKey)
    }

    @Test fun parses24HourClockTimesWithAndWithoutRelativeDates() {
        val clock = Clock.fixed(Instant.parse("2026-12-21T08:00:00Z"), ZoneOffset.UTC)
        assertEquals(
            Instant.parse("2026-12-22T18:30:00Z").toEpochMilli(),
            LocalTimeParser.parse("tomorrow at 18:30", clock).startMillis
        )
        assertEquals(
            Instant.parse("2026-12-21T18:30:00Z").toEpochMilli(),
            LocalTimeParser.parse("18:30", clock).startMillis
        )
        assertThrows(IllegalArgumentException::class.java) {
            LocalTimeParser.parse("tomorrow at 25:00", clock)
        }
    }

    @Test fun parsesFutureDurationsInHoursAndMinutes() {
        val clock = Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC)
        assertEquals(
            Instant.parse("2026-12-18T12:00:00Z").toEpochMilli(),
            LocalTimeParser.parse("in 2 hours", clock).startMillis
        )
        assertEquals(
            Instant.parse("2026-12-18T10:30:00Z").toEpochMilli(),
            LocalTimeParser.parse("in 30 minutes", clock).startMillis
        )
        assertThrows(IllegalArgumentException::class.java) {
            LocalTimeParser.parse("in 8761 hours", clock)
        }
    }

    @Test fun webHostPolicyRejectsPrivateAndReservedAddresses() {
        assertFalse(PublicHostPolicy.isPublicAddress(java.net.InetAddress.getByName("127.0.0.1")))
        assertFalse(PublicHostPolicy.isPublicAddress(java.net.InetAddress.getByName("10.0.0.1")))
        assertFalse(PublicHostPolicy.isPublicAddress(java.net.InetAddress.getByName("100.64.0.1")))
        assertFalse(PublicHostPolicy.isPublicAddress(java.net.InetAddress.getByName("192.168.1.1")))
        assertFalse(PublicHostPolicy.isPublicHost("localhost"))
        assertTrue(PublicHostPolicy.isPublicAddress(java.net.InetAddress.getByName("8.8.8.8")))
    }
    @Test fun privacyRedactorMasksPhoneNumbersAndEmailAddresses() {
        val safe = PrivacyRedactor.redactPrivateData(
            "Call me at +1 202 555 0147 or write alice@example.com"
        )
        assertFalse(safe.contains("+1 202 555 0147"))
        assertFalse(safe.contains("alice@example.com"))
        assertTrue(safe.contains("[REDACTED PHONE]"))
        assertTrue(safe.contains("[REDACTED EMAIL]"))
    }

    @Test fun capturedTextSanitizerMasksPersonalIdentifiers() {
        val safe = CaptureSanitizer.safeText("Phone +1 202 555 0147; email alice@example.com")
        assertFalse(safe.contains("+1 202 555 0147"))
        assertFalse(safe.contains("alice@example.com"))
    }

    @Test fun smsCanBeMarkedReadLocally() = runBlocking {
        val id = dao.insertSms(
            SmsEntity(address = "+12025550147", contactName = null, body = "Hello", receivedAt = 1000L)
        )
        dao.markSmsRead(id)
        assertTrue(dao.recentSms(1).single().isRead)
    }
    @Test fun notificationCanBeMarkedReadFromInbox() = runBlocking {
        val row = NotificationEntity(
            packageName = "com.example.app", appName = "Example",
            title = "Update", body = "Ready", receivedAt = 1234L
        )
        val id = dao.insertNotification(row)
        dao.markNotificationRead(id)
        assertTrue(dao.recentNotifications(1).single().isRead)
    }

    @Test fun duplicateSmsImportRefreshesReadStateFromAndroidProvider() = runBlocking {
        val prefs = context.getSharedPreferences("audit-sync-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val source = MutableSmsSource()
        val sync = DataSync(context, dao, preferences = prefs, source = source)
        sync.sync("test-first", force = true)
        assertFalse(dao.recentSms(1).single().isRead)

        source.read = 1
        sync.sync("test-second", force = true)
        assertTrue(dao.recentSms(1).single().isRead)
    }

    @Test fun cloudAgentCannotReadLocalNotificationsOrWriteReminders() = runBlocking {
        dao.insertNotification(
            NotificationEntity(
                packageName = "com.example.app",
                appName = "Example",
                title = "Private notification",
                body = "This content must remain on device.",
                receivedAt = 1234L
            )
        )
        val gateway = CompletionGateway { _, _, _, _ ->
            ProviderReply(
                content = "",
                toolCalls = listOf(
                    ProviderToolCall("first", "recent_notifications", JSONObject()),
                    ProviderToolCall(
                        "second", "set_reminder",
                        JSONObject().put("title", "Should not run").put("when", "in 2 hours")
                    )
                )
            )
        }
        var confirmationRequested = false
        val runner = AgentRunner(gateway, ToolRegistry(dao))
        runner.runTurn(
            previousMessages = JSONArray(),
            userText = "Show my latest notifications",
            config = ProviderConfig(ProviderKind.OPENAI, model = "test-model", apiKey = "test-key"),
            confirmWrite = { confirmationRequested = true; true }
        )
        assertFalse("Cloud agent must not request local write confirmation", confirmationRequested)
        assertTrue("Cloud agent must not read local notification records", dao.recentToolLog(10).isEmpty())
        assertTrue("Cloud agent must not create local reminders", dao.pendingReminders().isEmpty())
    }

    @Test fun remindersAndAlarmsPersistOptionalNotes() = runBlocking {
        val fixedNow = Instant.parse("2026-12-21T08:00:00Z")
        val fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC)
        val registry = ToolRegistry(dao, clock = fixedClock)

        val reminderResult = registry.execute(
            "set_reminder",
            JSONObject().put("title", "Doctor appointment")
                .put("when", "tomorrow at 10 am")
                .put("notes", "Bring previous reports"),
            confirmed = true
        )
        assertTrue(reminderResult.succeeded)
        val reminder = dao.pendingReminders().single()
        assertEquals("Doctor appointment", reminder.title)
        assertEquals("Bring previous reports", reminder.notes)

        val alarmResult = registry.execute(
            "set_alarm",
            JSONObject().put("label", "Morning alarm")
                .put("when", "tomorrow at 9 am")
                .put("notes", "Wake up and take lunch")
            , confirmed = true
        )
        assertTrue(alarmResult.succeeded)
        val alarm = dao.enabledAlarms().single()
        assertEquals("Morning alarm", alarm.label)
        assertEquals("Wake up and take lunch", alarm.notes)
    }

    @Test fun recentCallsKeepNumberLocallyAndDetectPromotionalSms() = runBlocking {
        val number = "+919876543210"
        val now = System.currentTimeMillis()
        dao.insertCall(CallEntity(number = number, contactName = null, date = now, durationSeconds = 18, callType = 1))
        dao.insertSms(SmsEntity(
            address = number, contactName = null,
            body = "Exclusive offer! Get cashback today. Reply STOP to unsubscribe.",
            receivedAt = now - 60_000L
        ))

        val result = ToolRegistry(dao).execute("recent_calls", JSONObject().put("limit", 10))
        val data = JSONObject(result.json).getJSONObject("data")
        val item = data.getJSONArray("items").getJSONObject(0)

        assertEquals("The local call lookup must retain the caller number for display.", number, item.getString("number"))
        assertEquals("Promotional / offer-related", item.getString("category"))
        assertTrue(item.getString("evidence").contains("local SMS history"))
    }

    @Test fun recentCallsDetectPossibleSalesAndRepeatedIvrPatterns() = runBlocking {
        val salesNumber = "+919876543211"
        val ivrNumber = "+919876543212"
        val now = System.currentTimeMillis()
        dao.insertCall(CallEntity(number = salesNumber, contactName = null, date = now, durationSeconds = 45, callType = 1))
        dao.insertSms(SmsEntity(
            address = salesNumber, contactName = null,
            body = "Our sales team can explain the insurance plan.",
            receivedAt = now - 60_000L
        ))
        repeat(3) { index ->
            dao.insertCall(CallEntity(
                number = ivrNumber, contactName = null,
                date = now - index * 60_000L,
                durationSeconds = if (index < 2) 12L else 0L,
                callType = if (index < 2) 1 else 3
            ))
        }

        val result = ToolRegistry(dao).execute("recent_calls", JSONObject().put("limit", 20))
        val items = JSONObject(result.json).getJSONObject("data").getJSONArray("items")
        val sales = (0 until items.length()).map { items.getJSONObject(it) }.first { it.getString("number") == salesNumber }
        val ivr = (0 until items.length()).map { items.getJSONObject(it) }.first { it.getString("number") == ivrNumber }

        assertEquals("Possible sales / telemarketing", sales.getString("category"))
        assertEquals("Possible automated / IVR", ivr.getString("category"))
    }

    private class MutableSmsSource : DeviceContentSource {
        var read: Int = 0

        override fun hasPermission(permission: String): Boolean =
            permission == android.Manifest.permission.READ_SMS

        override fun query(uri: Uri, projection: Array<String>, args: Bundle): Cursor? {
            if (uri != Telephony.Sms.CONTENT_URI) return null
            val values = projection.map { column ->
                when (column) {
                    Telephony.Sms.ADDRESS -> "+12025550147"
                    Telephony.Sms.BODY -> "Your appointment is confirmed"
                    Telephony.Sms.DATE -> 1000L
                    Telephony.Sms.TYPE -> 1
                    Telephony.Sms.READ -> read
                    else -> 1L
                }
            }.toTypedArray()
            return MatrixCursor(projection).apply { addRow(values) }
        }

        override fun lookupContact(number: String): String? = null
    }
}
