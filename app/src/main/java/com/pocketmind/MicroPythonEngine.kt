package com.pocketmind

import android.content.Context
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import org.json.JSONArray
import java.time.LocalDate
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object MicroPythonEngine {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "PocketMind-MicroPython").apply { isDaemon = true } }
    private val runtime = MicroPythonRuntime()
    private var initialized = false
    suspend fun plan(context: Context, text: String, previous: JSONObject?): JSONObject =
        suspendCancellableCoroutine { continuation ->
            executor.execute {
                try {
                    if (!initialized) {
                        val assets = context.applicationContext.assets
                        val engineSource = assets.open("pocketmind_engine.py").bufferedReader(Charsets.UTF_8).use { it.readText() }
                        val mlSource = assets.open("pocketmind_ml.py").bufferedReader(Charsets.UTF_8).use { it.readText() }
                        check(runtime.nativeInit(engineSource + "\n\n" + mlSource)) { "Embedded MicroPython could not load the engine and ML helpers" }
                        initialized = true
                    }
                    val app = context.applicationContext
                    val learning = app.getSharedPreferences("pocketmind_ml", Context.MODE_PRIVATE)
                    val storedExamples = runCatching {
                        org.json.JSONArray(learning.getString("examples", "[]"))
                    }.getOrDefault(org.json.JSONArray())
                    val examples = org.json.JSONArray()
                    val firstExample = (storedExamples.length() - 80).coerceAtLeast(0)
                    for (index in firstExample until storedExamples.length()) {
                        val item = storedExamples.optJSONObject(index) ?: continue
                        val label = item.optString("label")
                        if (label !in setOf("device_data:sms", "device_data:call", "device_data:notification", "conversation", "calculation")) continue
                        val safeText = CaptureSanitizer.safeText(item.optString("text"), 240)
                        if (safeText.isNotBlank()) {
                            examples.put(JSONObject().put("text", safeText).put("label", label))
                        }
                    }
                    if (examples.toString() != storedExamples.toString()) {
                        learning.edit().putString("examples", examples.toString()).apply()
                    }
                    val activity = app.getSharedPreferences("pocketmind_ml_activity", Context.MODE_PRIVATE)
                    val today = LocalDate.now()
                    val notificationHistory = JSONArray()
                    for (offset in 7L downTo 1L) {
                        val dayKey = today.minusDays(offset).toString()
                        if (activity.contains(dayKey)) notificationHistory.put(activity.getInt(dayKey, 0))
                    }
                    val mlActivity = JSONObject()
                        .put("notification_count", activity.getInt(today.toString(), 0))
                        .put("notification_history", notificationHistory)
                    val request = JSONObject()
                        .put("text", text)
                        .put("context", previous ?: JSONObject.NULL)
                        .put("ml_examples", examples)
                        .put("ml_activity", mlActivity)
                    val raw = runtime.nativePlan(request.toString()) ?: error("MicroPython returned no plan")
                    val response = JSONObject(raw)
                    check(response.optBoolean("ok")) { response.optString("error", "Invalid Python response") }
                    response.optJSONObject("plan")?.let { recordLearningExample(learning, text, it) }
                    if (continuation.isActive) continuation.resume(response)
                } catch (error: Throwable) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        }

    private fun recordLearningExample(
        preferences: android.content.SharedPreferences,
        text: String,
        plan: JSONObject
    ) {
        // Do not train on the classifier's own guesses; only deterministic planner outcomes.
        if (plan.optString("reason") == "on_device_knn_generalization") return
        val label = when (plan.optString("route")) {
            "DEVICE_DATA" -> {
                val types = plan.optJSONObject("query")?.optJSONArray("event_types")
                val kind = types?.optString(0).orEmpty()
                if (kind in setOf("sms", "call", "notification")) "device_data:$kind" else null
            }
            "CONVERSATION" -> "conversation"
            "CALCULATION" -> "calculation"
            else -> null
        } ?: return
        val safeText = CaptureSanitizer.safeText(text, 240)
        if (safeText.isBlank()) return
        val examples = runCatching {
            org.json.JSONArray(preferences.getString("examples", "[]"))
        }.getOrDefault(org.json.JSONArray())
        val normalized = safeText.trim().lowercase()
        val next = org.json.JSONArray()
        for (index in 0 until examples.length()) {
            val item = examples.optJSONObject(index) ?: continue
            if (item.optString("text").trim().lowercase() != normalized) next.put(item)
        }
        next.put(JSONObject().put("text", safeText).put("label", label))
        val bounded = org.json.JSONArray()
        val start = (next.length() - 80).coerceAtLeast(0)
        for (index in start until next.length()) bounded.put(next.get(index))
        preferences.edit().putString("examples", bounded.toString()).apply()
    }
}
private class MicroPythonRuntime {
    external fun nativeInit(source: String): Boolean
    external fun nativePlan(requestJson: String): String?
    external fun nativeShutdown()
    companion object { init { System.loadLibrary("pocketmind_micropython") } }
}
internal sealed class MicroPythonRoute {
    data class DeviceData(val intent: LocalIntent, val plan: JSONObject) : MicroPythonRoute()
    data class Calculation(val expression: String) : MicroPythonRoute()
    data class DeviceAction(val toolName: String, val arguments: JSONObject, val confirmationText: String) : MicroPythonRoute()
    data class MemoryRecall(val key: String) : MicroPythonRoute()
    data object Conversation : MicroPythonRoute()
    data object AiFallback : MicroPythonRoute()
}
internal object MicroPythonPlanValidator {
    private val timeHints = setOf("today","yesterday","day before yesterday","yesterday evening","yesterday morning","tonight","last night","this morning","this afternoon","this evening","last hour","past hour","last week","this week","last month","this month","since morning","since noon","since evening")
    private val aliases = mapOf("आज" to "today","कल" to "yesterday","परसों" to "day before yesterday","आज सुबह" to "this morning","आज दोपहर" to "this afternoon","कल रात" to "last night","ਅੱਜ" to "today","ਕੱਲ੍ਹ" to "yesterday","ਅੱਜ ਸਵੇਰੇ" to "this morning","ਕੱਲ੍ਹ ਰਾਤ" to "last night")
    fun validate(response: JSONObject): MicroPythonRoute = runCatching {
        if(!response.optBoolean("ok")) return MicroPythonRoute.AiFallback
        val p=response.getJSONObject("plan")
        if(p.optString("version")!="0.2.0") return MicroPythonRoute.AiFallback
        when(p.optString("route")){
            "CONVERSATION" -> MicroPythonRoute.Conversation
            "AI_REQUIRED" -> MicroPythonRoute.AiFallback
            "DEVICE_ACTION" -> action(p)
            "MEMORY_RECALL" -> memoryRecall(p)
            "DEVICE_DATA" -> data(p)
            "CALCULATION" -> calculation(p)
            else -> MicroPythonRoute.AiFallback
        }
    }.getOrDefault(MicroPythonRoute.AiFallback)
    private fun calculation(plan: JSONObject): MicroPythonRoute {
        val calculation = plan.optJSONObject("calculation") ?: return MicroPythonRoute.AiFallback
        val expression = calculation.optString("expression", "").trim()
        if (expression.isEmpty() || expression.length > 256) return MicroPythonRoute.AiFallback
        if (!Regex("^[0-9\\s().+*/×÷%^%-]+(?:of[0-9\\s().+*/×÷%^%-]+)?$", RegexOption.IGNORE_CASE).matches(expression)) {
            return MicroPythonRoute.AiFallback
        }
        if (Regex("\\d").findAll(expression).count() < 2) return MicroPythonRoute.AiFallback
        if (!Regex("[+*/×÷%^%-]|\\bof\\b").containsMatchIn(expression)) return MicroPythonRoute.AiFallback
        return MicroPythonRoute.Calculation(expression)
    }
    private fun action(plan: JSONObject): MicroPythonRoute {
        val action = plan.optJSONObject("action") ?: return MicroPythonRoute.AiFallback
        if (!action.optBoolean("requires_confirmation")) return MicroPythonRoute.AiFallback
        val parameters = action.optJSONObject("parameters") ?: return MicroPythonRoute.AiFallback
        fun exactKeys(vararg allowed: String) {
            val keys = mutableSetOf<String>()
            val iterator = parameters.keys()
            while (iterator.hasNext()) keys.add(iterator.next())
            require(keys.all { it in allowed.toSet() })
        }
        fun requiredText(key: String, max: Int): String {
            require(parameters.opt(key) is String)
            val value = parameters.optString(key, "").trim()
            require(value.isNotEmpty() && value.length <= max && value.none { it == '\n' || it == '\r' })
            return value
        }
        return when (action.optString("id")) {
            "memory_save" -> {
                exactKeys("key", "value")
                val key = requiredText("key", 80)
                val value = requiredText("value", 500)
                MicroPythonRoute.DeviceAction(
                    "memory_save",
                    JSONObject().put("key", key).put("value", value),
                    "Save this memory: $key = $value?"
                )
            }
            "reminder_create" -> {
                exactKeys("title", "when")
                val title = requiredText("title", 120)
                val whenText = requiredText("when", 128)
                MicroPythonRoute.DeviceAction(
                    "set_reminder",
                    JSONObject().put("title", title).put("when", whenText),
                    "Create reminder ‘$title’ for $whenText?"
                )
            }
            "alarm_create" -> {
                exactKeys("label", "when")
                val label = requiredText("label", 120)
                val whenText = requiredText("when", 128)
                MicroPythonRoute.DeviceAction(
                    "set_alarm",
                    JSONObject().put("label", label).put("when", whenText),
                    "Set alarm ‘$label’ for $whenText?"
                )
            }
            "timer_create" -> {
                exactKeys("minutes", "label")
                require(parameters.opt("minutes") is Number)
                val numericMinutes = parameters.get("minutes") as Number
                require(numericMinutes.toDouble() == numericMinutes.toInt().toDouble())
                val minutes = numericMinutes.toInt()
                require(minutes in 1..10080)
                val label = if (parameters.has("label")) requiredText("label", 120) else "Timer"
                MicroPythonRoute.DeviceAction(
                    "set_timer",
                    JSONObject().put("minutes", minutes).put("label", label),
                    "Start a $minutes-minute timer?"
                )
            }
            else -> MicroPythonRoute.AiFallback
        }
    }
    private fun memoryRecall(plan: JSONObject): MicroPythonRoute {
        val memory = plan.optJSONObject("memory") ?: return MicroPythonRoute.AiFallback
        val keys = mutableSetOf<String>()
        val iterator = memory.keys()
        while (iterator.hasNext()) keys.add(iterator.next())
        if (keys != setOf("key")) return MicroPythonRoute.AiFallback
        if (memory.opt("key") !is String) return MicroPythonRoute.AiFallback
        val key = memory.optString("key", "").trim()
        if (key.isEmpty() || key.length > 80 || key.any { it == '\n' || it == '\r' }) return MicroPythonRoute.AiFallback
        return MicroPythonRoute.MemoryRecall(key)
    }
    private fun data(p:JSONObject):MicroPythonRoute{
        val q=p.getJSONObject("query");val types=q.getJSONArray("event_types");require(types.length()==1)
        val kind=when(types.getString(0)){"call"->LocalIntentKind.CALLS;"sms"->LocalIntentKind.SMS;"notification"->LocalIntentKind.NOTIFICATIONS;else->return MicroPythonRoute.AiFallback}
        val aggregation = q.optString("aggregation","LIST")
        val action=when(aggregation){"LIST"->LocalQueryAction.LIST;"COUNT"->LocalQueryAction.COUNT;"LATEST"->LocalQueryAction.LATEST;"SEARCH"->LocalQueryAction.SEARCH;else->return MicroPythonRoute.AiFallback}
        require(action != LocalQueryAction.SEARCH || kind == LocalIntentKind.SMS)
        val searchText = if (q.isNull("text")) null else q.optString("text")
        require(action != LocalQueryAction.SEARCH || (!searchText.isNullOrBlank() && searchText.length <= 100 && searchText.split(Regex("\\s+")).size <= 10 && searchText.none { it == '\n' || it == '\r' }))
        require(action == LocalQueryAction.SEARCH || searchText == null)
        require(q.optInt("limit",20) in 1..20)
        val status=if(q.isNull("status"))null else q.optString("status")
        val actor=if(q.isNull("actor"))null else q.optString("actor");val source=if(q.isNull("source"))null else q.optString("source")
        require(status==null||status in setOf("MISSED","UNREAD"))
        require(status!="MISSED"||kind==LocalIntentKind.CALLS);require(status!="UNREAD"||kind==LocalIntentKind.NOTIFICATIONS);require(source==null||kind==LocalIntentKind.NOTIFICATIONS)
        require(actor==null||actor.length<=32);require(source==null||source.length<=64)
        val raw=if(q.isNull("time_hint"))null else q.optString("time_hint");val time=raw?.let{aliases[it]?:it}
        require(time==null||time in timeHints||Regex("^past [0-9]{1,5} (minutes?|hours?|days?)$").matches(time))
        val intent=LocalIntent(kind=kind,datePhrase=time,contact=actor?.takeIf{kind==LocalIntentKind.CALLS||kind==LocalIntentKind.SMS},callType=if(status=="MISSED")android.provider.CallLog.Calls.MISSED_TYPE else null,source=source?.takeIf{kind==LocalIntentKind.NOTIFICATIONS},unreadOnly=status=="UNREAD",action=action,searchText=searchText)
        return MicroPythonRoute.DeviceData(intent,JSONObject(p.toString()))
    }
}
