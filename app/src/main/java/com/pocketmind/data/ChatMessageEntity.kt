package com.pocketmind.data

data class ChatMessageEntity(
    val role: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis()
)
