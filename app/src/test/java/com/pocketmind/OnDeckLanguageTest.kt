package com.pocketmind

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeckLanguageTest {
    @Test fun onDeckPhraseIsTheOnlyScheduleListTrigger() {
        assertTrue(OnDeckLanguage.isOnDeckRequest("What's on deck?"))
        assertTrue(OnDeckLanguage.isOnDeckRequest("Show me what's ON DECK"))
        assertTrue(OnDeckLanguage.isOnDeckRequest("Let's see what's on deck"))
        assertFalse(OnDeckLanguage.isOnDeckRequest("What's coming up?"))
        assertFalse(OnDeckLanguage.isOnDeckRequest("Show my reminders"))
        assertFalse(OnDeckLanguage.isOnDeckRequest("Show my deck"))
    }

    @Test fun deleteRecognizerRequiresAnExplicitDeleteVerbAndScheduleType() {
        assertTrue(OnDeckLanguage.isDeleteRequest("Delete my medicine reminder"))
        assertTrue(OnDeckLanguage.isDeleteRequest("Remove my 8 PM alarm"))
        assertTrue(OnDeckLanguage.isDeleteRequest("Please cancel the timer"))
        assertFalse(OnDeckLanguage.isDeleteRequest("What's on deck?"))
        assertFalse(OnDeckLanguage.isDeleteRequest("Delete my notes"))
        assertFalse(OnDeckLanguage.isDeleteRequest("Show my alarm"))
    }
}
