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
