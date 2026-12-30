package com.pocketmind

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.AttentionTaskEntity
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class AttentionTaskDaoTest {
    private lateinit var database: PocketMindDatabase

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = PocketMindDatabase.inMemory(context)
    }

    @After fun tearDown() {
        database.close()
    }

    @Test fun taskIsVisibleAndCheckboxCompletionPersists() = runBlocking {
        val dao = database.dao()
        val id = dao.insertAttentionTask(AttentionTaskEntity(title = "Need to read a book"))
        assertTrue(id > 0L)

        val pending = dao.observeAttentionTasks().first()
        assertEquals(1, pending.size)
        assertFalse(pending.single().completed)

        dao.setAttentionTaskCompleted(id, true, 1234L)
        val completed = dao.observeAttentionTasks().first()
        assertTrue(completed.single().completed)
        assertEquals(1234L, completed.single().completedAt)

        dao.setAttentionTaskCompleted(id, false, null)
        val reopened = dao.observeAttentionTasks().first()
        assertFalse(reopened.single().completed)
        assertEquals(null, reopened.single().completedAt)
    }
}
