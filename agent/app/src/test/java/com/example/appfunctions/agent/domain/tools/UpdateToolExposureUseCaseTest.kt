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
package com.example.appfunctions.agent.domain.tools

import com.example.appfunctions.agent.data.AppFunctionCatalogRepository
import com.example.appfunctions.agent.ui.screens.agentdemo.FakeSettingsRepository
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateToolExposureUseCaseTest {
    private val settings = FakeSettingsRepository()
    private val catalog = mockk<AppFunctionCatalogRepository>(relaxed = true)
    private val useCase = UpdateToolExposureUseCase(settings, catalog)

    @Test
    fun theSettingsAreWrittenThrough() =
        runTest {
            val send = ToolRef("com.chat", "send")

            useCase.setMode(ToolExposureMode.ALLOWLIST)
            useCase.setPackageAllowed("com.notes", true)
            useCase.setFunctionHidden(send, true)

            assertEquals(
                ToolExposureSettings(ToolExposureMode.ALLOWLIST, setOf("com.notes"), setOf(send)),
                settings.toolExposure.first(),
            )
        }

    @Test
    fun refreshReadsTheCatalogAgain() =
        runTest {
            useCase.refresh()

            coVerify(exactly = 1) { catalog.refresh() }
        }

    @Test
    fun aFunctionThatIsNotReadOnlyIsNeverStoredAsParallelSafe() =
        runTest {
            val send = ToolRef("com.chat", "send")

            useCase.setPolicy(send, ToolPolicy(SideEffect.SIDE_EFFECTING, parallelSafe = true, requiresConfirmation = true))

            assertEquals(
                ToolPolicy(SideEffect.SIDE_EFFECTING, parallelSafe = false, requiresConfirmation = true),
                settings.toolPolicies.first().overrides.getValue(send),
            )
        }
}
