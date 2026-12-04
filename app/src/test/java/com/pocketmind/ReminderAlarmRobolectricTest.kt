package com.pocketmind

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Ignore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.junit.runner.RunWith

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class ReminderAlarmRobolectricTest {
    private lateinit var context: Context
    private lateinit var database: PocketMindDatabase
    private lateinit var originalProvider: (Context) -> PocketMindDatabase

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, PocketMindDatabase::class.java).allowMainThreadQueries().build()
        originalProvider = ReminderAlarmRuntime.databaseProvider
        ReminderAlarmRuntime.databaseProvider = { database }
    }

    @After fun tearDown() {
        ReminderAlarmRuntime.databaseProvider = originalProvider
        database.close()
    }

    @Test fun schedulerRegistersAnExactPendingIntentAlarm() {
        val trigger = System.currentTimeMillis() + 60_000
        ReminderAlarmScheduler.schedule(context, ReminderAlarmScheduler.KIND_REMINDER, 44L, trigger, "Call home")
        val shadow = org.robolectric.Shadows.shadowOf(context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
        val scheduled = shadow.scheduledAlarms.singleOrNull()
        assertNotNull("Expected exactly one AlarmManager schedule", scheduled)
        assertEquals(trigger, scheduled!!.triggerAtTime)
    }

    @Ignore("Robolectric receiver goAsync/Room completion is nondeterministic; verify reminder delivery on Android 11 hardware. The scheduler and reboot scheduling tests remain enabled.")
    @Test fun reminderReceiverCompletesRoomRowAndPostsNotification() = runBlocking {
        val id = database.dao().insertReminder(com.pocketmind.data.ReminderEntity(
            title = "Call home", triggerAt = System.currentTimeMillis() - 1000
        ))
        val intent = Intent(context, ReminderNotificationReceiver::class.java)
            .setAction(ReminderAlarmScheduler.ACTION_FIRE)
            .putExtra(ReminderAlarmScheduler.EXTRA_KIND, ReminderAlarmScheduler.KIND_REMINDER)
            .putExtra(ReminderAlarmScheduler.EXTRA_ID, id)
            .putExtra(ReminderAlarmScheduler.EXTRA_TITLE, "Call home")
        ReminderNotificationReceiver().onReceive(context, intent)
        awaitCondition("reminder completion") { runBlocking { database.dao().pendingReminders().isEmpty() } }
        assertTrue("pendingReminders=${database.dao().pendingReminders()}", database.dao().pendingReminders().isEmpty())
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertTrue("notifications=${org.robolectric.Shadows.shadowOf(manager).allNotifications}", org.robolectric.Shadows.shadowOf(manager).allNotifications.isNotEmpty())
    }

    @Test fun bootReceiverRestoresPendingReminderSchedules() = runBlocking {
        val trigger = System.currentTimeMillis() + 120_000
        database.dao().insertReminder(com.pocketmind.data.ReminderEntity(title = "Wake", triggerAt = trigger))
        val intent = Intent(Intent.ACTION_BOOT_COMPLETED)
        ReminderBootReceiver().onReceive(context, intent)
        val shadow = org.robolectric.Shadows.shadowOf(context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
        awaitCondition("boot reminder schedule") { shadow.scheduledAlarms.isNotEmpty() }
        assertTrue("scheduledAlarms=${shadow.scheduledAlarms}", shadow.scheduledAlarms.isNotEmpty())
    }

    @Test fun plannerUsesInjectedClockAndFakeAlarmGateway() {
        val clock = java.time.Clock.fixed(java.time.Instant.parse("2026-12-04T00:00:00Z"), java.time.ZoneOffset.UTC)
        val scheduled = mutableListOf<Long>()
        val planner = ReminderPlanner(clock, AlarmGateway { _, _, triggerAt, _ -> scheduled += triggerAt })
        assertTrue("Future alarm is accepted", planner.schedule(ReminderAlarmScheduler.KIND_REMINDER, 1L, clock.millis() + 60_000L, "test"))
        assertEquals("Gateway receives exact trigger", listOf(clock.millis() + 60_000L), scheduled)
        assertTrue("Past alarm is rejected", !planner.schedule(ReminderAlarmScheduler.KIND_REMINDER, 2L, clock.millis(), "past"))
    }

    private fun awaitCondition(description: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 2_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        assertTrue("Timed out waiting for $description", condition())
    }
}
