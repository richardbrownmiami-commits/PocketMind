package com.pocketmind.data

import androidx.room.ColumnInfo
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "chat_messages", indices = [Index("createdAt")])
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String,
    val content: String,
    @ColumnInfo(defaultValue = "'provider'") val source: String = "provider",
    val createdAt: Long = System.currentTimeMillis()
)
