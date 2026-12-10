package com.pocketmind.catalog

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.MicroPythonSqlGateway
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun packagedCatalogHasNoFixedSqlAndMicroPythonReceivesOnlyTheEventsSchema() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val catalog = TaskCatalog.fromAssets(context)
        assertEquals(8, catalog.tasks.size)
        assertEquals(0, catalog.tasks.count { it.kind == "sql" })
        assertEquals(6, catalog.tasks.count { it.kind == "tool" })
        assertEquals(2, catalog.tasks.count { it.kind == "web" })

        database = PocketMindDatabase.inMemory(context)
        val request = MicroPythonSqlGateway(database!!).buildPlannerRequest("show calls")
        val schema = request.getJSONObject("schema")
        assertTrue(schema.has("events"))
        assertFalse("Python must not receive individual Room table schemas", schema.has("calls"))
        assertFalse(schema.has("sms"))
        val columns = schema.getJSONArray("events")
        val names = (0 until columns.length()).map { columns.getJSONObject(it).getString("name") }
        assertTrue(names.containsAll(listOf("event_type", "ts", "actor", "source")))
        assertFalse("Row identity is not exposed to Python", names.any {
            it == "id" || it == "event_id" || it == "ref_id" || it == "ref_table"
        })
    }
}
