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
package com.example.appfunctions.agent.domain.appfunction

import androidx.appfunctions.AppFunctionName
import androidx.appfunctions.AppFunctionState
import androidx.appfunctions.metadata.AppFunctionComponentsMetadata
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionPackageMetadata
import com.example.appfunctions.agent.data.AgentInternalTools
import com.example.appfunctions.agent.data.AppFunctionCatalogRepository
import com.example.appfunctions.agent.data.CatalogSnapshot
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.domain.policy.AppFunctionDataPolicy
import com.example.appfunctions.agent.domain.tools.ToolExposureMode
import com.example.appfunctions.agent.domain.tools.ToolExposureSettings
import com.example.appfunctions.agent.domain.tools.ToolRef
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GetAppFunctionsUseCaseTest {
    private val catalog: AppFunctionCatalogRepository = mockk()
    private val snapshots = MutableStateFlow(snapshotOf(emptyList()))
    private val settingsRepository: SettingsRepository = mockk()
    private val agentInternalTools: AgentInternalTools = mockk()

    private val disconnectedAppsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val exposureFlow = MutableStateFlow(ToolExposureSettings())

    private lateinit var useCase: GetAppFunctionsUseCase

    @Before
    fun setUp() {
        every { catalog.snapshots } returns snapshots
        every { settingsRepository.disconnectedApps } returns disconnectedAppsFlow
        every { settingsRepository.toolExposure } returns exposureFlow
        every { settingsRepository.dataPolicy } returns flowOf(AppFunctionDataPolicy.OPEN)
        every { agentInternalTools.getInternalToolsMetadata(any()) } returns emptyList()
        coEvery { agentInternalTools.isImageGenerationAvailable() } returns true

        useCase =
            GetAppFunctionsUseCase(
                catalog = catalog,
                settingsRepository = settingsRepository,
                agentInternalTools = agentInternalTools,
            )
    }

    @Test
    fun `default params return all external functions and internal tools without state or connection filtering`() =
        runTest {
            val notesPkg = createPackage("com.example.notes")
            val chatPkg = createPackage("com.example.chat")
            val internalPkg = createPackage(AgentInternalTools.INTERNAL_TOOL_PACKAGE)

            val enabledTool = createTool(notesPkg, "com.example.notes.createNote")
            val disabledTool = createTool(notesPkg, "com.example.notes.deleteNote")
            val disconnectedTool = createTool(chatPkg, "com.example.chat.sendMessage")
            val internalTool = createTool(internalPkg, "generateImage")

            disconnectedAppsFlow.value = setOf("com.example.chat")
            snapshots.value = snapshotOf(listOf(enabledTool, disabledTool, disconnectedTool))
            every { agentInternalTools.getInternalToolsMetadata(any()) } returns
                listOf(internalTool to createState(internalTool.name, isEnabled = true))

            val result = useCase().first()

            assertEquals(listOf(enabledTool, disabledTool), result[notesPkg])
            assertEquals(listOf(disconnectedTool), result[chatPkg])
            assertEquals(listOf(internalTool), result[internalPkg])
        }

    @Test
    fun `image generation is left out of the internal tools while no Gemini key is configured`() =
        runTest {
            snapshots.value = snapshotOf(emptyList())
            coEvery { agentInternalTools.isImageGenerationAvailable() } returns false

            useCase().first()

            coVerify { agentInternalTools.getInternalToolsMetadata(false) }
        }

    @Test
    fun `image generation is offered while a Gemini key is configured`() =
        runTest {
            snapshots.value = snapshotOf(emptyList())

            useCase().first()

            coVerify { agentInternalTools.getInternalToolsMetadata(true) }
        }

    @Test
    fun `progressiveToolDisclosure returns internal and discovery tools instead of app functions`() =
        runTest {
            val notesPkg = createPackage("com.example.notes")
            val internalPkg = createPackage(AgentInternalTools.INTERNAL_TOOL_PACKAGE)
            val notesTool = createTool(notesPkg, "createNote")
            val internalTool = createTool(internalPkg, "generateImage")
            val discoveryTool = createTool(internalPkg, AgentInternalTools.EXPAND_TOOL_DESCRIPTION)

            snapshots.value = snapshotOf(listOf(notesTool))
            every { agentInternalTools.getInternalToolsMetadata(any()) } returns
                listOf(internalTool to createState(internalTool.name, isEnabled = true))
            coEvery {
                agentInternalTools.buildToolDiscoveryTools(mapOf(notesPkg to listOf(notesTool)))
            } returns listOf(discoveryTool)

            val result =
                useCase(GetAppFunctionsParams(progressiveToolDisclosure = true)).first()

            assertEquals(mapOf(internalPkg to listOf(internalTool, discoveryTool)), result)
        }

    @Test
    fun `discovery tools are not built without progressiveToolDisclosure`() =
        runTest {
            val notesPkg = createPackage("com.example.notes")
            val notesTool = createTool(notesPkg, "createNote")
            snapshots.value = snapshotOf(listOf(notesTool))

            val result = useCase(GetAppFunctionsParams()).first()

            assertEquals(mapOf(notesPkg to listOf(notesTool)), result)
            coVerify(exactly = 0) { agentInternalTools.buildToolDiscoveryTools(any()) }
        }

    @Test
    fun `includeInternalTools false excludes internal tools`() =
        runTest {
            val notesPkg = createPackage("com.example.notes")
            val internalPkg = createPackage(AgentInternalTools.INTERNAL_TOOL_PACKAGE)
            val notesTool = createTool(notesPkg, "createNote")
            val internalTool = createTool(internalPkg, "generateImage")

            snapshots.value = snapshotOf(listOf(notesTool))
            every { agentInternalTools.getInternalToolsMetadata(any()) } returns
                listOf(internalTool to createState(internalTool.name, isEnabled = true))

            val result =
                useCase(GetAppFunctionsParams(includeInternalTools = false)).first()

            assertEquals(mapOf(notesPkg to listOf(notesTool)), result)
        }

    @Test
    fun `isEnabled and isConnected filters exclude disabled tools and disconnected apps while keeping internal tools`() =
        runTest {
            val notesPkg = createPackage("com.example.notes")
            val chatPkg = createPackage("com.example.chat")
            val internalPkg = createPackage(AgentInternalTools.INTERNAL_TOOL_PACKAGE)

            val enabledTool = createTool(notesPkg, "com.example.notes.createNote")
            val disabledTool = createTool(notesPkg, "com.example.notes.deleteNote")
            val disconnectedTool = createTool(chatPkg, "com.example.chat.sendMessage")
            val internalTool = createTool(internalPkg, "generateImage")

            disconnectedAppsFlow.value = setOf("com.example.chat")
            every { agentInternalTools.getInternalToolsMetadata(any()) } returns
                listOf(internalTool to createState(internalTool.name, isEnabled = true))
            snapshots.value = snapshotOf(listOf(enabledTool, disabledTool, disconnectedTool)) { it != disabledTool }

            val enabledConnected =
                useCase(
                    GetAppFunctionsParams(
                        isEnabled = true,
                        isConnected = true,
                        includeInternalTools = true,
                    ),
                ).first()

            assertEquals(
                mapOf(
                    notesPkg to listOf(enabledTool),
                    internalPkg to listOf(internalTool),
                ),
                enabledConnected,
            )

            val disabledOnly =
                useCase(GetAppFunctionsParams(isEnabled = false)).first()
            assertEquals(mapOf(notesPkg to listOf(disabledTool)), disabledOnly)

            val disconnectedOnly =
                useCase(GetAppFunctionsParams(isConnected = false)).first()
            assertEquals(mapOf(chatPkg to listOf(disconnectedTool)), disconnectedOnly)
        }

    @Test
    fun `targetPackageNames scopes returned functions strictly to requested packages`() =
        runTest {
            val notesPkg = createPackage("com.example.notes")
            val calendarPkg = createPackage("com.example.calendar")
            val internalPkg = createPackage(AgentInternalTools.INTERNAL_TOOL_PACKAGE)

            val notesTool = createTool(notesPkg, "createNote")
            val calendarTool = createTool(calendarPkg, "createEvent")
            val internalTool = createTool(internalPkg, "geocodeAddress")

            snapshots.value = snapshotOf(listOf(notesTool, calendarTool))
            every { agentInternalTools.getInternalToolsMetadata(any()) } returns
                listOf(internalTool to createState(internalTool.name, isEnabled = true))

            val result =
                useCase(
                    GetAppFunctionsParams(
                        targetPackageNames = setOf("com.example.calendar"),
                        isEnabled = true,
                        isConnected = true,
                        includeInternalTools = true,
                    ),
                ).first()

            assertEquals(mapOf(calendarPkg to listOf(calendarTool)), result)
        }

    @Test
    fun `an empty catalog still emits internal tools when includeInternalTools is true`() =
        runTest {
            val internalPkg = createPackage(AgentInternalTools.INTERNAL_TOOL_PACKAGE)
            val internalTool = createTool(internalPkg, "getCurrentLocation")
            every { agentInternalTools.getInternalToolsMetadata(any()) } returns
                listOf(internalTool to createState(internalTool.name, isEnabled = true))

            snapshots.value = snapshotOf(emptyList())

            val withInternal = useCase().first()
            assertEquals(mapOf(internalPkg to listOf(internalTool)), withInternal)

            val withoutInternal =
                useCase(GetAppFunctionsParams(includeInternalTools = false)).first()
            assertTrue(withoutInternal.isEmpty())
        }

    @Test
    fun `exposedOnly in allowlist mode keeps the allowed apps and the agent's own tools`() =
        runTest {
            val notesPkg = createPackage("com.example.notes")
            val chatPkg = createPackage("com.example.chat")
            val internalPkg = createPackage(AgentInternalTools.INTERNAL_TOOL_PACKAGE)
            val notesTool = createTool(notesPkg, "createNote")
            val chatTool = createTool(chatPkg, "sendMessage")
            val internalTool = createTool(internalPkg, "getCurrentLocation")
            snapshots.value = snapshotOf(listOf(notesTool, chatTool))
            every { agentInternalTools.getInternalToolsMetadata(any()) } returns
                listOf(internalTool to createState(internalTool.name, isEnabled = true))
            exposureFlow.value = ToolExposureSettings(ToolExposureMode.ALLOWLIST, allowedPackages = setOf("com.example.notes"))

            val result = useCase(GetAppFunctionsParams(exposedOnly = true)).first()

            assertEquals(mapOf(notesPkg to listOf(notesTool), internalPkg to listOf(internalTool)), result)
        }

    @Test
    fun `exposedOnly leaves out hidden functions of an allowed app`() =
        runTest {
            val notesPkg = createPackage("com.example.notes")
            val create = createTool(notesPkg, "createNote")
            val delete = createTool(notesPkg, "deleteNote")
            snapshots.value = snapshotOf(listOf(create, delete))
            exposureFlow.value = ToolExposureSettings(hiddenFunctions = setOf(ToolRef("com.example.notes", "deleteNote")))

            val result = useCase(GetAppFunctionsParams(exposedOnly = true)).first()

            assertEquals(mapOf(notesPkg to listOf(create)), result)
        }

    @Test
    fun `without exposedOnly the exposure settings do not apply`() =
        runTest {
            val notesPkg = createPackage("com.example.notes")
            val create = createTool(notesPkg, "createNote")
            snapshots.value = snapshotOf(listOf(create))
            exposureFlow.value = ToolExposureSettings(ToolExposureMode.ALLOWLIST)

            val result = useCase().first()

            assertEquals(mapOf(notesPkg to listOf(create)), result)
        }

    @Test
    fun `exposedOnly leaves out disconnected apps even when isConnected is not set`() =
        runTest {
            val notesPkg = createPackage("com.example.notes")
            val chatPkg = createPackage("com.example.chat")
            val create = createTool(notesPkg, "createNote")
            val send = createTool(chatPkg, "sendMessage")
            snapshots.value = snapshotOf(listOf(create, send))
            disconnectedAppsFlow.value = setOf("com.example.chat")

            val result = useCase(GetAppFunctionsParams(exposedOnly = true)).first()

            assertEquals(mapOf(notesPkg to listOf(create)), result)
        }

    @Test
    fun `changing the exposure settings emits the new set of functions`() =
        runTest {
            val notesPkg = createPackage("com.example.notes")
            val create = createTool(notesPkg, "createNote")
            snapshots.value = snapshotOf(listOf(create))
            val results = mutableListOf<Map<AppFunctionPackageMetadata, List<AppFunctionMetadata>>>()
            val job =
                launch(
                    UnconfinedTestDispatcher(testScheduler),
                ) { useCase(GetAppFunctionsParams(exposedOnly = true)).collect { results += it } }

            exposureFlow.value = ToolExposureSettings(ToolExposureMode.ALLOWLIST)
            job.cancel()

            assertEquals(listOf(mapOf(notesPkg to listOf(create)), emptyMap()), results)
        }

    private fun snapshotOf(
        tools: List<AppFunctionMetadata>,
        isEnabled: (AppFunctionMetadata) -> Boolean = { true },
    ) = CatalogSnapshot(
        functions = tools,
        enabled = tools.associate { it.name to isEnabled(it) },
        fingerprints = emptyMap(),
        generation = 1,
        refreshedAtMillis = 0,
    )

    private fun createPackage(packageName: String): AppFunctionPackageMetadata =
        AppFunctionPackageMetadata(
            packageName = packageName,
            components = AppFunctionComponentsMetadata(),
        )

    private fun createTool(
        packageMetadata: AppFunctionPackageMetadata,
        id: String,
    ): AppFunctionMetadata =
        mockk<AppFunctionMetadata>(relaxed = true).apply {
            every { this@apply.packageName } returns packageMetadata.packageName
            every { this@apply.id } returns id
            every { this@apply.name } returns AppFunctionName(packageMetadata.packageName, id)
            every { this@apply.packageMetadata } returns packageMetadata
        }

    private fun createState(
        name: AppFunctionName,
        isEnabled: Boolean,
    ): AppFunctionState =
        mockk<AppFunctionState>().apply {
            every { functionName } returns name
            every { this@apply.isEnabled } returns isEnabled
        }
}
