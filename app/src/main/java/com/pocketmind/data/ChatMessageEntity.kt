package com.pocketmind.data

/**
 * Chat transcript row stored in the Chat Messages worksheet.
 * IDs are allocated by the workbook repository.
 */
data class ChatMessageEntity(
    val id: Long = 0,
    val role: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis()
)
