package com.pocketmind.data

data class ChatMessageEntity(
    val id: Long = 0,
    val role: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis()
)
