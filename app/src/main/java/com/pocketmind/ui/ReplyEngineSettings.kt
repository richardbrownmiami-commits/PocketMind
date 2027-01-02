package com.pocketmind.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pocketmind.EncryptedProviderKeyStore
import com.pocketmind.reply.EngineLog
import com.pocketmind.reply.QuestionStats
import com.pocketmind.reply.TextStore
import java.text.DateFormat
import java.util.Date

/** Setting names for the reply engine (saved in PocketMind's normal "agent_settings"). */
object ReplyEngineSettings {
    const val PREFS = "agent_settings"
    const val KEY_LANGUAGE = "reply_language"            // english | hinglish | mix
    const val KEY_VARIED = "reply_varied_wording"        // true = vary the wording
    const val KEY_USUAL_QUESTIONS = "reply_usual_questions" // count questions + auto-answer usual ones
    const val KEY_OFFLINE_ONLY = "reply_offline_only"    // never use online AI or web search
}

/** One shared copy of the question counts and reply log (encrypted with the Android Keystore). */
object ReplyEngineStore {
    @Volatile private var stats: QuestionStats? = null
    @Volatile private var log: EngineLog? = null

    private fun slot(context: Context, name: String): TextStore {
        val keys = EncryptedProviderKeyStore(context.applicationContext)
        return object : TextStore {
            override fun read(): String? = runCatching { keys.read(name) }.getOrNull()
            override fun write(value: String) { runCatching { keys.save(name, value) } }
        }
    }

    @Synchronized fun stats(context: Context): QuestionStats =
        stats ?: QuestionStats(slot(context, "reply_engine_question_counts")).also { stats = it }

    @Synchronized fun log(context: Context): EngineLog =
        log ?: EngineLog(slot(context, "reply_engine_log"), max = 150).also { log = it }
}

@Composable
fun ReplyEngineSection() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(ReplyEngineSettings.PREFS, Context.MODE_PRIVATE) }
    var language by remember { mutableStateOf(prefs.getString(ReplyEngineSettings.KEY_LANGUAGE, "mix") ?: "mix") }
    var varied by remember { mutableStateOf(prefs.getBoolean(ReplyEngineSettings.KEY_VARIED, true)) }
    var usual by remember { mutableStateOf(prefs.getBoolean(ReplyEngineSettings.KEY_USUAL_QUESTIONS, true)) }
    var offline by remember { mutableStateOf(prefs.getBoolean(ReplyEngineSettings.KEY_OFFLINE_ONLY, false)) }
    var showCounts by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            Text("REPLY ENGINE", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text("How PocketMind words its offline answers, and what it learns from your questions. Everything stays on this phone.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Text("Answer language", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("english" to "English", "hinglish" to "Hinglish", "mix" to "Mix").forEach { (value, label) ->
                    val chosen = language == value
                    OutlinedButton(onClick = { language = value; prefs.edit().putString(ReplyEngineSettings.KEY_LANGUAGE, value).apply() },
                        modifier = Modifier.testTag("reply_language_$value")) {
                        Text(if (chosen) "✓ $label" else label)
                    }
                }
            }
            Text("Mix: a Hinglish question usually gets a Hinglish answer, an English question usually an English one.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            EngineSwitch("Varied wording", "Say answers in different ways and match your mood. Off = same wording every time.", varied, "reply_varied") {
                varied = it; prefs.edit().putBoolean(ReplyEngineSettings.KEY_VARIED, it).apply()
            }
            EngineSwitch("Usual questions", "Count repeated questions. A question asked 10 times in 30 days is answered by itself (top 3, text only) when you turn on the DB session.", usual, "reply_usual") {
                usual = it; prefs.edit().putBoolean(ReplyEngineSettings.KEY_USUAL_QUESTIONS, it).apply()
            }
            EngineSwitch("Offline only", "Never send questions to online AI or web search. Questions the offline rules don't understand get example questions instead.", offline, "reply_offline_only") {
                offline = it; prefs.edit().putBoolean(ReplyEngineSettings.KEY_OFFLINE_ONLY, it).apply()
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showCounts = true }, modifier = Modifier.testTag("reply_show_counts")) { Text("Question counts") }
                OutlinedButton(onClick = { showLog = true }, modifier = Modifier.testTag("reply_show_log")) { Text("Reply log") }
            }
            TextButton(onClick = { typed = ""; confirmReset = true }, modifier = Modifier.testTag("reply_reset")) {
                Text("Reset question counts and log…", color = MaterialTheme.colorScheme.error)
            }
            if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }

    if (showCounts) {
        val rows = remember { runCatching { ReplyEngineStore.stats(context).all(System.currentTimeMillis()) }.getOrDefault(emptyList()) }
        AlertDialog(onDismissRequest = { showCounts = false }, confirmButton = { TextButton(onClick = { showCounts = false }) { Text("Close") } },
            title = { Text("Question counts") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (rows.isEmpty()) Text("No questions counted yet.")
                    rows.forEach { (label, recent, total) ->
                        Text("$label\n$recent in the last 30 days · $total in total" + if (recent >= 10) " · ⭐ usual" else "",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            })
    }
    if (showLog) {
        val rows = remember { runCatching { ReplyEngineStore.log(context).entries() }.getOrDefault(emptyList()) }
        AlertDialog(onDismissRequest = { showLog = false }, confirmButton = { TextButton(onClick = { showLog = false }) { Text("Close") } },
            title = { Text("Reply log (newest first)") },
            text = {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (rows.isEmpty()) Text("No replies logged yet.")
                    rows.forEach { e ->
                        Text(buildString {
                            append(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(e.at)))
                            append(" · ").append(e.millis).append(" ms · ").append(e.source).append('\n')
                            append("You: ").append(e.question).append('\n')
                            append("Understood: ").append(e.understood).append('\n')
                            append("Found: ").append(e.found)
                            if (e.rules.isNotBlank()) append(" · Heads-ups: ").append(e.rules)
                            if (e.askedTimes > 0) append(" · Asked ").append(e.askedTimes).append("× in 30 days")
                            append('\n').append("Reply: ").append(e.reply.take(200))
                        }, style = MaterialTheme.typography.bodySmall)
                    }
                }
            })
    }
    if (confirmReset) {
        AlertDialog(onDismissRequest = { confirmReset = false },
            title = { Text("Reset question counts?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This clears all question counts, usual questions and the reply log. Your chats are not touched. Type YES to confirm.")
                    OutlinedTextField(typed, { typed = it }, singleLine = true, label = { Text("Type YES") },
                        modifier = Modifier.fillMaxWidth().testTag("reply_reset_yes"))
                }
            },
            confirmButton = {
                TextButton(enabled = typed.trim() == "YES", onClick = {
                    ReplyEngineStore.stats(context).reset()
                    ReplyEngineStore.log(context).clear()
                    status = "Question counts and reply log cleared."
                    confirmReset = false
                }) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } })
    }
}

@Composable
private fun EngineSwitch(label: String, supportingText: String, checked: Boolean, tag: String, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(supportingText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChecked, modifier = Modifier.testTag(tag))
    }
}
