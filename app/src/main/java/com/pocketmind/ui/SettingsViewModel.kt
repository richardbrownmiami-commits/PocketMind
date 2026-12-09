package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.EncryptedProviderKeyStore
import com.pocketmind.ProviderClient
import com.pocketmind.ProviderConfig
import com.pocketmind.ProviderKind
import com.pocketmind.catalog.TaskCatalog
import com.pocketmind.catalog.TaskMatcher
import com.pocketmind.catalog.TaskSqlRunner
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.data.TaskExampleEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class CatalogTaskSetting(
    val id: String, val title: String, val kind: String, val examples: List<String>,
    val usageCount: Int, val enabled: Boolean
)

data class SettingsUiState(
    val provider: ProviderKind = ProviderKind.OPENROUTER, val apiKey: String = "", val model: String = "",
    val baseUrl: String = ProviderKind.OPENROUTER.endpoint, val revealKey: Boolean = false,
    val fallbackEnabled: Boolean = true, val fallbackProvider: ProviderKind = ProviderKind.GROQ,
    val fallbackApiKey: String = "", val fallbackModel: String = "",
    val fallbackBaseUrl: String = ProviderKind.GROQ.endpoint,
    val geminiApiKey: String = "", val groqApiKey: String = "", val openrouterApiKey: String = "", val openaiApiKey: String = "",
    val webSearchProvider: String = "DUCKDUCKGO", val webSearchKey: String = "", val braveSearchKey: String = "", val tavilySearchKey: String = "",
    val blockPrivateData: Boolean = true, val redactPersonalData: Boolean = true,
    val status: String = "Settings are stored on this device.",
    val models: List<String> = emptyList(), val loadingModels: Boolean = false
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("agent_settings", Application.MODE_PRIVATE)
    private val keyStore = EncryptedProviderKeyStore(application.applicationContext)
    private val http = OkHttpClient()
    private val dao = PocketMindDatabase.get(application).dao()
    private val _catalogTasks = MutableStateFlow<List<CatalogTaskSetting>>(emptyList())
    val catalogTasks = _catalogTasks.asStateFlow()
    private val _catalogExamplesJson = MutableStateFlow("")
    val catalogExamplesJson = _catalogExamplesJson.asStateFlow()
    private val _catalogStatus = MutableStateFlow("Task catalog is stored locally.")
    val catalogStatus = _catalogStatus.asStateFlow()
    private val _state = MutableStateFlow(load())
    val state = _state.asStateFlow()

    init { viewModelScope.launch { refreshCatalogTasks() } }

    private suspend fun refreshCatalogTasks() {
        runCatching {
            // Validate the packaged JSON on this device, then execute all fixed SQL
            // templates against this install's Room events view (not CI test fixtures).
            val catalog = TaskCatalog.fromAssets(getApplication())
            val sqlErrors = TaskSqlRunner(dao).validateCatalog(catalog)
            require(sqlErrors.isEmpty()) {
                "On-device SQL validation failed: " + sqlErrors.take(5).joinToString("; ")
            }
            val learned = dao.allTaskExamples().filter { it.source == "user" && it.failCount < 3 && it.successCount > it.failCount }
                .groupBy { it.taskId }
            val tasks = catalog.tasks.map { task ->
                CatalogTaskSetting(
                    id = task.id, title = task.title, kind = task.kind,
                    examples = task.examples + learned[task.id].orEmpty().map { it.normalizedText },
                    usageCount = dao.countCatalogTaskUsage("task=" + task.id + ";"),
                    enabled = prefs.getBoolean("catalog_enabled_" + task.id, true)
                )
            }
            catalog to tasks
        }.onSuccess { (catalog, tasks) ->
            _catalogTasks.value = tasks
            _catalogStatus.value = "On-device validation passed: ${catalog.tasks.size} tasks, " +
                "${catalog.tasks.count { it.kind == "sql" } * 2} SQL templates executed against local database."
        }.onFailure {
            _catalogTasks.value = emptyList()
            _catalogStatus.value = "On-device catalog validation failed: " + (it.message ?: "invalid catalog or SQL")
        }
    }

    fun setCatalogTaskEnabled(taskId: String, enabled: Boolean) {
        prefs.edit().putBoolean("catalog_enabled_" + taskId, enabled).apply()
        viewModelScope.launch { refreshCatalogTasks() }
    }

    fun exportCatalogExamples() {
        viewModelScope.launch {
            try {
                val rows = dao.allTaskExamples().filter { it.source == "user" }
                _catalogExamplesJson.value = JSONArray().apply {
                    rows.forEach { row ->
                        put(JSONObject().put("taskId", row.taskId).put("normalizedText", row.normalizedText)
                            .put("successCount", row.successCount).put("failCount", row.failCount))
                    }
                }.toString(2)
                _catalogStatus.value = "Exported " + rows.size + " learned examples."
            } catch (error: Exception) {
                _catalogStatus.value = "Export failed: " + (error.message ?: "invalid data")
            }
        }
    }

    fun importCatalogExamples(json: String) {
        viewModelScope.launch {
            try {
                val catalog = TaskCatalog.fromAssets(getApplication())
                val known = catalog.tasks.map { it.id }.toSet()
                val matcher = TaskMatcher(catalog)
                val rows = JSONArray(json)
                require(rows.length() <= 1000) { "Import is limited to 1000 examples" }
                val validated = ArrayList<TaskExampleEntity>(rows.length())
                val seen = HashSet<String>()
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val taskId = row.getString("taskId")
                    require(taskId in known) { "Unknown task id: " + taskId }
                    val normalized = matcher.normalize(row.getString("normalizedText"))
                    require(normalized.isNotBlank() && normalized.length <= 500) { "Invalid example text" }
                    require(seen.add(normalized)) { "Duplicate normalized example: " + normalized }
                    val success = row.optInt("successCount", 0).coerceIn(0, 100000)
                    val failure = row.optInt("failCount", 0).coerceIn(0, 100000)
                    validated += TaskExampleEntity(
                        taskId = taskId, normalizedText = normalized, source = "user",
                        createdAt = System.currentTimeMillis(), successCount = success, failCount = failure
                    )
                }
                validated.forEach { dao.insertTaskExample(it) }
                refreshCatalogTasks()
                _catalogStatus.value = "Imported " + validated.size + " learned examples."
            } catch (error: Exception) {
                _catalogStatus.value = "Import rejected: " + (error.message ?: "invalid JSON")
            }
        }
    }

    private fun load(): SettingsUiState {
        val provider = runCatching { ProviderKind.valueOf(prefs.getString("provider", "OPENROUTER")!!) }.getOrDefault(ProviderKind.OPENROUTER)
        val fallback = runCatching { ProviderKind.valueOf(prefs.getString("fallback_provider", "GROQ")!!) }.getOrDefault(ProviderKind.GROQ)
        return SettingsUiState(
            provider = provider,
            apiKey = runCatching { keyStore.read(provider.name.lowercase()) ?: keyStore.read("primary").orEmpty() }.getOrDefault(""),
            geminiApiKey = runCatching { keyStore.read("gemini") ?: if (provider == ProviderKind.GEMINI) keyStore.read("primary") else null }.getOrNull().orEmpty(),
            groqApiKey = runCatching { keyStore.read("groq") ?: if (provider == ProviderKind.GROQ) keyStore.read("primary") else null }.getOrNull().orEmpty(),
            openrouterApiKey = runCatching { keyStore.read("openrouter") ?: if (provider == ProviderKind.OPENROUTER) keyStore.read("primary") else null }.getOrNull().orEmpty(),
            openaiApiKey = runCatching { keyStore.read("openai") ?: if (provider == ProviderKind.OPENAI) keyStore.read("primary") else null }.getOrNull().orEmpty(),
            model = prefs.getString("model", "").orEmpty().ifBlank {
                when (provider) {
                    ProviderKind.GEMINI -> "gemini-2.0-flash"
                    ProviderKind.GROQ -> "llama-3.3-70b-versatile"
                    ProviderKind.OPENROUTER -> "meta-llama/llama-3.3-70b-instruct:free"
                    ProviderKind.OPENAI -> "gpt-4o-mini"
                    ProviderKind.CUSTOM -> ""
                }
            },
            baseUrl = prefs.getString("base_url", provider.endpoint).orEmpty().ifBlank { provider.endpoint },
            fallbackEnabled = prefs.getBoolean("fallback_enabled", true), fallbackProvider = fallback,
            fallbackApiKey = runCatching { keyStore.read("fallback") }.getOrNull().orEmpty(),
            fallbackModel = prefs.getString("fallback_model", "").orEmpty(),
            fallbackBaseUrl = prefs.getString("fallback_base_url", fallback.endpoint).orEmpty().ifBlank { fallback.endpoint },
            webSearchProvider = prefs.getString("web_search_provider", "DUCKDUCKGO").orEmpty(),
            webSearchKey = runCatching { keyStore.read("web_search") }.getOrNull().orEmpty(),
            braveSearchKey = runCatching { keyStore.read("web_brave") }.getOrNull().orEmpty(),
            tavilySearchKey = runCatching { keyStore.read("web_tavily") }.getOrNull().orEmpty(),
            blockPrivateData = prefs.getBoolean("block_private_data", true),
            redactPersonalData = prefs.getBoolean("redact_personal_data", true)
        )
    }

    fun edit(change: (SettingsUiState) -> SettingsUiState) { _state.value = change(_state.value) }

    fun selectProvider(provider: ProviderKind) {
        val key = when (provider) {
            ProviderKind.GEMINI -> _state.value.geminiApiKey
            ProviderKind.GROQ -> _state.value.groqApiKey
            ProviderKind.OPENROUTER -> _state.value.openrouterApiKey
            ProviderKind.OPENAI -> _state.value.openaiApiKey
            ProviderKind.CUSTOM -> _state.value.apiKey
        }
        edit { it.copy(provider = provider, apiKey = key, baseUrl = provider.endpoint) }
    }

    fun selectFallbackProvider(provider: ProviderKind) {
        edit { it.copy(fallbackProvider = provider, fallbackBaseUrl = provider.endpoint) }
    }

    fun save() {
        val s = _state.value
        try {
            if (s.apiKey.isNotBlank() && s.model.isNotBlank()) ProviderConfig(s.provider, s.baseUrl, s.model, s.apiKey).validated()
            if (s.fallbackEnabled && s.fallbackApiKey.isNotBlank() && s.fallbackModel.isNotBlank()) ProviderConfig(s.fallbackProvider, s.fallbackBaseUrl, s.fallbackModel, s.fallbackApiKey).validated()
            check(prefs.edit().putString("provider", s.provider.name).putString("model", s.model.trim())
                .putString("base_url", s.baseUrl.trim()).putBoolean("fallback_enabled", s.fallbackEnabled)
                .putString("fallback_provider", s.fallbackProvider.name).putString("fallback_model", s.fallbackModel.trim())
                .putString("fallback_base_url", s.fallbackBaseUrl.trim()).putString("web_search_provider", s.webSearchProvider)
                .putBoolean("block_private_data", s.blockPrivateData).putBoolean("redact_personal_data", s.redactPersonalData).commit())
            saveKey("gemini", s.geminiApiKey); saveKey("groq", s.groqApiKey)
            saveKey("openrouter", s.openrouterApiKey); saveKey("openai", s.openaiApiKey)
            val selectedKey = when (s.provider) {
                ProviderKind.GEMINI -> s.geminiApiKey
                ProviderKind.GROQ -> s.groqApiKey
                ProviderKind.OPENROUTER -> s.openrouterApiKey
                ProviderKind.OPENAI -> s.openaiApiKey
                ProviderKind.CUSTOM -> s.apiKey
            }
            if (selectedKey.isBlank()) keyStore.delete("primary") else keyStore.save("primary", selectedKey.trim())
            if (s.fallbackApiKey.isBlank()) keyStore.delete("fallback") else keyStore.save("fallback", s.fallbackApiKey.trim())
            if (s.webSearchKey.isBlank()) keyStore.delete("web_search") else keyStore.save("web_search", s.webSearchKey.trim())
            saveKey("web_brave", s.braveSearchKey); saveKey("web_tavily", s.tavilySearchKey)
            _state.value = s.copy(status = "Settings saved securely.")
        } catch (e: Exception) {
            _state.value = s.copy(status = "Could not save settings: " + (e.message ?: "invalid configuration"))
        }
    }

    private fun saveKey(name: String, value: String) { if (value.isBlank()) keyStore.delete(name) else keyStore.save(name, value.trim()) }

    fun testConnection() {
        val s = _state.value
        viewModelScope.launch {
            _state.value = s.copy(status = "Testing provider connection…")
            try {
                val config = ProviderConfig(s.provider, s.baseUrl, s.model, s.apiKey).validated()
                val messages = JSONArray().put(JSONObject().put("role", "user").put("content", "Reply with OK."))
                val reply = withContext(Dispatchers.IO) { ProviderClient(http).complete(config, messages) }
                _state.value = _state.value.copy(status = if (reply.content.isNotBlank()) "Connection successful." else "Connected; provider returned an empty reply.")
            } catch (e: Exception) {
                _state.value = _state.value.copy(status = "Connection failed: " + (e.message ?: e.javaClass.simpleName))
                prefs.edit().putString("last_provider_error", e.message ?: e.javaClass.simpleName).apply()
            }
        }
    }

    fun loadOpenRouterModels() {
        val s = _state.value
        if (s.provider != ProviderKind.OPENROUTER || s.apiKey.isBlank()) {
            edit { it.copy(status = "Enter an OpenRouter API key to load models.") }; return
        }
        viewModelScope.launch {
            _state.value = s.copy(loadingModels = true, status = "Loading tool-capable OpenRouter models…")
            try {
                val found = withContext(Dispatchers.IO) {
                    val req = Request.Builder().url(s.baseUrl.trimEnd('/') + "/models").header("Authorization", "Bearer " + s.apiKey).get().build()
                    http.newCall(req).execute().use { response ->
                        if (!response.isSuccessful) error("Models request HTTP " + response.code)
                        val data = JSONObject(response.body?.string().orEmpty()).optJSONArray("data") ?: JSONArray()
                        buildList {
                            for (i in 0 until data.length()) {
                                val item = data.optJSONObject(i) ?: continue
                                val supported = item.optJSONArray("supported_parameters") ?: JSONArray()
                                if ((0 until supported.length()).any { supported.optString(it) == "tools" }) {
                                    val id = item.optString("id")
                                    if (id.isNotBlank()) add(id)
                                }
                            }
                        }.take(100)
                    }
                }
                _state.value = _state.value.copy(models = found, loadingModels = false,
                    status = "Loaded " + found.size + " tool-capable models. You can also enter a model ID manually.")
            } catch (e: Exception) {
                _state.value = _state.value.copy(loadingModels = false,
                    status = "Model discovery failed: " + (e.message ?: "unknown error").take(140) + ". Enter a model ID manually.")
            }
        }
    }
}
