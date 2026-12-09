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

    @Test fun catalogContainsExpectedTaskKindsAndThreeExamplesEach() {
        assertEquals(32, catalog.tasks.size)
        assertEquals(24, catalog.tasks.count { it.kind == "sql" })
        assertEquals(6, catalog.tasks.count { it.kind == "tool" })
        assertEquals(2, catalog.tasks.count { it.kind == "web" })
        assertTrue(catalog.tasks.all { it.examples.size == 3 })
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

    @Test fun timeWindowNormalizationDoesNotBecomeLatestIntent() {
        val normalized = matcher.normalize("show notifications in last 4hours")
        assertTrue(normalized.contains("timewindow"))
        assertTrue(!normalized.contains("last"))
    }
}
