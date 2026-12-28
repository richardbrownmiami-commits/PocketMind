package com.pocketmind.presentation

import android.content.Context
import org.json.JSONObject

enum class PresentationLanguage(val assetFile: String, val displayName: String) {
    ENGLISH("presentation/en.json", "English"),
    HINDI("presentation/hi.json", "हिन्दी"),
    HINGLISH("presentation/hinglish.json", "Hinglish")
}

data class PresentationPack(
    val language: PresentationLanguage,
    val schemaVersion: Int,
    val translations: Map<String, String>,
    val vocabulary: Map<String, List<String>>,
    val templates: Map<String, List<String>>
)

object PresentationLibrary {
    fun load(context: Context, language: PresentationLanguage): PresentationPack {
        val json = context.assets.open(language.assetFile).bufferedReader(Charsets.UTF_8).use { it.readText() }
        return fromJson(language, json)
    }

    internal fun fromJson(language: PresentationLanguage, source: String): PresentationPack {
        val root = JSONObject(source)
        require(root.optInt("schemaVersion") == 1) { "Unsupported presentation pack schema" }
        return PresentationPack(
            language = language,
            schemaVersion = root.getInt("schemaVersion"),
            translations = root.getJSONObject("translations").toStringMap(),
            vocabulary = root.getJSONObject("vocabulary").toStringListMap(),
            templates = root.getJSONObject("templates").toStringListMap()
        )
    }

    fun variants(pack: PresentationPack, key: String, values: Map<String, String> = emptyMap()): List<String> {
        return pack.templates[key].orEmpty().map { template ->
            PLACEHOLDER.replace(template) { match -> values[match.groupValues[1]] ?: match.value }
        }
    }

    private fun JSONObject.toStringMap(): Map<String, String> = buildMap {
        val keys = keys()
        while (keys.hasNext()) {
            val key = keys.next()
            put(key, optString(key))
        }
    }

    private fun JSONObject.toStringListMap(): Map<String, List<String>> = buildMap {
        val keys = keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val array = optJSONArray(key) ?: continue
            put(key, buildList {
                for (index in 0 until array.length()) {
                    val value = array.optString(index)
                    if (value.isNotBlank()) add(value)
                }
            })
        }
    }

    private val PLACEHOLDER = Regex("\\{([a-zA-Z][a-zA-Z0-9_]*)\\}")
}
