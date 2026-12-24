package com.pocketmind.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A user-created checklist item shared by the Tasks page and Attention Center. */
@Entity(
    tableName = "attention_tasks",
    indices = [Index(value = ["completed", "createdAt"])]
)
data class AttentionTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    val completed: Boolean = false,
    val completedAt: Long? = null,
    val lastPromptedAt: Long? = null,
    val promptCount: Int = 0
)
