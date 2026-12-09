package com.pocketmind

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class DataSyncRobolectricTest {
    private class FakeSource(
        var allowed: Boolean = true,
        var nullSms: Boolean = false,
        var nullCalls: Boolean = false,
        var missingSmsBody: Boolean = false
    ) : DeviceContentSource {
        var contactLookups = 0
        var queries = 0
        var smsLimit = 0
        var callsLimit = 0
        override fun hasPermission(permission: String) = allowed
        override fun lookupContact(number: String): String? { contactLookups++; return "Contact $number" }
        override fun query(uri: Uri, projection: Array<String>, args: Bundle): Cursor? {
            queries++
            if (uri == Telephony.Sms.CONTENT_URI) {
                smsLimit = args.getInt(android.content.ContentResolver.QUERY_ARG_LIMIT)
                if (nullSms) return null
                val cols = if (missingSmsBody) arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.DATE) else projection
                return MatrixCursor(cols).apply {
                    if (missingSmsBody) addRow(arrayOf("+15550000001", 1_801_000_000_000L))
                    else addRow(arrayOf(1L, "+15550000001", "Hello from provider", 1_801_000_000_000L, 1, 1))
                }
            }
            if (uri == CallLog.Calls.CONTENT_URI) {
                callsLimit = args.getInt(android.content.ContentResolver.QUERY_ARG_LIMIT)
                if (nullCalls) return null
                return MatrixCursor(projection).apply {
                    addRow(arrayOf("+15550000002", null, 1_801_000_000_100L, 12L, CallLog.Calls.INCOMING_TYPE))
                }
            }
            return null
        }
    }

    @Test fun syncImportsDeduplicatesAndResolvesContacts() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = PocketMindDatabase.inMemory(context)
        try {
            val source = FakeSource()
            val prefs = context.getSharedPreferences("datasync-test", Context.MODE_PRIVATE)
            prefs.edit().clear().commit()
            val sync = DataSync(context, db.dao(), Clock.fixed(Instant.parse("2027-01-01T00:00:00Z"), ZoneOffset.UTC), prefs, source)
            val first = sync.sync("test", force = true)
            assertEquals("SMS imported", 1, first.smsImported)
            assertEquals("Calls imported", 1, first.callsImported)
            assertEquals("Contact name stored", "Contact +15550000001", db.dao().recentSms(1).single().contactName)
            assertEquals("Call contact resolved", "Contact +15550000002", db.dao().recentCalls(1).single().contactName)
            val second = sync.sync("test-again", force = true)
            assertEquals("SMS duplicate suppressed", 0, second.smsImported)
            assertEquals("Call duplicate suppressed", 0, second.callsImported)
            assertEquals("Each unique phone is looked up once; existing named rows are reused", 2, source.contactLookups)
            assertEquals("Saved result round-trips", second.smsTotal, sync.lastResult()!!.smsTotal)
        } finally { db.close() }
    }

    @Test fun requestedSyncLimitIsAppliedToBothProviders() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = PocketMindDatabase.inMemory(context)
        try {
            val source = FakeSource()
            val result = DataSync(
                context, db.dao(),
                preferences = context.getSharedPreferences("datasync-limit", Context.MODE_PRIVATE),
                source = source
            ).sync("bounded", force = true, limit = 7)
            assertEquals(7, source.smsLimit)
            assertEquals(7, source.callsLimit)
            assertEquals(1, result.smsImported)
            assertEquals(1, result.callsImported)
            syncSecondLimit(source, context, db.dao())
            assertEquals("A changed requested limit must not reuse the previous throttled result", 3, source.smsLimit)
            assertEquals(3, source.callsLimit)
        } finally { db.close() }
    }

    private suspend fun syncSecondLimit(source: FakeSource, context: Context, dao: com.pocketmind.data.PocketMindDao) {
        DataSync( context, dao, preferences = context.getSharedPreferences("datasync-limit", Context.MODE_PRIVATE), source = source)
            .sync("changed-limit", limit = 3)
    }

    @Test fun permissionDeniedAndNullCursorBecomeReadableErrors() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = PocketMindDatabase.inMemory(context)
        try {
            val denied = DataSync(context, db.dao(), preferences = context.getSharedPreferences("datasync-denied", 0), source = FakeSource(allowed = false))
                .sync("denied", force = true)
            assertTrue("Missing SMS permission is reported", denied.errors.any { it == "SMS: permission READ_SMS not granted" })
            assertTrue("Missing call permission is reported", denied.errors.any { it == "Calls: permission READ_CALL_LOG not granted" })
            val nulls = DataSync(context, db.dao(), preferences = context.getSharedPreferences("datasync-null", 0), source = FakeSource(nullSms = true, nullCalls = true))
                .sync("null", force = true)
            assertTrue("Null SMS cursor is reported", nulls.errors.contains("SMS: provider returned no cursor"))
            assertTrue("Null calls cursor is reported", nulls.errors.contains("Calls: provider returned no cursor"))
        } finally { db.close() }
    }

    @Test fun permissionCheckCancellationPropagates() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = PocketMindDatabase.inMemory(context)
        try {
            val cancelled = object : DeviceContentSource {
                override fun hasPermission(permission: String): Boolean =
                    throw kotlinx.coroutines.CancellationException("permission check cancelled")
                override fun lookupContact(number: String): String? = null
                override fun query(uri: Uri, projection: Array<String>, args: Bundle): Cursor? = null
            }
            try {
                DataSync(context, db.dao(), preferences = context.getSharedPreferences("datasync-cancel", 0),
                    source = cancelled).sync("cancel", force = true)
                fail("Permission-check cancellation must propagate")
            } catch (expected: kotlinx.coroutines.CancellationException) {
                assertEquals("permission check cancelled", expected.message)
            }
        } finally { db.close() }
    }

    @Test fun syncBackfillsPreviouslyStoredRowsWithMissingContactNames() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = PocketMindDatabase.inMemory(context)
        try {
            val dao = db.dao()
            dao.insertSms(com.pocketmind.data.SmsEntity(address = "+15550000001", contactName = null,
                body = "Hello from provider", receivedAt = 1_801_000_000_000L))
            dao.insertCall(com.pocketmind.data.CallEntity(number = "+15550000002", contactName = null,
                date = 1_801_000_000_100L, durationSeconds = 12L, callType = CallLog.Calls.INCOMING_TYPE))
            DataSync(context, dao, preferences = context.getSharedPreferences("datasync-backfill", 0),
                source = FakeSource()).sync("backfill", force = true)
            assertEquals("Existing SMS gets contact name", "Contact +15550000001", dao.recentSms(1).single().contactName)
            assertEquals("Existing call gets contact name", "Contact +15550000002", dao.recentCalls(1).single().contactName)
        } finally { db.close() }
    }

    @Test fun syncThrottlesRepeatedRunsAndNeverThrowsForProviderSecurityErrors() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = PocketMindDatabase.inMemory(context)
        try {
            val source = FakeSource()
            val prefs = context.getSharedPreferences("datasync-throttle", Context.MODE_PRIVATE)
            prefs.edit().clear().commit()
            val clock = Clock.fixed(Instant.parse("2027-01-01T00:00:00Z"), ZoneOffset.UTC)
            val sync = DataSync(context, db.dao(), clock, prefs, source)
            sync.sync("first", force = true)
            val firstQueryCount = source.queries
            sync.sync("throttled")
            assertEquals("A second sync within sixty seconds is throttled", firstQueryCount, source.queries)

            val throwing = object : DeviceContentSource {
                override fun hasPermission(permission: String) = true
                override fun lookupContact(number: String): String? = null
                override fun query(uri: Uri, projection: Array<String>, args: Bundle): Cursor? {
                    if (uri == Telephony.Sms.CONTENT_URI) throw SecurityException("revoked")
                    throw IllegalArgumentException("provider args")
                }
            }
            val safe = DataSync(context, db.dao(), clock, context.getSharedPreferences("datasync-throwing", 0), throwing)
                .sync("throwing", force = true)
            assertTrue("SecurityException becomes a readable permission error", safe.errors.contains("SMS: permission READ_SMS not granted"))
            assertTrue("IllegalArgumentException becomes a readable provider error", safe.errors.contains("Calls: provider rejected query"))
        } finally { db.close() }
    }

    @Test fun missingProviderColumnsAreSkippedWithoutThrowing() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = PocketMindDatabase.inMemory(context)
        try {
            val result = DataSync(context, db.dao(), preferences = context.getSharedPreferences("datasync-columns", 0),
                source = FakeSource(missingSmsBody = true)).sync("missing-column", force = true)
            assertTrue("Missing SMS required column is reported", result.errors.contains("SMS: provider missing required columns"))
            assertEquals("No invalid SMS row inserted", 0, db.dao().countSms())
            assertEquals("Call row still imported", 1, db.dao().countCalls())
        } finally { db.close() }
    }
}
