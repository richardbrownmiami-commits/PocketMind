package com.pocketmind.catalog

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CatalogRuntimeValidationTest {
    private var database: PocketMindDatabase? = null

    @After
    fun closeDatabase() {
        database?.close()
    }

    @Test
    fun packagedCatalogLoadsAndAllSqlTemplatesExecuteAgainstRoomEventsView() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val catalog = TaskCatalog.fromAssets(context)
        assertEquals(32, catalog.tasks.size)
        assertEquals(24, catalog.tasks.count { it.kind == "sql" })

        database = PocketMindDatabase.inMemory(context)
        val errors = TaskSqlRunner(database!!.dao()).validateCatalog(catalog)

        assertTrue("On-device SQL template failures: $errors", errors.isEmpty())
        assertEquals(48, catalog.tasks.filter { it.kind == "sql" }.size * 2)
    }
}
