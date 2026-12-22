package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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

data class AutomationDraft(
    val id: Long,
    val title: String,
    val trigger: String,
    val condition: String,
    val action: String,
    val prompt: String
)

data class AutomationCenterState(
    val prompt: String = "",
    val drafts: List<AutomationDraft> = emptyList(),
    val busy: Boolean = false,
    val status: String = "Describe a task in your own words. AI will turn it into an automation draft."
)

class AutomationCenterViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("pocketmind_automations", Application.MODE_PRIVATE)
    private val settings = application.getSharedPreferences("agent_settings", Application.MODE_PRIVATE)
    private val keyStore = EncryptedProviderKeyStore(application.applicationContext)
    private val provider = ProviderClient(OkHttpClient())
    private val _state = MutableStateFlow(AutomationCenterState(drafts = loadDrafts()))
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
                        "Convert the user's automation idea into a safe draft. Return ONLY valid JSON with keys title, trigger, condition, action. Keep each value concise. Do not claim the automation is running. If timing is unspecified, say 'Not specified'. Never propose sending messages, making calls, deleting data, or spending money without explicit confirmation."))
                    .put(JSONObject().put("role", "user").put("content", prompt))
                val reply = withContext(Dispatchers.IO) { provider.complete(config, messages) }
                val raw = reply.content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                val json = JSONObject(raw)
                val draft = AutomationDraft(
                    id = System.currentTimeMillis(),
                    title = json.optString("title").ifBlank { "New automation" }.take(80),
                    trigger = json.optString("trigger").ifBlank { "Not specified" }.take(240),
                    condition = json.optString("condition").ifBlank { "No condition specified" }.take(240),
                    action = json.optString("action").ifBlank { "Not specified" }.take(400),
                    prompt = prompt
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
                item.optString("condition"), item.optString("action"), item.optString("prompt"))
        }
    }.getOrDefault(emptyList())

    private fun saveDrafts(drafts: List<AutomationDraft>) {
        val array = JSONArray()
        drafts.take(50).forEach { draft ->
            array.put(JSONObject().put("id", draft.id).put("title", draft.title)
                .put("trigger", draft.trigger).put("condition", draft.condition)
                .put("action", draft.action).put("prompt", draft.prompt))
        }
        prefs.edit().putString("drafts", array.toString()).apply()
    }

    fun deleteDraft(id: Long) {
        val drafts = _state.value.drafts.filterNot { it.id == id }
        saveDrafts(drafts)
        _state.value = _state.value.copy(drafts = drafts, status = "Automation draft deleted.")
    }
}
