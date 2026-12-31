package com.pocketmind.ui
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.pocketmind.AutomationAlarmScheduler
import com.pocketmind.UniversalScheduleManager
import com.pocketmind.UniversalScheduleDraft
import com.pocketmind.UniversalScheduleInfo
import com.pocketmind.UniversalScheduleDetails
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalTime

data class AutomationDraft(
 val id:Long,val title:String,val trigger:String,val condition:String,val action:String,val prompt:String="",val scheduleTime:String="08:00",
 val daysOfWeek:List<Int> = listOf(1,2,3,4,5),val batteryBelowPercent:Int=0,val enabled:Boolean=false,val sources:List<String> = listOf("SMS"),
 val callTypes:List<String> = emptyList(),val senderNameFilter:String="",val appFilter:String="",val keywords:List<String> = emptyList(),
 val senderFilter:String="",val contactFilter:String="",val matchAll:Boolean=false,val excludedWords:List<String> = emptyList(),
 val actionTypes:List<String> = listOf("Alert"),val taskTitle:String="",val taskDescription:String="",val priority:String="Normal",
 val dueDate:String="",val reminderMinutesBefore:Int=0,val alertTiming:String="Immediately",val autoCreate:Boolean=false,
 val ignoreDuplicates:Boolean=true,val pauseAfterMatch:Boolean=false,val maxExecutions:Int=0,
 val category:String="Alert",val scheduleMode:String="Daily",val focusDurationMinutes:Int=25
)
data class AutomationExecutionRecord(val id:Long,val title:String,val source:String,val result:String,val executedAt:Long)
data class AutomationCenterState(val drafts:List<AutomationDraft> = emptyList(),val history:List<AutomationExecutionRecord> = emptyList(),val status:String="Choose a category to create an automation.",val plannerSchedules:List<UniversalScheduleInfo> = emptyList())

class AutomationCenterViewModel(application:Application):AndroidViewModel(application){
 private val prefs=application.getSharedPreferences("pocketmind_automations",Application.MODE_PRIVATE)
 private val _state=MutableStateFlow(AutomationCenterState(
  drafts=loadDrafts(),history=loadHistory(),plannerSchedules=UniversalScheduleManager.list(application)
 ))
 val state=_state.asStateFlow()

 fun refreshPlannerSchedules(){
  _state.value=_state.value.copy(plannerSchedules=UniversalScheduleManager.list(getApplication()))
 }
 fun getPlannerSchedule(id:Long):UniversalScheduleDetails? = UniversalScheduleManager.get(getApplication(),id)
 fun updatePlannerSchedule(id:Long,draft:UniversalScheduleDraft):Boolean{
  val saved=runCatching{UniversalScheduleManager.update(getApplication(),id,draft)}.getOrDefault(false)
  refreshPlannerSchedules()
  _state.value=_state.value.copy(status=if(saved)"Planner schedule updated and alarms recalculated." else "Unable to update this planner schedule.")
  return saved
 }
 fun setPlannerScheduleEnabled(id:Long,enabled:Boolean){
  UniversalScheduleManager.setEnabled(getApplication(),id,enabled)
  refreshPlannerSchedules()
 }
 fun deletePlannerSchedule(id:Long){
  UniversalScheduleManager.delete(getApplication(),id)
  refreshPlannerSchedules()
  _state.value=_state.value.copy(status="Planner schedule deleted.")
 }
 fun addManualAutomation(title:String,sources:List<String>,callTypes:List<String>,senderNameFilter:String,appFilter:String,keywords:List<String>,
 senderFilter:String,contactFilter:String,matchAll:Boolean,excludedWords:List<String>,actionTypes:List<String>,taskTitle:String,taskDescription:String,
 priority:String,dueDate:String,reminderMinutesBefore:Int,alertTiming:String,autoCreate:Boolean,ignoreDuplicates:Boolean,pauseAfterMatch:Boolean,maxExecutions:Int,
 category:String="Alert",scheduleMode:String="Daily",scheduleTime:String="08:00",daysOfWeek:List<Int> = listOf(1,2,3,4,5),focusDurationMinutes:Int=25,editId:Long?=null){
  val t=title.trim().take(80);val src=sources.distinct();val keys=keywords.map{it.trim()}.filter{it.isNotEmpty()}.distinct();val acts=actionTypes.distinct()
  fun fail(s:String){_state.value=_state.value.copy(status=s)}
  if(t.isBlank())return fail("Enter an automation name.")
  if(src.isEmpty())return fail("Select at least one source.")
  val hasCallTypeCondition = "Calls" in src && callTypes.isNotEmpty()
  if(keys.isEmpty()&&senderFilter.isBlank()&&contactFilter.isBlank()&&senderNameFilter.isBlank()&&appFilter.isBlank()&&!hasCallTypeCondition)return fail("Add a keyword, source filter or call type.")
  if(category !in listOf("Reminder","Alert","Focus","Task","Briefing"))return fail("Choose a category.")
  if(category in listOf("Reminder","Task")&&taskTitle.isBlank())return fail("Enter a ${category.lowercase()} title.")
  if(category=="Focus"&&focusDurationMinutes !in 1..1440)return fail("Focus duration must be 1–1440 minutes.")
  if(scheduleMode!="On match"&&runCatching{LocalTime.parse(scheduleTime)}.isFailure)return fail("Enter a valid schedule time.")
  if(acts.isEmpty())return fail("Choose an action.")
  val exclude=excludedWords.map{it.trim()}.filter{it.isNotEmpty()}.distinct()
  val condition=buildList{add(if(matchAll)"Match ALL" else "Match ANY");if(keys.isNotEmpty())add("keywords: ${keys.joinToString(", ")}");if(senderFilter.isNotBlank())add("number: ${senderFilter.trim()}");if(contactFilter.isNotBlank())add("contact: ${contactFilter.trim()}");if(senderNameFilter.isNotBlank())add("sender: ${senderNameFilter.trim()}");if(appFilter.isNotBlank())add("app: ${appFilter.trim()}");if(exclude.isNotEmpty())add("exclude: ${exclude.joinToString(", ")}")}.joinToString(" · ")
  val old=editId?.let{id->_state.value.drafts.firstOrNull{it.id==id}}
  val d=AutomationDraft(old?.id?:System.currentTimeMillis(),t,src.joinToString(", "),condition,acts.joinToString(", "),old?.prompt.orEmpty(),scheduleTime,daysOfWeek,
   old?.batteryBelowPercent?:0,old?.enabled?:false,src,callTypes.distinct(),senderNameFilter.trim(),appFilter.trim(),keys,senderFilter.trim(),contactFilter.trim(),
   matchAll,exclude,acts,taskTitle.trim().take(120),taskDescription.trim().take(1000),priority,dueDate.trim().take(40),reminderMinutesBefore.coerceIn(0,10080),
   alertTiming,autoCreate,ignoreDuplicates,pauseAfterMatch,maxExecutions.coerceIn(0,10000),category,scheduleMode,focusDurationMinutes.coerceIn(1,1440))
  val next=if(old==null)listOf(d)+_state.value.drafts else _state.value.drafts.map{if(it.id==editId)d else it}
  saveDrafts(next);_state.value=_state.value.copy(drafts=next,status=if(old==null)"Saved as paused. Activate it from Automation List when ready." else "Automation updated.")
 }
 private fun loadDrafts():List<AutomationDraft> = runCatching{
  val a=JSONArray(prefs.getString("drafts","[]"));(0 until a.length()).mapNotNull{i->val o=a.optJSONObject(i)?:return@mapNotNull null
   val days=o.optJSONArray("daysOfWeek")?:JSONArray().put(1).put(2).put(3).put(4).put(5)
   fun list(k:String,fb:List<String> = emptyList()):List<String>{val x=o.optJSONArray(k)?:return fb;return (0 until x.length()).map{x.optString(it)}.filter{it.isNotBlank()}}
   AutomationDraft(o.optLong("id"),o.optString("title"),o.optString("trigger"),o.optString("condition"),o.optString("action"),o.optString("prompt"),
    o.optString("scheduleTime","08:00"),(0 until days.length()).map{days.optInt(it)}.filter{it in 1..7},o.optInt("batteryBelowPercent"),o.optBoolean("enabled"),
    list("sources",listOf("SMS")),list("callTypes"),o.optString("senderNameFilter"),o.optString("appFilter"),list("keywords"),o.optString("senderFilter"),o.optString("contactFilter"),
    o.optBoolean("matchAll"),list("excludedWords"),list("actionTypes",listOf("Alert")),o.optString("taskTitle"),o.optString("taskDescription"),o.optString("priority","Normal"),
    o.optString("dueDate"),o.optInt("reminderMinutesBefore"),o.optString("alertTiming","Immediately"),o.optBoolean("autoCreate"),o.optBoolean("ignoreDuplicates",true),
    o.optBoolean("pauseAfterMatch"),o.optInt("maxExecutions"),o.optString("category","Alert"),o.optString("scheduleMode","Daily"),o.optInt("focusDurationMinutes",25))
  }
 }.getOrDefault(emptyList())
 private fun saveDrafts(ds:List<AutomationDraft>){val a=JSONArray();ds.take(50).forEach{d->a.put(JSONObject().put("id",d.id).put("title",d.title).put("trigger",d.trigger)
  .put("condition",d.condition).put("action",d.action).put("prompt",d.prompt).put("scheduleTime",d.scheduleTime).put("daysOfWeek",JSONArray(d.daysOfWeek))
  .put("batteryBelowPercent",d.batteryBelowPercent).put("enabled",d.enabled).put("sources",JSONArray(d.sources)).put("callTypes",JSONArray(d.callTypes))
  .put("senderNameFilter",d.senderNameFilter).put("appFilter",d.appFilter).put("keywords",JSONArray(d.keywords)).put("senderFilter",d.senderFilter).put("contactFilter",d.contactFilter)
  .put("matchAll",d.matchAll).put("excludedWords",JSONArray(d.excludedWords)).put("actionTypes",JSONArray(d.actionTypes)).put("taskTitle",d.taskTitle)
  .put("taskDescription",d.taskDescription).put("priority",d.priority).put("dueDate",d.dueDate).put("reminderMinutesBefore",d.reminderMinutesBefore)
  .put("alertTiming",d.alertTiming).put("autoCreate",d.autoCreate).put("ignoreDuplicates",d.ignoreDuplicates).put("pauseAfterMatch",d.pauseAfterMatch)
  .put("maxExecutions",d.maxExecutions).put("category",d.category).put("scheduleMode",d.scheduleMode).put("focusDurationMinutes",d.focusDurationMinutes))}
  prefs.edit().putString("drafts",a.toString()).apply()
 }
 private fun loadHistory():List<AutomationExecutionRecord> = runCatching{val a=JSONArray(prefs.getString("history","[]"));(0 until a.length()).mapNotNull{i->a.optJSONObject(i)?.let{o->AutomationExecutionRecord(o.optLong("id"),o.optString("title"),o.optString("source"),o.optString("result"),o.optLong("executedAt"))}}}.getOrDefault(emptyList())
 fun refreshHistory(){_state.value=_state.value.copy(history=loadHistory())}
 fun testDraft(id:Long){val d=_state.value.drafts.firstOrNull{it.id==id}?:return;_state.value=_state.value.copy(status="TEST PREVIEW: "+d.category+" · "+d.title+" · "+d.sources.joinToString()+" · no action executed.") }
 fun runNow(id:Long){testDraft(id)}
 fun setDraftEnabled(id:Long,enabled:Boolean){val d=_state.value.drafts.firstOrNull{it.id==id}?:return

  if(enabled && d.scheduleMode!="On match" && (runCatching{LocalTime.parse(d.scheduleTime)}.isFailure||d.daysOfWeek.isEmpty())){_state.value=_state.value.copy(status="Choose a valid time and at least one day.");return}
  val next=_state.value.drafts.map{if(it.id==id)it.copy(enabled=enabled)else it};saveDrafts(next)
  _state.value=_state.value.copy(drafts=next,status=if(enabled){if(d.scheduleMode=="On match")"Source matching activated." else "Scheduled automation activated."}else "Automation paused.")
  val changed=next.firstOrNull{it.id==id}?:return
  if(enabled && changed.scheduleMode!="On match")AutomationAlarmScheduler.scheduleNext(getApplication(),changed)else AutomationAlarmScheduler.cancel(getApplication(),id)
 }
 fun deleteDraft(id:Long){AutomationAlarmScheduler.cancel(getApplication(),id);val next=_state.value.drafts.filterNot{it.id==id};saveDrafts(next);_state.value=_state.value.copy(drafts=next,status="Automation deleted.")}
}
