package com.pocketmind.data

import android.content.Context
import androidx.room.*

@Entity(tableName = "notifications", indices = [Index("receivedAt")])
data class NotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val appName: String,
    val title: String,
    val body: String,
    val receivedAt: Long,
    val isRead: Boolean = false
)

@Entity(tableName = "sms", indices = [Index("receivedAt"), Index("address")])
data class SmsEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val address: String,
    val contactName: String?,
    val body: String,
    val receivedAt: Long,
    val messageType: Int = 1
)

@Entity(tableName = "calls", indices = [Index("date")])
data class CallEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val number: String,
    val contactName: String?,
    val date: Long,
    val durationSeconds: Long,
    val callType: Int
)

@Entity(tableName = "reminders", indices = [Index("triggerAt")])
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val notes: String = "",
    val triggerAt: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val completed: Boolean = false
)

@Entity(tableName = "alarms", indices = [Index("triggerAt")])
data class AlarmEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    val triggerAt: Long,
    val isTimer: Boolean = false,
    val enabled: Boolean = true
)

@Entity(tableName = "calc_history", indices = [Index("createdAt")])
data class CalcHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val expression: String,
    val result: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "memory", indices = [Index("updatedAt")])
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val key: String,
    val value: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "tool_log", indices = [Index("createdAt")])
data class ToolLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val toolName: String,
    val arguments: String,
    val resultSummary: String,
    val createdAt: Long = System.currentTimeMillis(),
    val succeeded: Boolean
)

@Fts4
@Entity(tableName = "notification_fts")
data class NotificationFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int,
    val title: String,
    val body: String
)

@Fts4
@Entity(tableName = "sms_fts")
data class SmsFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int,
    val address: String,
    val body: String
)

@Fts4
@Entity(tableName = "call_fts")
data class CallFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int,
    val number: String,
    val contactName: String
)

@Fts4
@Entity(tableName = "memory_fts")
data class MemoryFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int,
    val key: String,
    val value: String
)

@Dao
interface PocketMindDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertNotification(item: NotificationEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertSms(item: SmsEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertCall(item: CallEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertReminder(item: ReminderEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAlarm(item: AlarmEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertCalc(item: CalcHistoryEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertMemory(item: MemoryEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertToolLog(item: ToolLogEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun indexNotification(item: NotificationFtsEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun indexSms(item: SmsFtsEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun indexCall(item: CallFtsEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun indexMemory(item: MemoryFtsEntity)

    @Query("SELECT * FROM notifications ORDER BY receivedAt DESC LIMIT :limit")
    suspend fun recentNotifications(limit: Int = 20): List<NotificationEntity>
    @Query("SELECT * FROM sms ORDER BY receivedAt DESC LIMIT :limit")
    suspend fun recentSms(limit: Int = 20): List<SmsEntity>
    @Query("SELECT * FROM calls ORDER BY date DESC LIMIT :limit")
    suspend fun recentCalls(limit: Int = 20): List<CallEntity>
    @Query("SELECT * FROM reminders WHERE completed = 0 ORDER BY triggerAt")
    suspend fun pendingReminders(): List<ReminderEntity>
    @Query("SELECT * FROM alarms WHERE enabled = 1 ORDER BY triggerAt")
    suspend fun enabledAlarms(): List<AlarmEntity>
    @Query("SELECT * FROM memory WHERE `key` = :key LIMIT 1")
    suspend fun findMemory(key: String): MemoryEntity?
    @Query("SELECT * FROM tool_log ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recentToolLog(limit: Int = 50): List<ToolLogEntity>
    @Query("SELECT rowid AS rowId, title, body FROM notification_fts WHERE notification_fts MATCH :query LIMIT 20")
    suspend fun searchNotifications(query: String): List<NotificationFtsEntity>
    @Query("SELECT rowid AS rowId, address, body FROM sms_fts WHERE sms_fts MATCH :query LIMIT 20")
    suspend fun searchSms(query: String): List<SmsFtsEntity>
    @Query("SELECT rowid AS rowId, number, contactName FROM call_fts WHERE call_fts MATCH :query LIMIT 20")
    suspend fun searchCalls(query: String): List<CallFtsEntity>
    @Query("SELECT rowid AS rowId, `key`, value FROM memory_fts WHERE memory_fts MATCH :query LIMIT 20")
    suspend fun searchMemory(query: String): List<MemoryFtsEntity>
}

@Database(
    entities = [
        NotificationEntity::class, SmsEntity::class, CallEntity::class,
        ReminderEntity::class, AlarmEntity::class, CalcHistoryEntity::class,
        MemoryEntity::class, ToolLogEntity::class,
        NotificationFtsEntity::class, SmsFtsEntity::class,
        CallFtsEntity::class, MemoryFtsEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class PocketMindDatabase : RoomDatabase() {
    abstract fun dao(): PocketMindDao

    companion object {
        @Volatile private var INSTANCE: PocketMindDatabase? = null
        fun get(context: Context): PocketMindDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext, PocketMindDatabase::class.java, "pocketmind.db"
                ).build().also { INSTANCE = it }
            }

        fun inMemory(context: Context): PocketMindDatabase =
            Room.inMemoryDatabaseBuilder(context, PocketMindDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}
