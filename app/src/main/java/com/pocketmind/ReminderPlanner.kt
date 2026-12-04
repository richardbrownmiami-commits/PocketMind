package com.pocketmind

import java.time.Clock

fun interface AlarmGateway {
    fun schedule(kind: String, id: Long, triggerAtMillis: Long, title: String)
}

/** Deterministic time planner; Android AlarmManager remains behind AlarmGateway. */
class ReminderPlanner(private val clock: Clock, private val gateway: AlarmGateway) {
    fun schedule(kind: String, id: Long, triggerAtMillis: Long, title: String): Boolean {
        require(kind in setOf(ReminderAlarmScheduler.KIND_REMINDER, ReminderAlarmScheduler.KIND_ALARM, ReminderAlarmScheduler.KIND_TIMER))
        if (triggerAtMillis <= clock.millis()) return false
        gateway.schedule(kind, id, triggerAtMillis, title)
        return true
    }
}
