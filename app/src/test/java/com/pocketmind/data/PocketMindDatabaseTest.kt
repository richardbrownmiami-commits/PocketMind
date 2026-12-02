package com.pocketmind.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import android.content.Context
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
class PocketMindDatabaseTest {
    private lateinit var db: PocketMindDatabase
    private lateinit var dao: PocketMindDao

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            PocketMindDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = db.dao()
    }

    @After fun tearDown() { db.close() }

    @Test fun storesAndReadsEveryRequiredDomain() = runBlocking {
        dao.insertNotification(NotificationEntity(packageName = "mail", appName = "Mail", title = "Hello", body = "World", receivedAt = 1))
        dao.insertSms(SmsEntity(address = "123", contactName = "A", body = "Meeting", receivedAt = 2))
        dao.insertCall(CallEntity(number = "123", contactName = "A", date = 3, durationSeconds = 30, callType = 1))
        dao.insertReminder(ReminderEntity(title = "Call back", triggerAt = 4))
        dao.insertAlarm(AlarmEntity(label = "Wake", triggerAt = 5))
        dao.insertCalc(CalcHistoryEntity(expression = "1+1", result = "2"))
        dao.insertMemory(MemoryEntity(key = "name", value = "PocketMind"))
        dao.insertToolLog(ToolLogEntity(toolName = "calculator", arguments = "{}", resultSummary = "2", succeeded = true))

        assertEquals(1, dao.recentNotifications().size)
        assertEquals("Meeting", dao.recentSms().single().body)
        assertEquals(1, dao.recentCalls().size)
        assertEquals("Call back", dao.pendingReminders().single().title)
        assertEquals("Wake", dao.enabledAlarms().single().label)
        assertEquals("2", dao.findMemory("name")?.value)
        assertEquals("calculator", dao.recentToolLog().single().toolName)
    }

    @Test fun ftsIndexesReturnMatchingRows() = runBlocking {
        dao.indexSms(SmsFtsEntity(rowid = 1, address = "Alice", body = "project aurora"))
        val result = dao.searchSms("aurora").single()
        assertEquals(1, result.rowid)
        assertEquals("project aurora", result.body)
    }
}
