package com.pocketmind

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class InboxToolsTest {
    private lateinit var db: PocketMindDatabase
    private lateinit var registry: ToolRegistry
    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), PocketMindDatabase::class.java).allowMainThreadQueries().build()
        registry = ToolRegistry(db.dao())
    }
    @After fun tearDown() { db.close() }

    @Test fun exposesReadOnlyInboxAndLogTools() {
        listOf("recent_notifications", "recent_sms", "recent_calls", "inbox_summary", "recent_tool_log").forEach { name ->
            assertEquals(ToolPermission.LOCAL_READ, registry.permissionFor(name))
            assertFalse(registry.definitions().first { it.getString("name") == name }.getBoolean("requires_confirmation"))
        }
    }

    @Test fun inboxToolsBoundRowsAndRedactSensitiveCodes() = runBlocking {
        db.dao().insertNotification(NotificationEntity(packageName="mail", appName="Mail", title="OTP 123456", body="Your code is 123456", receivedAt=10))
        db.dao().insertSms(SmsEntity(address="5551234", contactName=null, body="Login code 654321", receivedAt=20))
        db.dao().insertCall(CallEntity(number="5550000", contactName="Alice", date=30, durationSeconds=45, callType=1))
        val note = JSONObject(registry.execute("recent_notifications", JSONObject().put("limit", 999)).json).getJSONObject("data").getJSONArray("items")
        assertEquals(1, note.length()); assertFalse(note.toString().contains("123456")); assertTrue(note.toString().contains("[REDACTED CODE]"))
        val sms = JSONObject(registry.execute("recent_sms", JSONObject().put("limit", 0)).json).getJSONObject("data").getJSONArray("items")
        assertEquals(1, sms.length()); assertFalse(sms.toString().contains("654321"))
        val calls = JSONObject(registry.execute("recent_calls", JSONObject().put("limit", 10)).json).getJSONObject("data").getJSONArray("items")
        assertEquals(1, calls.length()); assertTrue(calls.toString().contains("Alice"))
        val summary = JSONObject(registry.execute("inbox_summary", JSONObject()).json).getJSONObject("data")
        assertEquals(1, summary.getInt("notifications")); assertEquals(1, summary.getInt("sms")); assertEquals(1, summary.getInt("calls"))
    }

    @Test fun toolLogReadIsBoundedAndIncludesToolName() = runBlocking {
        registry.execute("recent_sms", JSONObject())
        val rows = JSONObject(registry.execute("recent_tool_log", JSONObject().put("limit", 500)).json).getJSONObject("data").getJSONArray("items")
        assertTrue(rows.length() in 1..20); assertTrue(rows.toString().contains("recent_sms"))
    }
}
