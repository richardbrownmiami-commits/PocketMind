package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.AutomationAlarmScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalTime

data class AutomationDraft(
    val id: Long, val title: String, val trigger: String, val condition: String, val action: String,
    val prompt: String = "", val scheduleTime: String = "08:00",
    val daysOfWeek: List<Int> = listOf(1, 2, 3, 4, 5), val batteryBelowPercent: Int = 0,
    val enabled: Boolean = false, val sources: List<String> = listOf("SMS"),
    val callTypes: List<String> = emptyList(), val senderNameFilter: String = "", val appFilter: String = "",
    val keywords: List<String> = emptyList(), val senderFilter: String = "", val contactFilter: String = "",
    val matchAll: Boolean = false, val excludedWords: List<String> = emptyList(),
    val actionTypes: List<String> = listOf("Alert"), val taskTitle: String = "", val taskDescription: String = "",
    val priority: String = "Normal", val dueDate: String = "", val reminderMinutesBefore: Int = 0,
    val alertTiming: String = "Immediately", val autoCreate: Boolean = false,
    val ignoreDuplicates: Boolean = true, val pauseAfterMatch: Boolean = false, val maxExecutions: Int = 0
)

data class AutomationExecutionRecord(val id: Long, val title: String, val source: String, val result: String, val executedAt: Long)

data class AutomationCenterState(
    val drafts: List<AutomationDraft> = emptyList(),
    val history: List<AutomationExecutionRecord> = emptyList(),
    val status: String = "Create a manual rule by choosing its detection source, conditions and actions."
)

class AutomationCenterViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("pocketmind_automations", Application.MODE_PRIVATE)
    private val _state = MutableStateFlow(AutomationCenterState(drafts = loadDrafts(), history = loadHistory()))
    val state = _state.asStateFlow()

    fun addManualAutomation(
        title: String, sources: List<String>, callTypes: List<String>, senderNameFilter: String,
        appFilter: String, keywords: List<String>, senderFilter: String, contactFilter: String, matchAll: Boolean, excludedWords: List<String>, actionTypes: List<String>,
        taskTitle: String, taskDescription: String, priority: String, dueDate: String,
        reminderMinutesBefore: Int, alertTiming: String, autoCreate: Boolean, ignoreDuplicates: Boolean,
        pauseAfterMatch: Boolean, maxExecutions: Int
    ) {
        val cleanTitle = title.trim().take(80)
        val cleanSources = sources.distinct()
        val cleanKeywords = keywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val cleanActions = actionTypes.distinct()
        if (cleanTitle.isBlank()) { _state.value = _state.value.copy(status = "Enter an automation name."); return }
        if (cleanSources.isEmpty()) { _state.value = _state.value.copy(status = "Select at least one detection source."); return }
        if (cleanKeywords.isEmpty() && senderFilter.isBlank() && contactFilter.isBlank()) {
            _state.value = _state.value.copy(status = "Add a keyword, sender number or contact filter."); return
        }
        if (cleanActions.isEmpty()) { _state.value = _state.value.copy(status = "Select at least one action."); return }
        val cleanExcluded = excludedWords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val conditionText = buildList {
            add(if (matchAll) "Match ALL" else "Match ANY")
            if (cleanKeywords.isNotEmpty()) add("keywords: ${cleanKeywords.joinToString(", ")}")
            if (senderFilter.isNotBlank()) add("sender: ${senderFilter.trim()}")
            if (contactFilter.isNotBlank()) add("contact: ${contactFilter.trim()}")
            if (cleanExcluded.isNotEmpty()) add("exclude: ${cleanExcluded.joinToString(", ")}")
        }.joinToString(" · ")
        val draft = AutomationDraft(
            id = System.currentTimeMillis(), title = cleanTitle, trigger = cleanSources.joinToString(", "),
            condition = conditionText, action = cleanActions.joinToString(", "), sources = cleanSources,
            callTypes = callTypes.distinct(), senderNameFilter = senderNameFilter.trim(), appFilter = appFilter.trim(),
            keywords = cleanKeywords, senderFilter = senderFilter.trim(), contactFilter = contactFilter.trim(),
            matchAll = matchAll, excludedWords = cleanExcluded, actionTypes = cleanActions,
            taskTitle = taskTitle.trim().take(120), taskDescription = taskDescription.trim().take(1000),
            priority = priority, dueDate = dueDate.trim().take(40),
            reminderMinutesBefore = reminderMinutesBefore.coerceIn(0, 10080), alertTiming = alertTiming,
            autoCreate = autoCreate, ignoreDuplicates = ignoreDuplicates, pauseAfterMatch = pauseAfterMatch,
            maxExecutions = maxExecutions.coerceIn(0, 10000)
        )
        val updated = listOf(draft) + _state.value.drafts
        saveDrafts(updated)
        _state.value = _state.value.copy(drafts = updated, status = "Manual automation rule saved on this device.")
    }

    private fun loadDrafts(): List<AutomationDraft> = runCatching {
        val array = JSONArray(prefs.getString("drafts", "[]"))
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            AutomationDraft(item.optLong("id"), item.optString("title"), item.optString("trigger"),
                item.optString("condition"), item.optString("action"), item.optString("prompt"),
                item.optString("scheduleTime", "08:00"),
                (0 until (item.optJSONArray("daysOfWeek") ?: JSONArray().put(1).put(2).put(3).put(4).put(5)).length()).map { i -> (item.optJSONArray("daysOfWeek") ?: JSONArray().put(1).put(2).put(3).put(4).put(5)).optInt(i) }.filter { it in 1..7 }.distinct(),
                item.optInt("batteryBelowPercent", 0).coerceIn(0, 100), item.optBoolean("enabled", false),
                stringList(item.optJSONArray("sources"), listOf("SMS")), stringList(item.optJSONArray("callTypes")),
                item.optString("senderNameFilter"), item.optString("appFilter"), stringList(item.optJSONArray("keywords")),
                item.optString("senderFilter"), item.optString("contactFilter"), item.optBoolean("matchAll", false),
                stringList(item.optJSONArray("excludedWords")), stringList(item.optJSONArray("actionTypes"), listOf("Alert")),
                item.optString("taskTitle"), item.optString("taskDescription"), item.optString("priority", "Normal"),
                item.optString("dueDate"), item.optInt("reminderMinutesBefore", 0), item.optString("alertTiming", "Immediately"),
                item.optBoolean("autoCreate", false), item.optBoolean("ignoreDuplicates", true),
                item.optBoolean("pauseAfterMatch", false), item.optInt("maxExecutions", 0))
        }
    }.getOrDefault(emptyList())

    private fun stringList(array: JSONArray?, fallback: List<String> = emptyList()): List<String> =
        array?.let { values -> (0 until values.length()).map { values.optString(it) }.filter { it.isNotBlank() } } ?: fallback

    private fun saveDrafts(drafts: List<AutomationDraft>) {
        val array = JSONArray()
        drafts.take(50).forEach { draft ->
            array.put(JSONObject().put("id", draft.id).put("title", draft.title)
                .put("trigger", draft.trigger).put("condition", draft.condition)
                .put("action", draft.action).put("prompt", draft.prompt)
                .put("scheduleTime", draft.scheduleTime).put("daysOfWeek", JSONArray(draft.daysOfWeek))
                .put("batteryBelowPercent", draft.batteryBelowPercent).put("enabled", draft.enabled)
                .put("sources", JSONArray(draft.sources)).put("callTypes", JSONArray(draft.callTypes))
                .put("senderNameFilter", draft.senderNameFilter).put("appFilter", draft.appFilter)
                .put("keywords", JSONArray(draft.keywords)).put("senderFilter", draft.senderFilter).put("contactFilter", draft.contactFilter)
                .put("matchAll", draft.matchAll).put("excludedWords", JSONArray(draft.excludedWords))
                .put("actionTypes", JSONArray(draft.actionTypes)).put("taskTitle", draft.taskTitle)
                .put("taskDescription", draft.taskDescription).put("priority", draft.priority)
                .put("dueDate", draft.dueDate).put("reminderMinutesBefore", draft.reminderMinutesBefore)
                .put("alertTiming", draft.alertTiming).put("autoCreate", draft.autoCreate)
                .put("ignoreDuplicates", draft.ignoreDuplicates).put("pauseAfterMatch", draft.pauseAfterMatch)
                .put("maxExecutions", draft.maxExecutions))
        }
        prefs.edit().putString("drafts", array.toString()).apply()
    }

    private fun loadHistory(): List<AutomationExecutionRecord> = runCatching {
        val array = JSONArray(prefs.getString("history", "[]"))
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            AutomationExecutionRecord(item.optLong("id"), item.optString("title"), item.optString("source"),
                item.optString("result"), item.optLong("executedAt"))
        }
    }.getOrDefault(emptyList())

    fun refreshHistory() {
        _state.value = _state.value.copy(history = loadHistory())
    }

    fun runNow(id: Long) {
        val result = AutomationAlarmScheduler.executeNow(getApplication(), id)
        _state.value = _state.value.copy(status = result, history = loadHistory())
    }

    fun updateSchedule(id: Long, time: String? = null, days: List<Int>? = null, batteryBelowPercent: Int? = null) {
        val updated = _state.value.drafts.map { draft ->
            if (draft.id != id) draft else draft.copy(
                scheduleTime = (time ?: draft.scheduleTime).take(5),
                daysOfWeek = (days ?: draft.daysOfWeek).filter { it in 1..7 }.distinct().sorted(),
                batteryBelowPercent = (batteryBelowPercent ?: draft.batteryBelowPercent).coerceIn(0, 100)
            )
        }
        saveDrafts(updated)
        _state.value = _state.value.copy(drafts = updated, status = "Schedule settings saved on this device.")
        updated.firstOrNull { it.id == id && it.enabled }?.let { AutomationAlarmScheduler.scheduleNext(getApplication(), it) }
    }

    fun setDayEnabled(id: Long, day: Int) {
        val draft = _state.value.drafts.firstOrNull { it.id == id } ?: return
        updateSchedule(id, days = if (day in draft.daysOfWeek) draft.daysOfWeek - day else draft.daysOfWeek + day)
    }

    fun setDraftEnabled(id: Long, enabled: Boolean) {
        val draft = _state.value.drafts.firstOrNull { it.id == id } ?: return
        if (enabled && (runCatching { LocalTime.parse(draft.scheduleTime) }.isFailure || draft.daysOfWeek.isEmpty())) {
            _state.value = _state.value.copy(status = "Choose a valid time and at least one day before activating.")
            return
        }
        val updated = _state.value.drafts.map { if (it.id == id) it.copy(enabled = enabled) else it }
        saveDrafts(updated)
        _state.value = _state.value.copy(drafts = updated, status = if (enabled) "Offline schedule activated." else "Automation paused.")
        val changed = updated.firstOrNull { it.id == id } ?: return
        if (enabled) AutomationAlarmScheduler.scheduleNext(getApplication(), changed) else AutomationAlarmScheduler.cancel(getApplication(), id)
    }

    fun deleteDraft(id: Long) {
        AutomationAlarmScheduler.cancel(getApplication(), id)
        val drafts = _state.value.drafts.filterNot { it.id == id }
        saveDrafts(drafts)
        _state.value = _state.value.copy(drafts = drafts, status = "Automation draft deleted.")
    }
}
