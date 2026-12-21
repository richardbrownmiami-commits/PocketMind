package com.pocketmind.ui

import android.app.Application
import java.io.File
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
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class SettingsUiState(
    val provider: ProviderKind = ProviderKind.OPENROUTER, val apiKey: String = "", val model: String = "",
    val baseUrl: String = ProviderKind.OPENROUTER.endpoint, val customBaseUrl: String = "", val customApiKey: String = "", val revealKey: Boolean = false,
    val fallbackEnabled: Boolean = true, val fallbackProvider: ProviderKind = ProviderKind.GROQ,
    val fallbackApiKey: String = "", val fallbackModel: String = "",
    val fallbackBaseUrl: String = ProviderKind.GROQ.endpoint,
    val geminiApiKey: String = "", val groqApiKey: String = "", val openrouterApiKey: String = "", val openaiApiKey: String = "",
    val webSearchProvider: String = "DUCKDUCKGO", val webSearchKey: String = "", val braveSearchKey: String = "", val tavilySearchKey: String = "",
    val blockPrivateData: Boolean = true, val redactPersonalData: Boolean = true,
    val status: String = "Settings are stored on this device.",
    val models: List<String> = emptyList(), val loadingModels: Boolean = false,
    val databaseBytes: Long = 0L, val attachmentBytes: Long = 0L, val cacheBytes: Long = 0L,
    val refreshingStorage: Boolean = false, val storageStatus: String = "Storage information has not been refreshed.",
    val chatWallpaperUri: String = ""
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("agent_settings", Application.MODE_PRIVATE)
    private val keyStore = EncryptedProviderKeyStore(application.applicationContext)
    private val http = OkHttpClient()
    private val _state = MutableStateFlow(load())
    val state = _state.asStateFlow()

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
            customBaseUrl = prefs.getString("custom_base_url", if (provider == ProviderKind.CUSTOM) prefs.getString("base_url", "").orEmpty() else "").orEmpty(),
            customApiKey = runCatching { keyStore.read("custom") ?: if (provider == ProviderKind.CUSTOM) keyStore.read("primary") else null }.getOrNull().orEmpty(),
            fallbackEnabled = prefs.getBoolean("fallback_enabled", true), fallbackProvider = fallback,
            fallbackApiKey = runCatching { keyStore.read("fallback") }.getOrNull().orEmpty(),
            fallbackModel = prefs.getString("fallback_model", "").orEmpty(),
            fallbackBaseUrl = prefs.getString("fallback_base_url", fallback.endpoint).orEmpty().ifBlank { fallback.endpoint },
            webSearchProvider = prefs.getString("web_search_provider", "DUCKDUCKGO").orEmpty(),
            webSearchKey = runCatching { keyStore.read("web_search") }.getOrNull().orEmpty(),
            braveSearchKey = runCatching { keyStore.read("web_brave") }.getOrNull().orEmpty(),
            tavilySearchKey = runCatching { keyStore.read("web_tavily") }.getOrNull().orEmpty(),
            blockPrivateData = prefs.getBoolean("block_private_data", true),
            redactPersonalData = prefs.getBoolean("redact_personal_data", true),
            chatWallpaperUri = prefs.getString("chat_wallpaper_uri", "").orEmpty()
        )
    }

    fun edit(change: (SettingsUiState) -> SettingsUiState) { _state.value = change(_state.value) }

    fun setChatWallpaper(uri: String?) {
        prefs.edit().putString("chat_wallpaper_uri", uri).apply()
        _state.value = _state.value.copy(
            chatWallpaperUri = uri.orEmpty(),
            status = if (uri.isNullOrBlank()) "Chat wallpaper removed." else "Chat wallpaper saved."
        )
    }

    fun selectProvider(provider: ProviderKind) { edit { selectProviderState(it, provider) } }

    fun selectFallbackProvider(provider: ProviderKind) {
        edit { it.copy(fallbackProvider = provider, fallbackBaseUrl = provider.endpoint) }
    }

    fun save() {
        val s = _state.value
        try {
            if (s.apiKey.isNotBlank() && s.model.isNotBlank()) ProviderConfig(s.provider, s.baseUrl, s.model, s.apiKey).validated()
            if (s.fallbackEnabled && s.fallbackApiKey.isNotBlank() && s.fallbackModel.isNotBlank()) ProviderConfig(s.fallbackProvider, s.fallbackBaseUrl, s.fallbackModel, s.fallbackApiKey).validated()
            check(prefs.edit().putString("provider", s.provider.name).putString("model", s.model.trim())
                .putString("base_url", s.baseUrl.trim()).putString("custom_base_url", s.customBaseUrl.trim()).putBoolean("fallback_enabled", s.fallbackEnabled)
                .putString("fallback_provider", s.fallbackProvider.name).putString("fallback_model", s.fallbackModel.trim())
                .putString("fallback_base_url", s.fallbackBaseUrl.trim()).putString("web_search_provider", s.webSearchProvider)
                .putBoolean("block_private_data", s.blockPrivateData).putBoolean("redact_personal_data", s.redactPersonalData).commit())
            saveKey("gemini", s.geminiApiKey); saveKey("groq", s.groqApiKey)
            saveKey("openrouter", s.openrouterApiKey); saveKey("openai", s.openaiApiKey); saveKey("custom", s.customApiKey)
            val selectedKey = when (s.provider) {
                ProviderKind.GEMINI -> s.geminiApiKey
                ProviderKind.GROQ -> s.groqApiKey
                ProviderKind.OPENROUTER -> s.openrouterApiKey
                ProviderKind.OPENAI -> s.openaiApiKey
                ProviderKind.CUSTOM -> s.customApiKey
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


    fun refreshStorage() {
        val current = _state.value
        _state.value = current.copy(refreshingStorage = true)
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            fun sizeOf(file: File): Long = runCatching {
                if (!file.exists()) 0L else if (file.isFile) file.length()
                else file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            }.getOrDefault(0L)
            val database = context.getDatabasePath("pocketmind.db")
            val databaseSize = sizeOf(database) + sizeOf(File(database.path + "-wal")) + sizeOf(File(database.path + "-shm"))
            val attachmentsSize = sizeOf(File(context.filesDir, "attachments"))
            val cacheSize = sizeOf(context.cacheDir)
            _state.value = _state.value.copy(
                databaseBytes = databaseSize,
                attachmentBytes = attachmentsSize,
                cacheBytes = cacheSize,
                refreshingStorage = false,
                storageStatus = "Storage totals include SQLite journal files. Cache cleanup never touches saved data."
            )
        }
    }

    fun clearCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val cache = getApplication<Application>().cacheDir
            val deleted = runCatching {
                cache.listFiles()?.sumOf { entry ->
                    val before = if (entry.isFile) entry.length() else entry.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    entry.deleteRecursively()
                    before
                } ?: 0L
            }
            refreshStorage()
            _state.value = _state.value.copy(
                storageStatus = deleted.fold(
                    onSuccess = { "Cleared ${formatStorageSize(it)} of temporary cache. Saved data was not changed." },
                    onFailure = { "Could not clear cache: ${it.message ?: "unknown error"}" }
                )
            )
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

internal fun selectProviderState(state: SettingsUiState, provider: ProviderKind): SettingsUiState {
    val key = when (provider) {
        ProviderKind.GEMINI -> state.geminiApiKey
        ProviderKind.GROQ -> state.groqApiKey
        ProviderKind.OPENROUTER -> state.openrouterApiKey
        ProviderKind.OPENAI -> state.openaiApiKey
        ProviderKind.CUSTOM -> state.customApiKey
    }
    return state.copy(
        provider = provider,
        apiKey = key,
        baseUrl = if (provider == ProviderKind.CUSTOM) state.customBaseUrl else provider.endpoint
    )
}
