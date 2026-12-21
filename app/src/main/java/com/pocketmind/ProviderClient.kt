package com.pocketmind

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ProviderKind(val endpoint: String) {
    OPENROUTER("https://openrouter.ai/api/v1"),
    GEMINI("https://generativelanguage.googleapis.com/v1beta/openai/"),
    GROQ("https://api.groq.com/openai/v1"),
    OPENAI("https://api.openai.com/v1"),
    CUSTOM("")
}

data class ProviderConfig(
    val kind: ProviderKind,
    val baseUrl: String = kind.endpoint,
    val model: String,
    val apiKey: String
) {
    fun validated(): ProviderConfig {
        require(model.isNotBlank() && model.length <= 160) { "Invalid model" }
        require(apiKey.isNotBlank() && apiKey.length <= 512) { "Invalid API key" }
        require(baseUrl.length <= 512) { "Provider URL too long" }
        val uri = URI(baseUrl)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) {
            "Provider URL must use HTTPS and contain a host only"
        }
        return copy(baseUrl = baseUrl.trimEnd('/') + "/")
    }
}

data class ProviderToolCall(val id: String, val name: String, val arguments: JSONObject)
data class ProviderReply(val content: String, val toolCalls: List<ProviderToolCall>)

object ProviderToolCallParser {
    fun parse(body: JSONObject): ProviderReply {
        val message = body.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        val content = message.optString("content", "")
        val calls = mutableListOf<ProviderToolCall>()
        val structured = message.optJSONArray("tool_calls")
        if (structured != null) for (i in 0 until structured.length()) {
            val call = structured.getJSONObject(i)
            val fn = call.getJSONObject("function")
            calls += ProviderToolCall(call.optString("id", ""), safeName(fn.getString("name")),
                JSONObject(fn.getString("arguments")))
        }
        val legacy = message.optJSONObject("function_call")
        if (legacy != null) calls += ProviderToolCall("", safeName(legacy.getString("name")),
            JSONObject(legacy.getString("arguments")))
        return ProviderReply(content, calls)
    }

    private fun safeName(name: String): String {
        require(name.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,63}"))) { "Invalid tool name" }
        return name
    }
}

class ProviderHttpException(val statusCode: Int, message: String) : IOException(message)

class ProviderClient(
    private val http: OkHttpClient = OkHttpClient(),
    private val pause: suspend (Long) -> Unit = { delay(it) }
) : CompletionGateway {
    override suspend fun complete(
        primary: ProviderConfig,
        messages: JSONArray,
        tools: JSONArray?,
        fallback: List<ProviderConfig>
    ): ProviderReply {
        val configs = (listOf(primary) + fallback).map { it.validated() }
        var last: Exception? = null
        for (config in configs) {
            try {
                return requestWithRetry(config, messages, tools)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                last = e
            }
        }
        throw last ?: IOException("Provider request failed")
    }

    suspend fun complete(primary: ProviderConfig, messages: JSONArray): ProviderReply = complete(primary, messages, null, emptyList())

    suspend fun complete(primary: ProviderConfig, messages: JSONArray, fallback: ProviderConfig?): ProviderReply = complete(primary, messages, null, listOfNotNull(fallback))

    private suspend fun requestWithRetry(
        config: ProviderConfig, messages: JSONArray, tools: JSONArray?
    ): ProviderReply {
        for (attempt in 0..1) {
            try {
                return request(config, messages, tools)
            } catch (e: ProviderHttpException) {
                if (e.statusCode == 429 && attempt == 0) pause(500L) else throw e
            }
        }
        throw IOException("Provider retry exhausted")
    }

    private suspend fun request(
        config: ProviderConfig, messages: JSONArray, tools: JSONArray?
    ): ProviderReply = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("model", config.model).put("messages", messages)
        if (tools != null) payload.put("tools", tools)
        val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder().url(config.baseUrl + "chat/completions")
            .header("Authorization", "Bearer ${config.apiKey}")
            .post(body).build()
        val call = http.newCall(req)
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            val text = it.body?.string().orEmpty()
                            if (!it.isSuccessful) throw ProviderHttpException(it.code, "Provider HTTP ${it.code}")
                            val reply = try { ProviderToolCallParser.parse(JSONObject(text)) }
                                catch (e: JSONException) { throw IOException("Invalid provider response", e) }
                            if (continuation.isActive) continuation.resume(reply)
                        }
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }
    }
}

class EncryptedProviderKeyStore(context: Context, private val keyProvider: () -> SecretKey = { createAndroidKey("pocketmind_provider_aes") }) {
    private val prefs = context.getSharedPreferences("provider_keys", Context.MODE_PRIVATE)
    private val alias = "pocketmind_provider_aes"

    fun save(provider: String, value: String) {
        require(provider.matches(Regex("[a-zA-Z0-9_-]{1,64}")))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        check(prefs.edit().putString(provider, Base64.encodeToString(packed, Base64.NO_WRAP)).commit())
    }

    fun read(provider: String): String? {
        val encoded = prefs.getString(provider, null) ?: return null
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        require(packed.size > 12) { "Encrypted key data is truncated" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(128, packed.copyOfRange(0, 12)))
        return String(cipher.doFinal(packed.copyOfRange(12, packed.size)), Charsets.UTF_8)
    }

    fun delete(provider: String) { prefs.edit().remove(provider).apply() }

}

private fun createAndroidKey(alias: String): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(alias, null) as? SecretKey)?.let { return it }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    generator.init(KeyGenParameterSpec.Builder(alias,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setRandomizedEncryptionRequired(true)
        .build())
    return generator.generateKey()
}
