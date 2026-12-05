package com.pocketmind

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.PocketMindDatabase
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class PocketMindMigrationRobolectricTest {
    @Test fun versionThreeToFourAddsReportedSourceAppLogAndEventsView() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "pocketmind-migration-v4-test.db"
        context.deleteDatabase(name)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE notifications (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, packageName TEXT NOT NULL, appName TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, isRead INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE chat_messages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, createdAt INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE sms (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, address TEXT NOT NULL, contactName TEXT, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, messageType INTEGER NOT NULL)")
                    db.execSQL("INSERT INTO sms(address, contactName, body, receivedAt, messageType) VALUES('+15550000001', 'Sam', 'keep', 10, 1)")
                    db.execSQL("INSERT INTO sms(address, contactName, body, receivedAt, messageType) VALUES('+15550000001', 'Sam', 'keep', 10, 1)")
                    db.execSQL("CREATE TABLE calls (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, number TEXT NOT NULL, contactName TEXT, date INTEGER NOT NULL, durationSeconds INTEGER NOT NULL, callType INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE reminders (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, notes TEXT NOT NULL, triggerAt INTEGER NOT NULL, createdAt INTEGER NOT NULL, completed INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE alarms (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, label TEXT NOT NULL, triggerAt INTEGER NOT NULL, isTimer INTEGER NOT NULL, enabled INTEGER NOT NULL)")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        try {
            val db = helper.writableDatabase
            PocketMindDatabase.MIGRATION_3_4.migrate(db)
            val notificationColumns = db.query("PRAGMA table_info('notifications')").use { c ->
                buildSet { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name"))) }
            }
            val chatSourceDefault = db.query("PRAGMA table_info('chat_messages')").use { c ->
                var value: String? = null
                while (c.moveToNext()) if (c.getString(c.getColumnIndexOrThrow("name")) == "source") value = c.getString(c.getColumnIndexOrThrow("dflt_value"))
                value
            }
            val viewCount = db.query("SELECT COUNT(*) FROM sqlite_master WHERE type='view' AND name='events'").use { c -> c.moveToFirst(); c.getInt(0) }
            val smsReadState = db.query("SELECT body, isRead FROM sms").use { c ->
                c.moveToFirst()
                c.getString(0) == "keep" && c.getInt(1) == 0
            }
            assertTrue("SMS row preserved and defaults unread", smsReadState)
            assertTrue("reportedAt column exists", notificationColumns.contains("reportedAt"))
            assertTrue("source default matches Room entity", chatSourceDefault == "'provider'")
            assertTrue("events view is installed by migration", viewCount == 1)
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun versionTwoToThreeAddsCompoundLookupIndexesWithoutDroppingRows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "pocketmind-migration-test.db"
        context.deleteDatabase(name)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE sms (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, address TEXT NOT NULL, contactName TEXT, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, messageType INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE calls (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, number TEXT NOT NULL, contactName TEXT, date INTEGER NOT NULL, durationSeconds INTEGER NOT NULL, callType INTEGER NOT NULL)")
                    db.execSQL("INSERT INTO sms(address, contactName, body, receivedAt, messageType) VALUES('+15550000001', NULL, 'existing', 10, 1)")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        try {
            val db = helper.writableDatabase
            PocketMindDatabase.MIGRATION_2_3.migrate(db)
            val smsIndexes = db.query("PRAGMA index_list('sms')").use { cursor ->
                val index = cursor.getColumnIndex("name")
                buildSet { while (cursor.moveToNext()) if (index >= 0) add(cursor.getString(index)) }
            }
            val callIndexes = db.query("PRAGMA index_list('calls')").use { cursor ->
                val index = cursor.getColumnIndex("name")
                buildSet { while (cursor.moveToNext()) if (index >= 0) add(cursor.getString(index)) }
            }
            assertTrue("SMS compound lookup index exists: $smsIndexes", smsIndexes.contains("index_sms_address_receivedAt"))
            assertTrue("Call compound lookup index exists: $callIndexes", callIndexes.contains("index_calls_number_date"))
            val rows = db.query("SELECT COUNT(*) FROM sms").use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }
            assertTrue("Existing SMS row is preserved after migration; rows=$rows", rows == 1)
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }
}
