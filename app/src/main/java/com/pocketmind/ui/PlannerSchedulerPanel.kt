package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pocketmind.SmartScheduleActivity
import com.pocketmind.UniversalScheduleDetails
import com.pocketmind.UniversalScheduleDraft
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val plannerDayNames = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

@Composable
fun PlannerSchedulerPanel(viewModel: AutomationCenterViewModel) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshPlannerSchedules() }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var detail by remember { mutableStateOf<UniversalScheduleDetails?>(null) }
    var name by remember { mutableStateOf("") }
    var startDate by remember { mutableStateOf("") }
    var endDate by remember { mutableStateOf("") }
    var selectedDays by remember { mutableStateOf(setOf<Int>()) }
    var generalNotes by remember { mutableStateOf("") }
    val activities = remember { mutableStateListOf<SmartScheduleActivity>() }
    var error by remember { mutableStateOf("") }
    var invalidActivityTimes by remember { mutableStateOf(setOf<Int>()) }

    fun loadSchedule(id: Long) {
        val schedule = viewModel.getPlannerSchedule(id) ?: return
        selectedId = id
        detail = schedule
        name = schedule.name
        startDate = schedule.startDate.toString()
        endDate = schedule.endDate.toString()
        selectedDays = schedule.daysOfWeek
        generalNotes = schedule.specialNotes.joinToString("\n")
        activities.clear()
        activities.addAll(schedule.activities)
        error = ""
        invalidActivityTimes = emptySet()
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("PLANNER SCHEDULER", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text("Plans created and confirmed in Chat", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            if (detail == null) {
                if (state.plannerSchedules.isEmpty()) {
                    Text("No confirmed chat plans yet. Create a plan in Chat and it will appear here after saving.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    state.plannerSchedules.forEach { schedule ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            onClick = { loadSchedule(schedule.id) }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(schedule.name, fontWeight = FontWeight.SemiBold)
                                    Text("${schedule.startDate} – ${if (schedule.endDate.year >= 2099) "Until stopped" else schedule.endDate} · ${schedule.activityCount} activities",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(if (schedule.enabled) "Enabled" else "Disabled",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (schedule.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(
                                    checked = schedule.enabled,
                                    onCheckedChange = { viewModel.setPlannerScheduleEnabled(schedule.id, it) }
                                )
                                TextButton(onClick = { loadSchedule(schedule.id) }) { Text("Edit") }
                            }
                        }
                    }
                }
                TextButton(onClick = { viewModel.refreshPlannerSchedules() }) { Text("Refresh plans") }
            } else {
                TextButton(onClick = { selectedId = null; detail = null; viewModel.refreshPlannerSchedules() }) {
                    Text("‹ All planner schedules")
                }
                Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Plan details and editable schedule settings", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(),
                    label = { Text("Schedule label") }, singleLine = true)
                HorizontalDivider()
                Text("RESCHEDULE", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                OutlinedTextField(startDate, { startDate = it }, Modifier.fillMaxWidth(),
                    label = { Text("Start date (YYYY-MM-DD)") }, singleLine = true)
                OutlinedTextField(endDate, { endDate = it }, Modifier.fillMaxWidth(),
                    label = { Text("End date (YYYY-MM-DD) · controls duration") }, singleLine = true)
                Text("Scheduled days", fontWeight = FontWeight.SemiBold)
                Text("Leave all days unselected for every day.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    plannerDayNames.forEachIndexed { index, day ->
                        FilterChip(
                            selected = index + 1 in selectedDays,
                            onClick = { selectedDays = if (index + 1 in selectedDays) selectedDays - (index + 1) else selectedDays + (index + 1) },
                            label = { Text(day) }
                        )
                    }
                }
                Text("Duration: " + runCatching {
                    val first = LocalDate.parse(startDate)
                    val last = LocalDate.parse(endDate)
                    if (last.year >= 2099) "Until stopped" else (java.time.temporal.ChronoUnit.DAYS.between(first, last) + 1).coerceAtLeast(0).toString() + " days"
                }.getOrDefault("Enter valid dates"))
                HorizontalDivider()
                Text("ACTIVITIES", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                activities.forEachIndexed { index, activity ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Activity ${index + 1}", fontWeight = FontWeight.SemiBold)
                        var activityTime by remember(selectedId, index) { mutableStateOf(activity.time.toString()) }
                        var description by remember(selectedId, index) { mutableStateOf(activity.description) }
                        var instructions by remember(selectedId, index) { mutableStateOf(activity.instructions) }
                        var notes by remember(selectedId, index) { mutableStateOf(activity.notes) }
                        OutlinedTextField(activityTime, { value ->
                            activityTime = value
                            val parsedTime = runCatching { LocalTime.parse(value) }.getOrNull()
                            if (parsedTime == null) {
                                invalidActivityTimes = invalidActivityTimes + index
                                error = "Invalid activity time: use HH:MM for Activity ${index + 1}."
                            } else {
                                activities[index] = activity.copy(time = parsedTime)
                                invalidActivityTimes = invalidActivityTimes - index
                                error = if (invalidActivityTimes.isEmpty()) "" else "Correct every invalid activity time before saving."
                            }
                        },
                            Modifier.fillMaxWidth(), label = { Text("Time (HH:MM)") }, singleLine = true)
                        OutlinedTextField(description, { description = it; activities[index] = activity.copy(description = it) },
                            Modifier.fillMaxWidth(), label = { Text("Activity") }, minLines = 1)
                        OutlinedTextField(instructions, { instructions = it; activities[index] = activity.copy(instructions = it) },
                            Modifier.fillMaxWidth(), label = { Text("Instructions") }, minLines = 2)
                        OutlinedTextField(notes, { notes = it; activities[index] = activity.copy(notes = it) },
                            Modifier.fillMaxWidth(), label = { Text("Activity notes") }, minLines = 2)
                    }
                    if (index != activities.lastIndex) HorizontalDivider()
                }
                HorizontalDivider()
                OutlinedTextField(generalNotes, { generalNotes = it }, Modifier.fillMaxWidth(),
                    label = { Text("General plan notes") }, minLines = 3)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val parsedStart = runCatching { LocalDate.parse(startDate) }.getOrNull()
                            val parsedEnd = runCatching { LocalDate.parse(endDate) }.getOrNull()
                            val validActivities = activities.mapNotNull { activity ->
                                val time = runCatching { LocalTime.parse(activity.time.toString()) }.getOrNull()
                                if (activity.description.isBlank()) null else activity.copy(time = time ?: activity.time)
                            }
                            if (invalidActivityTimes.isNotEmpty()) {
                                // Keep the editor open until every activity time is valid.
                            } else if (name.isBlank() || parsedStart == null || parsedEnd == null ||
                                parsedEnd.isBefore(parsedStart) || validActivities.isEmpty()
                            ) {
                                error = "Check the schedule name, dates, days and activity details."
                            } else {
                                val saved = viewModel.updatePlannerSchedule(
                                    requireNotNull(selectedId),
                                    UniversalScheduleDraft(
                                        name = name,
                                        activities = validActivities,
                                        daysOfWeek = selectedDays,
                                        startDate = parsedStart,
                                        endDate = parsedEnd,
                                        specialNotes = generalNotes.lines().map { it.trim() }.filter { it.isNotBlank() }
                                    )
                                )
                                if (saved) {
                                    loadSchedule(requireNotNull(selectedId))
                                    error = "Changes saved. Existing alarms were recalculated."
                                } else error = "Unable to save these changes."
                            }
                        }
                    ) { Text("Save changes") }
                    OutlinedButton(onClick = { selectedId?.let(viewModel::deletePlannerSchedule); selectedId = null; detail = null }) {
                        Text("Delete plan")
                    }
                }
                Text(state.status, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
