package com.pocketmind.question

import com.pocketmind.ConversationState
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class QuestionBankHarnessTest {
    private fun read(name: String): List<JSONObject> =
        requireNotNull(javaClass.classLoader?.getResourceAsStream("question-bank/$name"))
            .bufferedReader().useLines { lines -> lines.filter { it.isNotBlank() }.map { JSONObject(it) }.toList() }

    @Test fun handwrittenBanksProduceConfusionAndFailureReports() {
        val classifier = QuestionClassifier()
        assertTrue(read("data_basic.jsonl").size + read("data_compound.jsonl").size + read("data_followup.jsonl").size >= 300)
        assertEquals(150, read("conversation.jsonl").size)
        assertEquals(50, read("actions.jsonl").size)
        assertEquals(40, read("knowledge.jsonl").size)
        assertEquals(40, read("ambiguous.jsonl").size)
        val files = listOf("data_basic.jsonl","data_compound.jsonl","conversation.jsonl","actions.jsonl","knowledge.jsonl","ambiguous.jsonl")
        val confusion = linkedMapOf<String, MutableMap<String, Int>>()
        val failures = mutableListOf<JSONObject>()
        var total = 0
        var correct = 0
        files.forEach { file ->
            read(file).forEach { row ->
                total++
                val rawExpected = row.getString("expectedRoute")
                // Legacy UNSURE bank entries are conversational by the current routing contract.
                val expected = if (rawExpected == "UNSURE") "CONVERSATION" else rawExpected
                val actual = classifier.classify(row.getString("text")).route.name
                val cell = confusion.getOrPut(expected) { mutableMapOf() }
                cell[actual] = (cell[actual] ?: 0) + 1
                if (actual == expected) correct++ else failures += JSONObject()
                    .put("file", file).put("text", row.getString("text"))
                    .put("expected", expected).put("actual", actual)
            }
        }
        val state = ConversationState()
        read("data_followup.jsonl").forEach { row ->
            state.lastQuerySpecs.clear()
            state.rememberQuery(QuerySpec(eventTypes=listOf(row.getString("contextType"))).toJson(), emptyList(), "seed")
            val actual = classifier.classify(row.getString("text"), state).route.name
            total++
            val expected = row.getString("expectedRoute")
            val cell = confusion.getOrPut(expected) { mutableMapOf() }
            cell[actual] = (cell[actual] ?: 0) + 1
            if (actual == expected) correct++ else failures += JSONObject()
                .put("file","data_followup.jsonl").put("text",row.getString("text"))
                .put("expected",expected).put("actual",actual)
        }
        val reportDir = File("build/reports/question-harness").apply { mkdirs() }
        File(reportDir,"confusion.json").writeText(JSONObject().put("total",total).put("correct",correct)
            .put("accuracy",if(total==0) 0.0 else correct.toDouble()/total)
            .put("confusion",JSONObject().also { out -> confusion.forEach { (k,v) -> out.put(k,JSONObject(v as Map<*,*>)) } }).toString(2))
        File(reportDir,"failures.jsonl").writeText(failures.joinToString("\n") { it.toString() })
        val markdown = buildString {
            append("# Question recognition baseline\n\n")
            append("Cases: $total; correct: $correct; accuracy: ")
            append(if(total==0) "0%" else "%.1f%%".format(correct*100.0/total))
            append("\n\n| Expected | Cases | Correct | Accuracy | Actual distribution |\n|---|---|\n")
            val holdoutRows = read("holdout.jsonl")
        assertEquals(40, holdoutRows.size)
        val holdoutCorrect = holdoutRows.count { classifier.classify(it.getString("text")).route.name == it.getString("expectedRoute") }
        File(reportDir,"holdout.md").writeText("# Untuned holdout\n\nCases: ${holdoutRows.size}; correct: $holdoutCorrect; pass rate: ${if(holdoutRows.isEmpty()) 0 else holdoutCorrect*100/holdoutRows.size}%\n")
        confusion.forEach { (expected,actual) ->
                val classTotal = actual.values.sum()
                val classCorrect = actual[expected] ?: 0
                append("| $expected | $classTotal | $classCorrect | ")
                    .append("%.1f%%".format(if (classTotal == 0) 0.0 else classCorrect * 100.0 / classTotal))
                    .append(" | ").append(actual.entries.joinToString(", ") { "${it.key}: ${it.value}" }).append(" |\n")
            }
            append("\nFailures: ${failures.size}. Full examples are in failures.jsonl.\n")
        }
        File(reportDir,"baseline.md").writeText(markdown)
        confusion.forEach { (expected,actual) ->
            val classTotal = actual.values.sum()
            val classCorrect = actual[expected] ?: 0
            assertTrue("$expected route accuracy below 70%; see build/reports/question-harness",
                classTotal > 0 && classCorrect.toDouble()/classTotal >= 0.70)
        }
        assertTrue("Overall route accuracy below 70%; see build/reports/question-harness", correct.toDouble()/total >= 0.70)
    }
}
