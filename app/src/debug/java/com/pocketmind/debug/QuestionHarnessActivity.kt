package com.pocketmind.debug

import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.pocketmind.ConversationState
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.question.QuestionPipeline
import com.pocketmind.question.QuestionRoute
import com.pocketmind.question.QuerySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.Locale

/** Debug-only in-APK integration suite. Uses production pipeline + persistent Room DB. */
class QuestionHarnessActivity : ComponentActivity() {
    private data class Case(val text: String, val expected: String, val contextType: String? = null)
    private data class Totals(
        var total: Int = 0, var correct: Int = 0, var dataQuestions: Int = 0,
        var matchedRows: Int = 0, var emptyOrUnresolved: Int = 0, var exceptions: Int = 0
    )
    private lateinit var runButton: Button
    private lateinit var output: TextView

    private val tuned = listOf(
        Case("show my notifications","DEVICE_DATA"),
        Case("how many notifications did I get today","DEVICE_DATA"),
        Case("show unread notifications from WhatsApp","DEVICE_DATA"),
        Case("show notifications containing invoice","DEVICE_DATA"),
        Case("show my SMS","DEVICE_DATA"),
        Case("show texts from Alice yesterday","DEVICE_DATA"),
        Case("how many messages do I have","DEVICE_DATA"),
        Case("show my calls","DEVICE_DATA"),
        Case("show missed calls","DEVICE_DATA"),
        Case("show calls from John this week","DEVICE_DATA"),
        Case("how long were my calls in total","DEVICE_DATA"),
        Case("show my reminders","DEVICE_DATA"),
        Case("list pending reminders","DEVICE_DATA"),
        Case("show my alarms","DEVICE_DATA"),
        Case("show my timers","DEVICE_DATA"),
        Case("show notifications by app","DEVICE_DATA"),
        Case("show notifications last 4hours","DEVICE_DATA"),
        Case("show SMS in the last 15minutes","DEVICE_DATA"),
        Case("show calls from Alice 2 hours ago","DEVICE_DATA"),
        Case("show notifications since morning","DEVICE_DATA"),
        Case("show calls between 5 and 7 pm","DEVICE_DATA"),
        Case("show notifications from Gmail and missed calls","DEVICE_DATA"),
        Case("list SMS from Alice and notifications from WhatsApp","DEVICE_DATA"),
        Case("show calls after lunch and notifications tonight","DEVICE_DATA"),
        Case("what about yesterday","DEVICE_DATA","notification"),
        Case("what is an SMS","KNOWLEDGE"),
        Case("why does my phone battery drain","KNOWLEDGE"),
        Case("how do I stop spam calls","CONVERSATION"),
        Case("hello, how are you","CONVERSATION"),
        Case("set a timer for ten minutes","DEVICE_ACTION")
    )

    // Kept separate from the tuned examples so improvements cannot silently tune these cases.
    private val holdout = listOf(
        Case("what notifcations did i get from alive last 4hours","DEVICE_DATA"),
        Case("got any misscall tonight lol","DEVICE_DATA"),
        Case("can u show texts from maya last 90minutes","DEVICE_DATA"),
        Case("did i get alerts on gmail since noon","DEVICE_DATA"),
        Case("check my missed call log between 5 and 7 pm pls","DEVICE_DATA"),
        Case("what are my newest whatsapp alerts","DEVICE_DATA"),
        Case("read the last sms i got from sam","DEVICE_DATA"),
        Case("how many calls from jordan 2 hours ago","DEVICE_DATA"),
        Case("anything unread in calendar notif since morning","DEVICE_DATA"),
        Case("show my reminders from friday","DEVICE_DATA"),
        Case("what last 4hours notification i have from alive and does it gave any misscall as well","DEVICE_DATA"),
        Case("did alice text me and any calls from bob too","DEVICE_DATA"),
        Case("check notifs of whatsapp plus missed calls from maya","DEVICE_DATA"),
        Case("show sms by sam then notifications on gmail","DEVICE_DATA"),
        Case("what is the latest alert i got on my phone","DEVICE_DATA"),
        Case("did i receive any text after lunch","DEVICE_DATA"),
        Case("show me calls from rachel yesterday evening","DEVICE_DATA"),
        Case("how many unread texts have i got","DEVICE_DATA"),
        Case("list notifications of teams since evening","DEVICE_DATA"),
        Case("any calls on monday from dad","DEVICE_DATA"),
        Case("hey there, how's your evening going","CONVERSATION"),
        Case("ugh i'm bored, say something funny","CONVERSATION"),
        Case("thanks a ton, that helped","CONVERSATION"),
        Case("why do folks leave texts on read","KNOWLEDGE"),
        Case("what even is rcs messaging","KNOWLEDGE"),
        Case("how do i block spam calls on android","CONVERSATION"),
        Case("do notifications use much battery","KNOWLEDGE"),
        Case("tell me a joke about phones","CONVERSATION"),
        Case("i had a rough day, can we talk","CONVERSATION"),
        Case("what's your opinion on texting etiquette","KNOWLEDGE"),
        Case("set a timer for twelve mins please","DEVICE_ACTION"),
        Case("remind me to ring mum at 6","DEVICE_ACTION"),
        Case("send alex a quick hello","DEVICE_ACTION"),
        Case("turn off the alarm that's buzzing","DEVICE_ACTION"),
        Case("make a reminder for the dentist tomorrow","DEVICE_ACTION"),
        Case("why is my phone battery draining so fast","KNOWLEDGE"),
        Case("what is a missed call anyway","KNOWLEDGE"),
        Case("how can i stop unknown callers","CONVERSATION"),
        Case("check the latest sms from maya and notifications from alive","DEVICE_DATA"),
        Case("did i get any calls this morning or texts last night","DEVICE_DATA")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24,24,24,24) }
        root.addView(TextView(this).apply { text = "PocketMind on-device question test"; textSize = 21f })
        root.addView(TextView(this).apply {
            text = "Runs real question phrasing through the production QuestionPipeline and the installed app's persistent Room database. No synthetic records are inserted and no user records are deleted."
            textSize = 14f; setPadding(0,12,0,16)
        })
        runButton = Button(this).apply { text = "Run question suite"; setOnClickListener { runSuite() } }
        root.addView(runButton)
        output = TextView(this).apply { text = "Ready. Tap Run question suite."; textSize = 14f; setTextIsSelectable(true) }
        root.addView(ScrollView(this).apply { addView(output) }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
    }

    private fun runSuite() {
        runButton.isEnabled = false
        output.text = "Running against the app's persistent Room database…"
        lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) { executeSuite() }
            output.text = report
            runButton.isEnabled = true
        }
    }

    private suspend fun executeSuite(): String {
        val dao = PocketMindDatabase.get(applicationContext).dao()
        // Identical production pipeline; disable only the notification-reported bookkeeping
        // side effect so a test run cannot change the user's notification state.
        val pipeline = QuestionPipeline(dao, markNotificationsReported = false)
        val failures = mutableListOf<String>()

        suspend fun runCases(cases: List<Case>, totals: Totals, group: String) {
            for (case in cases) {
                totals.total++
                val state = ConversationState()
                case.contextType?.let { type ->
                    state.rememberQuery(QuerySpec(eventTypes = listOf(type)).toJson(), emptyList(), "test context")
                }
                try {
                    val result = pipeline.handle(case.text, state)
                    if (result.route.name == case.expected) totals.correct++
                    else if (failures.size < 40) failures += "$group expected ${case.expected}, got ${result.route}: ${case.text}"
                    if (result.route == QuestionRoute.DEVICE_DATA) {
                        totals.dataQuestions++
                        val count = result.sections.sumOf { it.count }.takeIf { it > 0 } ?: (result.facts?.count ?: 0)
                        if (count > 0) totals.matchedRows += count else totals.emptyOrUnresolved++
                    }
                } catch (error: Exception) {
                    totals.exceptions++
                    if (failures.size < 40) failures += "$group exception ${error.javaClass.simpleName}: ${error.message}: ${case.text}"
                }
            }
        }

        val tunedTotals = Totals()
        val holdoutTotals = Totals()
        runCases(tuned, tunedTotals, "TUNED")
        runCases(holdout, holdoutTotals, "HOLDOUT")
        fun section(title: String, t: Totals) = buildString {
            append("$title\n")
            append("Cases: ${t.total}; route matches: ${t.correct}/${t.total} (${percent(t.correct,t.total)})\n")
            append("Device-data questions executed: ${t.dataQuestions}\n")
            append("Matching database rows counted: ${t.matchedRows}\n")
            append("Empty / unmatched / unresolved: ${t.emptyOrUnresolved}\n")
            append("Pipeline exceptions: ${t.exceptions}\n\n")
        }
        val report = buildString {
            append("POCKETMIND ON-DEVICE QUESTION REPORT\n")
            append("Database: persistent pocketmind.db\nRun: ${Instant.now()}\n\n")
            append(section("TUNED EXAMPLES", tunedTotals))
            append(section("UNTOUCHED HOLDOUT EXAMPLES", holdoutTotals))
            append("First ${failures.size} route mismatches / exceptions:\n")
            if (failures.isEmpty()) append("None\n") else failures.forEach { append("• $it\n") }
            append("\nEmpty database results are not route failures. They may mean this device has no captured record for the requested item, or the requested sender/app name is not present in the database.\n")
        }
        val json = JSONObject()
            .put("runAt", Instant.now().toString())
            .put("database", "persistent pocketmind.db")
            .put("tuned", totalsJson(tunedTotals))
            .put("holdout", totalsJson(holdoutTotals))
            .put("failures", JSONArray(failures))
        runCatching {
            val dir = File(filesDir, "question-harness").apply { mkdirs() }
            File(dir, "latest-report.md").writeText(report)
            File(dir, "latest-report.json").writeText(json.toString(2))
        }
        return report + "\nReport saved in app files: question-harness/latest-report.md"
    }

    private fun percent(correct: Int, total: Int): String =
        if (total == 0) "0.0%" else String.format(Locale.US, "%.1f%%", correct * 100.0 / total)

    private fun totalsJson(t: Totals) = JSONObject()
        .put("total",t.total).put("correct",t.correct).put("dataQuestions",t.dataQuestions)
        .put("matchedRows",t.matchedRows).put("emptyOrUnresolved",t.emptyOrUnresolved)
        .put("exceptions",t.exceptions)
}
