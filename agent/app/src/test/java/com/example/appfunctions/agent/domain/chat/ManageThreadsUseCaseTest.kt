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
package com.example.appfunctions.agent.domain.chat

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.appfunctions.agent.data.ChatRepository
import com.example.appfunctions.agent.data.LlmModel
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.RoomChatRepository
import com.example.appfunctions.agent.data.db.AppDatabase
import com.example.appfunctions.agent.data.db.dao.ChatDao
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ManageThreadsUseCaseTest {
    private lateinit var database: AppDatabase
    private lateinit var chatDao: ChatDao
    private lateinit var chatRepository: ChatRepository
    private lateinit var useCase: ManageThreadsUseCase
    private val testModelPro = LlmModel(LlmProviderName.GEMINI, "gemini-2.5-pro")
    private val testModelFlash = LlmModel(LlmProviderName.GEMINI, "gemini-2.5-flash")
    private val gemini = ProviderProfile.defaultGemini()

    @Before
    fun setup() {
        database =
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(),
                AppDatabase::class.java,
            )
                .allowMainThreadQueries()
                .build()
        chatDao = database.chatDao()
        chatRepository = RoomChatRepository(chatDao)
        useCase =
            ManageThreadsUseCase(
                chatRepository,
                { error("AppInteractionSessionRepository should not be used below API 37.2") },
            )
    }

    @After
    fun teardown() {
        database.close()
    }

    @Test
    fun getThreads_returnsThreadsFromRepository() =
        runBlocking {
            val threadId = useCase.createThread(gemini, testModelPro)

            val result = useCase.getThreads().first()

            assertEquals(1, result.size)
            assertEquals(threadId, result[0].threadId)
            assertEquals(testModelPro, result[0].llmModel)
        }

    @Test
    fun createThread_createsThreadInRepositoryAndReturnsId() =
        runBlocking {
            val threadId = useCase.createThread(gemini, testModelPro)

            val threads = useCase.getThreads().first()
            assertEquals(1, threads.size)
            assertEquals(threadId, threads[0].threadId)
            assertEquals(testModelPro, threads[0].llmModel)
        }

    @Test
    fun createThread_bindsTheThreadToTheGivenProfile() =
        runBlocking {
            useCase.createThread(gemini, testModelPro)

            assertEquals(gemini, useCase.getThreads().first().single().providerSnapshot)
        }

    @Test
    fun rebindThread_replacesTheModelAndTheSnapshot() =
        runBlocking {
            val threadId = useCase.createThread(gemini, testModelPro)
            val other = gemini.copy(id = "g2", displayName = "Work Gemini")

            useCase.rebindThread(threadId, other, testModelFlash)

            val threads = useCase.getThreads().first()
            assertEquals(1, threads.size)
            assertEquals(threadId, threads[0].threadId)
            assertEquals(testModelFlash, threads[0].llmModel)
            assertEquals(other, threads[0].providerSnapshot)
        }

    @Test
    fun aProfileOfAnotherProviderTypeCannotBeBoundToTheModel() =
        runBlocking {
            val openAi = gemini.copy(providerType = LlmProviderName.OPENAI_COMPATIBLE)
            val threadId = useCase.createThread(gemini, testModelPro)

            assertFailsWith<IllegalArgumentException> { useCase.createThread(openAi, testModelPro) }
            assertFailsWith<IllegalArgumentException> { useCase.rebindThread(threadId, openAi, testModelPro) }
            assertEquals(gemini, useCase.getThreads().first().single().providerSnapshot)
        }

    private suspend inline fun <reified T : Throwable> assertFailsWith(block: () -> Unit) {
        try {
            block()
            org.junit.Assert.fail("Expected ${T::class.simpleName}")
        } catch (e: Throwable) {
            if (e !is T) throw e
        }
    }

    @Test
    fun deleteThread_removesThreadFromRepository() =
        runBlocking {
            val threadId = useCase.createThread(gemini, testModelPro)

            useCase.deleteThread(threadId)

            val threads = useCase.getThreads().first()
            assertEquals(0, threads.size)
        }
}
