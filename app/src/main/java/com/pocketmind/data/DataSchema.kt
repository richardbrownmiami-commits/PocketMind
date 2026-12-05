package com.pocketmind.data

/** Central vocabulary and SQL whitelist for event-oriented device data. */
object DataSchema {
    enum class Role { TIME, SOURCE, ACTOR, TEXT, STATUS, NUMERIC, TYPE }
    data class Column(val name: String, val role: Role, val synonyms: Set<String> = emptySet())
    data class EventType(val id: String, val synonyms: Set<String>, val table: String)
    val eventTypes = listOf(
        EventType("notification", setOf("notification","notifications","notif","alert","alerts","push"), "notifications"),
        EventType("sms", setOf("sms","text","texts","message","messages","msg","msgs"), "sms"),
        EventType("call", setOf("call","calls","misscall","miss call","missed call","ring"), "calls"),
        EventType("reminder", setOf("reminder","reminders","todo","todos","task","tasks"), "reminders"),
        EventType("alarm", setOf("alarm","alarms","wake up"), "alarms"),
        EventType("timer", setOf("timer","timers","countdown","countdowns"), "alarms")
    )
    val columns = listOf(
        Column("event_id", Role.NUMERIC), Column("event_type", Role.TYPE),
        Column("ts", Role.TIME, setOf("date","time","when")),
        Column("source", Role.SOURCE, setOf("app","application","from","on","via")),
        Column("actor", Role.ACTOR, setOf("person","contact","sender","caller","who")),
        Column("title", Role.TEXT, setOf("subject","heading")),
        Column("body", Role.TEXT, setOf("content","text","message","details")),
        Column("status", Role.STATUS), Column("direction", Role.STATUS),
        Column("duration_s", Role.NUMERIC, setOf("duration","long","seconds","minutes")),
        Column("ref_table", Role.TEXT), Column("ref_id", Role.NUMERIC)
    )
    val statuses = mapOf(
        "missed" to setOf("miss","misscall","missed call","didn't pick","unanswered"),
        "unread" to setOf("new","unseen","not read","unread"),
        "read" to setOf("seen","already read","read"),
        "pending" to setOf("pending","upcoming","not done"),
        "enabled" to setOf("enabled","active"), "disabled" to setOf("disabled","inactive"),
        "fired" to setOf("fired","triggered","completed","done"),
        "incoming" to setOf("incoming","received"), "outgoing" to setOf("outgoing","sent"),
        "rejected" to setOf("rejected","declined"), "blocked" to setOf("blocked")
    )
    val aggregations = setOf("LIST","COUNT","LATEST","EARLIEST","GROUP_BY","SUM_DURATION","EXISTS")
    val sqlColumns = columns.map { it.name }.toSet()
    val aliases = mapOf("wa" to "WhatsApp", "whatsapp" to "WhatsApp", "g mail" to "Gmail")
}