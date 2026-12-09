package com.pocketmind

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.ChatMessageEntity
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class ChatPersistenceTest {
    private lateinit var database: PocketMindDatabase

    @Before fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), PocketMindDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After fun tearDown() { database.close() }

    @Test fun localCatalogQuestionsAndAnswersNeverEnterProviderHistory() = runBlocking {
        val dao = database.dao()
        dao.insertChatMessage(ChatMessageEntity(role = "user", source = "local", content = "private local query"))
        dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "local", content = "private local answer"))
        dao.insertChatMessage(ChatMessageEntity(role = "user", source = "user", content = "provider-visible question"))
        dao.insertChatMessage(ChatMessageEntity(role = "assistant", source = "provider", content = "provider-visible answer"))
        val history = dao.recentChatMessages().map { it.content }.toSet()
        assertEquals(setOf("provider-visible question", "provider-visible answer"), history)
    }

    @Test fun messagesArePersistedAndCanBeCleared() = runBlocking {
        val dao = database.dao()
        dao.insertChatMessage(ChatMessageEntity(role = "user", content = "Hello"))
        dao.insertChatMessage(ChatMessageEntity(role = "assistant", content = "Hi there"))
        assertEquals(listOf("user", "assistant"), dao.recentChatMessages().asReversed().map { it.role })
        dao.clearChatMessages()
        assertEquals(0, dao.recentChatMessages().size)
    }
}
