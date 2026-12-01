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

import android.util.Log
import androidx.appfunctions.metadata.AppFunctionBytesTypeMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import com.example.appfunctions.agent.data.AgentInternalTools
import com.example.appfunctions.agent.domain.policy.AppFunctionDataPolicy
import com.example.appfunctions.agent.domain.policy.DataRule
import com.example.appfunctions.agent.domain.policy.MetadataLevel
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BuildToolSetUseCaseTest {
    private val useCase = buildToolSetUseCase()
    private val policy = ToolNamingPolicy.OPENAI_COMPATIBLE

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any<String>(), any<String>()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun build_declaresMappedFunctionsAndRecordsRejectedOnes() {
        val good = metadata("com.example.Svc#send", packageName = "pkg.one")
        val bad =
            metadata(
                "com.example.Svc#upload",
                packageName = "pkg.one",
                parameters = listOf(parameter("blob", AppFunctionBytesTypeMetadata(false))),
            )

        val registry = useCase.build(listOf(good, bad), policy).registry

        assertEquals(listOf(ToolRef("pkg.one", good.id)), registry.declarations.map { it.ref })
        val rejected = registry.rejected.single()
        assertEquals(ToolRef("pkg.one", bad.id), rejected.ref)
        assertEquals("params.blob", rejected.path)
        assertNull(registry.resolve("com_example_Svc_upload"))
    }

    @Test
    fun build_classifiesInternalAndDiscoveryTools() {
        val discovery = metadata(AgentInternalTools.EXPAND_TOOL_DESCRIPTION, packageName = AgentInternalTools.INTERNAL_TOOL_PACKAGE)
        val internal = metadata("getCurrentLocation", packageName = AgentInternalTools.INTERNAL_TOOL_PACKAGE)
        val app = metadata("com.example.Svc#send", packageName = "pkg.one")

        val kinds = useCase.build(listOf(discovery, internal, app), policy).registry.declarations.associate { it.ref.functionId to it.kind }

        assertEquals(ToolKind.DISCOVERY, kinds[discovery.id])
        assertEquals(ToolKind.INTERNAL, kinds[internal.id])
        assertEquals(ToolKind.APP_FUNCTION, kinds[app.id])
    }

    @Test
    fun append_addsToolsWithoutRenamingDeclaredOnes() {
        val first = metadata("com.example.Svc#send", packageName = "pkg.one")
        val second = metadata("com.example.Svc#send", packageName = "pkg.two")
        val initial = useCase.build(listOf(first), policy)

        val appended = useCase.append(initial, listOf(second, first))

        assertEquals(initial.registry.aliasFor(first.toToolRef()), appended.registry.aliasFor(first.toToolRef()))
        assertEquals(2, appended.registry.declarations.size)
        assertTrue(appended.registry.aliasFor(second.toToolRef()) != appended.registry.aliasFor(first.toToolRef()))
    }

    @Test
    fun append_recordsRejectedFunctions() {
        val bad = metadata("upload", packageName = "pkg.one", parameters = listOf(parameter("blob", AppFunctionBytesTypeMetadata(false))))

        val appended = useCase.append(useCase.build(emptyList(), policy), listOf(bad))

        assertTrue(appended.registry.declarations.isEmpty())
        assertEquals(1, appended.registry.rejected.size)
    }

    @Test
    fun build_leavesOutFunctionsTheExposureDeniesAndSaysWhy() {
        val notes = metadata("create", packageName = "com.notes")
        val chat = metadata("send", packageName = "com.chat")
        val other = metadata("share", packageName = "com.other")
        val exposure =
            ToolExposurePolicy(
                ToolExposureSettings(ToolExposureMode.ALLOWLIST, allowedPackages = setOf("com.notes"), hiddenFunctions = emptySet()),
                disconnectedPackages = setOf("com.other"),
            )

        val registry = useCase.build(listOf(notes, chat, other), policy, ToolSetOptions(exposure = exposure)).registry

        assertEquals(listOf(notes.toToolRef()), registry.declarations.map { it.ref })
        assertEquals(
            setOf(
                ExcludedTool(chat.toToolRef(), ExclusionReason.NOT_ALLOWLISTED),
                ExcludedTool(other.toToolRef(), ExclusionReason.DISCONNECTED),
            ),
            registry.excluded.toSet(),
        )
        assertNull(registry.resolve("send"))
    }

    @Test
    fun append_keepsDeniedFunctionsOutOfTheModelsReach() {
        val notes = metadata("create", packageName = "com.notes")
        val hidden = metadata("delete", packageName = "com.notes")
        val exposure = ToolExposurePolicy(ToolExposureSettings(hiddenFunctions = setOf(hidden.toToolRef())))

        val appended = useCase.append(useCase.build(emptyList(), policy), listOf(notes, hidden), ToolSetOptions(exposure = exposure))

        assertEquals(listOf(notes.toToolRef()), appended.registry.declarations.map { it.ref })
        assertEquals(listOf(ExcludedTool(hidden.toToolRef(), ExclusionReason.HIDDEN)), appended.registry.excluded)
        assertNull(appended.registry.declarationFor(hidden.toToolRef()))
    }

    private fun sizes(vararg sizeByFunction: Pair<String, Int>): (ToolDeclaration, Boolean) -> Int {
        val bySize = sizeByFunction.toMap()
        return { declaration, _ -> bySize[declaration.ref.functionId] ?: 10 }
    }

    private fun tools() =
        listOf(
            metadata("zeta", packageName = "com.other"),
            metadata("alpha", packageName = "com.other"),
            metadata("create", packageName = "com.notes"),
            metadata("send", packageName = "com.chat"),
            metadata("target", packageName = "com.target"),
            metadata("expand_tool_description", packageName = AgentInternalTools.INTERNAL_TOOL_PACKAGE),
        )

    @Test
    fun build_withinTheBudget_declaresEverythingAndCountsTheUsage() {
        val set = useCase.build(tools(), policy, ToolSetOptions(budget = ToolBudget(10, 1_000), sizeOf = sizes()))

        assertEquals(6, set.registry.declarations.size)
        assertEquals(ToolUsage(count = 6, chars = 60), set.usage)
        assertFalse(set.cutByBudget)
    }

    @Test
    fun build_overTheToolCount_keepsTheMostImportantFirst() {
        val options =
            ToolSetOptions(
                budget = ToolBudget(maxTools = 4, maxMetadataChars = 1_000),
                priority = ToolPriority(targetPackage = "com.target", pinnedPackages = setOf("com.chat")),
                sizeOf = sizes(),
            )

        val set = useCase.build(tools(), policy, options)

        assertEquals(
            setOf("expand_tool_description", "target", "send", "create"),
            set.registry.declarations.mapTo(mutableSetOf()) { it.ref.functionId },
        )
        assertEquals(
            setOf(ToolRef("com.other", "alpha"), ToolRef("com.other", "zeta")),
            set.registry.excluded.filter { it.reason == ExclusionReason.BUDGET }.mapTo(mutableSetOf()) { it.ref },
        )
        assertTrue(set.cutByBudget)
        assertEquals(4, set.usage.count)
    }

    @Test
    fun build_overTheBudget_cutsTheSameToolsWhateverTheOrderTheyArrive() {
        val options = ToolSetOptions(budget = ToolBudget(3, 1_000), priority = ToolPriority(targetPackage = "com.target"), sizeOf = sizes())

        val forward = useCase.build(tools(), policy, options).registry
        val backward = useCase.build(tools().reversed(), policy, options).registry

        assertEquals(forward.declarations.map { it.ref }.toSet(), backward.declarations.map { it.ref }.toSet())
        assertEquals(forward.excluded.toSet(), backward.excluded.toSet())
    }

    @Test
    fun build_overTheCharacters_skipsTheToolThatDoesNotFitButKeepsSmallerOnes() {
        val options =
            ToolSetOptions(
                budget = ToolBudget(maxTools = 10, maxMetadataChars = 100),
                priority = ToolPriority(targetPackage = "com.target"),
                sizeOf = sizes("target" to 60, "send" to 60, "create" to 30, "alpha" to 5, "zeta" to 5, "expand_tool_description" to 5),
            )

        val set = useCase.build(tools(), policy, options)

        val declared = set.registry.declarations.mapTo(mutableSetOf()) { it.ref.functionId }
        assertEquals(setOf("expand_tool_description", "target", "create", "alpha"), declared)
        assertEquals(
            setOf(
                ExcludedTool(ToolRef("com.chat", "send"), ExclusionReason.BUDGET),
                ExcludedTool(ToolRef("com.other", "zeta"), ExclusionReason.BUDGET),
            ),
            set.registry.excluded.toSet(),
        )
        assertEquals(100, set.usage.chars)
    }

    @Test
    fun build_withNoRoomEvenForTheAgentsOwnTools_cutsThemToo() {
        val set =
            useCase.build(
                tools(),
                policy,
                ToolSetOptions(budget = ToolBudget(maxTools = 1, maxMetadataChars = 1_000), sizeOf = sizes()),
            )

        assertEquals(listOf("expand_tool_description"), set.registry.declarations.map { it.ref.functionId })
    }

    @Test
    fun append_countsWhatIsAlreadyDeclaredAndLeavesOutWhatDoesNotFit() {
        val options = ToolSetOptions(budget = ToolBudget(maxTools = 3, maxMetadataChars = 1_000), sizeOf = sizes())
        val initial =
            useCase.build(
                listOf(metadata("expand_tool_description", packageName = AgentInternalTools.INTERNAL_TOOL_PACKAGE)),
                policy,
                options,
            )
        val create = metadata("create", packageName = "com.notes")
        val send = metadata("send", packageName = "com.chat")
        val delete = metadata("delete", packageName = "com.notes")

        val appended = useCase.append(initial, listOf(create, send, delete), options)

        assertEquals(3, appended.registry.declarations.size)
        assertEquals(listOf(ExcludedTool(delete.toToolRef(), ExclusionReason.BUDGET)), appended.registry.excluded)
        assertTrue(appended.cutByBudget)
        assertNull(appended.registry.declarationFor(delete.toToolRef()))
    }

    @Test
    fun strictSchemas_markTheToolsWhoseSchemaAllowsIt() {
        val plain = metadata("plain", parameters = listOf(parameter("title", AppFunctionStringTypeMetadata(false))))
        val nullableRequired = metadata("nullable", parameters = listOf(parameter("note", AppFunctionStringTypeMetadata(true))))
        val seen = mutableListOf<Pair<String, Boolean>>()
        val options =
            ToolSetOptions(strictSchemas = true, sizeOf = {
                    declaration,
                    strict,
                ->
                seen += declaration.ref.functionId to strict
                1
            })

        val set = useCase.build(listOf(plain, nullableRequired), policy, options)

        assertEquals(setOf(plain.toToolRef()), set.strictEligible)
        assertEquals(listOf(nullableRequired.toToolRef()), set.strictViolations.keys.toList())
        assertTrue("plain" to true in seen)
        assertTrue("nullable" to false in seen)
    }

    @Test
    fun strictSchemas_areLeftAloneUnlessTheProviderTakesThem() {
        val set = useCase.build(listOf(metadata("plain")), policy, ToolSetOptions(strictSchemas = false))

        assertTrue(set.strictEligible.isEmpty())
        assertTrue(set.strictViolations.isEmpty())
    }

    @Test
    fun append_keepsTheStrictMarksOfDeclaredToolsAndAssessesTheNewOnes() {
        val options = ToolSetOptions(strictSchemas = true)
        val first = metadata("first", parameters = listOf(parameter("a", AppFunctionStringTypeMetadata(false))))
        val second = metadata("second", parameters = listOf(parameter("b", AppFunctionStringTypeMetadata(true))))

        val appended = useCase.append(useCase.build(listOf(first), policy, options), listOf(second), options)

        assertEquals(setOf(first.toToolRef()), appended.strictEligible)
        assertEquals(setOf(second.toToolRef()), appended.strictViolations.keys)
    }

    @Test
    fun minimalMetadata_keepsNamesAndTypesButDropsEveryDescription() {
        val private =
            metadata(
                "create",
                "com.example.private",
                listOf(parameter("title", AppFunctionStringTypeMetadata(false), description = "The note title")),
                description = "Creates a private note",
            )
        val open =
            metadata(
                "create",
                "com.example.open",
                listOf(parameter("title", AppFunctionStringTypeMetadata(false), description = "The note title")),
                description = "Creates a note",
            )
        val limits = AppFunctionDataPolicy(packages = mapOf("com.example.private" to DataRule(metadata = MetadataLevel.MINIMAL)))

        val toolSet =
            buildToolSetUseCase().build(
                listOf(private, open),
                ToolNamingPolicy.GEMINI,
                ToolSetOptions(exposure = ToolExposurePolicy(dataPolicy = limits)),
            )

        val byPackage = toolSet.registry.declarations.associateBy { it.ref.packageName }
        assertEquals("", byPackage.getValue("com.example.private").description)
        assertEquals("", byPackage.getValue("com.example.private").input.properties.getValue("title").description)
        assertTrue(byPackage.getValue("com.example.private").input.properties.containsKey("title"))
        assertEquals("Creates a note", byPackage.getValue("com.example.open").description)
        assertEquals("The note title", byPackage.getValue("com.example.open").input.properties.getValue("title").description)
    }

    @Test
    fun noneMetadata_isNotDeclaredAndIsReportedAsWithheldByPolicy() {
        val hidden = metadata("create", "com.example.private", description = "Creates a private note")
        val limits = AppFunctionDataPolicy(packages = mapOf("com.example.private" to DataRule(metadata = MetadataLevel.NONE)))

        val toolSet =
            buildToolSetUseCase().build(
                listOf(hidden),
                ToolNamingPolicy.GEMINI,
                ToolSetOptions(exposure = ToolExposurePolicy(dataPolicy = limits)),
            )

        assertTrue(toolSet.registry.declarations.isEmpty())
        assertEquals(listOf(ExclusionReason.DATA_POLICY), toolSet.registry.excluded.map { it.reason })
    }
}
