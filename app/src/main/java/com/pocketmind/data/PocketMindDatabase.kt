package com.pocketmind.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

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

@Entity(tableName = "sms", indices = [Index("receivedAt"), Index("address"), Index("address", "receivedAt")])
data class SmsEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val address: String,
    val contactName: String?,
    val body: String,
    val receivedAt: Long,
    val messageType: Int = 1,
    val isRead: Boolean = false
)

@Entity(tableName = "calls", indices = [Index("date"), Index("number", "date")])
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


@Entity(tableName = "learning_examples", indices = [Index("createdAt")])
data class LearningExampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tokens: String,
    val intent: String,
    val createdAt: Long = System.currentTimeMillis()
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

@Fts4(contentEntity = NotificationEntity::class)
@Entity(tableName = "notification_fts")
data class NotificationFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int,
    val packageName: String,
    val appName: String,
    val title: String,
    val body: String
)

@Fts4(contentEntity = SmsEntity::class)
@Entity(tableName = "sms_fts")
data class SmsFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int,
    val address: String,
    val contactName: String?,
    val body: String
)

@Fts4(contentEntity = CallEntity::class)
@Entity(tableName = "call_fts")
data class CallFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int,
    val number: String,
    val contactName: String?
)

@Fts4(contentEntity = MemoryEntity::class)
@Entity(tableName = "memory_fts")
data class MemoryFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int,
    @ColumnInfo(name = "key") val key: String,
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
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertLearningExample(item: LearningExampleEntity): Long
    @Query("SELECT * FROM reminders ORDER BY triggerAt ASC, id ASC") fun observeReminders(): Flow<List<ReminderEntity>>
    @Query("SELECT * FROM alarms ORDER BY triggerAt ASC, id ASC") fun observeAlarms(): Flow<List<AlarmEntity>>
    @Query("SELECT * FROM memory ORDER BY updatedAt DESC, id DESC") fun observeMemories(): Flow<List<MemoryEntity>>
    @Query("UPDATE reminders SET completed = :completed WHERE id = :id") suspend fun setReminderCompleted(id: Long, completed: Boolean)
    @Query("DELETE FROM reminders WHERE id = :id") suspend fun deleteReminder(id: Long)
    @Query("UPDATE alarms SET enabled = :enabled WHERE id = :id") suspend fun setAlarmEnabled(id: Long, enabled: Boolean)
    @Query("DELETE FROM alarms WHERE id = :id") suspend fun deleteAlarm(id: Long)
    @Query("DELETE FROM memory WHERE id = :id") suspend fun deleteMemoryById(id: Long)
    @Query("DELETE FROM memory") suspend fun clearMemories()
    @Query("SELECT * FROM learning_examples ORDER BY createdAt DESC, id DESC LIMIT 80") suspend fun recentLearningExamples(): List<LearningExampleEntity>
    @Query("DELETE FROM learning_examples WHERE id NOT IN (SELECT id FROM learning_examples ORDER BY createdAt DESC, id DESC LIMIT 80)") suspend fun trimLearningExamples()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertChatMessage(item: ChatMessageEntity): Long
    @Query("SELECT * FROM chat_messages WHERE id < :beforeId ORDER BY id DESC LIMIT :limit") suspend fun chatMessagesBefore(beforeId: Long, limit: Int = 100): List<ChatMessageEntity>
    @Query("UPDATE chat_messages SET content = :content WHERE id = :id") suspend fun updateChatMessageContent(id: Long, content: String)
    @Query("SELECT * FROM chat_messages ORDER BY createdAt ASC, id ASC") fun observeChatMessages(): Flow<List<ChatMessageEntity>>
    @Query("SELECT * FROM chat_messages ORDER BY createdAt DESC, id DESC LIMIT MIN(:limit, 100)") suspend fun recentChatMessages(limit: Int = 40): List<ChatMessageEntity>
    @Query("DELETE FROM chat_messages") suspend fun clearChatMessages()
    @Query("UPDATE notifications SET isRead = 1 WHERE id = :id") suspend fun markNotificationRead(id: Long)
    @Query("UPDATE sms SET isRead = 1 WHERE id = :id") suspend fun markSmsRead(id: Long)
    @Update suspend fun updateNotification(item: NotificationEntity)
    @Update suspend fun updateSms(item: SmsEntity)
    @Update suspend fun updateCall(item: CallEntity)
    @Update suspend fun updateMemory(item: MemoryEntity)
    @Delete suspend fun deleteNotification(item: NotificationEntity)
    @Delete suspend fun deleteSms(item: SmsEntity)
    @Delete suspend fun deleteCall(item: CallEntity)
    @Delete suspend fun deleteMemory(item: MemoryEntity)

    @Query("SELECT COUNT(*) FROM notifications") suspend fun countNotifications(): Int
    @Query("SELECT COUNT(*) FROM notifications WHERE isRead = 0") suspend fun countUnreadNotifications(): Int
    @Query("SELECT COUNT(*) FROM sms") suspend fun countSms(): Int
    @Query("SELECT COUNT(*) FROM sms WHERE isRead = 0") suspend fun countUnreadSms(): Int
    @Query("SELECT COUNT(*) FROM calls") suspend fun countCalls(): Int
    @Query("SELECT COUNT(*) FROM notifications") fun observeNotificationCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM sms") fun observeSmsCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM calls") fun observeCallCount(): Flow<Int>
    @Query("SELECT * FROM notifications ORDER BY receivedAt DESC LIMIT 50") fun observeInboxNotifications(): Flow<List<NotificationEntity>>
    @Query("SELECT * FROM sms ORDER BY receivedAt DESC LIMIT 50") fun observeInboxSms(): Flow<List<SmsEntity>>
    @Query("SELECT * FROM calls ORDER BY date DESC LIMIT 50") fun observeInboxCalls(): Flow<List<CallEntity>>
    @Query("SELECT * FROM sms WHERE address = :address AND receivedAt = :date LIMIT 1") suspend fun findSmsByAddressAndDate(address: String, date: Long): SmsEntity?
    @Query("SELECT * FROM calls WHERE number = :number AND date = :date LIMIT 1") suspend fun findCallByNumberAndDate(number: String, date: Long): CallEntity?
    @Query("SELECT EXISTS(SELECT 1 FROM notifications WHERE packageName = :packageName AND receivedAt = :receivedAt AND title = :title AND body = :body)") suspend fun hasNotification(packageName: String, receivedAt: Long, title: String, body: String): Boolean

    @Query("SELECT * FROM notifications ORDER BY receivedAt DESC LIMIT MIN(:limit, 20)")
    suspend fun recentNotifications(limit: Int = 20): List<NotificationEntity>
    @Query("SELECT * FROM sms ORDER BY receivedAt DESC LIMIT MIN(:limit, 20)")
    suspend fun recentSms(limit: Int = 20): List<SmsEntity>
    @Query("SELECT EXISTS(SELECT 1 FROM sms WHERE address = :address AND receivedAt = :receivedAt AND body = :body)")
    suspend fun hasSms(address: String, receivedAt: Long, body: String): Boolean
    @Query("SELECT EXISTS(SELECT 1 FROM calls WHERE number = :number AND date = :date)")
    suspend fun hasCall(number: String, date: Long): Boolean
    @Query("SELECT * FROM calls ORDER BY date DESC LIMIT MIN(:limit, 20)")
    suspend fun recentCalls(limit: Int = 20): List<CallEntity>
    @Query("SELECT * FROM reminders WHERE completed = 0 ORDER BY triggerAt LIMIT 20")
    suspend fun pendingReminders(): List<ReminderEntity>
    @Query("UPDATE reminders SET completed = 1 WHERE id = :id") suspend fun completeReminder(id: Long)
    @Query("SELECT * FROM alarms WHERE enabled = 1 ORDER BY triggerAt LIMIT 20")
    suspend fun enabledAlarms(): List<AlarmEntity>
    @Query("UPDATE alarms SET enabled = 0 WHERE id = :id") suspend fun disableAlarm(id: Long)
    @Query("SELECT * FROM calc_history ORDER BY createdAt DESC LIMIT MIN(:limit, 20)")
    suspend fun recentCalcHistory(limit: Int = 20): List<CalcHistoryEntity>
    @Query("SELECT * FROM memory WHERE `key` = :key LIMIT 1")
    suspend fun findMemory(key: String): MemoryEntity?
    @Query("SELECT * FROM tool_log ORDER BY createdAt DESC LIMIT MIN(:limit, 50)")
    suspend fun recentToolLog(limit: Int = 50): List<ToolLogEntity>

    @Query("""
        SELECT s.* FROM sms s
        WHERE (:sender IS NULL OR s.address LIKE '%' || :sender || '%' OR s.contactName LIKE '%' || :sender || '%')
          AND (:since IS NULL OR s.receivedAt >= :since)
          AND (:until IS NULL OR s.receivedAt <= :until)
          AND (:unread IS NULL OR (:unread = 1 AND s.isRead = 0) OR (:unread = 0 AND s.isRead = 1))
          AND (:q IS NULL OR s.body LIKE '%' || :q || '%' OR s.address LIKE '%' || :q || '%' OR COALESCE(s.contactName, '') LIKE '%' || :q || '%')
        ORDER BY s.receivedAt DESC LIMIT 20
    """)
    suspend fun filterSms(sender: String?, since: Long?, until: Long?, q: String?, unread: Boolean?): List<SmsEntity>

    @Query("""
        SELECT COUNT(*) FROM sms s
        WHERE (:sender IS NULL OR s.address LIKE '%' || :sender || '%' OR s.contactName LIKE '%' || :sender || '%')
          AND (:since IS NULL OR s.receivedAt >= :since)
          AND (:until IS NULL OR s.receivedAt <= :until)
          AND (:unread IS NULL OR (:unread = 1 AND s.isRead = 0) OR (:unread = 0 AND s.isRead = 1))
          AND (:q IS NULL OR s.body LIKE '%' || :q || '%' OR s.address LIKE '%' || :q || '%' OR COALESCE(s.contactName, '') LIKE '%' || :q || '%')
    """)
    suspend fun countFilteredSms(sender: String?, since: Long?, until: Long?, q: String?, unread: Boolean?): Int

    @Query("""
        SELECT c.* FROM calls c
        WHERE (:type IS NULL OR c.callType = :type)
          AND (:contact IS NULL OR c.contactName LIKE '%' || :contact || '%' OR c.number LIKE '%' || :contact || '%')
          AND (:since IS NULL OR c.date >= :since)
          AND (:until IS NULL OR c.date <= :until)
        ORDER BY c.date DESC LIMIT 20
    """)
    suspend fun filterCalls(type: Int?, contact: String?, since: Long?, until: Long?): List<CallEntity>

    @Query("SELECT COUNT(*) FROM calls WHERE (:type IS NULL OR callType = :type) AND (:contact IS NULL OR contactName LIKE '%' || :contact || '%' OR number LIKE '%' || :contact || '%') AND (:since IS NULL OR date >= :since) AND (:until IS NULL OR date <= :until)")
    suspend fun countFilteredCalls(type: Int?, contact: String?, since: Long?, until: Long?): Int

    @Query("""
        SELECT n.* FROM notifications n
        WHERE (:app IS NULL OR n.appName LIKE '%' || :app || '%' OR n.packageName LIKE '%' || :app || '%')
          AND (:since IS NULL OR n.receivedAt >= :since)
          AND (:until IS NULL OR n.receivedAt <= :until)
          AND (:unread IS NULL OR (:unread = 1 AND n.isRead = 0) OR (:unread = 0 AND n.isRead = 1))
        ORDER BY n.receivedAt DESC LIMIT 20
    """)
    suspend fun filterNotifications(app: String?, since: Long?, until: Long?, unread: Boolean?): List<NotificationEntity>

    @Query("SELECT COUNT(*) FROM notifications WHERE (:app IS NULL OR appName LIKE '%' || :app || '%' OR packageName LIKE '%' || :app || '%') AND (:since IS NULL OR receivedAt >= :since) AND (:until IS NULL OR receivedAt <= :until) AND (:unread IS NULL OR (:unread = 1 AND isRead = 0) OR (:unread = 0 AND isRead = 1))")
    suspend fun countFilteredNotifications(app: String?, since: Long?, until: Long?, unread: Boolean?): Int

    @Query("SELECT s.* FROM sms s JOIN sms_fts ON s.id = sms_fts.rowid WHERE sms_fts MATCH :q ORDER BY s.receivedAt DESC LIMIT 20")
    suspend fun searchSms(q: String): List<SmsEntity>
    @Query("SELECT n.* FROM notifications n JOIN notification_fts ON n.id = notification_fts.rowid WHERE notification_fts MATCH :q ORDER BY n.receivedAt DESC LIMIT 20")
    suspend fun searchNotifications(q: String): List<NotificationEntity>
    @Query("SELECT c.* FROM calls c JOIN call_fts ON c.id = call_fts.rowid WHERE call_fts MATCH :q ORDER BY c.date DESC LIMIT 20")
    suspend fun searchCalls(q: String): List<CallEntity>
    @Query("SELECT m.* FROM memory m JOIN memory_fts ON m.id = memory_fts.rowid WHERE memory_fts MATCH :q ORDER BY m.updatedAt DESC LIMIT 20")
    suspend fun searchMemory(q: String): List<MemoryEntity>
}

@Database(
    entities = [
        NotificationEntity::class, SmsEntity::class, CallEntity::class,
        ReminderEntity::class, AlarmEntity::class, CalcHistoryEntity::class,
        MemoryEntity::class, ToolLogEntity::class, ChatMessageEntity::class,
        NotificationFtsEntity::class, SmsFtsEntity::class,
        CallFtsEntity::class, MemoryFtsEntity::class, LearningExampleEntity::class
    ],
    version = 5,
    exportSchema = true
)
abstract class PocketMindDatabase : RoomDatabase() {
    abstract fun dao(): PocketMindDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS chat_messages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, createdAt INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_chat_messages_createdAt ON chat_messages(createdAt)")
            }
        }

        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_sms_address_receivedAt ON sms(address, receivedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_calls_number_date ON calls(number, date)")
            }
        }

        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) { db.execSQL("ALTER TABLE sms ADD COLUMN isRead INTEGER NOT NULL DEFAULT 0") }
        }
        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS learning_examples (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, tokens TEXT NOT NULL, intent TEXT NOT NULL, createdAt INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_learning_examples_createdAt ON learning_examples(createdAt)")
            }
        }
        @Volatile private var INSTANCE: PocketMindDatabase? = null
        fun get(context: Context): PocketMindDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext, PocketMindDatabase::class.java, "pocketmind.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).build().also { INSTANCE = it }
            }

        fun inMemory(context: Context): PocketMindDatabase =
            Room.inMemoryDatabaseBuilder(context, PocketMindDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}
