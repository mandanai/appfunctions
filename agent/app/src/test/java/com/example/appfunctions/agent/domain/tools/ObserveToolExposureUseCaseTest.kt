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

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.appfunctions.AppFunctionState
import androidx.appfunctions.metadata.AppFunctionBytesTypeMetadata
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import com.example.appfunctions.agent.data.AgentInternalTools
import com.example.appfunctions.agent.data.AppFunctionCatalogRepository
import com.example.appfunctions.agent.data.CatalogSnapshot
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.providers.ManageProviderProfilesUseCase
import com.example.appfunctions.agent.domain.providers.ProfileStatus
import com.example.appfunctions.agent.domain.providers.ProviderProfileItem
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ToolCallingMode
import com.example.appfunctions.agent.llm.configuration.ToolCallingSettings
import com.example.appfunctions.agent.llm.gemini.GeminiToolRenderer
import com.example.appfunctions.agent.llm.openai.OpenAiToolRenderer
import com.example.appfunctions.agent.ui.screens.agentdemo.FakeSettingsRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ObserveToolExposureUseCaseTest {
    private val settings = FakeSettingsRepository()
    private val snapshots = MutableStateFlow(snapshotOf(emptyList()))
    private val gemini = ProviderProfile.defaultGemini()
    private val openAi =
        ProviderProfile(
            id = "local",
            displayName = "Local",
            providerType = LlmProviderName.OPENAI_COMPATIBLE,
            baseUrl = "https://example.com/v1",
        )
    private var profiles =
        listOf(
            ProviderProfileItem(gemini, ProfileStatus.READY, isActive = true),
            ProviderProfileItem(openAi, ProfileStatus.READY, isActive = false),
        )
    private var internalTools = emptyList<AppFunctionMetadata>()

    private lateinit var useCase: ObserveToolExposureUseCase

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any<String>(), any<String>()) } returns 0
        val packageManager = mockk<PackageManager>()
        every { packageManager.getApplicationInfo(any<String>(), any<Int>()) } throws PackageManager.NameNotFoundException()
        val context = mockk<Context>()
        every { context.packageManager } returns packageManager
        val catalog = mockk<AppFunctionCatalogRepository>()
        every { catalog.snapshots } returns snapshots
        val manageProfiles = mockk<ManageProviderProfilesUseCase>()
        every { manageProfiles.observeItems() } answers { flowOf(profiles) }
        val agentInternalTools = mockk<AgentInternalTools>()
        every { agentInternalTools.getInternalToolsMetadata(any()) } answers { internalTools.map { it to mockk<AppFunctionState>() } }
        coEvery { agentInternalTools.isImageGenerationAvailable() } returns false
        useCase =
            ObserveToolExposureUseCase(
                context,
                catalog,
                settings,
                manageProfiles,
                ObserveToolPolicyResolverUseCase(settings) { emptyMap() },
                agentInternalTools,
                buildToolSetUseCase(),
                GeminiToolRenderer(),
                OpenAiToolRenderer(),
            )
    }

    private fun snapshotOf(
        tools: List<AppFunctionMetadata>,
        isEnabled: (AppFunctionMetadata) -> Boolean = { true },
    ) = CatalogSnapshot(tools, tools.associate { it.name to isEnabled(it) }, emptyMap(), generation = 1, refreshedAtMillis = 42)

    private val create =
        metadata("com.notes.Svc#create", "com.notes", parameters = listOf(parameter("title", AppFunctionStringTypeMetadata(false))))
    private val delete = metadata("com.notes.Svc#delete", "com.notes")
    private val send = metadata("com.chat.Svc#send", "com.chat")

    private suspend fun inspect(profileId: String? = null) = useCase(flowOf(profileId)).first()

    private fun ToolInspection.function(function: AppFunctionMetadata) =
        apps.flatMap { it.functions }.single { it.ref == function.toToolRef() }

    @Test
    fun everythingIsOfferedByDefaultAndDescribedInTheActiveProfilesDialect() =
        runTest {
            snapshots.value = snapshotOf(listOf(create, delete, send))

            val inspection = inspect()

            assertEquals(gemini.id, inspection.selectedProfileId)
            assertEquals(listOf("com.chat", "com.notes"), inspection.apps.map { it.packageName })
            assertTrue(inspection.apps.flatMap { it.functions }.all { it.availability == ToolAvailability.Exposed })
            assertEquals(3, inspection.usage.count)
            assertEquals(ToolBudget(64, 60_000), inspection.budget)
            val shown = inspection.function(create)
            assertEquals("com_notes_Svc_create", shown.alias)
            assertTrue(shown.declarationJson!!.contains("\"name\": \"com_notes_Svc_create\""))
            assertEquals(42L, inspection.refreshedAtMillis)
            assertTrue(inspection.isLoaded)
        }

    @Test
    fun aHiddenFunctionIsNotOfferedYetCanStillBeInspected() =
        runTest {
            snapshots.value = snapshotOf(listOf(create, delete))
            settings.setFunctionHidden(delete.toToolRef(), true)

            val inspection = inspect()

            val hidden = inspection.function(delete)
            assertEquals(ToolAvailability.Excluded(ExclusionReason.HIDDEN), hidden.availability)
            assertTrue(hidden.isHidden)
            assertNotNull(hidden.alias)
            assertNotNull(hidden.declarationJson)
            assertEquals(1, inspection.usage.count)
        }

    @Test
    fun inAllowlistModeOnlyTheAllowedAppsAreOffered() =
        runTest {
            snapshots.value = snapshotOf(listOf(create, send))
            settings.setToolExposureMode(ToolExposureMode.ALLOWLIST)
            settings.setPackageAllowed("com.notes", true)

            val inspection = inspect()

            assertEquals(ToolAvailability.Exposed, inspection.function(create).availability)
            assertEquals(ToolAvailability.Excluded(ExclusionReason.NOT_ALLOWLISTED), inspection.function(send).availability)
            assertEquals(mapOf("com.chat" to false, "com.notes" to true), inspection.apps.associate { it.packageName to it.isAllowed })
            assertEquals(ToolExposureMode.ALLOWLIST, inspection.settings.mode)
        }

    @Test
    fun aDisconnectedAppIsNotOffered() =
        runTest {
            snapshots.value = snapshotOf(listOf(create, send))
            settings.setAppConnected("com.chat", false)

            val inspection = inspect()

            assertEquals(ToolAvailability.Excluded(ExclusionReason.DISCONNECTED), inspection.function(send).availability)
            assertFalse(inspection.apps.single { it.packageName == "com.chat" }.isConnected)
        }

    @Test
    fun aFunctionTheSystemHasDisabledIsNeitherOfferedNorDescribed() =
        runTest {
            snapshots.value = snapshotOf(listOf(create, delete)) { it != delete }

            val disabled = inspect().function(delete)

            assertEquals(ToolAvailability.SystemDisabled, disabled.availability)
            assertNull(disabled.declarationJson)
        }

    @Test
    fun aFunctionThatCannotBeATool_saysWhereItsMetadataIsAtFault() =
        runTest {
            val upload =
                metadata("com.notes.Svc#upload", "com.notes", parameters = listOf(parameter("blob", AppFunctionBytesTypeMetadata(false))))
            snapshots.value = snapshotOf(listOf(create, upload))

            val rejected = inspect().function(upload).availability

            assertTrue(rejected is ToolAvailability.Rejected && rejected.summary.contains("params.blob"))
        }

    @Test
    fun theProfilesBudgetDecidesWhichFunctionsFitAndWhetherARequestFallsBackToDiscovery() =
        runTest {
            snapshots.value = snapshotOf(listOf(create, delete, send))
            val tight = gemini.copy(toolCalling = ToolCallingSettings(maxTools = 2))
            profiles = listOf(ProviderProfileItem(tight, ProfileStatus.READY, isActive = true))
            settings.setProgressiveToolDisclosure(false)

            val inspection = inspect()

            assertEquals(2, inspection.usage.count)
            assertEquals(
                1,
                inspection.apps.flatMap { it.functions }.count { it.availability == ToolAvailability.Excluded(ExclusionReason.BUDGET) },
            )
            assertTrue(inspection.wouldFallBackToDiscovery)
            assertTrue(inspection.usage.chars > 0)
        }

    @Test
    fun withProgressiveDisclosureOnTheBudgetOverflowIsNotAFallback() =
        runTest {
            snapshots.value = snapshotOf(listOf(create, delete, send))
            profiles =
                listOf(
                    ProviderProfileItem(gemini.copy(toolCalling = ToolCallingSettings(maxTools = 2)), ProfileStatus.READY, isActive = true),
                )
            settings.setProgressiveToolDisclosure(true)

            assertFalse(inspect().wouldFallBackToDiscovery)
        }

    @Test
    fun thePreviewedProfileDecidesTheDialect() =
        runTest {
            snapshots.value = snapshotOf(listOf(create))

            val geminiShown = inspect().function(create)
            val openAiInspection = inspect(openAi.id)
            val openAiShown = openAiInspection.function(create)

            assertEquals(openAi.id, openAiInspection.selectedProfileId)
            assertFalse(geminiShown.declarationJson!!.contains("\"type\": \"function\""))
            assertTrue(openAiShown.declarationJson!!.contains("\"type\": \"function\""))
        }

    @Test
    fun anUnknownProfileFallsBackToTheActiveOne() =
        runTest {
            snapshots.value = snapshotOf(listOf(create))

            assertEquals(gemini.id, inspect("missing").selectedProfileId)
            assertEquals(listOf(gemini.id, openAi.id), inspect().profiles.map { it.id })
        }

    @Test
    fun strictSchemasAreReportedPerFunctionWhenTheProfileAsksForThem() =
        runTest {
            val nullableRequired =
                metadata("com.notes.Svc#note", "com.notes", parameters = listOf(parameter("note", AppFunctionStringTypeMetadata(true))))
            snapshots.value = snapshotOf(listOf(create, nullableRequired))
            profiles =
                listOf(
                    ProviderProfileItem(
                        openAi.copy(toolCalling = ToolCallingSettings(strictSchemas = true)),
                        ProfileStatus.READY,
                        isActive = true,
                    ),
                )

            val inspection = inspect()

            assertTrue(inspection.strictRequested)
            assertEquals(StrictStatus.Eligible, inspection.function(create).strict)
            assertTrue(inspection.function(nullableRequired).strict is StrictStatus.Ineligible)
            assertTrue(inspection.function(create).declarationJson!!.contains("\"strict\": true"))
        }

    @Test
    fun strictSchemasAreNotRequestedOfGeminiOrWhenTheProfileLeavesThemOff() =
        runTest {
            snapshots.value = snapshotOf(listOf(create))

            assertFalse(inspect().strictRequested)
            assertEquals(StrictStatus.NotRequested, inspect(openAi.id).function(create).strict)
        }

    @Test
    fun theAgentsOwnToolsAreListedAndCounted() =
        runTest {
            internalTools = listOf(metadata("getCurrentLocation", AgentInternalTools.INTERNAL_TOOL_PACKAGE))
            snapshots.value = snapshotOf(listOf(create))

            val inspection = inspect()

            val agent = inspection.apps.single { it.isAgentTools }
            assertEquals(listOf("getCurrentLocation"), agent.functions.map { it.ref.functionId })
            assertEquals(2, inspection.usage.count)
            assertEquals(AgentInternalTools.INTERNAL_TOOL_PACKAGE, inspection.apps.last().packageName)
        }

    @Test
    fun turningToolCallingOffInTheProfileIsReported() =
        runTest {
            snapshots.value = snapshotOf(listOf(create))
            profiles =
                listOf(
                    ProviderProfileItem(
                        gemini.copy(toolCalling = ToolCallingSettings(ToolCallingMode.DISABLED)),
                        ProfileStatus.READY,
                        isActive = true,
                    ),
                )

            assertFalse(inspect().toolCallingEnabled)
        }

    @Test
    fun aCatalogErrorIsPassedOn() =
        runTest {
            snapshots.value = snapshotOf(listOf(create)).copy(error = "device unavailable")

            assertEquals("device unavailable", inspect().error)
        }
}
