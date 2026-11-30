/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.example.appfunctions.agent.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.appfunctions.agent.data.db.AppDatabase
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.domain.ToolOutputImage
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.ProviderOrigin
import com.example.appfunctions.agent.llm.core.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomConversationRepositoryTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: RoomConversationRepository
    private val model = LlmModel(LlmProviderName.GEMINI, "gemini-2.5-flash")

    @Before
    fun setup() {
        database =
            Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        repository = RoomConversationRepository(database.conversationDao())
        runBlocking {
            listOf("t1", "t2").forEach { database.chatDao().insertThread(ThreadEntity(it, 0L, model)) }
        }
    }

    @After
    fun teardown() {
        database.close()
    }

    private val rawMessage =
        buildJsonObject {
            put("role", "assistant")
            put("reasoning_content", "deep thoughts")
            put("provider_extra", buildJsonObject { put("signature", "abc==") })
            put("tool_calls", buildJsonArray {})
        }

    private val assistant =
        ConversationItem.AssistantTurn(
            parts =
                listOf(
                    AssistantPart.Reasoning("deep thoughts"),
                    AssistantPart.Text("Calling"),
                    AssistantPart.ToolCall("c1", "notes_create", """{"title":"x"}""", "com.example.notes", "createNote"),
                    AssistantPart.ToolCall("c2", "mystery", "not json at all"),
                ),
            origin = ProviderOrigin(LlmProviderName.OPENAI_COMPATIBLE, "gpt-4o", rawMessage),
        )

    @Test
    fun `every kind of item survives a round trip with its opaque provider data`() =
        runBlocking {
            val items =
                listOf(
                    ConversationItem.UserMessage("hello"),
                    assistant,
                    ConversationItem.ToolResults(listOf(ToolResult("c1", "notes_create", "createNote", "done", imageCount = 0))),
                )

            repository.append("t1", items)

            assertEquals(items, repository.getItems("t1"))
        }

    @Test
    fun `the profile that produced an assistant turn survives the round trip, so replay can be gated on it`() =
        runBlocking {
            val fromProfile = assistant.copy(origin = assistant.origin!!.copy(profileId = "p1"))
            val legacy = assistant

            repository.append("t1", listOf(fromProfile, legacy))

            val loaded = repository.getItems("t1").map { (it as ConversationItem.AssistantTurn).origin?.profileId }
            assertEquals(listOf("p1", null), loaded)
        }

    @Test
    fun `image bytes are not persisted but their count is`() =
        runBlocking {
            val withImage =
                ToolResult("c1", "w", "f", "r", imageCount = 1, images = listOf(ToolOutputImage("image/png", byteArrayOf(1, 2, 3))))

            repository.append("t1", listOf(ConversationItem.ToolResults(listOf(withImage))))

            val loaded = (repository.getItems("t1").single() as ConversationItem.ToolResults).results.single()
            assertEquals(1, loaded.imageCount)
            assertTrue(loaded.images.isEmpty())
        }

    @Test
    fun `items keep their order across appends and threads are separate`() =
        runBlocking {
            repository.append("t1", listOf(ConversationItem.UserMessage("1"), ConversationItem.UserMessage("2")))
            repository.append("t2", listOf(ConversationItem.UserMessage("other")))
            repository.append("t1", listOf(ConversationItem.UserMessage("3")))

            assertEquals(listOf("1", "2", "3"), repository.getItems("t1").map { (it as ConversationItem.UserMessage).text })
            assertEquals(listOf("other"), repository.getItems("t2").map { (it as ConversationItem.UserMessage).text })
        }

    @Test
    fun `appending nothing does nothing and an unknown thread has no items`() =
        runBlocking {
            repository.append("t1", emptyList())

            assertEquals(emptyList<ConversationItem>(), repository.getItems("t1"))
            assertEquals(emptyList<ConversationItem>(), repository.getItems("nobody"))
        }

    @Test
    fun `deleting a thread deletes its transcript`() =
        runBlocking {
            repository.append("t1", listOf(ConversationItem.UserMessage("1")))
            repository.append("t2", listOf(ConversationItem.UserMessage("2")))

            database.openHelper.writableDatabase.execSQL("DELETE FROM threads WHERE threadId = 't1'")

            assertEquals(emptyList<ConversationItem>(), repository.getItems("t1"))
            assertEquals(1, repository.getItems("t2").size)
        }
}
