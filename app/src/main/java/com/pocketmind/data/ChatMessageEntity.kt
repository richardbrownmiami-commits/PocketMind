package com.pocketmind.data

data class NotificationEntity(
    val id: Long = 0, val packageName: String, val appName: String, val title: String,
    val body: String, val receivedAt: Long, val isRead: Boolean = false
)
data class SmsEntity(
    val id: Long = 0, val address: String, val contactName: String?, val body: String,
    val receivedAt: Long, val messageType: Int = 1, val isRead: Boolean = false
)
data class CallEntity(
    val id: Long = 0, val number: String, val contactName: String?, val date: Long,
    val durationSeconds: Long, val callType: Int
)
data class ChatMessageEntity(
    val id: Long = 0, val role: String, val content: String,
    val createdAt: Long = System.currentTimeMillis()
)
