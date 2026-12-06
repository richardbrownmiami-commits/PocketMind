package com.pocketmind

import android.content.Context
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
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
                        val source = context.applicationContext.assets.open("pocketmind_engine.py").bufferedReader(Charsets.UTF_8).use { it.readText() }
                        check(runtime.nativeInit(source)) { "Embedded MicroPython could not load the engine" }
                        initialized = true
                    }
                    val request = JSONObject().put("text", text).put("context", previous ?: JSONObject.NULL)
                    val raw = runtime.nativePlan(request.toString()) ?: error("MicroPython returned no plan")
                    val response = JSONObject(raw)
                    check(response.optBoolean("ok")) { response.optString("error", "Invalid Python response") }
                    if (continuation.isActive) continuation.resume(response)
                } catch (error: Throwable) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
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
    data object Conversation : MicroPythonRoute()
    data object AiFallback : MicroPythonRoute()
}
internal object MicroPythonPlanValidator {
    private val timeHints = setOf("today","yesterday","day before yesterday","tonight","last night","this morning","this afternoon","this evening","last hour","past hour","last week","this week","last month","this month","since morning","since noon","since evening")
    private val aliases = mapOf("आज" to "today","कल" to "yesterday","परसों" to "day before yesterday","आज सुबह" to "this morning","आज दोपहर" to "this afternoon","कल रात" to "last night","ਅੱਜ" to "today","ਕੱਲ੍ਹ" to "yesterday","ਅੱਜ ਸਵੇਰੇ" to "this morning","ਕੱਲ੍ਹ ਰਾਤ" to "last night")
    fun validate(response: JSONObject): MicroPythonRoute = runCatching {
        if(!response.optBoolean("ok")) return MicroPythonRoute.AiFallback
        val p=response.getJSONObject("plan")
        if(p.optString("version")!="0.2.0") return MicroPythonRoute.AiFallback
        when(p.optString("route")){
            "CONVERSATION" -> MicroPythonRoute.Conversation
            "AI_REQUIRED" -> MicroPythonRoute.AiFallback
            "DEVICE_ACTION" -> {
                val a=p.optJSONObject("action") ?: return MicroPythonRoute.AiFallback
                if(!a.optBoolean("requires_confirmation") || a.optString("id") !in setOf("reminder_create","alarm_create","timer_create")) return MicroPythonRoute.AiFallback
                MicroPythonRoute.AiFallback
            }
            "DEVICE_DATA" -> data(p)
            else -> MicroPythonRoute.AiFallback
        }
    }.getOrDefault(MicroPythonRoute.AiFallback)
    private fun data(p:JSONObject):MicroPythonRoute{
        val q=p.getJSONObject("query");val types=q.getJSONArray("event_types");require(types.length()==1)
        val kind=when(types.getString(0)){"call"->LocalIntentKind.CALLS;"sms"->LocalIntentKind.SMS;"notification"->LocalIntentKind.NOTIFICATIONS;else->return MicroPythonRoute.AiFallback}
        val action=when(q.optString("aggregation","LIST")){"LIST"->LocalQueryAction.LIST;"COUNT"->LocalQueryAction.COUNT;"LATEST"->LocalQueryAction.LATEST;else->return MicroPythonRoute.AiFallback}
        require(q.optInt("limit",20) in 1..20)
        val status=if(q.isNull("status"))null else q.optString("status")
        require(status==null||status in setOf("MISSED","UNREAD"))
        require(status!="MISSED"||kind==LocalIntentKind.CALLS);require(status!="UNREAD"||kind!=LocalIntentKind.CALLS)
        val actor=if(q.isNull("actor"))null else q.optString("actor");val source=if(q.isNull("source"))null else q.optString("source")
        require(actor==null||actor.length<=32);require(source==null||source.length<=64)
        val raw=if(q.isNull("time_hint"))null else q.optString("time_hint");val time=raw?.let{aliases[it]?:it}
        require(time==null||time in timeHints||Regex("^past [0-9]{1,5} (minutes?|hours?|days?)$").matches(time))
        val intent=LocalIntent(kind=kind,datePhrase=time,contact=actor?.takeIf{kind==LocalIntentKind.CALLS||kind==LocalIntentKind.SMS},callType=if(status=="MISSED")android.provider.CallLog.Calls.MISSED_TYPE else null,source=source?.takeIf{kind==LocalIntentKind.NOTIFICATIONS},unreadOnly=status=="UNREAD",action=action)
        return MicroPythonRoute.DeviceData(intent,JSONObject(p.toString()))
    }
}
