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
package com.example.appfunctions.agent.domain.diagnostics

import com.example.appfunctions.agent.ui.screens.agentdemo.FakeSettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManageDiagnosticsSettingsUseCaseTest {
    private val settings = FakeSettingsRepository()
    private val repository = FakeDiagnosticsRepository(listOf(sampleRun()))
    private val useCase = ManageDiagnosticsSettingsUseCase(settings, repository)

    @Test
    fun `shorter limits are saved within bounds and applied to what is stored at once`() =
        runBlocking {
            useCase.update(DiagnosticsSettings(retentionDays = 0, maxRuns = 5))

            val saved = useCase.settings.first()
            assertEquals(DiagnosticsSettings.MIN_RETENTION_DAYS, saved.retentionDays)
            assertEquals(DiagnosticsSettings.MIN_RUNS, saved.maxRuns)
            assertEquals(saved, repository.prunedWith)
            assertEquals(1, repository.runs.value.size)
        }

    @Test
    fun `turning recording off deletes what was recorded`() =
        runBlocking {
            useCase.update(DiagnosticsSettings(enabled = false))

            assertTrue(repository.runs.value.isEmpty())
            assertNull(repository.prunedWith)
            assertEquals(false, useCase.settings.first().enabled)
        }

    @Test
    fun `clear deletes the runs and keeps the settings`() =
        runBlocking {
            useCase.clear()

            assertTrue(repository.runs.value.isEmpty())
            assertEquals(DiagnosticsSettings(), useCase.settings.first())
        }
}
