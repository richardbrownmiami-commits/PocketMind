package com.pocketmind.presentation

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class PresentationPackAssetsTest {
    @Test
    fun everyLanguagePackContainsTheSameCoreTemplateKeys() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val expectedKeys = setOf(
            "greeting.hello",
            "notifications.none",
            "alarm.created",
            "reminder.created",
            "error.generic"
        )

        PresentationLanguage.values().forEach { language ->
            val pack = PresentationLibrary.load(context, language)
            assertTrue(pack.templates.keys.containsAll(expectedKeys))
            assertTrue(pack.vocabulary.isNotEmpty())
            assertTrue(pack.translations.isNotEmpty())
            expectedKeys.forEach { key ->
                assertFalse("Missing variants for $key in $language", pack.templates[key].isNullOrEmpty())
            }
        }
    }

    @Test
    fun localizedAlarmTemplateKeepsTaskAndTimeValues() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PresentationLanguage.values().forEach { language ->
            val pack = PresentationLibrary.load(context, language)
            val rendered = PresentationLibrary.variants(
                pack,
                "alarm.created",
                mapOf("task" to "Morning walk", "time" to "7:00 AM")
            )
            assertTrue(rendered.isNotEmpty())
            assertTrue(rendered.all { it.contains("Morning walk") && it.contains("7:00 AM") })
        }
    }
}
