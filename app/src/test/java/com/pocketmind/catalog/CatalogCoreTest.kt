package com.pocketmind.catalog

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogCoreTest {
    private val catalog: TaskCatalog by lazy {
        val json = javaClass.getResourceAsStream("/task_catalog.json")!!.bufferedReader().use { it.readText() }
        TaskCatalog.fromJson(json)
    }
    private val matcher by lazy { TaskMatcher(catalog) }


    @Test fun followUpsMergeTimeActorAndCountChangesWithThePreviousTask() {
        val time = CatalogFollowUpResolver.expand(
            "show messages from Sam last 4hours", "sms_by_person", null, "and yesterday?"
        )
        assertEquals("sms_by_person", time?.taskId)
        assertTrue(time?.question?.contains("yesterday") == true)
        assertTrue(time?.question?.contains("Sam") == true)

        val actor = CatalogFollowUpResolver.expand(
            "show messages from Sam yesterday", "sms_by_person", null, "only from Raj"
        )
        assertEquals("sms_by_person", actor?.taskId)
        assertTrue(actor?.question?.contains("from Raj") == true)
        assertTrue(actor?.question?.contains("Sam") == false)

        val count = CatalogFollowUpResolver.expand(
            "show missed calls last 4 hours", "calls_missed_list", null, "how many?"
        )
        assertEquals("calls_missed_count", count?.taskId)
        assertTrue(count?.question?.contains("missed calls") == true)
    }

    @Test fun compoundSplitterInheritsTheSameTimeWindowAcrossDifferentEventTypes() {
        val parts = CatalogCompoundSplitter.split(
            "read and check what last 4hours notification i have from alive and does it gave any misscall as well"
        )
        assertEquals(2, parts.size)
        assertTrue(parts[0].contains("notification"))
        assertTrue(parts[0].contains("last 4hours"))
        assertTrue(parts[1].contains("misscall"))
        assertTrue(parts[1].contains("last 4hours"))
    }

    @Test fun catalogContainsExpectedTaskKindsAndThreeExamplesEach() {
        assertEquals(8, catalog.tasks.size)
        assertEquals(0, catalog.tasks.count { it.kind == "sql" })
        assertTrue("Local SQL is generated dynamically, never stored in the fixed catalogue",
            catalog.tasks.none { it.kind == "sql" || !it.sql.isNullOrBlank() || !it.countSql.isNullOrBlank() })
        assertEquals(6, catalog.tasks.count { it.kind == "tool" })
        assertEquals(2, catalog.tasks.count { it.kind == "web" })
        assertTrue(catalog.tasks.all { it.examples.size == 3 })
    }

    @Test fun savedExamplesIncreaseConfidenceForFixedActionIntents() {
        val example = matcher.normalizeForLearning("calculator", "calculate 12 times 15")
        matcher.setLearnedExamples(mapOf("calculator" to listOf(example)))
        val learnedMatch = matcher.match("calculate 12 times 15").first { it.task.id == "calculator" }
        assertEquals(1.0, learnedMatch.score, 0.000001)
    }

    @Test fun everyBuiltInExampleIsAnAutomaticMatchForItsTask() {
        val failures = catalog.tasks.flatMap { task ->
            task.examples.mapNotNull { phrase ->
                val match = matcher.match(phrase, 1).firstOrNull()
                if (match?.task?.id == task.id && match.band == "auto") null
                else "${task.id}: '$phrase' -> ${match?.task?.id} ${match?.score} ${match?.band}"
            }
        }
        assertTrue("Built-in example failures: $failures", failures.isEmpty())
    }

    @Test fun committedReferenceDecisionsMeetTaskAndBandThresholds() {
        val lines = javaClass.getResourceAsStream("/catalog_reference.jsonl")!!
            .bufferedReader().readLines().filter { it.isNotBlank() }
        var taskCorrect = 0
        var bandCorrect = 0
        lines.forEach { line ->
            val row = JSONObject(line)
            val expectedTask = row.optString("task").takeIf { it != "null" && it.isNotBlank() }
            val expectedBand = row.getString("band")
            val actual = matcher.match(row.getString("question"), 1).firstOrNull()
            val actualTask = actual?.task?.id
            val actualBand = actual?.band ?: "unknown"
            if (actualTask == expectedTask) taskCorrect++
            if (actualBand == expectedBand) bandCorrect++
        }
        val taskRate = taskCorrect.toDouble() / lines.size
        val bandRate = bandCorrect.toDouble() / lines.size
        assertTrue("Reference task accuracy: $taskCorrect/${lines.size}", taskRate >= 0.98)
        assertTrue("Reference band accuracy: $bandCorrect/${lines.size}", bandRate >= 0.95)
    }

    @Test fun localToolArgumentsAreBoundedAndMatchRegisteredToolSchemas() {
        val calculator = CatalogToolArguments.build("calculator", "calculate 12 times 15")
        assertEquals(null, calculator.second)
        assertEquals("12 * 15", calculator.first.getString("expression"))
        val percent = CatalogToolArguments.build("calculator", "what is 15 percent of 2400")
        assertEquals("15 % of 2400", percent.first.getString("expression"))

        val timer = CatalogToolArguments.build("timer_create", "start a 30 second timer")
        assertEquals(null, timer.second)
        assertEquals(1, timer.first.getInt("minutes"))

        val reminder = CatalogToolArguments.build("reminder_create", "remind me to pay rent on friday")
        assertEquals(null, reminder.second)
        assertEquals("pay rent", reminder.first.getString("title"))
        assertEquals("friday", reminder.first.getString("when"))

        val alarm = CatalogToolArguments.build("alarm_create", "set an alarm at 6:30 am")
        assertEquals(null, alarm.second)
        assertEquals("6:30 am", alarm.first.getString("when"))
        val tomorrowAlarm = CatalogToolArguments.build("alarm_create", "set an alarm tomorrow at 6:30 am")
        assertEquals("tomorrow at 6:30 am", tomorrowAlarm.first.getString("when"))

        val memory = CatalogToolArguments.build("memory_save", "remember that wifi password is on the fridge")
        assertEquals(null, memory.second)
        assertEquals("wifi password", memory.first.getString("key"))
        assertEquals("wifi password is on the fridge", memory.first.getString("value"))
    }

    @Test fun exactAppNamesAreNeverFuzzyMatchedAsContacts() {
        assertTrue(isExactCatalogSource("Alive", listOf("Alive")))
        assertTrue(!isExactCatalogSource("Alice", listOf("Alive")))
        assertTrue(!isExactCatalogSource(null, listOf("Alive")))
    }


    @Test fun catalogLoaderRejectsUnsupportedJsonVersionAndMissingIntentGroups() {
        val original = javaClass.getResourceAsStream("/task_catalog.json")!!.bufferedReader().use { it.readText() }
        val wrongVersion = JSONObject(original).put("version", 99)
        var versionRejected = false
        try { TaskCatalog.fromJson(wrongVersion.toString()) } catch (_: IllegalArgumentException) { versionRejected = true }
        assertTrue("Unsupported catalog JSON version must be rejected", versionRejected)

        val noGroups = JSONObject(original)
        noGroups.getJSONArray("tasks").getJSONObject(0).put("groups", org.json.JSONArray())
        var groupsRejected = false
        try { TaskCatalog.fromJson(noGroups.toString()) } catch (_: IllegalArgumentException) { groupsRejected = true }
        assertTrue("Task without intent groups must be rejected", groupsRejected)
    }

    @Test fun catalogLoaderRejectsFixedSqlTasksAndMissingToolNames() {
        val original = javaClass.getResourceAsStream("/task_catalog.json")!!.bufferedReader().use { it.readText() }
        val sqlTask = JSONObject(original)
        sqlTask.getJSONArray("tasks").getJSONObject(0).put("kind", "sql")
        var sqlRejected = false
        try { TaskCatalog.fromJson(sqlTask.toString()) } catch (_: IllegalArgumentException) { sqlRejected = true }
        assertTrue("Fixed SQL tasks must be rejected", sqlRejected)

        val noTool = JSONObject(original)
        val tasks = noTool.getJSONArray("tasks")
        val toolIndex = (0 until tasks.length()).first { tasks.getJSONObject(it).optString("kind") == "tool" }
        tasks.getJSONObject(toolIndex).remove("tool")
        var toolRejected = false
        try { TaskCatalog.fromJson(noTool.toString()) } catch (_: IllegalArgumentException) { toolRejected = true }
        assertTrue("Tool task without tool name must be rejected", toolRejected)
    }

    @Test fun unsafeOrIncompleteToolRequestsAskForMissingDetails() {
        assertTrue(CatalogToolArguments.build("alarm_create", "wake me at 7:30").second!!.contains("AM or PM"))
        assertTrue(CatalogToolArguments.build("timer_create", "start a timer").second!!.contains("minutes"))
        assertTrue(CatalogToolArguments.build("memory_recall", "what do you remember").second!!.contains("Which saved note"))
    }

    @Test fun followUpsReuseTaskAndReplaceTimeOrFilter() {
        val time = CatalogFollowUpResolver.expand(
            "show notifications from Alive last 4 hours", "notif_by_app", null, "and yesterday?"
        )!!
        assertEquals("notif_by_app", time.taskId)
        assertTrue(time.question.contains("yesterday"))
        assertTrue(!time.question.contains("last 4 hours"))

        val actor = CatalogFollowUpResolver.expand(
            "show messages from Sam last 4 hours", "sms_by_person", null, "only from Raj"
        )!!
        assertEquals("sms_by_person", actor.taskId)
        assertTrue(actor.question.contains("from Raj"))
        assertTrue(!actor.question.contains("from Sam"))

        val missed = CatalogFollowUpResolver.expand(
            "show calls from Sam last 4 hours", "calls_by_person", null, "just missed ones"
        )!!
        assertEquals("calls_missed_list", missed.taskId)
        assertTrue(missed.question.contains("last 4 hours"))

        val count = CatalogFollowUpResolver.expand(
            "show notifications from Alive yesterday", "notif_by_app", null, "how many?"
        )!!
        assertEquals("notif_count", count.taskId)
        assertTrue(count.question.contains("from Alive"))
        assertTrue(count.question.contains("yesterday"))
    }

    @Test fun taskFollowUpButtonsPreserveFiltersAndChangeTask() {
        val missed = CatalogFollowUpResolver.expand(
            "show calls from Sam last 4 hours", "calls_by_person", null, "Only missed"
        )!!
        assertEquals("calls_missed_list", missed.taskId)
        assertTrue(missed.question.contains("from Sam"))
        assertTrue(missed.question.contains("last 4 hours"))

        val unread = CatalogFollowUpResolver.expand(
            "show messages from Raj yesterday", "sms_by_person", null, "Only unread"
        )!!
        assertEquals("sms_unread", unread.taskId)
        assertTrue(unread.question.contains("from Raj"))
        assertTrue(unread.question.contains("yesterday"))

        val today = CatalogFollowUpResolver.expand(
            "show notifications yesterday", "notif_count", null, "Only today"
        )!!
        assertEquals("notif_count", today.taskId)
        assertTrue(today.question.contains("today"))
        assertTrue(!today.question.contains("yesterday"))

        val missingActor = CatalogFollowUpResolver.expand(
            "show messages", "sms_by_person", "ACTOR", "Only unread"
        )!!
        assertEquals("sms_unread", missingActor.taskId)
        assertTrue(!missingActor.question.contains("from Only unread"))

        val missedWithoutActor = CatalogFollowUpResolver.expand(
            "show calls", "calls_by_person", "ACTOR", "Only missed"
        )!!
        assertEquals("calls_missed_list", missedWithoutActor.taskId)
        assertTrue(!missedWithoutActor.question.contains("from Only missed"))

        val callList = CatalogFollowUpResolver.expand(
            "how many calls from Sam last 4 hours", "calls_count", null, "Show the list"
        )!!
        assertEquals("calls_last", callList.taskId)
        assertTrue(callList.question.contains("from Sam"))
        assertTrue(callList.question.contains("last 4 hours"))

        val unreadInbox = CatalogFollowUpResolver.expand(
            "inbox summary yesterday", "inbox_summary", null, "Unread messages"
        )!!
        assertEquals("sms_unread", unreadInbox.taskId)
        assertTrue(unreadInbox.question.contains("yesterday"))

        val reminder = CatalogFollowUpResolver.expand(
            "show pending reminders", "reminders_pending", null, "Add a reminder"
        )!!
        assertEquals("reminder_create", reminder.taskId)

        val alarm = CatalogFollowUpResolver.expand(
            "show enabled alarms", "alarms_enabled", null, "Set a new alarm"
        )!!
        assertEquals("alarm_create", alarm.taskId)
    }

    @Test fun compoundSplitterInheritsSharedTimeWindow() {
        val parts = CatalogCompoundSplitter.split(
            "read and check what last 4hours notification i have from alive and does it gave any misscall as well"
        )
        assertEquals(2, parts.size)
        assertTrue(parts[0].contains("last 4hours"))
        assertTrue(parts[1].contains("last 4hours"))
        assertTrue(parts[0].contains("notification"))
        assertTrue(parts[1].contains("misscall"))
    }

    @Test fun compoundSplitterDoesNotSplitTheAndInsideABetweenRange() {
        val parts = CatalogCompoundSplitter.split("show calls between 2 pm and 4 pm and messages")
        assertEquals(2, parts.size)
        assertTrue(parts[0].contains("between 2 pm and 4 pm"))
        assertTrue(parts[1].contains("between 2 pm and 4 pm"))
    }

    @Test fun timeWindowNormalizationDoesNotBecomeLatestIntent() {
        val normalized = matcher.normalize("show notifications in last 4hours")
        assertTrue(normalized.contains("timewindow"))
        assertTrue(!normalized.contains("last"))
    }
}
