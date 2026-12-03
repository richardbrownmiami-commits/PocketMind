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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowNotificationManager
import org.junit.runner.RunWith
import java.time.Instant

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
        assertTrue(shadow.nextScheduledAlarm != null)
        assertEquals(trigger, shadow.nextScheduledAlarm.triggerAtTime)
    }

    @Test fun reminderReceiverCompletesRoomRowAndPostsNotification() = runBlocking {
        val id = database.dao().insertReminder(com.pocketmind.data.ReminderEntity(
            title = "Call home", triggerAt = System.currentTimeMillis() - 1000
        ))
        val intent = Intent(context, ReminderNotificationReceiver::class.java)
            .setAction(ReminderAlarmScheduler.ACTION_FIRE)
            .putExtra(ReminderAlarmScheduler.EXTRA_KIND, ReminderAlarmScheduler.KIND_REMINDER)
            .putExtra(ReminderAlarmScheduler.EXTRA_ID, id)
            .putExtra(ReminderAlarmScheduler.EXTRA_TITLE, "Call home")
        Robolectric.buildBroadcastReceiver(ReminderNotificationReceiver::class.java)
            .withIntent(intent).create().get().onReceive(context, intent)
        // Allow the receiver's IO coroutine to finish its Room write and notification post.
        Thread.sleep(150)
        assertTrue(database.dao().pendingReminders().isEmpty())
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertTrue(ShadowNotificationManager.getAllNotifications().isNotEmpty())
    }

    @Test fun bootReceiverRestoresPendingReminderSchedules() = runBlocking {
        val trigger = System.currentTimeMillis() + 120_000
        database.dao().insertReminder(com.pocketmind.data.ReminderEntity(title = "Wake", triggerAt = trigger))
        val intent = Intent(Intent.ACTION_BOOT_COMPLETED)
        Robolectric.buildBroadcastReceiver(ReminderBootReceiver::class.java)
            .withIntent(intent).create().get().onReceive(context, intent)
        Thread.sleep(150)
        val shadow = org.robolectric.Shadows.shadowOf(context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
        assertTrue(shadow.nextScheduledAlarm != null)
    }
}
