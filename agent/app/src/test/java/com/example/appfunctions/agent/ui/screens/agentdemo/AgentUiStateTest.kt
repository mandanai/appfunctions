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
package com.example.appfunctions.agent.ui.screens.agentdemo

import com.example.appfunctions.agent.data.LlmModel
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentUiStateTest {
    private val gemini = ProviderProfile.defaultGemini()
    private val work = gemini.copy(id = "work", displayName = "Work Gemini")

    private val proModel = LlmModel(LlmProviderName.GEMINI, "gemini-3.1-pro-preview")
    private val flashModel = LlmModel(LlmProviderName.GEMINI, "gemini-flash-latest")
    private val ttsModel = LlmModel(LlmProviderName.GEMINI, "gemini-2.5-flash-preview-tts")
    private val liveModel = LlmModel(LlmProviderName.GEMINI, "gemini-3.8-live")

    private val pro = ModelChoice(gemini, proModel)
    private val flash = ModelChoice(gemini, flashModel)
    private val workPro = ModelChoice(work, proModel)

    // The default isn't the first available choice, so that the tests tell the two apart.
    private val availableModels = listOf(pro, flash)
    private val defaultModel = flash

    private fun thread(
        model: LlmModel,
        snapshot: ProviderProfile? = gemini,
    ): ThreadEntity = ThreadEntity(threadId = "thread-1", createdAt = 1_000L, llmModel = model, providerSnapshot = snapshot)

    @Test
    fun newThreadModel_currentChoiceOffered_returnsCurrentChoice() {
        val uiState = AgentUiState.Loaded(currentThread = thread(proModel), availableModels = availableModels, defaultModel = defaultModel)

        assertEquals(pro, uiState.newThreadModel)
    }

    @Test
    fun newThreadModel_sameModelOnAnotherProfile_returnsTheThreadsOwnProfile() {
        val uiState =
            AgentUiState.Loaded(
                currentThread = thread(proModel, snapshot = work),
                availableModels = listOf(pro, workPro, flash),
                defaultModel = defaultModel,
            )

        assertEquals(workPro, uiState.newThreadModel)
    }

    @Test
    fun newThreadModel_threadFromBeforeProfiles_matchesTheFirstProfileOfferingItsModel() {
        val uiState =
            AgentUiState.Loaded(
                currentThread = thread(proModel, snapshot = null),
                availableModels = listOf(workPro, pro, flash),
                defaultModel = defaultModel,
            )

        assertEquals(workPro, uiState.newThreadModel)
    }

    @Test
    fun newThreadModel_currentProfileNoLongerOffersTheModel_returnsDefault() {
        val uiState =
            AgentUiState.Loaded(
                currentThread = thread(proModel, snapshot = work),
                availableModels = availableModels,
                defaultModel = defaultModel,
            )

        assertEquals(defaultModel, uiState.newThreadModel)
    }

    @Test
    fun newThreadModel_currentModelNotOffered_returnsDefault() {
        val uiState = AgentUiState.Loaded(currentThread = thread(ttsModel), availableModels = availableModels, defaultModel = defaultModel)

        assertEquals(defaultModel, uiState.newThreadModel)
    }

    @Test
    fun newThreadModel_noModelsLoaded_keepsTheCurrentModelAndProfile() {
        val uiState = AgentUiState.Loaded(currentThread = thread(proModel, snapshot = work), availableModels = emptyList())

        assertEquals(workPro, uiState.newThreadModel)
    }

    @Test
    fun newThreadModel_noModelsLoadedAndNoSnapshot_returnsNull() {
        val uiState = AgentUiState.Loaded(currentThread = thread(proModel, snapshot = null), availableModels = emptyList())

        assertNull(uiState.newThreadModel)
    }

    @Test
    fun newThreadModel_noCurrentThread_returnsDefault() {
        val uiState = AgentUiState.Loaded(currentThread = null, availableModels = availableModels, defaultModel = defaultModel)

        assertEquals(defaultModel, uiState.newThreadModel)
    }

    @Test
    fun newThreadModel_noCurrentThreadAndNoModels_returnsNull() {
        assertNull(AgentUiState.Loaded(currentThread = null, availableModels = emptyList()).newThreadModel)
    }

    @Test
    fun newThreadModel_currentThreadLive_returnsDefault() {
        val uiState =
            AgentUiState.Loaded(
                currentThread = thread(liveModel),
                isCurrentThreadLive = true,
                availableModels = listOf(ModelChoice(gemini, liveModel)) + availableModels,
                defaultModel = defaultModel,
            )

        assertEquals(defaultModel, uiState.newThreadModel)
    }

    @Test
    fun newThreadModel_currentThreadLiveAndNoModels_returnsNull() {
        val uiState = AgentUiState.Loaded(currentThread = thread(liveModel), isCurrentThreadLive = true, availableModels = emptyList())

        assertNull(uiState.newThreadModel)
    }
}
