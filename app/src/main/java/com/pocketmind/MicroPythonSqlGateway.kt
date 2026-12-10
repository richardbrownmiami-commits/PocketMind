package com.pocketmind

import android.database.Cursor
import android.util.Base64
import androidx.sqlite.db.SimpleSQLiteQuery
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.data.PythonQueryTemplateEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone

/**
 * The SQL adapter for MicroPython. Python chooses the task, constructs SQL and
 * bound values, and renders results. This class only exposes Room's own database
 * safely; it never classifies a user question or chooses a task.
 */
internal class MicroPythonSqlGateway(
    private val database: PocketMindDatabase
) {
    private val dao = database.dao()

    suspend fun buildPlannerRequest(
        text: String,
        selectedTaskId: String? = null,
        disabledTaskIds: Set<String> = emptySet()
    ): JSONObject = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val offset = TimeZone.getDefault().getOffset(now) / 60000
        val learned = JSONArray()
        dao.pythonQueryTemplates().take(100).forEach { item ->
            learned.put(
                JSONObject()
                    .put("task_id", item.taskId)
                    .put("normalized_question", item.normalizedQuestion)
                    .put("sql", item.sql)
                    .put("count_sql", item.countSql)
                    .put("answer_template", item.answerTemplate)
                    .put("slot_schema", item.slotSchema)
                    .put("successful_runs", item.successfulRuns)
            )
        }
        JSONObject()
            .put("op", "catalog_plan")
            .put("text", text)
            .put("selected_task_id", selectedTaskId ?: JSONObject.NULL)
            .put("disabled_task_ids", JSONArray(disabledTaskIds))
            .put("schema", discoverSchema())
            .put("event_types", runCatching { discoverEventTypes() }.getOrDefault(JSONArray()))
            .put("actors", JSONArray(runCatching { dao.distinctEventActors().take(100) }.getOrDefault(emptyList())))
            .put("sources", JSONArray(runCatching { dao.distinctEventSources().take(100) }.getOrDefault(emptyList())))
            .put("learned_templates", learned)
            .put("now_ms", now)
            .put("timezone_offset_minutes", offset)
    }

    suspend fun execute(plan: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val sql = plan.getString("sql")
        val args = readArgs(plan.optJSONArray("args"))
        validateReadQuery(sql, args.size)
        val rows = executeRows(sql, args, 10)

        val countSql = plan.getString("count_sql")
        val countArgs = readArgs(plan.optJSONArray("count_args"))
        validateReadQuery(countSql, countArgs.size)
        val countRows = executeRows(countSql, countArgs, 1)
        val total = countRows.firstOrNull()?.optLong("total", rows.size.toLong()) ?: rows.size.toLong()

        JSONObject().put("rows", JSONArray(rows)).put("total", total)
    }

    suspend fun saveLearnedTemplate(plan: JSONObject) = withContext(Dispatchers.IO) {
        val item = plan.optJSONObject("learn_template") ?: return@withContext
        val taskId = item.optString("task_id")
        val normalized = item.optString("normalized_question").trim()
        val sql = item.optString("sql")
        val countSql = item.optString("count_sql")
        val answer = item.optString("answer_template")
        val slotSchema = item.optString("slot_schema", "[]")
        if (!taskId.matches(Regex("[a-z][a-z0-9_]{1,63}")) ||
            normalized.isBlank() || normalized.length > 240 ||
            answer.isBlank() || answer.length > 1000 ||
            slotSchema.length > 500
        ) return@withContext
        validateTemplateSql(sql)
        validateTemplateSql(countSql)
        val inserted = dao.insertPythonQueryTemplate(
            PythonQueryTemplateEntity(
                taskId = taskId,
                normalizedQuestion = normalized,
                sql = sql,
                countSql = countSql,
                answerTemplate = answer,
                slotSchema = slotSchema,
                createdAt = System.currentTimeMillis()
            )
        )
        if (inserted == -1L) dao.incrementPythonQueryTemplateSuccess(normalized)
    }

    private fun discoverEventTypes(): JSONArray {
        val values = JSONArray()
        dao.executeCatalogQuery(
            SimpleSQLiteQuery("SELECT DISTINCT event_type FROM events ORDER BY event_type LIMIT 20")
        ).use { cursor ->
            while (cursor.moveToNext()) values.put(cursor.getString(0))
        }
        return values
    }

    /**
     * Python receives one canonical PocketMind schema sample: the public events view.
     * It must not inspect or query unrelated Room tables.
     */
    private fun discoverSchema(): JSONObject {
        // MicroPython receives one public schema sample only: PocketMind's events view.
        // Individual Room tables and their internal primary keys are never exposed.
        val databaseHandle = database.openHelper.readableDatabase
        val columns = JSONArray()
        databaseHandle.query("PRAGMA table_info(\"events\")").use { cursor ->
            while (cursor.moveToNext()) {
                columns.put(
                    JSONObject()
                        .put("name", cursor.getString(cursor.getColumnIndexOrThrow("name")))
                        .put("type", cursor.getString(cursor.getColumnIndexOrThrow("type")))
                        .put("not_null", cursor.getInt(cursor.getColumnIndexOrThrow("notnull")) != 0)
                        .put("primary_key", cursor.getInt(cursor.getColumnIndexOrThrow("pk")) != 0)
                )
            }
        }
        return JSONObject().put("events", columns)
    }

    private fun executeRows(sql: String, args: Array<Any?>, maxRows: Int): List<JSONObject> {
        val cursor = dao.executeCatalogQuery(SimpleSQLiteQuery(sql, args))
        return cursor.use { readRows(it, maxRows) }
    }

    private fun readRows(cursor: Cursor, maxRows: Int): List<JSONObject> {
        val rows = ArrayList<JSONObject>(minOf(cursor.count, maxRows))
        while (cursor.moveToNext() && rows.size < maxRows) {
            val row = JSONObject()
            for (index in 0 until cursor.columnCount) {
                val value: Any? = when (cursor.getType(index)) {
                    Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                    Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
                    Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
                    Cursor.FIELD_TYPE_BLOB -> Base64.encodeToString(cursor.getBlob(index), Base64.NO_WRAP)
                    else -> cursor.getString(index)?.take(1000)
                }
                row.put(cursor.getColumnName(index), value)
            }
            rows += row
        }
        return rows
    }

    private fun readArgs(array: JSONArray?): Array<Any?> {
        require(array == null || array.length() <= 16) { "Too many SQL parameters" }
        return if (array == null) emptyArray() else Array(array.length()) { index ->
            when (val value = array.opt(index)) {
                null, JSONObject.NULL -> null
                is String -> value.also { require(it.length <= 160) { "SQL parameter is too long" } }
                is Number -> value
                is Boolean -> if (value) 1 else 0
                else -> error("Unsupported SQL parameter type")
            }
        }
    }

    private fun validateReadQuery(sql: String, argumentCount: Int) {
        require(sql.length in 1..4096) { "SQL statement length is invalid" }
        require(!sql.contains(";") && !sql.contains("--") && !sql.contains("/*")) { "Multiple or commented SQL statements are not allowed" }
        require(Regex("(?is)^\\s*SELECT\\b.*\\bFROM\\s+events\\b").containsMatchIn(sql)) {
            "Python SQL may read only PocketMind's events view"
        }
        require(!Regex("(?is)\\b(?:INSERT|UPDATE|DELETE|REPLACE|DROP|ALTER|CREATE|PRAGMA|ATTACH|DETACH|VACUUM)\\b").containsMatchIn(sql)) {
            "Only read-only SQL is allowed"
        }
        require(!Regex("(?i)\\b(?:id|event_id|ref_id|ref_table)\\b").containsMatchIn(sql)) {
            "Row identity columns are unavailable; use SNo for sequence and ts for time"
        }
        val tables = Regex("(?i)\\b(?:FROM|JOIN)\\s+([a-z_][a-z0-9_]*)")
            .findAll(sql).map { it.groupValues[1].lowercase() }.toList()
        require(tables.isNotEmpty() && tables.all { it == "events" }) { "SQL may reference only events" }
        require(!Regex("(?i)\\b(id|event_id|ref_id|ref_table)\\b").containsMatchIn(sql)) {
            "Row identity columns are not available to Python SQL"
        }
        val indices = Regex("\\?(\\d+)").findAll(sql).map { it.groupValues[1].toInt() }.toSet()
        require(indices.size == argumentCount && (indices.isEmpty() || indices == (1..argumentCount).toSet())) {
            "SQL parameter bindings do not match the query"
        }
    }

    private fun validateTemplateSql(sql: String) {
        require(sql.length in 1..4096 && !sql.contains(";") && !sql.contains("--") && !sql.contains("/*"))
        require(Regex("(?is)^\\s*SELECT\\b.*\\bFROM\\s+events\\b").containsMatchIn(sql))
        require(!Regex("(?is)\\b(?:INSERT|UPDATE|DELETE|REPLACE|DROP|ALTER|CREATE|PRAGMA|ATTACH|DETACH|VACUUM)\\b").containsMatchIn(sql))
        require(!Regex("(?i)\\b(?:id|event_id|ref_id|ref_table)\\b").containsMatchIn(sql))
        val tables = Regex("(?i)\\b(?:FROM|JOIN)\\s+([a-z_][a-z0-9_]*)")
            .findAll(sql).map { it.groupValues[1].lowercase() }.toList()
        require(tables.isNotEmpty() && tables.all { it == "events" })
        require(!Regex("(?i)\\b(id|event_id|ref_id|ref_table)\\b").containsMatchIn(sql))
        require(Regex(":([a-zA-Z][a-zA-Z0-9_]*)").findAll(sql).all {
            it.groupValues[1] in setOf("since", "until", "actor", "source", "text")
        })
    }
}
