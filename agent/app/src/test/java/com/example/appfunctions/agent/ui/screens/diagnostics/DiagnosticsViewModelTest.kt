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
package com.example.appfunctions.agent.ui.screens.diagnostics

import androidx.lifecycle.SavedStateHandle
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsClock
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsEnvironment
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsSettings
import com.example.appfunctions.agent.domain.diagnostics.ExportDiagnosticsUseCase
import com.example.appfunctions.agent.domain.diagnostics.FakeDiagnosticsRepository
import com.example.appfunctions.agent.domain.diagnostics.GetDiagnosticRunUseCase
import com.example.appfunctions.agent.domain.diagnostics.ManageDiagnosticsSettingsUseCase
import com.example.appfunctions.agent.domain.diagnostics.ObserveDiagnosticRunsUseCase
import com.example.appfunctions.agent.domain.diagnostics.PayloadInspectionState
import com.example.appfunctions.agent.domain.diagnostics.PayloadInspectionStore
import com.example.appfunctions.agent.domain.diagnostics.TraceEventType
import com.example.appfunctions.agent.domain.diagnostics.sampleRun
import com.example.appfunctions.agent.domain.execution.TurnClock
import com.example.appfunctions.agent.ui.screens.agentdemo.FakeSettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsViewModelTest {
    private val settings = FakeSettingsRepository()
    private val repository = FakeDiagnosticsRepository(listOf(sampleRun("a"), sampleRun("b")))
    private val environment = DiagnosticsEnvironment("1.0", "debug", isDebugBuild = true, sdkInt = 36)
    private val payloads = PayloadInspectionStore(environment, TurnClock(), TestScope(UnconfinedTestDispatcher()))
    private lateinit var viewModel: DiagnosticsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        viewModel =
            DiagnosticsViewModel(
                ObserveDiagnosticRunsUseCase(repository),
                ManageDiagnosticsSettingsUseCase(settings, repository),
                ExportDiagnosticsUseCase(repository, DiagnosticsClock(), environment),
                payloads,
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `the state holds the recorded runs, the settings and the payload inspection state`() =
        runTest {
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            val state = viewModel.uiState.value
            assertEquals(listOf("a", "b"), state.runs.map { it.correlationId })
            assertEquals(DiagnosticsSettings(), state.settings)
            assertEquals(PayloadInspectionState.Inactive, state.payloadInspection)
            job.cancel()
        }

    @Test
    fun `changing a setting saves it within bounds and keeps the others`() =
        runTest {
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            viewModel.onRetentionDaysChange(3)
            viewModel.onMaxRunsChange(50)

            assertEquals(DiagnosticsSettings(enabled = true, retentionDays = 3, maxRuns = 50), viewModel.uiState.value.settings)
            assertEquals(DiagnosticsSettings(retentionDays = 3, maxRuns = 50), repository.prunedWith)
            job.cancel()
        }

    @Test
    fun `turning recording off deletes the recorded runs`() =
        runTest {
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            viewModel.onEnabledChange(false)

            assertFalse(viewModel.uiState.value.settings.enabled)
            assertTrue(viewModel.uiState.value.runs.isEmpty())
            job.cancel()
        }

    @Test
    fun `clearing deletes the runs and keeps the settings`() =
        runTest {
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            viewModel.onClear()

            assertTrue(viewModel.uiState.value.runs.isEmpty())
            assertTrue(viewModel.uiState.value.settings.enabled)
            job.cancel()
        }

    @Test
    fun `payload inspection is switched on and off and its count follows`() =
        runTest {
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            viewModel.onActivatePayloadInspection()
            assertTrue(viewModel.uiState.value.payloadInspection is PayloadInspectionState.Active)

            viewModel.onDeactivatePayloadInspection()
            assertEquals(PayloadInspectionState.Inactive, viewModel.uiState.value.payloadInspection)
            job.cancel()
        }

    @Test
    fun `the export holds every stored run`() =
        runTest {
            val text = viewModel.exportText()

            assertEquals(2, Json.parseToJsonElement(text).jsonObject["runs"]!!.jsonArray.size)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsRunViewModelTest {
    private val repository = FakeDiagnosticsRepository(listOf(sampleRun("a"), sampleRun("b")))
    private val environment = DiagnosticsEnvironment("1.0", "debug", isDebugBuild = true, sdkInt = 36)
    private val payloads = PayloadInspectionStore(environment, TurnClock(), TestScope(UnconfinedTestDispatcher()))

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(id: String) =
        DiagnosticsRunViewModel(
            SavedStateHandle(mapOf(DiagnosticsRunViewModel.ARG_ID to id)),
            GetDiagnosticRunUseCase(repository),
            ExportDiagnosticsUseCase(repository, DiagnosticsClock(), environment),
            payloads,
        )

    @Test
    fun `the state holds the run, its tables and only its own payloads`() =
        runTest {
            val viewModel = viewModel("a")
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            val state = viewModel.uiState.value
            assertTrue(state.loaded)
            assertEquals("a", state.run?.summary?.correlationId)
            assertEquals(
                listOf(TraceEventType.MESSAGE_RECEIVED, TraceEventType.LLM_RESPONSE_RECEIVED, TraceEventType.RUN_ENDED),
                state.run?.events?.map { it.type },
            )
            assertTrue(state.payloads.isEmpty())
            job.cancel()
        }

    @Test
    fun `a run that is no longer stored is loaded but empty`() =
        runTest {
            val viewModel = viewModel("gone")
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            assertTrue(viewModel.uiState.value.loaded)
            assertEquals(null, viewModel.uiState.value.run)
            job.cancel()
        }

    @Test
    fun `the export holds only this run`() =
        runTest {
            val text = viewModel("b").exportText()

            val runs = Json.parseToJsonElement(text).jsonObject["runs"]!!.jsonArray
            assertEquals(1, runs.size)
        }
}
