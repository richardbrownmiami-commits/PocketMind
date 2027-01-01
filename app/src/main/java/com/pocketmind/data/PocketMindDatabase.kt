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
    val completed: Boolean = false,
    val firedAt: Long? = null
)

@Entity(tableName = "alarms", indices = [Index("triggerAt"), Index("createdAt")])
data class AlarmEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    val triggerAt: Long,
    val notes: String = "",
    val isTimer: Boolean = false,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val firedAt: Long? = null
)

data class SummaryGroup(val label: String, val count: Int)
data class ImportanceCountGroup(val label: String, val count: Int)
data class SmsSummaryGroup(val category: String, val sender: String, val count: Int)
data class CallSummaryGroup(val category: String, val caller: String, val count: Int)
data class CallCountByCaller(val caller: String, val callType: Int, val count: Int, val latestDate: Long)

data class CallDataRange(val oldestDate: Long?, val newestDate: Long?, val recordCount: Int)
data class ActivitySummary(
    val startMillis: Long,
    val endMillis: Long,
    val notificationTotal: Int,
    val notificationsByApp: List<SummaryGroup>,
    val smsTotal: Int,
    val smsByCategoryAndSender: List<SmsSummaryGroup>,
    val callsTotal: Int,
    val callsByTypeAndCaller: List<CallSummaryGroup>,
    val alarms: Int,
    val reminders: Int,
    val memories: Int
)
enum class SummaryPeriod(val title: String) {
    LAST_2_HOURS("Last 2 h"), LAST_5_HOURS("Last 5 h"), TODAY("Today"), YESTERDAY("Yesterday")
}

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
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertAttentionItem(item: AttentionItemEntity): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertAttentionTask(item: AttentionTaskEntity): Long
    @Query("SELECT * FROM attention_tasks ORDER BY completed ASC, createdAt DESC, id DESC")
    fun observeAttentionTasks(): Flow<List<AttentionTaskEntity>>
    @Query("SELECT * FROM attention_tasks WHERE completed = 0 ORDER BY createdAt ASC, id ASC")
    suspend fun pendingAttentionTasks(): List<AttentionTaskEntity>
    @Query("UPDATE attention_tasks SET completed = :completed, completedAt = :completedAt WHERE id = :id")
    suspend fun setAttentionTaskCompleted(id: Long, completed: Boolean, completedAt: Long?)
    @Query("UPDATE attention_tasks SET lastPromptedAt = :promptedAt, promptCount = promptCount + 1 WHERE id = :id AND completed = 0")
    suspend fun markAttentionTaskPrompted(id: Long, promptedAt: Long)
    @Query("SELECT * FROM attention_items WHERE sourceType = :sourceType AND sourceId = :sourceId LIMIT 1")
    suspend fun findAttentionItem(sourceType: String, sourceId: Long): AttentionItemEntity?
    @Query("""
        SELECT * FROM attention_items
        WHERE status = :approvedStatus
          AND sourceType IN (:callType, :smsType, :notificationType)
          AND category != :hiddenCategory
        ORDER BY detectedAt DESC, id DESC
        LIMIT 100
    """)
    suspend fun pendingOnDeckAttentionItems(
        approvedStatus: String = AttentionItemEntity.STATUS_APPROVED,
        callType: String = AttentionItemEntity.SOURCE_CALL,
        smsType: String = AttentionItemEntity.SOURCE_SMS,
        notificationType: String = AttentionItemEntity.SOURCE_NOTIFICATION,
        hiddenCategory: String = AttentionItemEntity.CATEGORY_CONTACT_MESSAGE
    ): List<AttentionItemEntity>
    @Query("SELECT * FROM attention_items WHERE sourceType IN (:smsType, :notificationType) AND detectedAt BETWEEN :from AND :until ORDER BY detectedAt DESC")
    suspend fun messageAttentionCandidatesBetween(from: Long, until: Long, smsType: String, notificationType: String): List<AttentionItemEntity>
    @Query("SELECT COUNT(*) FROM attention_items WHERE status = :reviewStatus AND sourceType IN (:smsType, :notificationType) AND category != :hiddenCategory")
    fun observePendingMessageAttentionCount(
        reviewStatus: String = AttentionItemEntity.STATUS_REVIEW,
        smsType: String = AttentionItemEntity.SOURCE_SMS,
        notificationType: String = AttentionItemEntity.SOURCE_NOTIFICATION,
        hiddenCategory: String = AttentionItemEntity.CATEGORY_CONTACT_MESSAGE
    ): Flow<Int>
    @Query("UPDATE attention_items SET status = :dismissedStatus, updatedAt = :updatedAt WHERE status = :reviewStatus AND sourceType IN (:smsType, :notificationType)")
    suspend fun dismissAllPendingMessageAttention(
        updatedAt: Long = System.currentTimeMillis(),
        reviewStatus: String = AttentionItemEntity.STATUS_REVIEW,
        dismissedStatus: String = AttentionItemEntity.STATUS_DISMISSED,
        smsType: String = AttentionItemEntity.SOURCE_SMS,
        notificationType: String = AttentionItemEntity.SOURCE_NOTIFICATION
    ): Int
    @Query("SELECT * FROM sms WHERE id = :id LIMIT 1")
    suspend fun smsById(id: Long): SmsEntity?
    @Query("SELECT * FROM notifications WHERE id = :id LIMIT 1")
    suspend fun notificationById(id: Long): NotificationEntity?
    @Query("SELECT * FROM attention_items WHERE status = :status ORDER BY detectedAt DESC, id DESC")
    fun observeAttentionItems(status: String = AttentionItemEntity.STATUS_REVIEW): Flow<List<AttentionItemEntity>>
    @Query("""
        SELECT * FROM attention_items
        WHERE (
            status = 'APPROVED'
            AND sourceType IN ('CALL', 'SMS', 'NOTIFICATION')
        ) OR (
            status = 'REVIEW'
            AND category = 'SCHEDULED_FOLLOW_UP'
            AND proposedDueAt IS NOT NULL
            AND proposedDueAt <= :overdueCutoff
            AND (followUpAt IS NULL OR followUpAt <= :now)
        )
        ORDER BY detectedAt DESC, id DESC
        LIMIT 200
    """)
    suspend fun dailyBriefingItems(now: Long, overdueCutoff: Long): List<AttentionItemEntity>
    @Query("SELECT * FROM attention_items ORDER BY detectedAt DESC, id DESC LIMIT 200")
    fun observeAllAttentionItems(): Flow<List<AttentionItemEntity>>
    @Query("UPDATE attention_items SET status = :status, userNote = :userNote, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateAttentionStatus(id: Long, status: String, userNote: String, updatedAt: Long = System.currentTimeMillis())
    @Query("UPDATE attention_items SET userNote = :note, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateAttentionNote(id: Long, note: String, updatedAt: Long = System.currentTimeMillis())
    @Query("UPDATE attention_items SET followUpAt = :followUpAt, updatedAt = :updatedAt WHERE id = :id")
    suspend fun deferAttentionItem(id: Long, followUpAt: Long, updatedAt: Long = System.currentTimeMillis())
    @Query("UPDATE attention_items SET proposedDueAt = :triggerAt, status = 'REVIEW', followUpAt = NULL, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateAttentionSchedule(id: Long, triggerAt: Long, updatedAt: Long = System.currentTimeMillis())
    @Query("SELECT * FROM learning_examples ORDER BY createdAt DESC, id DESC LIMIT 80") suspend fun recentLearningExamples(): List<LearningExampleEntity>
    @Query("DELETE FROM learning_examples WHERE id NOT IN (SELECT id FROM learning_examples ORDER BY createdAt DESC, id DESC LIMIT 80)") suspend fun trimLearningExamples()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertChatMessage(item: ChatMessageEntity): Long
    @Insert suspend fun insertChatConversation(item: ChatConversationEntity): Long
    @Query("SELECT * FROM chat_conversations ORDER BY updatedAt DESC, id DESC") fun observeChatConversations(): Flow<List<ChatConversationEntity>>
    @Query("SELECT * FROM chat_conversations ORDER BY updatedAt DESC, id DESC") suspend fun allChatConversations(): List<ChatConversationEntity>
    @Query("SELECT * FROM chat_conversations WHERE id = :id LIMIT 1") suspend fun chatConversation(id: Long): ChatConversationEntity?
    @Query("UPDATE chat_conversations SET title = :title WHERE id = :id") suspend fun renameChatConversation(id: Long, title: String)
    @Query("UPDATE chat_conversations SET title = :title WHERE id = :id AND title = 'New chat'") suspend fun titleChatConversationIfUntitled(id: Long, title: String)
    @Query("UPDATE chat_conversations SET updatedAt = :updatedAt WHERE id = :id") suspend fun touchChatConversation(id: Long, updatedAt: Long)
    @Query("DELETE FROM chat_messages WHERE conversationId = :conversationId") suspend fun clearChatMessages(conversationId: Long)
    @Query("DELETE FROM chat_messages WHERE conversationId = :conversationId") suspend fun deleteChatMessagesForConversation(conversationId: Long)
    @Query("DELETE FROM chat_conversations WHERE id = :id") suspend fun deleteChatConversation(id: Long)
    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC") fun observeChatMessages(conversationId: Long): Flow<List<ChatMessageEntity>>
    @Query("SELECT * FROM chat_messages ORDER BY createdAt DESC, id DESC LIMIT MIN(:limit, 100)") suspend fun recentChatMessages(limit: Int = 40): List<ChatMessageEntity>
    @Query("SELECT * FROM chat_messages ORDER BY createdAt DESC, id DESC LIMIT 100") fun observeRecentChatMessages(): Flow<List<ChatMessageEntity>>
    @Query("SELECT * FROM chat_messages WHERE id < :beforeId ORDER BY id DESC LIMIT MIN(:limit, 100)") suspend fun chatMessagesBefore(beforeId: Long, limit: Int = 100): List<ChatMessageEntity>
    @Query("DELETE FROM chat_messages") suspend fun clearAllChatMessages()
    @Query("UPDATE chat_messages SET content = :content WHERE id = :id") suspend fun updateChatMessageContent(id: Long, content: String)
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
    @Query("""
        SELECT MIN(date) AS oldestDate, MAX(date) AS newestDate, COUNT(*) AS recordCount
        FROM calls
        WHERE (:type IS NULL OR callType = :type)
          AND (:contact IS NULL OR contactName LIKE '%' || :contact || '%' OR number LIKE '%' || :contact || '%')
          AND (:since IS NULL OR date >= :since)
          AND (:until IS NULL OR date <= :until)
    """) suspend fun callDataRange(type: Int?, contact: String?, since: Long?, until: Long?): CallDataRange
    @Query("SELECT DISTINCT contactName FROM calls WHERE contactName IS NOT NULL AND TRIM(contactName) != '' ORDER BY contactName COLLATE NOCASE") suspend fun distinctCallContactNames(): List<String>
    @Query("""
        SELECT COALESCE(NULLIF(contactName, ''), 'Unknown caller') AS caller, callType, COUNT(*) AS count, MAX(date) AS latestDate
        FROM calls
        WHERE (:type IS NULL OR callType = :type)
          AND (:contact IS NULL OR contactName LIKE '%' || :contact || '%' OR number LIKE '%' || :contact || '%')
          AND (:since IS NULL OR date >= :since)
          AND (:until IS NULL OR date <= :until)
        GROUP BY caller, callType
        ORDER BY count DESC, latestDate DESC, caller COLLATE NOCASE
    """) suspend fun callCountsByCaller(type: Int?, contact: String?, since: Long?, until: Long?): List<CallCountByCaller>
    @Query("SELECT COUNT(*) FROM notifications WHERE receivedAt >= :since AND receivedAt < :until") suspend fun summaryNotificationCount(since: Long, until: Long): Int
    @Query("SELECT appName AS label, COUNT(*) AS count FROM notifications WHERE receivedAt >= :since AND receivedAt < :until GROUP BY appName ORDER BY count DESC, label COLLATE NOCASE") suspend fun summaryNotificationsByApp(since: Long, until: Long): List<SummaryGroup>
    @Query("SELECT COUNT(*) FROM sms WHERE receivedAt >= :since AND receivedAt < :until") suspend fun summarySmsCount(since: Long, until: Long): Int
    @Query("""
        SELECT CASE
          WHEN lower(body) LIKE '%transaction%' OR lower(body) LIKE '%debited%' OR lower(body) LIKE '%credited%'
            OR lower(body) LIKE '%account balance%' OR lower(body) LIKE '%bank%' OR lower(body) LIKE '%payment%'
            OR lower(body) LIKE '%invoice%' OR lower(body) LIKE '%due date%' OR lower(body) LIKE '%withdrawal%'
            OR lower(body) LIKE '%deposit%' OR lower(body) LIKE '%upi%' OR lower(body) LIKE '%loan%'
            THEN 'Financial'
          WHEN lower(body) LIKE '%offer%' OR lower(body) LIKE '%sale%' OR lower(body) LIKE '%discount%'
            OR lower(body) LIKE '%promotion%' OR lower(body) LIKE '%promo%' OR lower(body) LIKE '%coupon%'
            OR lower(body) LIKE '%deal%' OR lower(body) LIKE '%unsubscribe%' OR lower(body) LIKE '%cashback%'
            THEN 'Promotion'
          ELSE 'Contacts' END AS category,
          COALESCE(NULLIF(contactName, ''), address) AS sender, COUNT(*) AS count
        FROM sms WHERE receivedAt >= :since AND receivedAt < :until
        GROUP BY category, sender ORDER BY category, count DESC, sender COLLATE NOCASE
    """)
    suspend fun summarySmsByCategoryAndSender(since: Long, until: Long): List<SmsSummaryGroup>
    @Query("SELECT COUNT(*) FROM calls WHERE date >= :since AND date < :until") suspend fun summaryCallCount(since: Long, until: Long): Int
    @Query("""
        SELECT CASE callType WHEN 3 THEN 'Missed' WHEN 1 THEN 'Received' WHEN 2 THEN 'Dialed' WHEN 5 THEN 'Rejected' ELSE 'Other' END AS category,
          COALESCE(NULLIF(contactName, ''), number) AS caller, COUNT(*) AS count
        FROM calls WHERE date >= :since AND date < :until
        GROUP BY category, caller ORDER BY category, count DESC, caller COLLATE NOCASE
    """)
    suspend fun summaryCallsByTypeAndCaller(since: Long, until: Long): List<CallSummaryGroup>
    @Query("SELECT COUNT(*) FROM alarms WHERE createdAt >= :since AND createdAt < :until") suspend fun summaryAlarmCount(since: Long, until: Long): Int
    @Query("SELECT COUNT(*) FROM reminders WHERE createdAt >= :since AND createdAt < :until") suspend fun summaryReminderCount(since: Long, until: Long): Int
    @Query("SELECT COUNT(*) FROM memory WHERE updatedAt >= :since AND updatedAt < :until") suspend fun summaryMemoryCount(since: Long, until: Long): Int
    @Query("SELECT COUNT(*) FROM notifications") fun observeNotificationCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM sms") fun observeSmsCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM calls") fun observeCallCount(): Flow<Int>
    @Query("SELECT * FROM notifications ORDER BY receivedAt DESC LIMIT 50") fun observeInboxNotifications(): Flow<List<NotificationEntity>>
    @Query("SELECT * FROM sms ORDER BY receivedAt DESC LIMIT 50") fun observeInboxSms(): Flow<List<SmsEntity>>
    @Query("SELECT * FROM calls ORDER BY date DESC LIMIT 50") fun observeInboxCalls(): Flow<List<CallEntity>>
    @Query("SELECT * FROM sms WHERE address = :address AND receivedAt = :date LIMIT 1") suspend fun findSmsByAddressAndDate(address: String, date: Long): SmsEntity?
    @Query("SELECT * FROM calls WHERE id = :id LIMIT 1") suspend fun callById(id: Long): CallEntity?
    @Query("SELECT * FROM calls WHERE number = :number AND date = :date LIMIT 1") suspend fun findCallByNumberAndDate(number: String, date: Long): CallEntity?
    @Query("SELECT EXISTS(SELECT 1 FROM notifications WHERE packageName = :packageName AND receivedAt = :receivedAt AND title = :title AND body = :body)") suspend fun hasNotification(packageName: String, receivedAt: Long, title: String, body: String): Boolean
    @Query("SELECT EXISTS(SELECT 1 FROM notifications WHERE packageName = :packageName AND receivedAt BETWEEN :fromTime AND :untilTime AND lower(trim(title)) = lower(trim(:title)) AND lower(trim(body)) = lower(trim(:body)))") suspend fun hasRecentNotification(packageName: String, title: String, body: String, fromTime: Long, untilTime: Long): Boolean
    @Query("UPDATE notifications SET isRead = 1 WHERE id = :id") suspend fun markNotificationRead(id: Long)
    @Query("UPDATE sms SET isRead = 1 WHERE id = :id") suspend fun markSmsRead(id: Long)

    @Query("""
        SELECT appName AS label, COUNT(*) AS count FROM notifications
        WHERE receivedAt >= :since AND receivedAt <= :until AND (
            lower(title || ' ' || body) LIKE '%otp%' OR lower(title || ' ' || body) LIKE '%one time password%'
            OR lower(title || ' ' || body) LIKE '%verification code%' OR lower(title || ' ' || body) LIKE '%security code%'
            OR lower(title || ' ' || body) LIKE '%important%' OR lower(title || ' ' || body) LIKE '%urgent%'
            OR lower(title || ' ' || body) LIKE '%call me%' OR lower(title || ' ' || body) LIKE '%please call%'
            OR lower(title || ' ' || body) LIKE '%emergency%' OR lower(title || ' ' || body) LIKE '%asap%'
            OR lower(title || ' ' || body) LIKE '%payment%' OR lower(title || ' ' || body) LIKE '%transaction%'
            OR lower(title || ' ' || body) LIKE '%debited%' OR lower(title || ' ' || body) LIKE '%credited%'
            OR lower(title || ' ' || body) LIKE '%bank%' OR lower(title || ' ' || body) LIKE '%fraud%'
            OR lower(title || ' ' || body) LIKE '%suspicious%' OR lower(title || ' ' || body) LIKE '%action required%'
            OR lower(title || ' ' || body) LIKE '%account blocked%'
        )
        GROUP BY appName ORDER BY count DESC, label COLLATE NOCASE
    """)
    suspend fun importantNotificationCounts(since: Long, until: Long): List<ImportanceCountGroup>
    @Query("""
        SELECT COALESCE(NULLIF(contactName, ''), address) AS label, COUNT(*) AS count FROM sms
        WHERE receivedAt >= :since AND receivedAt <= :until AND (
            lower(body) LIKE '%otp%' OR lower(body) LIKE '%one time password%' OR lower(body) LIKE '%verification code%'
            OR lower(body) LIKE '%security code%' OR lower(body) LIKE '%important%' OR lower(body) LIKE '%urgent%'
            OR lower(body) LIKE '%call me%' OR lower(body) LIKE '%please call%' OR lower(body) LIKE '%emergency%'
            OR lower(body) LIKE '%asap%' OR lower(body) LIKE '%payment%' OR lower(body) LIKE '%transaction%'
            OR lower(body) LIKE '%debited%' OR lower(body) LIKE '%credited%' OR lower(body) LIKE '%bank%'
            OR lower(body) LIKE '%fraud%' OR lower(body) LIKE '%suspicious%' OR lower(body) LIKE '%action required%'
            OR lower(body) LIKE '%account blocked%'
        )
        GROUP BY label ORDER BY count DESC, label COLLATE NOCASE
    """)
    suspend fun importantSmsCounts(since: Long, until: Long): List<ImportanceCountGroup>

    @Query("SELECT * FROM notifications WHERE receivedAt >= :since AND receivedAt <= :until ORDER BY receivedAt DESC LIMIT 500")
    suspend fun notificationsForImportance(since: Long, until: Long): List<NotificationEntity>
    @Query("SELECT * FROM sms WHERE receivedAt >= :since AND receivedAt <= :until ORDER BY receivedAt DESC LIMIT 500")
    suspend fun smsForImportance(since: Long, until: Long): List<SmsEntity>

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
    @Query("SELECT * FROM calls ORDER BY date DESC LIMIT 500")
    suspend fun callsForCallerAnalysis(): List<CallEntity>
    @Query("SELECT * FROM sms ORDER BY receivedAt DESC LIMIT 500")
    suspend fun smsForCallerAnalysis(): List<SmsEntity>
    @Query("SELECT * FROM reminders ORDER BY triggerAt ASC, id ASC") fun observeReminders(): Flow<List<ReminderEntity>>
    @Query("SELECT * FROM alarms ORDER BY triggerAt ASC, id ASC") fun observeAlarms(): Flow<List<AlarmEntity>>
    @Query("SELECT * FROM memory ORDER BY updatedAt DESC, id DESC") fun observeMemories(): Flow<List<MemoryEntity>>
    @Query("UPDATE reminders SET completed = :completed WHERE id = :id") suspend fun setReminderCompleted(id: Long, completed: Boolean)
    @Query("DELETE FROM reminders WHERE id = :id") suspend fun deleteReminder(id: Long)
    @Query("UPDATE alarms SET enabled = :enabled WHERE id = :id") suspend fun setAlarmEnabled(id: Long, enabled: Boolean)
    @Query("DELETE FROM alarms WHERE id = :id") suspend fun deleteAlarm(id: Long)
    @Query("DELETE FROM memory WHERE id = :id") suspend fun deleteMemoryById(id: Long)
    @Query("DELETE FROM memory") suspend fun clearMemories()

    @Query("SELECT * FROM reminders WHERE completed = 0 ORDER BY triggerAt ASC, id ASC")
    suspend fun pendingReminders(): List<ReminderEntity>
    @Query("UPDATE reminders SET completed = 1 WHERE id = :id") suspend fun completeReminder(id: Long)
    @Query("UPDATE reminders SET firedAt = :firedAt WHERE id = :id") suspend fun markReminderFired(id: Long, firedAt: Long)
    @Query("SELECT * FROM reminders WHERE completed = 0 AND triggerAt <= :cutoff ORDER BY triggerAt ASC")
    suspend fun overdueReminders(cutoff: Long): List<ReminderEntity>
    @Query("UPDATE reminders SET triggerAt = :triggerAt, completed = 0, firedAt = NULL WHERE id = :id")
    suspend fun rescheduleReminder(id: Long, triggerAt: Long)
    @Query("SELECT * FROM alarms WHERE enabled = 1 ORDER BY triggerAt ASC, id ASC")
    suspend fun enabledAlarms(): List<AlarmEntity>
    @Query("UPDATE alarms SET enabled = 0 WHERE id = :id") suspend fun disableAlarm(id: Long)
    @Query("UPDATE alarms SET firedAt = :firedAt WHERE id = :id") suspend fun markAlarmFired(id: Long, firedAt: Long)
    @Query("SELECT * FROM alarms WHERE isTimer = 0 AND triggerAt <= :cutoff AND (enabled = 1 OR firedAt IS NOT NULL) ORDER BY triggerAt ASC")
    suspend fun overdueAlarms(cutoff: Long): List<AlarmEntity>
    @Query("UPDATE alarms SET triggerAt = :triggerAt, enabled = 1, firedAt = NULL WHERE id = :id")
    suspend fun rescheduleAlarm(id: Long, triggerAt: Long)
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
        MemoryEntity::class, ToolLogEntity::class, ChatMessageEntity::class, ChatConversationEntity::class,
        NotificationFtsEntity::class, SmsFtsEntity::class,
        CallFtsEntity::class, MemoryFtsEntity::class, LearningExampleEntity::class,
        AttentionItemEntity::class, AttentionTaskEntity::class
    ],
    version = 12,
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
        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE alarms ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_alarms_createdAt ON alarms(createdAt)")
            }
        }
        internal val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE alarms ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
            }
        }
        internal val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS attention_items (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    sourceType TEXT NOT NULL,
                    sourceId INTEGER NOT NULL,
                    category TEXT NOT NULL,
                    title TEXT NOT NULL,
                    preview TEXT NOT NULL,
                    sourceLabel TEXT NOT NULL,
                    matchedTerms TEXT NOT NULL,
                    detectedAt INTEGER NOT NULL,
                    proposedDueAt INTEGER,
                    status TEXT NOT NULL,
                    userNote TEXT NOT NULL,
                    updatedAt INTEGER NOT NULL
                )""")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_attention_items_sourceType_sourceId ON attention_items(sourceType, sourceId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_attention_items_status_detectedAt ON attention_items(status, detectedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_attention_items_category_detectedAt ON attention_items(category, detectedAt)")
            }
        }
        internal val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE attention_items ADD COLUMN senderName TEXT")
                db.execSQL("ALTER TABLE attention_items ADD COLUMN extractedAmount TEXT")
                db.execSQL("ALTER TABLE attention_items ADD COLUMN paymentUrl TEXT")
            }
        }
        internal val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE reminders ADD COLUMN firedAt INTEGER")
                db.execSQL("ALTER TABLE alarms ADD COLUMN firedAt INTEGER")
                db.execSQL("ALTER TABLE attention_items ADD COLUMN sourceNotes TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE attention_items ADD COLUMN followUpAt INTEGER")
            }
        }
        internal val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS attention_tasks (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    title TEXT NOT NULL,
                    createdAt INTEGER NOT NULL,
                    completed INTEGER NOT NULL,
                    completedAt INTEGER,
                    lastPromptedAt INTEGER,
                    promptCount INTEGER NOT NULL
                )""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_attention_tasks_completed_createdAt ON attention_tasks(completed, createdAt)")
            }
        }
        internal val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS chat_conversations (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_chat_conversations_updatedAt ON chat_conversations(updatedAt)")
                db.execSQL("INSERT INTO chat_conversations (id, title, createdAt, updatedAt) VALUES (1, CASE WHEN EXISTS (SELECT 1 FROM chat_messages) THEN 'Previous conversation' ELSE 'New chat' END, COALESCE((SELECT MIN(createdAt) FROM chat_messages), 0), COALESCE((SELECT MAX(createdAt) FROM chat_messages), 0))")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN conversationId INTEGER NOT NULL DEFAULT 1")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_chat_messages_conversationId ON chat_messages(conversationId)")
            }
        }
        @Volatile private var INSTANCE: PocketMindDatabase? = null
        fun get(context: Context): PocketMindDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext, PocketMindDatabase::class.java, "pocketmind.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12).build().also { INSTANCE = it }
            }

        fun inMemory(context: Context): PocketMindDatabase =
            Room.inMemoryDatabaseBuilder(context, PocketMindDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}
