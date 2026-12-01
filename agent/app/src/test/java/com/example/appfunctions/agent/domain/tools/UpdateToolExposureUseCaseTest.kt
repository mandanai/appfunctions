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

            useCase.setPolicy(send, ToolPolicy(RiskCategory.DESTRUCTIVE, parallelSafe = true, requiresConfirmation = true))

            assertEquals(
                ToolPolicy(RiskCategory.DESTRUCTIVE, parallelSafe = false, requiresConfirmation = true),
                settings.toolPolicies.first().overrides.getValue(send),
            )
        }

    private val notes = ToolRef("com.notes", "create")

    private fun inspected(
        policy: ToolPolicy,
        askedByRule: Boolean = true,
        alwaysAllowed: Boolean = false,
    ) = InspectedFunction(
        ref = notes,
        description = "Creates a note",
        availability = ToolAvailability.Exposed,
        isHidden = false,
        policy = policy,
        askedByRule = askedByRule,
        alwaysAllowed = alwaysAllowed,
    )

    @Test
    fun block_hidesTheFunctionAndLeavesItsPolicyAlone() =
        runTest {
            useCase.setExecutionMode(inspected(ToolPolicy(RiskCategory.STATE_CHANGING)), ExecutionMode.BLOCK)

            assertEquals(setOf(notes), settings.toolExposure.first().hiddenFunctions)
            assertEquals(emptyMap<ToolRef, ToolPolicy>(), settings.toolPolicies.first().overrides)
        }

    @Test
    fun ask_offersTheFunctionAndMarksItAsAskedAbout() =
        runTest {
            useCase.setFunctionHidden(notes, true)

            useCase.setExecutionMode(inspected(ToolPolicy(RiskCategory.READ_ONLY), askedByRule = false), ExecutionMode.ASK)

            assertEquals(emptySet<ToolRef>(), settings.toolExposure.first().hiddenFunctions)
            assertEquals(true, settings.toolPolicies.first().overrides.getValue(notes).requiresConfirmation)
            assertEquals(RiskCategory.READ_ONLY, settings.toolPolicies.first().overrides.getValue(notes).risk)
        }

    @Test
    fun allow_offersTheFunctionAndLiftsOnlyItsOwnConfirmationFlag() =
        runTest {
            useCase.setFunctionHidden(notes, true)

            useCase.setExecutionMode(
                inspected(ToolPolicy(RiskCategory.READ_ONLY, requiresConfirmation = true), askedByRule = false),
                ExecutionMode.ALLOW,
            )

            assertEquals(emptySet<ToolRef>(), settings.toolExposure.first().hiddenFunctions)
            assertEquals(false, settings.toolPolicies.first().overrides.getValue(notes).requiresConfirmation)
        }

    @Test
    fun allow_writesNoOverrideWhenTheFunctionDidNotAskOnItsOwn() =
        runTest {
            useCase.setExecutionMode(inspected(ToolPolicy(RiskCategory.READ_ONLY), askedByRule = false), ExecutionMode.ALLOW)

            assertEquals(emptyMap<ToolRef, ToolPolicy>(), settings.toolPolicies.first().overrides)
        }

    @Test
    fun ask_endsAnAlwaysAllowAndWritesNoOverrideForAFunctionAskedByRule() =
        runTest {
            settings.setToolAlwaysAllowed(notes, true)

            useCase.setExecutionMode(inspected(ToolPolicy(), askedByRule = true, alwaysAllowed = true), ExecutionMode.ASK)

            assertEquals(emptySet<ToolRef>(), settings.toolPolicies.first().alwaysAllowed)
            assertEquals(emptyMap<ToolRef, ToolPolicy>(), settings.toolPolicies.first().overrides)
        }

    @Test
    fun block_endsAnAlwaysAllow() =
        runTest {
            settings.setToolAlwaysAllowed(notes, true)

            useCase.setExecutionMode(inspected(ToolPolicy(), alwaysAllowed = true), ExecutionMode.BLOCK)

            assertEquals(emptySet<ToolRef>(), settings.toolPolicies.first().alwaysAllowed)
            assertEquals(setOf(notes), settings.toolExposure.first().hiddenFunctions)
        }

    @Test
    fun allow_keepsAnAlwaysAllow() =
        runTest {
            settings.setToolAlwaysAllowed(notes, true)

            useCase.setExecutionMode(inspected(ToolPolicy(), alwaysAllowed = true), ExecutionMode.ALLOW)

            assertEquals(setOf(notes), settings.toolPolicies.first().alwaysAllowed)
        }
}
