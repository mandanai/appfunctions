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

import com.example.appfunctions.agent.domain.tools.ObserveToolExposureUseCase
import com.example.appfunctions.agent.domain.tools.ToolExposureMode
import com.example.appfunctions.agent.domain.tools.ToolInspection
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.domain.tools.UpdateToolExposureUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ToolExposureViewModelTest {
    private val observe = mockk<ObserveToolExposureUseCase>()
    private val update = mockk<UpdateToolExposureUseCase>(relaxed = true)
    private lateinit var viewModel: ToolExposureViewModel
    private val function = ToolRef("com.notes", "create")

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { observe(any()) } answers {
            firstArg<Flow<String?>>().map { ToolInspection(selectedProfileId = it, isLoaded = true) }
        }
        viewModel = ToolExposureViewModel(observe, update)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun theInspectionIsTheStateAndTheChosenProfileIsPassedToIt() =
        runTest {
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            assertEquals(null, viewModel.uiState.value.inspection.selectedProfileId)
            viewModel.onProfileSelected("local")

            assertEquals("local", viewModel.uiState.value.inspection.selectedProfileId)
            job.cancel()
        }

    @Test
    fun theAllowlistSwitchSetsTheMode() =
        runTest {
            viewModel.onAllowlistOnlyChange(true)
            viewModel.onAllowlistOnlyChange(false)

            coVerify { update.setMode(ToolExposureMode.ALLOWLIST) }
            coVerify { update.setMode(ToolExposureMode.ALL_DISCOVERED) }
        }

    @Test
    fun allowingAnAppIsPassedOn() =
        runTest {
            viewModel.onPackageAllowedChange("com.notes", true)

            coVerify { update.setPackageAllowed("com.notes", true) }
        }

    @Test
    fun offeringAFunctionUnhidesItAndSwitchingItOffHidesIt() =
        runTest {
            viewModel.onFunctionOfferedChange(function, offered = true)
            viewModel.onFunctionOfferedChange(function, offered = false)

            coVerify { update.setFunctionHidden(function, hidden = false) }
            coVerify { update.setFunctionHidden(function, hidden = true) }
        }

    @Test
    fun detailsOpenAndCloseOnePerFunction() =
        runTest {
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            viewModel.onToggleExpanded(function)
            assertEquals(setOf(function), viewModel.uiState.value.expanded)
            viewModel.onToggleExpanded(function)
            assertTrue(viewModel.uiState.value.expanded.isEmpty())
            job.cancel()
        }

    @Test
    fun refreshingShowsUntilTheCatalogIsReadAndIsNotStartedTwice() =
        runTest {
            val finish = CompletableDeferred<Unit>()
            coEvery { update.refresh() } coAnswers { finish.await() }
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

            viewModel.onRefresh()
            viewModel.onRefresh()
            assertTrue(viewModel.uiState.value.isRefreshing)
            finish.complete(Unit)

            assertFalse(viewModel.uiState.value.isRefreshing)
            coVerify(exactly = 1) { update.refresh() }
            job.cancel()
        }
}
