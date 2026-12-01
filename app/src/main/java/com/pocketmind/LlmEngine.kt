package com.pocketmind

/** Stable inference boundary for a future on-device llama.cpp implementation. */
interface LlmEngine {
    suspend fun generate(prompt: String): String
}
