package com.pocketmind

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.PocketMindDatabase
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class PocketMindMigrationRobolectricTest {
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

    @Test fun versionThreeToFourAddsSmsReadStateAndPreservesRows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "pocketmind-migration-v4-test.db"
        context.deleteDatabase(name)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE sms (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, address TEXT NOT NULL, contactName TEXT, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, messageType INTEGER NOT NULL)")
                    db.execSQL("INSERT INTO sms(address, contactName, body, receivedAt, messageType) VALUES('+15550000001', 'Sam', 'keep', 10, 1)")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        try {
            val db = helper.writableDatabase
            PocketMindDatabase.MIGRATION_3_4.migrate(db)
            val preserved = db.query("SELECT body, isRead FROM sms").use { cursor ->
                cursor.moveToFirst()
                cursor.getString(0) == "keep" && cursor.getInt(1) == 0
            }
            assertTrue("Existing SMS row preserved and defaults unread", preserved)
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun versionThreeToFiveRunsBothMigrationsInOrderWithoutLosingRows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "pocketmind-migration-v3-v5-test.db"
        context.deleteDatabase(name)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE chat_messages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, createdAt INTEGER NOT NULL)")
                    db.execSQL("INSERT INTO chat_messages(role, content, createdAt) VALUES('assistant', 'preserve this message', 1)")
                    db.execSQL("CREATE TABLE notifications (id INTEGER PRIMARY KEY, packageName TEXT NOT NULL, appName TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, isRead INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE sms (id INTEGER PRIMARY KEY, address TEXT NOT NULL, contactName TEXT, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, messageType INTEGER NOT NULL)")
                    db.execSQL("INSERT INTO sms(id, address, contactName, body, receivedAt, messageType) VALUES(1, '+15550000001', 'Sam', 'legacy message', 10, 1)")
                    db.execSQL("CREATE TABLE calls (id INTEGER PRIMARY KEY, number TEXT NOT NULL, contactName TEXT, date INTEGER NOT NULL, durationSeconds INTEGER NOT NULL, callType INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE reminders (id INTEGER PRIMARY KEY, title TEXT NOT NULL, notes TEXT NOT NULL, triggerAt INTEGER NOT NULL, createdAt INTEGER NOT NULL, completed INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE alarms (id INTEGER PRIMARY KEY, label TEXT NOT NULL, triggerAt INTEGER NOT NULL, isTimer INTEGER NOT NULL, enabled INTEGER NOT NULL)")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        try {
            val db = helper.writableDatabase
            PocketMindDatabase.MIGRATION_3_4.migrate(db)
            PocketMindDatabase.MIGRATION_4_5.migrate(db)
            val migrated = db.query("SELECT body, isRead FROM sms WHERE id=1").use { cursor ->
                cursor.moveToFirst()
                cursor.getString(0) == "legacy message" && cursor.getInt(1) == 0
            }
            val source = db.query("SELECT source FROM chat_messages WHERE content='preserve this message'").use { cursor ->
                cursor.moveToFirst()
                cursor.getString(0)
            }
            val viewRow = db.query("SELECT event_type, actor, status FROM events WHERE event_type='sms'").use { cursor ->
                cursor.moveToFirst()
                cursor.getString(0) == "sms" && cursor.getString(1) == "Sam" && cursor.getString(2) == "unread"
            }
            assertTrue("SMS data survives the 3->4->5 migration chain", migrated)
            assertEquals("provider", source)
            assertTrue("events view exposes migrated SMS row", viewRow)
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun versionFourToFiveAddsCatalogTablesSourceAndEventsView() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "pocketmind-migration-v5-test.db"
        context.deleteDatabase(name)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE chat_messages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, createdAt INTEGER NOT NULL)")
                    db.execSQL("INSERT INTO chat_messages(role, content, createdAt) VALUES('assistant', 'old row', 1)")
                    db.execSQL("CREATE TABLE notifications (id INTEGER PRIMARY KEY, packageName TEXT NOT NULL, appName TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, isRead INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE sms (id INTEGER PRIMARY KEY, address TEXT NOT NULL, contactName TEXT, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, messageType INTEGER NOT NULL, isRead INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE calls (id INTEGER PRIMARY KEY, number TEXT NOT NULL, contactName TEXT, date INTEGER NOT NULL, durationSeconds INTEGER NOT NULL, callType INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE reminders (id INTEGER PRIMARY KEY, title TEXT NOT NULL, notes TEXT NOT NULL, triggerAt INTEGER NOT NULL, createdAt INTEGER NOT NULL, completed INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE alarms (id INTEGER PRIMARY KEY, label TEXT NOT NULL, triggerAt INTEGER NOT NULL, isTimer INTEGER NOT NULL, enabled INTEGER NOT NULL)")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        try {
            val db = helper.writableDatabase
            PocketMindDatabase.MIGRATION_4_5.migrate(db)
            val source = db.query("SELECT source FROM chat_messages WHERE content = 'old row'").use { cursor ->
                cursor.moveToFirst()
                cursor.getString(0)
            }
            assertEquals("provider", source)
            val tables = db.query("SELECT name FROM sqlite_master WHERE type='table'").use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            assertTrue("app_log created", tables.contains("app_log"))
            assertTrue("task_examples created", tables.contains("task_examples"))
            val viewExists = db.query("SELECT name FROM sqlite_master WHERE type='view' AND name='events'").use { cursor -> cursor.moveToFirst() }
            assertTrue("events view created", viewExists)
            db.execSQL("INSERT INTO sms(id, address, contactName, body, receivedAt, messageType, isRead) VALUES(1, '+15550000001', 'Sam', 'hello', 100, 1, 0)")
            db.execSQL("INSERT INTO calls(id, number, contactName, date, durationSeconds, callType) VALUES(1, '+15550000002', 'Lee', 200, 0, 3)")
            db.execSQL("INSERT INTO app_log(id, timestamp, questionHash, redactedText, route, confidence, reasons, querySpecsJson, sqlText, argCount, resultCount, answerSource, elapsedMs, error) VALUES(1, 300, 'hash', 'question', 'catalog', 0.9, '', '{}', 'SELECT 1', 0, 1, 'local', 12, NULL)")
            val smsSemantics = db.query("SELECT status, direction FROM events WHERE event_type='sms' AND ref_id=1").use { cursor ->
                cursor.moveToFirst()
                cursor.getString(0) == "unread" && cursor.getString(1) == "incoming"
            }
            val callSemantics = db.query("SELECT status, direction FROM events WHERE event_type='call' AND ref_id=1").use { cursor ->
                cursor.moveToFirst()
                cursor.getString(0) == "missed" && cursor.getString(1) == "incoming"
            }
            val logSemantics = db.query("SELECT title, status, duration_s FROM events WHERE event_type='app_log' AND ref_id=1").use { cursor ->
                cursor.moveToFirst()
                cursor.getString(0) == "question" && cursor.getString(1) == "catalog" && cursor.getLong(2) == 12L
            }
            assertTrue("SMS view exposes incoming and unread filters", smsSemantics)
            assertTrue("Call view exposes missed status", callSemantics)
            assertTrue("App log view exposes catalog audit fields", logSemantics)
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun versionFiveToSixRegistersRoomEventsViewAndPreservesRows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "pocketmind-migration-v6-test.db"
        context.deleteDatabase(name)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE notifications (id INTEGER PRIMARY KEY, packageName TEXT NOT NULL, appName TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, isRead INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE sms (id INTEGER PRIMARY KEY, address TEXT NOT NULL, contactName TEXT, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, messageType INTEGER NOT NULL, isRead INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE calls (id INTEGER PRIMARY KEY, number TEXT NOT NULL, contactName TEXT, date INTEGER NOT NULL, durationSeconds INTEGER NOT NULL, callType INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE reminders (id INTEGER PRIMARY KEY, title TEXT NOT NULL, notes TEXT NOT NULL, triggerAt INTEGER NOT NULL, createdAt INTEGER NOT NULL, completed INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE alarms (id INTEGER PRIMARY KEY, label TEXT NOT NULL, triggerAt INTEGER NOT NULL, isTimer INTEGER NOT NULL, enabled INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE app_log (id INTEGER PRIMARY KEY, timestamp INTEGER NOT NULL, questionHash TEXT NOT NULL, redactedText TEXT NOT NULL, route TEXT NOT NULL, confidence REAL NOT NULL, reasons TEXT NOT NULL, querySpecsJson TEXT NOT NULL, sqlText TEXT NOT NULL, argCount INTEGER NOT NULL, resultCount INTEGER NOT NULL, answerSource TEXT NOT NULL, elapsedMs INTEGER NOT NULL, error TEXT)")
                    db.execSQL("INSERT INTO sms(id, address, contactName, body, receivedAt, messageType, isRead) VALUES(1, '+15550000001', 'Sam', 'preserved', 100, 1, 0)")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        try {
            val db = helper.writableDatabase
            PocketMindDatabase.MIGRATION_5_6.migrate(db)
            val preserved = db.query("SELECT actor, body FROM events WHERE event_type='sms' AND ref_id=1").use { cursor ->
                cursor.moveToFirst() && cursor.getString(0) == "Sam" && cursor.getString(1) == "preserved"
            }
            assertTrue("v5 to v6 registers the Room events view without losing rows", preserved)
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun versionSevenToEightRemovesIdentityFromEventsViewAndPreservesRows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "pocketmind-migration-v8-test.db"
        context.deleteDatabase(name)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE notifications (id INTEGER PRIMARY KEY, packageName TEXT NOT NULL, appName TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, isRead INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE sms (id INTEGER PRIMARY KEY, address TEXT NOT NULL, contactName TEXT, body TEXT NOT NULL, receivedAt INTEGER NOT NULL, messageType INTEGER NOT NULL, isRead INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE calls (id INTEGER PRIMARY KEY, number TEXT NOT NULL, contactName TEXT, date INTEGER NOT NULL, durationSeconds INTEGER NOT NULL, callType INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE reminders (id INTEGER PRIMARY KEY, title TEXT NOT NULL, notes TEXT NOT NULL, triggerAt INTEGER NOT NULL, createdAt INTEGER NOT NULL, completed INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE alarms (id INTEGER PRIMARY KEY, label TEXT NOT NULL, triggerAt INTEGER NOT NULL, isTimer INTEGER NOT NULL, enabled INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE app_log (id INTEGER PRIMARY KEY, timestamp INTEGER NOT NULL, redactedText TEXT NOT NULL, error TEXT, route TEXT NOT NULL, elapsedMs INTEGER NOT NULL)")
                    db.execSQL("INSERT INTO sms(id, address, contactName, body, receivedAt, messageType, isRead) VALUES(42, '+15550000001', 'Sam', 'preserve me', 100, 1, 0)")
                    db.execSQL("CREATE VIEW events AS SELECT id AS event_id, 'sms' AS event_type, receivedAt AS ts, NULL AS source, contactName AS actor, NULL AS title, body, 'unread' AS status, 'incoming' AS direction, NULL AS duration_s, 'sms' AS ref_table, id AS ref_id FROM sms")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        try {
            val db = helper.writableDatabase
            PocketMindDatabase.MIGRATION_7_8.migrate(db)
            val columns = db.query("PRAGMA table_info('events')").use { cursor ->
                val index = cursor.getColumnIndex("name")
                buildList { while (cursor.moveToNext()) if (index >= 0) add(cursor.getString(index)) }
            }
            assertEquals(
                listOf("event_type", "ts", "source", "actor", "title", "body", "status", "direction", "duration_s"),
                columns
            )
            val preserved = db.query("SELECT event_type, actor, body FROM events WHERE event_type='sms'").use { cursor ->
                cursor.moveToFirst() && cursor.getString(0) == "sms" &&
                    cursor.getString(1) == "Sam" && cursor.getString(2) == "preserve me"
            }
            assertTrue("v7 to v8 preserves event data without exposing row identity", preserved)
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun freshDatabaseCreatesEventsView() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = PocketMindDatabase.inMemory(context)
        try {
            val sqlDb = database.openHelper.writableDatabase
            val exists = sqlDb.query(
                "SELECT name FROM sqlite_master WHERE type='view' AND name='events'"
            ).use { cursor -> cursor.moveToFirst() }
            val columns = sqlDb.query("PRAGMA table_info('events')").use { cursor ->
                val index = cursor.getColumnIndex("name")
                buildList { while (cursor.moveToNext()) if (index >= 0) add(cursor.getString(index)) }
            }
            assertTrue("fresh install events view exists", exists)
            assertTrue(columns.containsAll(listOf("event_type", "ts", "actor", "source")))
            assertTrue(columns.none { it == "id" || it == "event_id" || it == "ref_id" || it == "ref_table" })
        } finally {
            database.close()
        }
    }

}
