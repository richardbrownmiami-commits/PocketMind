package com.pocketmind.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import android.database.Cursor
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

@Entity(tableName = "tool_log", indices = [Index("createdAt")])
data class ToolLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val toolName: String,
    val arguments: String,
    val resultSummary: String,
    val createdAt: Long = System.currentTimeMillis(),
    val succeeded: Boolean
)

@Entity(tableName = "app_log", indices = [Index("timestamp"), Index("route")])
data class AppLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long, val questionHash: String, val redactedText: String, val route: String,
    val confidence: Double, val reasons: String, val querySpecsJson: String, val sqlText: String,
    val argCount: Int, val resultCount: Int, val answerSource: String, val elapsedMs: Long, val error: String?
)

@Entity(tableName = "task_examples", indices = [Index("taskId"), Index(value = ["normalizedText"], unique = true)])
data class TaskExampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val taskId: String, val normalizedText: String,
    val source: String, val createdAt: Long, val successCount: Int = 0, val failCount: Int = 0
)

@Entity(tableName = "python_query_templates", indices = [Index("taskId"), Index(value = ["normalizedQuestion"], unique = true)])
data class PythonQueryTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: String,
    val normalizedQuestion: String,
    val sql: String,
    val countSql: String,
    val answerTemplate: String,
    val slotSchema: String,
    val createdAt: Long,
    val successfulRuns: Int = 1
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

@DatabaseView(
    viewName = "events",
    value = """
        SELECT id AS event_id, 'notification' AS event_type, receivedAt AS ts,
               appName AS source, NULL AS actor, title, body,
               CASE WHEN isRead=1 THEN 'read' ELSE 'unread' END AS status,
               NULL AS direction, NULL AS duration_s, 'notifications' AS ref_table, id AS ref_id
        FROM notifications
        UNION ALL
        SELECT id, 'sms', receivedAt, NULL, COALESCE(contactName,address), NULL, body,
               CASE WHEN isRead=1 THEN 'read' ELSE 'unread' END,
               CASE WHEN messageType=2 THEN 'outgoing' ELSE 'incoming' END,
               NULL, 'sms', id
        FROM sms
        UNION ALL
        SELECT id, 'call', date, NULL, COALESCE(contactName,number), NULL, NULL,
               CASE WHEN callType=3 THEN 'missed' WHEN callType=2 THEN 'outgoing' ELSE 'answered' END,
               CASE WHEN callType=2 THEN 'outgoing' ELSE 'incoming' END,
               durationSeconds, 'calls', id
        FROM calls
        UNION ALL
        SELECT id, 'reminder', triggerAt, NULL, NULL, title, notes,
               CASE WHEN completed=1 THEN 'completed' ELSE 'pending' END,
               NULL, NULL, 'reminders', id
        FROM reminders
        UNION ALL
        SELECT id, CASE WHEN isTimer=1 THEN 'timer' ELSE 'alarm' END, triggerAt,
               NULL, NULL, label, NULL,
               CASE WHEN enabled=1 THEN 'enabled' ELSE 'disabled' END,
               NULL, NULL, 'alarms', id
        FROM alarms
        UNION ALL
        SELECT id, 'app_log', timestamp, NULL, NULL, redactedText, error, route,
               NULL, elapsedMs, 'app_log', id
        FROM app_log
    """
)
data class EventView(
    @ColumnInfo(name = "event_id") val eventId: Long,
    @ColumnInfo(name = "event_type") val eventType: String,
    val ts: Long,
    val source: String?,
    val actor: String?,
    val title: String?,
    val body: String?,
    val status: String?,
    val direction: String?,
    @ColumnInfo(name = "duration_s") val durationSeconds: Long?,
    @ColumnInfo(name = "ref_table") val refTable: String,
    @ColumnInfo(name = "ref_id") val refId: Long
)

@Dao
interface PocketMindDao {
    @RawQuery
    fun executeCatalogQuery(query: SupportSQLiteQuery): Cursor

    @Query("SELECT DISTINCT appName FROM notifications WHERE appName != '' ORDER BY appName LIMIT 200")
    suspend fun distinctEventSources(): List<String>

    @Query("SELECT actor FROM (SELECT contactName AS actor FROM sms UNION SELECT address AS actor FROM sms UNION SELECT contactName AS actor FROM calls UNION SELECT number AS actor FROM calls) WHERE actor IS NOT NULL AND actor != '' ORDER BY actor LIMIT 500")
    suspend fun distinctEventActors(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTaskExample(item: TaskExampleEntity): Long

    @Query("SELECT * FROM task_examples WHERE taskId = :taskId ORDER BY createdAt DESC LIMIT 100")
    suspend fun taskExamples(taskId: String): List<TaskExampleEntity>

    @Query("SELECT * FROM task_examples ORDER BY createdAt DESC LIMIT 1000")
    suspend fun allTaskExamples(): List<TaskExampleEntity>

    @Query("SELECT * FROM task_examples WHERE normalizedText = :normalizedText LIMIT 1")
    suspend fun findTaskExample(normalizedText: String): TaskExampleEntity?

    @Query("UPDATE task_examples SET successCount = successCount + 1 WHERE id = :id")
    suspend fun incrementTaskExampleSuccess(id: Long)

    @Query("UPDATE task_examples SET failCount = failCount + 1 WHERE id = :id")
    suspend fun incrementTaskExampleFailure(id: Long)

    @Query("DELETE FROM task_examples WHERE id = :id")
    suspend fun deleteTaskExample(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPythonQueryTemplate(item: PythonQueryTemplateEntity): Long

    @Query("SELECT * FROM python_query_templates ORDER BY createdAt DESC LIMIT 200")
    suspend fun pythonQueryTemplates(): List<PythonQueryTemplateEntity>

    @Query("UPDATE python_query_templates SET successfulRuns = successfulRuns + 1 WHERE normalizedQuestion = :normalizedQuestion")
    suspend fun incrementPythonQueryTemplateSuccess(normalizedQuestion: String)

    @Query("SELECT * FROM app_log ORDER BY timestamp DESC LIMIT MIN(:limit, 5000)")
    suspend fun recentAppLogs(limit: Int = 5000): List<AppLogEntity>

    @Query("SELECT COUNT(*) FROM app_log WHERE reasons LIKE '%' || :taskMarker || '%'")
    suspend fun countCatalogTaskUsage(taskMarker: String): Int

    @Insert
    suspend fun insertAppLog(item: AppLogEntity): Long

    @Query("UPDATE app_log SET answerSource = :answerSource WHERE id = (SELECT id FROM app_log WHERE questionHash = :questionHash ORDER BY timestamp DESC, id DESC LIMIT 1)")
    suspend fun updateLatestAppLogAnswerSource(questionHash: String, answerSource: String)

    @Query("DELETE FROM app_log WHERE id NOT IN (SELECT id FROM app_log ORDER BY timestamp DESC, id DESC LIMIT 5000)")
    suspend fun trimAppLog()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertNotification(item: NotificationEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertSms(item: SmsEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertCall(item: CallEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertReminder(item: ReminderEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAlarm(item: AlarmEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertCalc(item: CalcHistoryEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertMemory(item: MemoryEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertToolLog(item: ToolLogEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertChatMessage(item: ChatMessageEntity): Long
    @Query("SELECT * FROM chat_messages ORDER BY createdAt ASC, id ASC") fun observeChatMessages(): Flow<List<ChatMessageEntity>>
    @Query("SELECT * FROM chat_messages WHERE source IN ('user', 'provider') ORDER BY createdAt DESC, id DESC LIMIT MIN(:limit, 100)") suspend fun recentChatMessages(limit: Int = 40): List<ChatMessageEntity>
    @Query("DELETE FROM chat_messages") suspend fun clearChatMessages()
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
        CallFtsEntity::class, MemoryFtsEntity::class, AppLogEntity::class, TaskExampleEntity::class,
        PythonQueryTemplateEntity::class
    ],
    views = [EventView::class],
    version = 7,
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
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN source TEXT NOT NULL DEFAULT 'provider'")
                db.execSQL("CREATE TABLE IF NOT EXISTS app_log (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL, questionHash TEXT NOT NULL, redactedText TEXT NOT NULL, route TEXT NOT NULL, confidence REAL NOT NULL, reasons TEXT NOT NULL, querySpecsJson TEXT NOT NULL, sqlText TEXT NOT NULL, argCount INTEGER NOT NULL, resultCount INTEGER NOT NULL, answerSource TEXT NOT NULL, elapsedMs INTEGER NOT NULL, error TEXT)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_app_log_timestamp ON app_log(timestamp)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_app_log_route ON app_log(route)")
                db.execSQL("CREATE TABLE IF NOT EXISTS task_examples (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, taskId TEXT NOT NULL, normalizedText TEXT NOT NULL, source TEXT NOT NULL, createdAt INTEGER NOT NULL, successCount INTEGER NOT NULL, failCount INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_task_examples_taskId ON task_examples(taskId)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_task_examples_normalizedText ON task_examples(normalizedText)")
                createEventsView(db)
            }
        }
        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createEventsView(db)
            }
        }
        internal val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS python_query_templates (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, taskId TEXT NOT NULL, normalizedQuestion TEXT NOT NULL, sql TEXT NOT NULL, countSql TEXT NOT NULL, answerTemplate TEXT NOT NULL, slotSchema TEXT NOT NULL, createdAt INTEGER NOT NULL, successfulRuns INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_python_query_templates_taskId ON python_query_templates(taskId)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_python_query_templates_normalizedQuestion ON python_query_templates(normalizedQuestion)")
            }
        }
        private fun createEventsView(db: SupportSQLiteDatabase) {
            db.execSQL("DROP VIEW IF EXISTS events")
            db.execSQL("CREATE VIEW events AS SELECT id AS event_id, 'notification' AS event_type, receivedAt AS ts, appName AS source, NULL AS actor, title, body, CASE WHEN isRead=1 THEN 'read' ELSE 'unread' END AS status, NULL AS direction, NULL AS duration_s, 'notifications' AS ref_table, id AS ref_id FROM notifications UNION ALL SELECT id, 'sms', receivedAt, NULL, COALESCE(contactName,address), NULL, body, CASE WHEN isRead=1 THEN 'read' ELSE 'unread' END, CASE WHEN messageType=2 THEN 'outgoing' ELSE 'incoming' END, NULL, 'sms', id FROM sms UNION ALL SELECT id, 'call', date, NULL, COALESCE(contactName,number), NULL, NULL, CASE WHEN callType=3 THEN 'missed' WHEN callType=2 THEN 'outgoing' ELSE 'answered' END, CASE WHEN callType=2 THEN 'outgoing' ELSE 'incoming' END, durationSeconds, 'calls', id FROM calls UNION ALL SELECT id, 'reminder', triggerAt, NULL, NULL, title, notes, CASE WHEN completed=1 THEN 'completed' ELSE 'pending' END, NULL, NULL, 'reminders', id FROM reminders UNION ALL SELECT id, CASE WHEN isTimer=1 THEN 'timer' ELSE 'alarm' END, triggerAt, NULL, NULL, label, NULL, CASE WHEN enabled=1 THEN 'enabled' ELSE 'disabled' END, NULL, NULL, 'alarms', id FROM alarms UNION ALL SELECT id, 'app_log', timestamp, NULL, NULL, redactedText, error, route, NULL, elapsedMs, 'app_log', id FROM app_log")
        }
        @Volatile private var INSTANCE: PocketMindDatabase? = null
        fun get(context: Context): PocketMindDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext, PocketMindDatabase::class.java, "pocketmind.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) { createEventsView(db) }
                    override fun onOpen(db: SupportSQLiteDatabase) { createEventsView(db) }
                }).build().also { INSTANCE = it }
            }

        fun inMemory(context: Context): PocketMindDatabase =
            Room.inMemoryDatabaseBuilder(context, PocketMindDatabase::class.java)
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) { createEventsView(db) }
                })
                .allowMainThreadQueries()
                .build()
    }
}
