package com.pocketmind

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class NotificationIngestorTest {
    @Test fun activeAndPostedNotificationsAreRedactedDeduplicatedAndBlankSkipped() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = PocketMindDatabase.inMemory(context)
        try {
            val dao = db.dao()
            repeat(2) {
                NotificationIngestor.ingest(dao, "com.example.app", "Example", "Security code 123456", "OTP 654321", 1234L)
            }
            NotificationIngestor.ingest(dao, "com.example.app", "Example", " ", "  ", 1235L)
            assertEquals("Same active/post notification pair is stored once", 1, dao.countNotifications())
            val stored = dao.recentNotifications(1).single()
            assertTrue("Title redaction is mandatory", stored.title.contains("[REDACTED CODE]"))
            assertTrue("Body redaction is mandatory", stored.body.contains("[REDACTED CODE]"))
        } finally { db.close() }
    }
}
