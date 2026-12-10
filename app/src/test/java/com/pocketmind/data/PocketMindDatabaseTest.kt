package com.pocketmind.data

import com.pocketmind.catalog.CatalogRouter
import com.pocketmind.catalog.TaskMatcher
import com.pocketmind.catalog.TaskCatalog
import com.pocketmind.catalog.TaskSqlRunner
import com.pocketmind.catalog.SlotExtractor
import com.pocketmind.catalog.AnswerRenderer
import com.pocketmind.MicroPythonSqlGateway
import org.json.JSONArray
import org.json.JSONObject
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
        db = PocketMindDatabase.inMemory(ApplicationProvider.getApplicationContext<Context>())
        dao = db.dao()
    }

    @After fun tearDown() { db.close() }


        @Test fun dynamicSqlUsesSNoAndTimestampWithoutIdentityColumns() = runBlocking {
        dao.insertCall(CallEntity(number = "5550001", contactName = "Sam", date = 1_000, durationSeconds = 0, callType = 3))
        dao.insertCall(CallEntity(number = "5550002", contactName = "Lee", date = 2_000, durationSeconds = 0, callType = 3))
        dao.insertCall(CallEntity(number = "5550001", contactName = "Sam", date = 3_000, durationSeconds = 60, callType = 1))

        val gateway = MicroPythonSqlGateway(db)
        val result = gateway.execute(
            JSONObject()
                .put("sql", "SELECT ROW_NUMBER() OVER (ORDER BY ts ASC, event_type ASC, COALESCE(actor, '') ASC) AS sno, event_type, ts, actor FROM events WHERE event_type = ?1 ORDER BY sno DESC LIMIT 2")
                .put("args", JSONArray().put("call"))
                .put("count_sql", "SELECT COUNT(*) AS total FROM events WHERE event_type = ?1")
                .put("count_args", JSONArray().put("call"))
        )
        assertEquals(3L, result.getLong("total"))
        val rows = result.getJSONArray("rows")
        assertEquals(2, rows.length())
        assertEquals(3L, rows.getJSONObject(0).getLong("sno"))
        assertEquals(3_000L, rows.getJSONObject(0).getLong("ts"))
        assertEquals(2L, rows.getJSONObject(1).getLong("sno"))
    }

        @Test fun teachMeSelectionCanRouteBelowMatcherThreshold() = runBlocking {
        val catalog = TaskCatalog.fromJson(
            javaClass.getResourceAsStream("/task_catalog.json")!!.bufferedReader().use { it.readText() }
        )
        val router = CatalogRouter(catalog, TaskMatcher(catalog), SlotExtractor(dao), TaskSqlRunner(dao), AnswerRenderer())
        val selectedTool = router.route("a phrase with no catalog keywords", selectedTaskId = "calculator")
        assertEquals("calculator", selectedTool.match?.task?.id)

        val matcher = TaskMatcher(catalog).apply { setDisabledTasks(setOf("calculator")) }
        val disabledRouter = CatalogRouter(catalog, matcher, SlotExtractor(dao), TaskSqlRunner(dao), AnswerRenderer())
        val disabled = disabledRouter.route("a phrase with no catalog keywords", selectedTaskId = "calculator")
        assertTrue("Disabled tools cannot be forced through Teach me", disabled.unknown)
    }

        @Test fun plannerReceivesSavedActorsAndSourcesButOnlyTheEventsSchema() = runBlocking {
        dao.insertNotification(NotificationEntity(
            packageName = "com.alive", appName = "Alive", title = "Delivery",
            body = "Your parcel is arriving", receivedAt = 100
        ))
        dao.insertSms(SmsEntity(
            address = "+15550001", contactName = "Sam", body = "Hello",
            receivedAt = 200
        ))
        val request = MicroPythonSqlGateway(db).buildPlannerRequest("show calls")
        val schema = request.getJSONObject("schema")
        assertTrue(schema.has("events"))
        assertFalse(schema.has("calls"))
        assertFalse(schema.has("sms"))
        assertTrue(request.getJSONArray("actors").toString().contains("Sam"))
        assertTrue(request.getJSONArray("sources").toString().contains("Alive"))
    }

    
    @Test fun providerFallbackCanFinalizeTheCatalogDecisionAnswerSource() = runBlocking {
        dao.insertAppLog(AppLogEntity(
            timestamp = 1L, questionHash = "question-hash", redactedText = "question",
            route = "catalog_unknown", confidence = 0.1, reasons = "task=none; band=unknown",
            querySpecsJson = "{}", sqlText = "", argCount = 0, resultCount = 0,
            answerSource = "local", elapsedMs = 5, error = null
        ))
        dao.updateLatestAppLogAnswerSource("question-hash", "provider")
        assertEquals("provider", dao.recentAppLogs(1).single().answerSource)
    }

    @Test fun threeIncorrectCatalogVerdictsRetainButDisableTheLearnedExample() = runBlocking {
        val normalized = "show messages from sam yesterday"
        val id = dao.insertTaskExample(TaskExampleEntity(
            taskId = "dynamic_events", normalizedText = normalized, source = "user",
            createdAt = 1L, successCount = 0, failCount = 2
        ))
        dao.incrementTaskExampleFailure(id)
        val stored = dao.findTaskExample(normalized)
        assertEquals("The third incorrect verdict disables but does not delete the example", 3, stored?.failCount)
        assertTrue("Disabled example remains exportable", dao.allTaskExamples().any { it.id == id })
    }

        @Test fun pythonSqlGatewayRejectsIdentityColumnQueries() = runBlocking {
        val gateway = MicroPythonSqlGateway(db)
        val error = runCatching {
            gateway.execute(
                JSONObject()
                    .put("sql", "SELECT id, ts FROM events ORDER BY id DESC LIMIT 1")
                    .put("args", JSONArray())
                    .put("count_sql", "SELECT COUNT(*) AS total FROM events")
                    .put("count_args", JSONArray())
            )
        }.exceptionOrNull()
        assertTrue(error?.message?.contains("Row identity columns are unavailable") == true)
    }

    @Test fun pythonSqlGatewayDiscoversOnlyEventsSchemaAndExecutesBoundSql() = runBlocking {
        dao.insertCall(CallEntity(number = "5550001", contactName = "Alice", date = 1000, durationSeconds = 30, callType = 1))
        val gateway = MicroPythonSqlGateway(db)
        val request = gateway.buildPlannerRequest("show calls")
        val schema = request.getJSONObject("schema")
        assertTrue(schema.has("events"))
        assertFalse(schema.has("calls"))
        assertFalse(schema.has("sms"))
        val columns = schema.getJSONArray("events")
        val names = (0 until columns.length()).map { columns.getJSONObject(it).getString("name") }
        assertTrue(names.containsAll(listOf("event_type", "ts", "actor", "source")))
        assertFalse(names.any { it in setOf("id", "event_id", "ref_id", "ref_table") })
        assertTrue(request.getJSONArray("actors").length() > 0)

        val result = gateway.execute(
            JSONObject()
                .put("sql", "SELECT ROW_NUMBER() OVER (ORDER BY ts ASC) AS sno, event_type, actor FROM events WHERE event_type = ?1 ORDER BY sno DESC LIMIT 10")
                .put("args", JSONArray().put("call"))
                .put("count_sql", "SELECT COUNT(*) AS total FROM events WHERE event_type = ?1")
                .put("count_args", JSONArray().put("call"))
        )
        assertEquals(1L, result.getLong("total"))
        assertEquals("Alice", result.getJSONArray("rows").getJSONObject(0).getString("actor"))
        assertEquals(1L, result.getJSONArray("rows").getJSONObject(0).getLong("sno"))
    }

    @Test fun pythonLearnedSqlTemplatePersistsInRoom() = runBlocking {
        val gateway = MicroPythonSqlGateway(db)
        val plan = JSONObject().put(
            "learn_template",
            JSONObject()
                .put("task_id", "dynamic_events")
                .put("normalized_question", "show calls from <actor> <time>")
                .put("sql", "SELECT ROW_NUMBER() OVER (ORDER BY ts ASC) AS sno, ts, actor FROM events WHERE event_type = ?1 AND actor LIKE '%' || ?2 || '%' ORDER BY sno DESC LIMIT 10")
                .put("count_sql", "SELECT COUNT(*) AS total FROM events WHERE event_type = ?1 AND actor LIKE '%' || ?2 || '%'")
                .put("answer_template", "{total} calls from {actor}: {rows}")
                .put("slot_schema", "[]")
        )
        gateway.saveLearnedTemplate(plan)
        val stored = dao.pythonQueryTemplates().single()
        assertEquals("dynamic_events", stored.taskId)
        assertEquals("show calls from <actor> <time>", stored.normalizedQuestion)
        assertTrue(stored.sql.contains("FROM events"))
    }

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
        assertEquals("2", dao.recentCalcHistory().single().result)
        assertEquals("PocketMind", dao.findMemory("name")?.value)
        assertEquals("calculator", dao.recentToolLog().single().toolName)
    }

    @Test fun smsFtsTracksInsertUpdateDelete() = runBlocking {
        val id = dao.insertSms(SmsEntity(address = "Alice", contactName = null, body = "project aurora", receivedAt = 10))
        assertEquals(id, dao.searchSms("aurora").single().id)
        val row = dao.recentSms().single()
        dao.updateSms(row.copy(body = "project nebula"))
        assertTrue(dao.searchSms("aurora").isEmpty())
        assertEquals(id, dao.searchSms("nebula").single().id)
        dao.deleteSms(row.copy(body = "project nebula"))
        assertTrue(dao.searchSms("nebula").isEmpty())
    }

    @Test fun otherExternalContentIndexesTrackInsertUpdateDelete() = runBlocking {
        val notificationId = dao.insertNotification(NotificationEntity(packageName = "pkg", appName = "Mail", title = "Invoice", body = "payment received", receivedAt = 30))
        val callId = dao.insertCall(CallEntity(number = "555", contactName = "Alice", date = 20, durationSeconds = 5, callType = 1))
        val memoryId = dao.insertMemory(MemoryEntity(key = "project", value = "aurora plan"))
        assertEquals(notificationId, dao.searchNotifications("invoice").single().id)
        assertEquals(callId, dao.searchCalls("alice").single().id)
        assertEquals(memoryId, dao.searchMemory("aurora").single().id)

        val notification = dao.filterNotifications("Mail", 20, 40, true).single()
        dao.updateNotification(notification.copy(body = "payment settled"))
        assertTrue(dao.searchNotifications("received").isEmpty())
        assertTrue(dao.searchNotifications("settled").isNotEmpty())
        dao.deleteNotification(notification.copy(body = "payment settled"))
        assertTrue(dao.searchNotifications("invoice").isEmpty())

        val call = dao.filterCalls(1, "Alice", 10, 25).single()
        dao.updateCall(call.copy(contactName = "Bob"))
        assertTrue(dao.searchCalls("alice").isEmpty())
        dao.deleteCall(call.copy(contactName = "Bob"))
        assertTrue(dao.searchCalls("bob").isEmpty())

        val memory = dao.findMemory("project")!!
        dao.updateMemory(memory.copy(value = "nebula plan"))
        assertTrue(dao.searchMemory("aurora").isEmpty())
        dao.deleteMemory(memory.copy(value = "nebula plan"))
        assertTrue(dao.searchMemory("nebula").isEmpty())
    }

    @Test fun smsCallAndNotificationFiltersRespectAllParameters() = runBlocking {
        dao.insertSms(SmsEntity(address = "Alice", contactName = "Alice A", body = "alpha update", receivedAt = 100))
        dao.insertSms(SmsEntity(address = "Bob", contactName = "Bob B", body = "alpha update", receivedAt = 200))
        dao.insertSms(SmsEntity(address = "Alice", contactName = "Alice A", body = "other", receivedAt = 300))
        val sms = dao.filterSms("Alice", 90, 250, "alpha", null)
        assertEquals(1, sms.size)
        assertEquals("Alice", sms.single().address)

        dao.insertCall(CallEntity(number = "555", contactName = "Alice", date = 150, durationSeconds = 2, callType = 1))
        dao.insertCall(CallEntity(number = "556", contactName = "Bob", date = 160, durationSeconds = 2, callType = 2))
        assertEquals(1, dao.filterCalls(1, "Alice", 100, 155).size)

        dao.insertNotification(NotificationEntity(packageName = "mail", appName = "Mail", title = "one", body = "x", receivedAt = 100, isRead = false))
        dao.insertNotification(NotificationEntity(packageName = "chat", appName = "Chat", title = "two", body = "y", receivedAt = 200, isRead = true))
        assertEquals("one", dao.filterNotifications("Mail", 90, 150, true).single().title)
        assertEquals("two", dao.filterNotifications(null, null, null, false).single().title)
    }
}
