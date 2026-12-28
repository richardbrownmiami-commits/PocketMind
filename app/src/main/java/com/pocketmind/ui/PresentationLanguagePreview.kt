package com.pocketmind.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pocketmind.presentation.PresentationLanguage
import com.pocketmind.presentation.PresentationLibrary

private data class PresentationSample(val key: String, val titleKey: String, val values: Map<String, String>)

@Composable
fun PresentationLanguagePreview() {
    val context = LocalContext.current
    var language by remember { mutableStateOf(PresentationLanguage.ENGLISH) }
    var languageMenu by remember { mutableStateOf(false) }
    val pack = remember(language) { PresentationLibrary.load(context, language) }
    val samples = listOf(
        PresentationSample("greeting.hello", "sample.greeting", emptyMap()),
        PresentationSample("notifications.none", "sample.notifications", emptyMap()),
        PresentationSample("alarm.created", "sample.alarm", mapOf("task" to "Morning walk", "time" to "7:00 AM")),
        PresentationSample("reminder.created", "sample.reminder", mapOf("task" to "Pay electricity bill", "time" to "Tomorrow, 10:00 AM")),
        PresentationSample("error.generic", "sample.error", emptyMap())
    )

    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("LANGUAGE & RESPONSE LIBRARY", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Text("Preview local vocabulary, response templates and translations. Each language has its own editable copy.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(pack.translations["language"] ?: "Language", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(language.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(onClick = { languageMenu = true }) {
                Text(pack.translations["changeLanguage"] ?: "Change")
            }
            DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                PresentationLanguage.values().forEach { option ->
                    DropdownMenuItem(text = { Text(option.displayName) }, onClick = {
                        language = option
                        languageMenu = false
                    })
                }
            }
        }

        Text(pack.translations["vocabulary"] ?: "Vocabulary", style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold)
        pack.vocabulary.forEach { (group, words) ->
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(pack.translations[group] ?: group, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
                Text(words.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            }
        }

        Text(pack.translations["responseExamples"] ?: "Response examples", style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold)
        samples.forEach { sample ->
            val title = pack.translations[sample.titleKey] ?: sample.key
            val variants = PresentationLibrary.variants(pack, sample.key, sample.values)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    variants.forEachIndexed { index, phrase ->
                        Text((index + 1).toString() + ". " + phrase, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        Text(pack.translations["translationNote"] ?: "Translations are stored separately for each language.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
