package com.pocketmind.data

import com.pocketmind.catalog.CatalogSlots
import com.pocketmind.catalog.CatalogRouter
import com.pocketmind.catalog.TaskMatcher
import com.pocketmind.catalog.TaskCatalog
import com.pocketmind.catalog.TaskSqlRunner
import com.pocketmind.catalog.SlotExtractor
import com.pocketmind.catalog.AnswerRenderer
import com.pocketmind.catalog.CatalogQueryResult
import com.pocketmind.MicroPythonSqlGateway
import org.json.JSONArray
import org.json.JSONObject
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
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


    @Test fun everySqlCatalogTaskExecutesAgainstTheRoomEventsView() = runBlocking {
        dao.insertCall(CallEntity(number = "5550001", contactName = "Sam", date = 1_000, durationSeconds = 0, callType = 3))
        dao.insertCall(CallEntity(number = "5550002", contactName = "Lee", date = 2_000, durationSeconds = 0, callType = 3))
        dao.insertCall(CallEntity(number = "5550001", contactName = "Sam", date = 3_000, durationSeconds = 60, callType = 1))
        dao.insertSms(SmsEntity(address = "5550001", contactName = "Sam", body = "hello", receivedAt = 1_100, messageType = 1))
        dao.insertSms(SmsEntity(address = "5550002", contactName = "Lee", body = "OTP code", receivedAt = 2_100, messageType = 1))
        dao.insertSms(SmsEntity(address = "5550001", contactName = "Sam", body = "delivery", receivedAt = 3_100, messageType = 1, isRead = true))
        dao.insertNotification(NotificationEntity(packageName = "alive", appName = "Alive", title = "Payment", body = "paid", receivedAt = 1_200))
        dao.insertNotification(NotificationEntity(packageName = "whatsapp", appName = "WhatsApp", title = "Message", body = "hello", receivedAt = 2_200, isRead = true))
        dao.insertNotification(NotificationEntity(packageName = "alive", appName = "Alive", title = "Delivery", body = "arriving", receivedAt = 3_200))
        dao.insertNotification(NotificationEntity(packageName = "gmail", appName = "Gmail", title = "Invoice", body = "ready", receivedAt = 3_900, isRead = true))
        dao.insertReminder(ReminderEntity(title = "Dentist", notes = "Checkup", triggerAt = 4_000))
        dao.insertAlarm(AlarmEntity(label = "Wake", triggerAt = 5_000))
        dao.insertAlarm(AlarmEntity(label = "Tea", triggerAt = 6_000, isTimer = true))
        dao.insertAppLog(AppLogEntity(
            timestamp = 7_000, questionHash = "hash", redactedText = "last question", route = "catalog",
            confidence = 0.9, reasons = "task=app_log_recent;", querySpecsJson = "{}", sqlText = "SELECT 1",
            argCount = 0, resultCount = 1, answerSource = "local", elapsedMs = 12, error = null
        ))

        val json = javaClass.getResourceAsStream("/task_catalog.json")!!.bufferedReader().use { it.readText() }
        val catalog = TaskCatalog.fromJson(json)
        val runner = TaskSqlRunner(dao)
        val slots = CatalogSlots(since = 0L, until = 10_000L)
        val failures = mutableListOf<String>()
        catalog.tasks.filter { it.kind == "sql" }.forEach { task ->
            runCatching { runner.run(task, slots) }
                .onFailure { failures += "${task.id}: ${it.message}" }
        }
        assertTrue("SQL catalog failures: $failures", failures.isEmpty())
        assertEquals(3L, runner.run(catalog.task("calls_count")!!, slots).total)
        assertEquals(2L, runner.run(catalog.task("calls_missed_count")!!, slots).total)
        assertEquals(3L, runner.run(catalog.task("sms_count")!!, slots).total)
        assertEquals(4L, runner.run(catalog.task("notif_count")!!, slots).total)
    }

    @Test fun teachMeSelectionCanRouteBelowMatcherThreshold() = runBlocking {
        val catalog = TaskCatalog.fromJson(
            javaClass.getResourceAsStream("/task_catalog.json")!!.bufferedReader().use { it.readText() }
        )
        val router = CatalogRouter(catalog, TaskMatcher(catalog), SlotExtractor(dao), TaskSqlRunner(dao), AnswerRenderer())
        val selectedSql = router.route("a phrase with no catalog keywords", selectedTaskId = "calls_count")
        assertTrue("Explicitly selected SQL task must execute despite a low matcher score", selectedSql.handled)
        assertEquals("calls_count", selectedSql.match?.task?.id)

        val selectedTool = router.route("a phrase with no catalog keywords", selectedTaskId = "calculator")
        assertEquals("calculator", selectedTool.match?.task?.id)

        val matcher = TaskMatcher(catalog).apply { setDisabledTasks(setOf("calls_count")) }
        val disabledRouter = CatalogRouter(catalog, matcher, SlotExtractor(dao), TaskSqlRunner(dao), AnswerRenderer())
        val disabled = disabledRouter.route("a phrase with no catalog keywords", selectedTaskId = "calls_count")
        assertTrue("Disabled tasks cannot be forced through Teach me", disabled.unknown)
    }

    @Test fun slotExtractorStopsActorAndAppNamesBeforeRelativeTimeSuffixes() = runBlocking {
        val now = Instant.parse("2026-12-09T10:00:00Z")
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        dao.insertNotification(NotificationEntity(
            packageName = "com.alive", appName = "Alive", title = "Delivery",
            body = "Your parcel is arriving", receivedAt = now.toEpochMilli() - 60_000L
        ))
        dao.insertSms(SmsEntity(
            address = "+15550001", contactName = "Sam", body = "Hello",
            receivedAt = now.toEpochMilli() - 120_000L
        ))
        val catalog = TaskCatalog.fromJson(
            javaClass.getResourceAsStream("/task_catalog.json")!!.bufferedReader().use { it.readText() }
        )
        val extractor = SlotExtractor(dao, clock)
        val appSlots = extractor.extract(
            catalog.task("notif_by_app")!!,
            "what last 4hours notification i have from alive"
        )
        assertEquals("Alive", appSlots.source)
        assertEquals(now.minusSeconds(4 * 60 * 60L).toEpochMilli(), appSlots.since)
        assertEquals(now.toEpochMilli(), appSlots.until)

        val actorSlots = extractor.extract(
            catalog.task("sms_by_person")!!,
            "show messages from sam last 4hours"
        )
        assertEquals("Sam", actorSlots.actor)
        assertEquals(now.minusSeconds(4 * 60 * 60L).toEpochMilli(), actorSlots.since)
        assertEquals(now.toEpochMilli(), actorSlots.until)
    }

    @Test fun answerRendererUsesDurationSForCallAggregateTemplates() {
        val catalog = TaskCatalog.fromJson(
            javaClass.getResourceAsStream("/task_catalog.json")!!.bufferedReader().use { it.readText() }
        )
        val task = catalog.task("calls_duration")!!
        val result = CatalogQueryResult(
            rows = listOf(mapOf("calls" to 2L, "duration_s" to 95L, "longest" to 60L)),
            total = 1L, sql = task.sql.orEmpty(), argCount = 0
        )
        val answer = AnswerRenderer(Clock.fixed(Instant.parse("2026-12-09T10:00:00Z"), ZoneOffset.UTC))
            .render(task, CatalogSlots(), result)
        assertTrue(answer.contains("2 answered calls"))
        assertTrue(answer.contains("95 seconds in total"))
        assertTrue(answer.contains("longest 60 seconds"))
    }

    @Test fun emptyInboxCatalogResultsExplainMissingCaptureAccess() = runBlocking {
        val catalog = TaskCatalog.fromJson(
            javaClass.getResourceAsStream("/task_catalog.json")!!.bufferedReader().use { it.readText() }
        )
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val deniedContext = object : android.content.ContextWrapper(appContext) {
            override fun checkSelfPermission(permission: String): Int =
                android.content.pm.PackageManager.PERMISSION_DENIED
        }
        val diagnoser = com.pocketmind.catalog.CatalogEmptyResultDiagnoser(deniedContext, dao)
        val sms = diagnoser.explain(catalog.task("sms_count")!!, CatalogSlots())
        val calls = diagnoser.explain(catalog.task("calls_count")!!, CatalogSlots())
        val notifications = diagnoser.explain(catalog.task("notif_count")!!, CatalogSlots())
        assertTrue(sms.orEmpty().contains("allow SMS"))
        assertTrue(calls.orEmpty().contains("allow Call history"))
        assertTrue(notifications.orEmpty().contains("Notification access is off"))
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
            taskId = "sms_by_person", normalizedText = normalized, source = "user",
            createdAt = 1L, successCount = 0, failCount = 2
        ))
        dao.incrementTaskExampleFailure(id)
        val stored = dao.findTaskExample(normalized)
        assertEquals("The third incorrect verdict disables but does not delete the example", 3, stored?.failCount)
        assertTrue("Disabled example remains exportable", dao.allTaskExamples().any { it.id == id })
    }

    @Test fun pythonSqlGatewayDiscoversRoomSchemaAndExecutesBoundSql() = runBlocking {
        dao.insertCall(CallEntity(number = "5550001", contactName = "Alice", date = 1000, durationSeconds = 30, callType = 1))
        val gateway = MicroPythonSqlGateway(db)
        val request = gateway.buildPlannerRequest("show calls")
        assertTrue(request.getJSONObject("schema").has("events"))
        assertTrue(request.getJSONObject("schema").has("calls"))
        assertTrue(request.getJSONArray("actors").length() > 0)

        val result = gateway.execute(
            JSONObject()
                .put("sql", "SELECT event_type, actor FROM events WHERE event_type = ?1")
                .put("args", JSONArray().put("call"))
                .put("count_sql", "SELECT COUNT(*) AS total FROM events WHERE event_type = ?1")
                .put("count_args", JSONArray().put("call"))
        )
        assertEquals(1L, result.getLong("total"))
        assertEquals("Alice", result.getJSONArray("rows").getJSONObject(0).getString("actor"))
    }

    @Test fun pythonLearnedSqlTemplatePersistsInRoom() = runBlocking {
        val gateway = MicroPythonSqlGateway(db)
        val plan = JSONObject().put(
            "learn_template",
            JSONObject()
                .put("task_id", "calls_by_person")
                .put("normalized_question", "show calls from <actor> <time>")
                .put("sql", "SELECT ts, actor FROM events WHERE event_type='call' AND (:actor IS NULL OR actor LIKE '%' || :actor || '%')")
                .put("count_sql", "SELECT COUNT(*) AS total FROM events WHERE event_type='call' AND (:actor IS NULL OR actor LIKE '%' || :actor || '%')")
                .put("answer_template", "{total} calls from {actor}: {rows}")
                .put("slot_schema", "[\\"ACTOR\\",\\"TIME\\"]")
        )
        gateway.saveLearnedTemplate(plan)
        val stored = dao.pythonQueryTemplates().single()
        assertEquals("calls_by_person", stored.taskId)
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
