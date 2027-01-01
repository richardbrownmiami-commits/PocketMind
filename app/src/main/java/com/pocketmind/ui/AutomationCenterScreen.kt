package com.pocketmind.ui
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable fun AutomationCenterScreen(viewModel:AutomationCenterViewModel){
 val state by viewModel.state.collectAsState()
 var page by remember{mutableStateOf("home")};var edit by remember{mutableStateOf<AutomationDraft?>(null)}
 var category by remember{mutableStateOf("Reminder")};var name by remember{mutableStateOf("")}
 var sources by remember{mutableStateOf(setOf("SMS"))};var calls by remember{mutableStateOf(setOf("Incoming","Missed"))}
 var senderName by remember{mutableStateOf("")};var contact by remember{mutableStateOf("")};var number by remember{mutableStateOf("")};var app by remember{mutableStateOf("")}
 var keywords by remember{mutableStateOf("")};var excluded by remember{mutableStateOf("")};var matchAll by remember{mutableStateOf(false)}
 var taskTitle by remember{mutableStateOf("")};var details by remember{mutableStateOf("")};var priority by remember{mutableStateOf("Normal")}
 var due by remember{mutableStateOf("")};var lead by remember{mutableStateOf("0")};var alert by remember{mutableStateOf("Immediately")}
 var schedule by remember{mutableStateOf("On match")};var time by remember{mutableStateOf("08:00")};var days by remember{mutableStateOf(setOf(1,2,3,4,5))}
 var focus by remember{mutableStateOf("25")};var auto by remember{mutableStateOf(false)};var duplicates by remember{mutableStateOf(true)}
 var pause by remember{mutableStateOf(false)};var maxRuns by remember{mutableStateOf("0")};var test by remember{mutableStateOf("")}
 fun clear(){edit=null;category="Reminder";name="";sources=setOf("SMS");calls=setOf("Incoming","Missed");senderName="";contact="";number="";app="";keywords="";excluded="";matchAll=false;taskTitle="";details="";priority="Normal";due="";lead="0";alert="Immediately";schedule="On match";time="08:00";days=setOf(1,2,3,4,5);focus="25";auto=false;duplicates=true;pause=false;maxRuns="0";test=""}
 fun load(d:AutomationDraft){edit=d;category=d.category;name=d.title;sources=d.sources.toSet();calls=d.callTypes.toSet();senderName=d.senderNameFilter;contact=d.contactFilter;number=d.senderFilter;app=d.appFilter;keywords=d.keywords.joinToString(", ");excluded=d.excludedWords.joinToString(", ");matchAll=d.matchAll;taskTitle=d.taskTitle;details=d.taskDescription;priority=d.priority;due=d.dueDate;lead=d.reminderMinutesBefore.toString();alert=d.alertTiming;schedule=d.scheduleMode;time=d.scheduleTime;days=d.daysOfWeek.toSet();focus=d.focusDurationMinutes.toString();auto=d.autoCreate;duplicates=d.ignoreDuplicates;pause=d.pauseAfterMatch;maxRuns=d.maxExecutions.toString();test=""}
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("automation_center"),verticalArrangement=Arrangement.spacedBy(12.dp)){
  Text("Agents",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
  when(page){
   "home"->{
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
     Text("Agent workspace",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.SemiBold)
     Text("Control local automations and monitor their triggers.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Surface(Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(18.dp)){
     Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
      Text("AUTOMATION STATUS",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold)
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
       Column(Modifier.weight(1f)){Text(state.drafts.size.toString(),style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.SemiBold);Text("Total",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
       Column(Modifier.weight(1f)){Text(state.drafts.count{it.enabled}.toString(),style=MaterialTheme.typography.headlineMedium,color=MaterialTheme.colorScheme.tertiary,fontWeight=FontWeight.SemiBold);Text("Active",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
       Column(Modifier.weight(1f)){Text(state.drafts.count{!it.enabled}.toString(),style=MaterialTheme.typography.headlineMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,fontWeight=FontWeight.SemiBold);Text("Paused",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
      }
     }
    }
    Surface(onClick={clear();page="create"},modifier=Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.primaryContainer,shape=RoundedCornerShape(18.dp)){
     Row(Modifier.padding(17.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
      Surface(color=MaterialTheme.colorScheme.primary.copy(alpha=0.16f),shape=RoundedCornerShape(12.dp)){PocketIcon(PocketIconKind.PLUS, tint=MaterialTheme.colorScheme.primary, modifier=Modifier.padding(10.dp), size=22.dp)}
      Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){Text("Create an automation",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold);Text("Build a local trigger and response",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
      PocketIcon(PocketIconKind.ARROW_RIGHT, tint=MaterialTheme.colorScheme.primary, size=22.dp)
     }
    }
    Surface(onClick={page="list"},modifier=Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(18.dp)){
     Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
      Text("YOUR AUTOMATIONS",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold)
      Text("Manage rules · ${state.drafts.size}",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
      Text("Review conditions, test, pause or remove saved rules.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
     }
    }
    if(state.drafts.any{it.enabled}){
     Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
      Text("ACTIVE RULES",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold)
      state.drafts.filter{it.enabled}.take(3).forEach{draft->
       Surface(Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(14.dp)){
        Row(Modifier.padding(horizontal=14.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
         Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
          Text(draft.title,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
          Text(draft.category+" · "+draft.sources.joinToString(),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
         }
         Switch(checked=draft.enabled,onCheckedChange={viewModel.setDraftEnabled(draft.id,it)})
        }
       }
      }
      if(state.drafts.count{it.enabled}>3) TextButton(onClick={page="list"}){Text("View all active rules")}
     }
    }
    Surface(Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=0.55f),shape=RoundedCornerShape(14.dp)){
     Text("Local matching checks incoming SMS, app notifications and recent calls on this device. Actions currently surface as alerts and execution history.",Modifier.padding(13.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
   }
   "create"->{
    TextButton(onClick={page="home"}){Text("‹ Back")}
    Text(if(edit==null)"Manual Automation" else "Edit Automation",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
    Text("CATEGORY");ChoiceRow(listOf("Reminder","Alert","Focus","Task","Briefing"),category){category=it}
    OutlinedTextField(name,{name=it},Modifier.fillMaxWidth().testTag("automation_name"),label={Text("Automation name *")},singleLine=true)
    when(category){
     "Reminder"->{OutlinedTextField(taskTitle,{taskTitle=it},Modifier.fillMaxWidth(),label={Text("Reminder title *")});OutlinedTextField(details,{details=it},Modifier.fillMaxWidth(),label={Text("Notes")});OutlinedTextField(due,{due=it},Modifier.fillMaxWidth(),label={Text("Due date YYYY-MM-DD")});OutlinedTextField(lead,{lead=it.filter(Char::isDigit)},Modifier.fillMaxWidth(),label={Text("Alert minutes before")})}
     "Task"->{OutlinedTextField(taskTitle,{taskTitle=it},Modifier.fillMaxWidth(),label={Text("Task title *")});OutlinedTextField(details,{details=it},Modifier.fillMaxWidth(),label={Text("Description")});Text("Priority");ChoiceRow(listOf("Low","Normal","High","Urgent"),priority){priority=it};OutlinedTextField(due,{due=it},Modifier.fillMaxWidth(),label={Text("Due date YYYY-MM-DD")})}
     "Alert"->{OutlinedTextField(details,{details=it},Modifier.fillMaxWidth(),label={Text("Alert message")});Text("Alert timing");ChoiceRow(listOf("Immediately","At a chosen time","Daily summary"),alert){alert=it}}
     "Focus"->{OutlinedTextField(focus,{focus=it.filter(Char::isDigit)},Modifier.fillMaxWidth(),label={Text("Focus duration minutes")});OutlinedTextField(details,{details=it},Modifier.fillMaxWidth(),label={Text("Focus note")})}
     "Briefing"->OutlinedTextField(details,{details=it},Modifier.fillMaxWidth(),label={Text("Briefing topics / instructions")},minLines=2)
    }
    HorizontalDivider();Text("DETECTION SOURCES — MULTI SELECT",fontWeight=FontWeight.Bold)
    listOf("SMS","App notifications","Calls").forEach{source->CheckRow(source,source in sources){checked->sources=if(checked)sources+source else sources-source}}
    if("Calls" in sources){Text("Call types");listOf("Incoming","Missed","Outgoing").forEach{callType->CheckRow(callType,callType in calls){checked->calls=if(checked)calls+callType else calls-callType}}}
    Text("OPTIONAL SOURCE FILTERS",fontWeight=FontWeight.Bold)
    OutlinedTextField(senderName,{senderName=it},Modifier.fillMaxWidth(),label={Text("Sender name")})
    OutlinedTextField(contact,{contact=it},Modifier.fillMaxWidth(),label={Text("Contact name")})
    OutlinedTextField(number,{number=it},Modifier.fillMaxWidth(),label={Text("Phone number / address")})
    OutlinedTextField(app,{app=it},Modifier.fillMaxWidth(),label={Text("App name / package")})
    Text("MATCH CONDITIONS",fontWeight=FontWeight.Bold)
    OutlinedTextField(keywords,{keywords=it},Modifier.fillMaxWidth(),label={Text("Keywords / phrases, comma separated")},minLines=2)
    ChoiceRow(listOf("Match ANY","Match ALL"),if(matchAll)"Match ALL" else "Match ANY"){matchAll=it=="Match ALL"}
    OutlinedTextField(excluded,{excluded=it},Modifier.fillMaxWidth(),label={Text("Excluded words (optional)")})
    HorizontalDivider();Text("SCHEDULE",fontWeight=FontWeight.Bold)
    ChoiceRow(listOf("On match","Once","Daily","Weekdays","Custom"),schedule){schedule=it}
    if(schedule!="On match"){OutlinedTextField(time,{time=it.take(5)},Modifier.fillMaxWidth(),label={Text("Time HH:MM (24-hour)")});if(schedule=="Custom")Row{listOf("Mon","Tue","Wed","Thu","Fri","Sat","Sun").forEachIndexed{i,s->FilterChip(i+1 in days,{days=if(i+1 in days)days-(i+1) else days+(i+1)},label={Text(s)})}}}
    if(category=="Focus")Text("Focus sessions use the duration above and selected schedule.")
    CheckRow("Create automatically (where supported)",auto){auto=it};CheckRow("Ignore duplicates",duplicates){duplicates=it};CheckRow("Pause after first match",pause){pause=it}
    OutlinedTextField(maxRuns,{maxRuns=it.filter(Char::isDigit)},Modifier.fillMaxWidth(),label={Text("Maximum runs (0 = unlimited)")})
    Button(onClick={
     val errors=mutableListOf<String>();if(name.isBlank())errors.add("Name required");if(sources.isEmpty())errors.add("Select a source")
     if(keywords.isBlank()&&number.isBlank()&&contact.isBlank()&&senderName.isBlank()&&app.isBlank()&&!("Calls" in sources&&calls.isNotEmpty()))errors.add("Add a keyword, source filter or call type")
     if(category in listOf("Reminder","Task")&&taskTitle.isBlank())errors.add("Title required")
     if(category=="Focus"&&(focus.toIntOrNull()?:0) !in 1..1440)errors.add("Focus duration must be 1–1440")
     if(schedule!="On match"&&!Regex("^([01]\\d|2[0-3]):[0-5]\\d$").matches(time))errors.add("Invalid time")
     test=if(errors.isEmpty())"TEST PASSED: fields valid. Preview: "+category+" / "+name+" / "+sources.joinToString()+" / "+schedule+" "+time+". No action executed." else "TEST FAILED: "+errors.joinToString()
    },Modifier.fillMaxWidth().testTag("automation_test")){Text("Test Automation")}
    if(test.isNotBlank())Text(test,color=if(test.startsWith("TEST PASSED"))MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
    Button(onClick={
     val action=when(category){"Reminder"->"Create reminder";"Task"->"Create task";"Alert"->"Send alert";"Focus"->"Focus session";else->"Briefing"}
     viewModel.addManualAutomation(name,sources.toList(),calls.toList(),senderName,app,keywords.split(","),number,contact,matchAll,excluded.split(","),listOf(action),
      taskTitle,details,priority,due,lead.toIntOrNull()?:0,alert,auto,duplicates,pause,maxRuns.toIntOrNull()?:0,category,schedule,time,
      if(schedule=="Weekdays")listOf(1,2,3,4,5)else days.toList(),focus.toIntOrNull()?:25,edit?.id)
     if(name.isNotBlank()&&sources.isNotEmpty()&&(keywords.isNotBlank()||number.isNotBlank()||contact.isNotBlank()||senderName.isNotBlank()||app.isNotBlank()||("Calls" in sources&&calls.isNotEmpty()))&&(category !in listOf("Reminder","Task")||taskTitle.isNotBlank())&&(category!="Focus"||(focus.toIntOrNull()?:0) in 1..1440)&&(schedule=="On match"||runCatching{java.time.LocalTime.parse(time)}.isSuccess)){clear();page="list"}
    },Modifier.fillMaxWidth().testTag("automation_save")){Text(if(edit==null)"Save Automation" else "Save Changes")}
    Text(state.status,style=MaterialTheme.typography.bodySmall)
   }
   "list"->{
    TextButton(onClick={page="home"}){Text("‹ Back")}
    Text("Automation List",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
    Text("All: "+state.drafts.size+" · Active: "+state.drafts.count{it.enabled}+" · Paused: "+state.drafts.count{!it.enabled})
    if(state.drafts.isEmpty())Text("No automations saved yet.")
    state.drafts.forEach{d->Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp)){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
     Text(d.title,fontWeight=FontWeight.Bold);Text(d.category+" · "+if(d.prompt.isNotBlank())"AI generated" else "Manual",color=MaterialTheme.colorScheme.primary)
     Text("Sources: "+d.sources.joinToString());Text("Schedule: "+if(d.scheduleMode=="On match")"On matching conditions" else d.scheduleMode+" · "+d.scheduleTime)
     Text("Conditions: "+d.condition,style=MaterialTheme.typography.bodySmall);Text("Action: "+d.action)
     Row(verticalAlignment=Alignment.CenterVertically){Switch(d.enabled,{viewModel.setDraftEnabled(d.id,it)});Text(if(d.enabled)"Active" else "Paused")}
     Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){OutlinedButton(onClick={load(d);page="create"},Modifier.weight(1f)){Text("Edit")};OutlinedButton(onClick={viewModel.testDraft(d.id)},Modifier.weight(1f)){Text("Test")};OutlinedButton(onClick={viewModel.deleteDraft(d.id)},Modifier.weight(1f)){Text("Delete")}}
    }}}
    Text("EXECUTION HISTORY",fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
    state.history.take(20).forEach{Text(it.title+" · "+it.source+" · "+it.result,style=MaterialTheme.typography.bodySmall)}
    Text(state.status,style=MaterialTheme.typography.bodySmall)
   }
  }
 }
}
@Composable private fun ChoiceRow(options:List<String>,selected:String,onSelect:(String)->Unit){Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(3.dp)){options.forEach{FilterChip(selected==it,{onSelect(it)},label={Text(it)})}}}
@Composable private fun CheckRow(label:String,checked:Boolean,onChange:(Boolean)->Unit){Row(verticalAlignment=Alignment.CenterVertically){Checkbox(checked,onChange);Text(label)}}
