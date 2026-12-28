package com.pocketmind.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresentationLibraryTest {
    @Test
    fun rendersTemplatePlaceholdersForAlarmConfirmation() {
        val source = """
            {
              "schemaVersion": 1,
              "translations": { "alarm": "Alarm" },
              "vocabulary": { "alarm": ["alarm", "wake-up alert"] },
              "templates": {
                "alarm.created": [
                  "Alarm for {task} is set for {time}.",
                  "Done — {task} at {time}."
                ]
              }
            }
        """.trimIndent()

        val pack = PresentationLibrary.fromJson(PresentationLanguage.ENGLISH, source)
        val rendered = PresentationLibrary.variants(
            pack,
            "alarm.created",
            mapOf("task" to "Morning walk", "time" to "7:00 AM")
        )

        assertEquals(2, rendered.size)
        assertEquals("Alarm for Morning walk is set for 7:00 AM.", rendered[0])
        assertEquals("Done — Morning walk at 7:00 AM.", rendered[1])
    }

    @Test
    fun preservesUnknownPlaceholdersInsteadOfSilentlyDroppingData() {
        val source = """
            {
              "schemaVersion": 1,
              "translations": {},
              "vocabulary": {},
              "templates": { "reminder.created": ["Remember {task} at {time}."] }
            }
        """.trimIndent()

        val pack = PresentationLibrary.fromJson(PresentationLanguage.HINDI, source)
        val rendered = PresentationLibrary.variants(pack, "reminder.created", mapOf("task" to "medicine"))

        assertTrue(rendered.single().contains("{time}"))
        assertTrue(rendered.single().contains("medicine"))
    }
}
