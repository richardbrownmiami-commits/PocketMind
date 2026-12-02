package com.pocketmind

import android.app.Application
import android.app.Notification
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.UserHandle
import android.provider.CallLog
import android.provider.Telephony
import android.Manifest
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class M9DeviceCaptureRobolectricTest {
    private class RowProvider(private val values: Map<String, Any?>) : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val columns = projection ?: values.keys.toTypedArray()
            return MatrixCursor(columns).apply { addRow(columns.map { values[it] }.toTypedArray()) }
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    @Test fun shadowSmsAndCallLogProvidersImportRowsOnlyWithRuntimePermissions() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(context as Application).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.READ_CALL_LOG)
        ShadowContentResolver.registerProviderInternal("sms", RowProvider(mapOf(
            Telephony.Sms.ADDRESS to "+15551230000",
            Telephony.Sms.BODY to "Hello from SMS provider",
            Telephony.Sms.DATE to 1_801_000_000_000L
        )))
        ShadowContentResolver.registerProviderInternal("call_log", RowProvider(mapOf(
            CallLog.Calls.NUMBER to "+15557650000",
            CallLog.Calls.CACHED_NAME to "Casey",
            CallLog.Calls.DATE to 1_801_000_000_100L,
            CallLog.Calls.DURATION to 0L,
            CallLog.Calls.TYPE to CallLog.Calls.MISSED_TYPE
        )))
        val database = PocketMindDatabase.inMemory(context)
        try {
            val dao = database.dao()
            assertEquals(1, DeviceDataImporter.importRecentSms(context, dao))
            assertEquals(1, DeviceDataImporter.importRecentCalls(context, dao))
            assertEquals("Hello from SMS provider", dao.recentSms(1).single().body)
            assertEquals("Casey", dao.recentCalls(1).single().contactName)
            shadowOf(context as Application).denyPermissions(Manifest.permission.READ_SMS)
            assertTrue(runCatching { DeviceDataImporter.importRecentSms(context, dao) }.isFailure)
        } finally { database.close() }
    }

    @Test fun postedNotificationIsCapturedIntoRoom() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = PocketMindDatabase.get(context)
        database.clearAllTables()
        val controller = Robolectric.buildService(PocketMindNotificationListener::class.java).create()
        val service = controller.get()
        try {
            val notification = Notification.Builder(context)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Calendar reminder")
                .setContentText("Dentist at 3 PM")
                .build()
            val sbn = android.service.notification.StatusBarNotification(
                "com.external.calendar", "com.external.calendar", 7, null, 10001, 0,
                0, notification, UserHandle.getUserHandleForUid(10001), null, System.currentTimeMillis()
            )
            service.onNotificationPosted(sbn)
            repeat(40) {
                if (database.dao().countNotifications() == 0) delay(50)
            }
            assertEquals(1, database.dao().countNotifications())
            val row = database.dao().recentNotifications(1).single()
            assertEquals("Calendar reminder", row.title)
            assertEquals("Dentist at 3 PM", row.body)
        } finally {
            controller.destroy()
            database.clearAllTables()
        }
    }
}
