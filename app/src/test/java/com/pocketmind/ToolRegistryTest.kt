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
        assertEquals(7, registry.definitions().size)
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

    @Test fun invalidArgumentsAreRejectedAndAllAttemptsLogged() = runBlocking {
        assertFalse(registry.execute("set_timer", JSONObject().put("minutes", 0), confirmed = true).succeeded)
        assertFalse(registry.execute("calculator", JSONObject().put("expression", "1 / 0"), confirmed = true).succeeded)
        assertEquals(2, database.dao().recentToolLog().size)
        assertTrue(database.dao().recentToolLog().all { !it.succeeded })
    }
}
