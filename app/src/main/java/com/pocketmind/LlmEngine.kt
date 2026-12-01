package com.pocketmind

/** Backend contract for future local or remote inference implementations. */
interface LlmEngine {
    suspend fun generate(prompt: String): String
}
