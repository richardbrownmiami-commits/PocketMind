package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.AutomationAlarmScheduler
import com.pocketmind.EncryptedProviderKeyStore
import com.pocketmind.ProviderClient
import com.pocketmind.ProviderConfig
import com.pocketmind.ProviderKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalTime

data class AutomationDraft(
    val id: Long,
    val title: String,
    val trigger: String,
    val condition: String,
    val action: String,
    val prompt: String,
    val scheduleTime: String = "08:00",
    val daysOfWeek: List<Int> = listOf(1, 2, 3, 4, 5),
    val batteryBelowPercent: Int = 0,
    val enabled: Boolean = false
)

data class AutomationExecutionRecord(val id: Long, val title: String, val source: String, val result: String, val executedAt: Long)

data class AutomationCenterState(
    val prompt: String = "",
    val drafts: List<AutomationDraft> = emptyList(),
    val history: List<AutomationExecutionRecord> = emptyList(),
    val busy: Boolean = false,
    val status: String = "Describe a task in your own words. AI will turn it into an automation draft."
)

class AutomationCenterViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("pocketmind_automations", Application.MODE_PRIVATE)
    private val settings = application.getSharedPreferences("agent_settings", Application.MODE_PRIVATE)
    private val keyStore = EncryptedProviderKeyStore(application.applicationContext)
    private val provider = ProviderClient(OkHttpClient())
    private val _state = MutableStateFlow(AutomationCenterState(drafts = loadDrafts(), history = loadHistory()))
    val state = _state.asStateFlow()

    fun setPrompt(value: String) { _state.value = _state.value.copy(prompt = value.take(2000)) }

    fun generateDraft() {
        val prompt = _state.value.prompt.trim()
        if (prompt.length < 8) {
            _state.value = _state.value.copy(status = "Describe what should trigger the automation and what PocketMind should do.")
            return
        }
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, status = "AI is designing your automation…")
            try {
                val kind = runCatching {
                    ProviderKind.valueOf(settings.getString("provider", "OPENROUTER")!!)
                }.getOrDefault(ProviderKind.OPENROUTER)
                val keyName = when (kind) {
                    ProviderKind.GEMINI -> "gemini"
                    ProviderKind.GROQ -> "groq"
                    ProviderKind.OPENROUTER -> "openrouter"
                    ProviderKind.OPENAI -> "openai"
                    ProviderKind.CUSTOM -> "custom"
                }
                val key = keyStore.read(keyName) ?: keyStore.read("primary").orEmpty()
                val model = settings.getString("model", "").orEmpty().ifBlank {
                    when (kind) {
                        ProviderKind.GEMINI -> "gemini-2.0-flash"
                        ProviderKind.GROQ -> "llama-3.3-70b-versatile"
                        ProviderKind.OPENROUTER -> "meta-llama/llama-3.3-70b-instruct:free"
                        ProviderKind.OPENAI -> "gpt-4o-mini"
                        ProviderKind.CUSTOM -> ""
                    }
                }
                val baseUrl = settings.getString("base_url", kind.endpoint).orEmpty().ifBlank { kind.endpoint }
                val config = ProviderConfig(kind, baseUrl, model, key).validated()
                val messages = JSONArray()
                    .put(JSONObject().put("role", "system").put("content",
                        "Convert the user's idea into a PocketMind automation that this app can actually execute. Return ONLY valid JSON with keys title, trigger, condition, action, scheduleTime, daysOfWeek, batteryBelowPercent, notificationMessage. The ONLY supported action is a local notification: notificationMessage must be a concise reminder describing the requested task, not a claim that PocketMind completed it. Do not invent unsupported actions such as reading tasks, generating summaries, sending messages, making calls, deleting data, or spending money. scheduleTime must be HH:mm 24-hour format; if unspecified use 08:00. daysOfWeek must be an array of Java day numbers Monday=1 through Sunday=7; if unspecified use weekdays [1,2,3,4,5]. batteryBelowPercent must be an integer 0 through 100; use 0 when no battery condition is requested. condition must describe only the supported battery threshold or say Always. Do not claim the automation is running."))
                    .put(JSONObject().put("role", "user").put("content", prompt))
                val reply = withContext(Dispatchers.IO) { provider.complete(config, messages) }
                val raw = reply.content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                val json = JSONObject(raw)
                val draft = AutomationDraft(
                    id = System.currentTimeMillis(),
                    title = json.optString("title").ifBlank { "New automation" }.take(80),
                    trigger = json.optString("trigger").ifBlank { "Not specified" }.take(240),
                    condition = json.optString("condition").ifBlank { "No condition specified" }.take(240),
                    action = json.optString("notificationMessage").ifBlank { json.optString("action") }.ifBlank { "Your scheduled reminder is due." }.take(400),
                    prompt = prompt,
                    scheduleTime = runCatching { LocalTime.parse(json.optString("scheduleTime", "08:00")) }.getOrDefault(LocalTime.of(8, 0)).toString(),
                    daysOfWeek = (json.optJSONArray("daysOfWeek")?.let { days -> (0 until days.length()).map { i -> days.optInt(i) } }
                        ?: listOf(1, 2, 3, 4, 5)).filter { it in 1..7 }.distinct().ifEmpty { listOf(1, 2, 3, 4, 5) },
                    batteryBelowPercent = json.optInt("batteryBelowPercent", 0).coerceIn(0, 100)
                )
                val drafts = listOf(draft) + _state.value.drafts
                saveDrafts(drafts)
                _state.value = _state.value.copy(drafts = drafts, busy = false,
                    status = "AI created a draft. Review it before any scheduling or actions are enabled.")
            } catch (error: Exception) {
                _state.value = _state.value.copy(busy = false,
                    status = "Could not create an AI draft: ${error.message ?: error.javaClass.simpleName}. Check your AI provider settings.")
            }
        }
    }

    private fun loadDrafts(): List<AutomationDraft> = runCatching {
        val array = JSONArray(prefs.getString("drafts", "[]"))
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            AutomationDraft(item.optLong("id"), item.optString("title"), item.optString("trigger"),
                item.optString("condition"), item.optString("action"), item.optString("prompt"),
                item.optString("scheduleTime", "08:00"),
                (0 until (item.optJSONArray("daysOfWeek") ?: JSONArray().put(1).put(2).put(3).put(4).put(5)).length()).map { i -> (item.optJSONArray("daysOfWeek") ?: JSONArray().put(1).put(2).put(3).put(4).put(5)).optInt(i) }.filter { it in 1..7 }.distinct(),
                item.optInt("batteryBelowPercent", 0).coerceIn(0, 100), item.optBoolean("enabled", false))
        }
    }.getOrDefault(emptyList())

    private fun saveDrafts(drafts: List<AutomationDraft>) {
        val array = JSONArray()
        drafts.take(50).forEach { draft ->
            array.put(JSONObject().put("id", draft.id).put("title", draft.title)
                .put("trigger", draft.trigger).put("condition", draft.condition)
                .put("action", draft.action).put("prompt", draft.prompt)
                .put("scheduleTime", draft.scheduleTime).put("daysOfWeek", JSONArray(draft.daysOfWeek))
                .put("batteryBelowPercent", draft.batteryBelowPercent).put("enabled", draft.enabled))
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
