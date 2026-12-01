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
package com.example.appfunctions.agent.domain.policy

import androidx.appfunctions.metadata.AppFunctionPackageMetadata
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsUseCase
import com.example.appfunctions.agent.ui.screens.agentdemo.FakeSettingsRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManageDataSharingPolicyUseCaseTest {
    private val notes = "com.example.notes"
    private val chat = "com.example.chat"
    private val settings = FakeSettingsRepository()
    private val getAppFunctions = mockk<GetAppFunctionsUseCase>()

    private val useCase = ManageDataSharingPolicyUseCase(settings, getAppFunctions)

    init {
        every { getAppFunctions(any()) } returns
            flowOf(
                mapOf(
                    AppFunctionPackageMetadata(
                        chat,
                        components = androidx.appfunctions.metadata.AppFunctionComponentsMetadata(),
                    ) to emptyList(),
                    AppFunctionPackageMetadata(
                        notes,
                        components = androidx.appfunctions.metadata.AppFunctionComponentsMetadata(),
                    ) to emptyList(),
                ),
            )
    }

    @Test
    fun `apps are listed by package with no limit and every agent tool enabled`() =
        runTest {
            val state = useCase.observe().first()

            assertEquals(listOf(chat, notes), state.apps.map { it.packageName })
            assertTrue(state.apps.all { it.metadata == MetadataLevel.FULL && it.results == ResultLevel.FULL })
            assertEquals(ManageDataSharingPolicyUseCase.INTERNAL_TOOLS, state.internalTools.map { it.functionId })
            assertTrue(state.internalTools.all { it.enabled && !it.lockedOff })
        }

    @Test
    fun `a limit the person sets shows as the app's level and is kept`() =
        runTest {
            useCase.setMetadata(notes, MetadataLevel.MINIMAL)
            useCase.setResults(notes, ResultLevel.REDACTED)

            val row = useCase.observe().first().apps.single { it.packageName == notes }

            assertEquals(MetadataLevel.MINIMAL, row.metadata)
            assertEquals(ResultLevel.REDACTED, row.results)
            assertEquals(MetadataLevel.FULL, useCase.observe().first().apps.single { it.packageName == chat }.metadata)
        }

    @Test
    fun `the person can take back their own limit`() =
        runTest {
            useCase.setResults(notes, ResultLevel.STATUS_ONLY)
            useCase.setResults(notes, ResultLevel.FULL)

            assertEquals(ResultLevel.FULL, useCase.observe().first().apps.single { it.packageName == notes }.results)
        }

    @Test
    fun `what the developers shipped is the floor and cannot be relaxed`() =
        runTest {
            settings.bundledPolicy =
                AppFunctionDataPolicy(packages = mapOf(notes to DataRule(metadata = MetadataLevel.MINIMAL, results = ResultLevel.REDACTED)))

            useCase.setMetadata(notes, MetadataLevel.FULL)
            useCase.setResults(notes, ResultLevel.FULL)

            val row = useCase.observe().first().apps.single { it.packageName == notes }
            assertEquals(MetadataLevel.MINIMAL, row.metadata)
            assertEquals(ResultLevel.REDACTED, row.results)
            assertEquals(MetadataLevel.MINIMAL, row.metadataFloor)
            assertEquals(ResultLevel.REDACTED, row.resultsFloor)
            assertEquals(ResultLevel.REDACTED, settings.userDataPolicy.first().packages.getValue(notes).results)
        }

    @Test
    fun `an agent tool can be switched off and on, unless the developers switched it off`() =
        runTest {
            settings.bundledPolicy = AppFunctionDataPolicy(disabledInternalTools = setOf("generateImage"))

            useCase.setInternalToolEnabled("getCurrentLocation", false)
            useCase.setInternalToolEnabled("generateImage", true)

            val tools = useCase.observe().first().internalTools.associateBy { it.functionId }
            assertFalse(tools.getValue("getCurrentLocation").enabled)
            assertFalse(tools.getValue("getCurrentLocation").lockedOff)
            assertFalse(tools.getValue("generateImage").enabled)
            assertTrue(tools.getValue("generateImage").lockedOff)

            useCase.setInternalToolEnabled("getCurrentLocation", true)
            assertTrue(useCase.observe().first().internalTools.single { it.functionId == "getCurrentLocation" }.enabled)
        }
}
