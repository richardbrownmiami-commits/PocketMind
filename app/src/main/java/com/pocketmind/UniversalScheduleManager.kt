package com.pocketmind

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Persistent, category-agnostic grouped schedules. All scheduling is local and offline. */
data class UniversalScheduleInfo(
    val id: Long,
    val name: String,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val activityCount: Int,
    val enabled: Boolean
)

data class UniversalScheduleDraft(
    val name: String,
    val activities: List<SmartScheduleActivity>,
    val daysOfWeek: Set<Int>,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val specialNotes: List<String>
)

data class UniversalScheduleDetails(
    val id: Long,
    val name: String,
    val activities: List<SmartScheduleActivity>,
    val daysOfWeek: Set<Int>,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val specialNotes: List<String>,
    val enabled: Boolean
)

object UniversalScheduleManager {
    const val ACTION_FIRE = "com.pocketmind.action.FIRE_UNIVERSAL_SCHEDULE"
    private const val PREFS = "pocketmind_universal_schedules"
    private const val KEY_SCHEDULES = "items"
    private const val CHANNEL = "pocketmind_universal_schedule_alerts"
    private const val SAME_TIME_SPACING_MILLIS = 30_000L

    fun save(context: Context, draft: UniversalScheduleDraft): Long {
        require(draft.name.isNotBlank())
        require(draft.activities.isNotEmpty())
        require(!draft.endDate.isBefore(draft.startDate))
        require(draft.daysOfWeek.all { it in 1..7 })
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val schedules = readAll(context)
        var highestId = 0L
        for (index in 0 until schedules.length()) highestId = maxOf(highestId, schedules.optJSONObject(index)?.optLong("id") ?: 0L)
        val id = highestId + 1L
        val activities = JSONArray().apply {
            draft.activities.forEachIndexed { index, activity ->
                put(JSONObject()
                    .put("index", index)
                    .put("time", activity.time.toString())
                    .put("description", activity.description)
                    .put("instructions", activity.instructions)
                    .put("notes", activity.notes))
            }
        }
        val days = JSONArray().apply { draft.daysOfWeek.sorted().forEach { put(it) } }
        val notes = JSONArray().apply { draft.specialNotes.forEach { put(it) } }
        schedules.put(JSONObject()
            .put("id", id)
            .put("name", draft.name.trim())
            .put("activities", activities)
            .put("days", days)
            .put("startEpochDay", draft.startDate.toEpochDay())
            .put("endEpochDay", draft.endDate.toEpochDay())
            .put("specialNotes", notes)
            .put("enabled", true))
        prefs.edit().putString(KEY_SCHEDULES, schedules.toString()).apply()
        rescheduleAll(context)
        return id
    }

    fun list(context: Context): List<UniversalScheduleInfo> {
        val all = readAll(context)
        return (0 until all.length()).mapNotNull { index ->
            val item = all.optJSONObject(index) ?: return@mapNotNull null
            val activities = item.optJSONArray("activities") ?: JSONArray()
            runCatching {
                UniversalScheduleInfo(
                    id = item.getLong("id"),
                    name = item.optString("name"),
                    startDate = LocalDate.ofEpochDay(item.getLong("startEpochDay")),
                    endDate = LocalDate.ofEpochDay(item.getLong("endEpochDay")),
                    activityCount = activities.length(),
                    enabled = item.optBoolean("enabled", false)
                )
            }.getOrNull()
        }.sortedBy { it.startDate }
    }

    fun get(context: Context, id: Long): UniversalScheduleDetails? {
        val item = find(context, id) ?: return null
        return runCatching {
            val activitiesJson = item.optJSONArray("activities") ?: JSONArray()
            val activities = (0 until activitiesJson.length()).mapNotNull { index ->
                val activity = activitiesJson.optJSONObject(index) ?: return@mapNotNull null
                SmartScheduleActivity(
                    time = LocalTime.parse(activity.getString("time")),
                    description = activity.optString("description"),
                    instructions = activity.optString("instructions"),
                    notes = activity.optString("notes")
                )
            }
            val daysJson = item.optJSONArray("days") ?: JSONArray()
            val notesJson = item.optJSONArray("specialNotes") ?: JSONArray()
            UniversalScheduleDetails(
                id = id,
                name = item.optString("name", "My Schedule"),
                activities = activities,
                daysOfWeek = (0 until daysJson.length()).map { daysJson.optInt(it) }.filter { it in 1..7 }.toSet(),
                startDate = LocalDate.ofEpochDay(item.getLong("startEpochDay")),
                endDate = LocalDate.ofEpochDay(item.getLong("endEpochDay")),
                specialNotes = (0 until notesJson.length()).map { notesJson.optString(it) }.filter { it.isNotBlank() },
                enabled = item.optBoolean("enabled", false)
            )
        }.getOrNull()
    }

    /** Update an existing schedule in place, preserving its ID and enabled state. */
    fun update(context: Context, id: Long, draft: UniversalScheduleDraft): Boolean {
        require(draft.name.isNotBlank())
        require(draft.activities.isNotEmpty())
        require(!draft.endDate.isBefore(draft.startDate))
        require(draft.daysOfWeek.all { it in 1..7 })
        val all = readAll(context)
        var updated = false
        for (index in 0 until all.length()) {
            val item = all.optJSONObject(index) ?: continue
            if (item.optLong("id") != id) continue
            val activities = JSONArray().apply {
                draft.activities.forEachIndexed { activityIndex, activity ->
                    put(JSONObject()
                        .put("index", activityIndex)
                        .put("time", activity.time.toString())
                        .put("description", activity.description)
                        .put("instructions", activity.instructions)
                        .put("notes", activity.notes))
                }
            }
            item.put("name", draft.name.trim())
                .put("activities", activities)
                .put("days", JSONArray().apply { draft.daysOfWeek.sorted().forEach { put(it) } })
                .put("startEpochDay", draft.startDate.toEpochDay())
                .put("endEpochDay", draft.endDate.toEpochDay())
                .put("specialNotes", JSONArray().apply { draft.specialNotes.forEach { put(it) } })
            updated = true
            break
        }
        if (!updated) return false
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SCHEDULES, all.toString()).apply()
        rescheduleAll(context)
        return true
    }

    fun restore(context: Context) {
        rescheduleAll(context)
    }

    /**
     * Rebuild every enabled schedule alarm whenever the set of schedules changes.
     * Collision offsets depend on all enabled schedules, so updating only the
     * edited schedule can leave another schedule registered at a stale time.
     */
    private fun rescheduleAll(context: Context) {
        val schedules = readAll(context)
        for (i in 0 until schedules.length()) {
            val id = schedules.optJSONObject(i)?.optLong("id") ?: continue
            cancel(context, id)
        }
        for (i in 0 until schedules.length()) {
            val item = schedules.optJSONObject(i) ?: continue
            if (item.optBoolean("enabled", false)) scheduleNext(context, item.optLong("id"))
        }
    }

    fun setEnabled(context: Context, id: Long, enabled: Boolean) {
        val all = readAll(context)
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            if (item.optLong("id") == id) item.put("enabled", enabled)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SCHEDULES, all.toString()).apply()
        if (!enabled) cancel(context, id)
        rescheduleAll(context)
    }

    fun delete(context: Context, id: Long) {
        val all = readAll(context)
        val kept = JSONArray()
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            if (item.optLong("id") != id) kept.put(item)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SCHEDULES, kept.toString()).apply()
        cancel(context, id)
        rescheduleAll(context)
    }

    internal fun scheduleNext(context: Context, id: Long, nowMillis: Long = System.currentTimeMillis()) {
        val item = find(context, id) ?: return
        if (!item.optBoolean("enabled", false)) return
        val next = nextOccurrence(context, item, id, nowMillis) ?: run {
            markDisabled(context, id)
            return
        }
        val intent = Intent(context, UniversalScheduleReceiver::class.java)
            .setAction(ACTION_FIRE)
            .putExtra("schedule_id", id)
            .putExtra("activity_index", next.second)
        intent.data = android.net.Uri.parse("pocketmind://universal-schedule/$id")
        val pending = PendingIntent.getBroadcast(
            context, id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        try {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.first, pending)
        } catch (_: SecurityException) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.first, pending)
        }
    }

    private fun markDisabled(context: Context, id: Long) {
        val all = readAll(context)
        for (i in 0 until all.length()) {
            val item = all.optJSONObject(i) ?: continue
            if (item.optLong("id") == id) item.put("enabled", false)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SCHEDULES, all.toString()).apply()
        cancel(context, id)
    }

    internal fun fire(context: Context, id: Long, activityIndex: Int) {
        val item = find(context, id) ?: return
        if (!item.optBoolean("enabled", false)) return
        val activities = item.optJSONArray("activities") ?: return
        val activity = activities.optJSONObject(activityIndex) ?: return
        val name = item.optString("name", "My Schedule")
        val description = activity.optString("description")
        val instructions = activity.optString("instructions")
        val activityNotes = activity.optString("notes")
        val notes = item.optJSONArray("specialNotes") ?: JSONArray()
        val next = nextOccurrence(context, item, id, System.currentTimeMillis() + 1_000L)
        val nextText = next?.let {
            formatUpcomingActivity(
                description = activityDescription(item, it.second),
                scheduledAtMillis = it.first,
                nowMillis = System.currentTimeMillis()
            )
        } ?: "Upcoming: No more activities are scheduled in this plan."
        postNotification(context, id, name, description, instructions, activityNotes, notes, nextText)
        scheduleNext(context, id, System.currentTimeMillis() + 1_000L)
    }

    /**
     * Returns the next occurrence for this schedule while spacing activities that share
     * the same local date and time. Ordering by schedule ID, then activity index makes
     * the 30-second slots deterministic across saves, process death, and reboot restore.
     */
    private fun nextOccurrence(
        context: Context,
        item: JSONObject,
        scheduleId: Long,
        nowMillis: Long
    ): Pair<Long, Int>? {
        val zone = ZoneId.systemDefault()
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val start = LocalDate.ofEpochDay(item.optLong("startEpochDay"))
        val end = LocalDate.ofEpochDay(item.optLong("endEpochDay"))
        if (now.toLocalDate().isAfter(end)) return null
        val daysJson = item.optJSONArray("days") ?: JSONArray()
        val days = (0 until daysJson.length()).map { daysJson.optInt(it) }.filter { it in 1..7 }.toSet()
        val activities = item.optJSONArray("activities") ?: return null
        val allSchedules = readAll(context)
        var date = maxOf(start, now.toLocalDate())
        var best: Pair<Long, Int>? = null

        while (!date.isAfter(end)) {
            val allowed = days.isEmpty() || date.dayOfWeek.value in days
            if (allowed) {
                for (index in 0 until activities.length()) {
                    val activity = activities.optJSONObject(index) ?: continue
                    val time = runCatching { LocalTime.parse(activity.optString("time")) }.getOrNull() ?: continue
                    val rawAt = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
                    val earlierCollisions = countEarlierSameTimeActivities(
                        allSchedules, scheduleId, index, date, time
                    )
                    val scheduledAt = rawAt + collisionOffsetMillis(earlierCollisions)
                    if (scheduledAt > nowMillis && (best == null || scheduledAt < best.first)) {
                        best = scheduledAt to index
                    }
                }
            }

            // If the best event is before tomorrow begins, no later date can beat it.
            val nextDayStart = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            if (best != null && best.first < nextDayStart) return best
            date = date.plusDays(1)
        }
        return best
    }

    internal fun collisionOffsetMillis(earlierCollisions: Long): Long =
        earlierCollisions.coerceAtLeast(0L) * SAME_TIME_SPACING_MILLIS

    private fun countEarlierSameTimeActivities(
        schedules: JSONArray,
        targetScheduleId: Long,
        targetActivityIndex: Int,
        date: LocalDate,
        time: LocalTime
    ): Long {
        var count = 0L
        for (schedulePosition in 0 until schedules.length()) {
            val schedule = schedules.optJSONObject(schedulePosition) ?: continue
            if (!schedule.optBoolean("enabled", false)) continue
            val otherId = schedule.optLong("id")
            if (otherId > targetScheduleId) continue
            val otherStart = runCatching { LocalDate.ofEpochDay(schedule.getLong("startEpochDay")) }.getOrNull() ?: continue
            val otherEnd = runCatching { LocalDate.ofEpochDay(schedule.getLong("endEpochDay")) }.getOrNull() ?: continue
            if (date.isBefore(otherStart) || date.isAfter(otherEnd)) continue

            val otherDaysJson = schedule.optJSONArray("days") ?: JSONArray()
            val otherDays = (0 until otherDaysJson.length())
                .map { otherDaysJson.optInt(it) }
                .filter { it in 1..7 }
                .toSet()
            if (otherDays.isNotEmpty() && date.dayOfWeek.value !in otherDays) continue

            val otherActivities = schedule.optJSONArray("activities") ?: continue
            for (otherIndex in 0 until otherActivities.length()) {
                if (otherId == targetScheduleId && otherIndex >= targetActivityIndex) continue
                val otherActivity = otherActivities.optJSONObject(otherIndex) ?: continue
                val otherTime = runCatching { LocalTime.parse(otherActivity.optString("time")) }.getOrNull()
                if (otherTime == time) count++
            }
        }
        return count
    }

    private fun activityDescription(item: JSONObject, index: Int): String =
        item.optJSONArray("activities")?.optJSONObject(index)?.optString("description").orEmpty()

    internal fun formatUpcomingActivity(
        description: String,
        scheduledAtMillis: Long,
        nowMillis: Long
    ): String {
        val zone = ZoneId.systemDefault()
        val time = Instant.ofEpochMilli(scheduledAtMillis)
            .atZone(zone)
            .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US))
        val delta = (scheduledAtMillis - nowMillis).coerceAtLeast(0L)
        return "Upcoming at $time: $description in ${formatDuration(delta)}"
    }

    internal fun formatDuration(millis: Long): String {
        val totalMinutes = millis.coerceAtLeast(0L) / 60_000L
        val days = totalMinutes / 1440L
        val hours = (totalMinutes % 1440L) / 60L
        val minutes = totalMinutes % 60L
        return buildList {
            if (days > 0) add(if (days == 1L) "1 day" else "$days days")
            if (hours > 0) add(if (hours == 1L) "1 hr" else "$hours hrs")
            if (minutes > 0) add(if (minutes == 1L) "1 min" else "$minutes mins")
            if (isEmpty()) add("less than 1 min")
        }.joinToString(" ")
    }

    private fun postNotification(
        context: Context, id: Long, name: String, activity: String,
        instructions: String, activityNotes: String, notes: JSONArray, nextText: String
    ) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL, "Smart schedule alerts", NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "Activities and notes from your saved schedules" })
        }
        val detail = buildString {
            append("What to do: ").append(activity)
            if (instructions.isNotBlank()) append("\nInstructions: ").append(instructions)
            if (activityNotes.isNotBlank()) append("\nActivity notes: ").append(activityNotes)
            if (notes.length() > 0) {
                append("\nSpecial notes:")
                for (i in 0 until notes.length()) append("\n• ").append(notes.optString(i))
            }
            append("\n\n━━━━━━━━━━━━━━━━")
            append("\nUPCOMING")
            append("\n").append(nextText)
        }
        val open = PendingIntent.getActivity(
            context, id.hashCode(), Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        manager.notify(
            (id.hashCode() xor 0x534348),
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(name)
                .setContentText(activity)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .build()
        )
    }

    private fun find(context: Context, id: Long): JSONObject? =
        readAll(context).let { all ->
            (0 until all.length()).mapNotNull { all.optJSONObject(it) }.firstOrNull { it.optLong("id") == id }
        }

    private fun readAll(context: Context): JSONArray = runCatching {
        JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SCHEDULES, "[]"))
    }.getOrDefault(JSONArray())

    private fun cancel(context: Context, id: Long) {
        val intent = Intent(context, UniversalScheduleReceiver::class.java).setAction(ACTION_FIRE)
        intent.data = android.net.Uri.parse("pocketmind://universal-schedule/$id")
        val pending = PendingIntent.getBroadcast(
            context, id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending)
        pending.cancel()
    }
}

class UniversalScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != UniversalScheduleManager.ACTION_FIRE) return
        val id = intent.getLongExtra("schedule_id", -1L)
        val index = intent.getIntExtra("activity_index", -1)
        if (id <= 0L || index < 0) return
        UniversalScheduleManager.fire(context.applicationContext, id, index)
    }
}
