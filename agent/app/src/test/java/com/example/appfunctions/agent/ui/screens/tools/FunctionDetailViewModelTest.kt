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
package com.example.appfunctions.agent.ui.screens.tools

import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import androidx.lifecycle.SavedStateHandle
import com.example.appfunctions.agent.domain.tools.ExecutionMode
import com.example.appfunctions.agent.domain.tools.InspectedApp
import com.example.appfunctions.agent.domain.tools.InspectedFunction
import com.example.appfunctions.agent.domain.tools.ObserveToolExposureUseCase
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.SchemaType
import com.example.appfunctions.agent.domain.tools.ToolAvailability
import com.example.appfunctions.agent.domain.tools.ToolDeclaration
import com.example.appfunctions.agent.domain.tools.ToolInspection
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.domain.tools.UpdateToolExposureUseCase
import com.example.appfunctions.agent.domain.tools.mapped
import com.example.appfunctions.agent.domain.tools.metadata
import com.example.appfunctions.agent.domain.tools.parameter
import com.example.appfunctions.agent.llm.gemini.GeminiToolRenderer
import com.example.appfunctions.agent.llm.openai.OpenAiToolRenderer
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FunctionDetailViewModelTest {
    private val observe = mockk<ObserveToolExposureUseCase>()
    private val update = mockk<UpdateToolExposureUseCase>(relaxed = true)
    private val ref = ToolRef("com.example.chat", "AppFunctions#send")

    private val declaration: ToolDeclaration =
        ToolDeclaration(
            "chat_send",
            mapped(
                metadata(
                    id = ref.functionId,
                    packageName = ref.packageName,
                    parameters = listOf(parameter("text", AppFunctionStringTypeMetadata(isNullable = false), description = "What to send")),
                    description = "Sends a message",
                ),
            ),
        )

    private fun function(declared: Boolean = true) =
        InspectedFunction(
            ref = ref,
            description = "Sends a message",
            availability = ToolAvailability.Exposed,
            isHidden = false,
            alias = "chat_send".takeIf { declared },
            policy = ToolPolicy(RiskCategory.STATE_CHANGING),
            declaration = declaration.takeIf { declared },
        )

    private fun inspection(vararg functions: InspectedFunction) =
        ToolInspection(
            apps = listOf(InspectedApp(ref.packageName, "Chat", true, true, false, functions.toList())),
            isLoaded = true,
        )

    private fun viewModel(
        inspection: ToolInspection,
        arguments: Map<String, Any?> =
            mapOf(FunctionDetailViewModel.ARG_PACKAGE to ref.packageName, FunctionDetailViewModel.ARG_FUNCTION to ref.functionId),
    ): FunctionDetailViewModel {
        every { observe(any()) } answers { firstArg<Flow<String?>>().map { inspection } }
        return FunctionDetailViewModel(SavedStateHandle(arguments), observe, update, OpenAiToolRenderer(), GeminiToolRenderer())
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun theFunctionIsShownWithItsParametersAndBothToolDeclarations() =
        runTest {
            val viewModel = viewModel(inspection(function()))
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            val state = viewModel.uiState.value

            assertEquals(DetailPhase.READY, state.phase)
            assertEquals("Chat", state.appLabel)
            assertEquals(listOf("text"), state.parameters.map { it.name })
            assertEquals(SchemaType.STRING, state.parameters.single().type)
            assertTrue(state.parameters.single().required)
            assertTrue(state.openAiJson!!.contains("\"type\": \"function\""))
            assertTrue(state.openAiJson!!.contains("chat_send"))
            assertNotNull(state.geminiJson)
            assertNotEquals(state.openAiJson, state.geminiJson)
            job.cancel()
        }

    @Test
    fun theOpenAiDeclarationIsShownFirstAndTheDialectCanBeSwitched() =
        runTest {
            val viewModel = viewModel(inspection(function()))
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            assertEquals(ToolDialect.OPENAI, viewModel.uiState.value.dialect)
            assertEquals(viewModel.uiState.value.openAiJson, viewModel.uiState.value.shownJson)

            viewModel.onDialectChange(ToolDialect.GEMINI)

            assertEquals(viewModel.uiState.value.geminiJson, viewModel.uiState.value.shownJson)
            job.cancel()
        }

    @Test
    fun aFunctionThatCannotBeDeclared_hasNoSchemaButStillShows() =
        runTest {
            val viewModel = viewModel(inspection(function(declared = false)))
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            val state = viewModel.uiState.value

            assertEquals(DetailPhase.READY, state.phase)
            assertNull(state.openAiJson)
            assertNull(state.shownJson)
            assertTrue(state.parameters.isEmpty())
            job.cancel()
        }

    @Test
    fun aFunctionThatIsGone_isNotFound() =
        runTest {
            val viewModel = viewModel(ToolInspection(isLoaded = true))
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            assertEquals(DetailPhase.NOT_FOUND, viewModel.uiState.value.phase)
            job.cancel()
        }

    @Test
    fun beforeTheCatalogIsRead_theScreenIsLoading() =
        runTest {
            val viewModel = viewModel(ToolInspection(isLoaded = false))
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            assertEquals(DetailPhase.LOADING, viewModel.uiState.value.phase)
            job.cancel()
        }

    @Test
    fun withoutArguments_nothingIsFound() =
        runTest {
            val viewModel = viewModel(inspection(function()), arguments = emptyMap())
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            assertEquals(DetailPhase.NOT_FOUND, viewModel.uiState.value.phase)
            job.cancel()
        }

    @Test
    fun theExecutionModeIsAppliedWithTheFunctionsCurrentPolicy() =
        runTest {
            val viewModel = viewModel(inspection(function()))
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            viewModel.onExecutionModeChange(ExecutionMode.BLOCK)

            coVerify { update.setExecutionMode(ref, ExecutionMode.BLOCK, ToolPolicy(RiskCategory.STATE_CHANGING)) }
            job.cancel()
        }

    @Test
    fun policyChangesAndClearsAreWrittenForThisFunction() =
        runTest {
            val viewModel = viewModel(inspection(function()))

            viewModel.onPolicyChange(ToolPolicy(RiskCategory.READ_ONLY))
            viewModel.onPolicyClear()

            coVerify { update.setPolicy(ref, ToolPolicy(RiskCategory.READ_ONLY)) }
            coVerify { update.clearPolicy(ref) }
        }
}
