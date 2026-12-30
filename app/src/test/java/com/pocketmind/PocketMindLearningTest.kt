package com.pocketmind

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PocketMindLearningTest {
    private lateinit var database: PocketMindDatabase
    private lateinit var learning: PocketMindLearning

    @Before fun setUp() {
        database = PocketMindDatabase.inMemory(ApplicationProvider.getApplicationContext<Context>())
        learning = PocketMindLearning(database.dao())
    }

    @After fun tearDown() {
        if (::database.isInitialized) database.close()
    }

    @Test fun generalizesReadOnlyCallWording() = runBlocking {
        learning.learn("Show my missed calls today", LocalIntentKind.CALLS)
        assertEquals(LocalIntentKind.CALLS, learning.predict("show calls")?.kind)
    }

    @Test fun doesNotGuessWhenCategoriesAreAmbiguous() = runBlocking {
        learning.learn("show my calls", LocalIntentKind.CALLS)
        learning.learn("show my messages", LocalIntentKind.SMS)
        assertNull(learning.predict("show"))
    }

    @Test fun personalNamesAreNotRequiredForPrediction() = runBlocking {
        learning.learn("show messages from Alice", LocalIntentKind.SMS)
        assertEquals(LocalIntentKind.SMS, learning.predict("show messages")?.kind)
    }

    @Test fun keepsAtMostEightyExamples() = runBlocking {
        repeat(85) { learning.learn("show my calls", LocalIntentKind.CALLS) }
        assertEquals(80, database.dao().recentLearningExamples().size)
    }

    @Test fun calculationIntentIsNeverLearned() = runBlocking {
        learning.learn("what is 20 plus 30", LocalIntentKind.CALCULATION)
        assertNull(learning.predict("what is 20 plus 30"))
    }
}
