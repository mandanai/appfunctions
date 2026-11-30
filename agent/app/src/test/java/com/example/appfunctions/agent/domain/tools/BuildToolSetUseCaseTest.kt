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
import com.example.appfunctions.agent.data.AgentInternalTools
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertEquals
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

        val registry = useCase.build(listOf(notes, chat, other), policy, exposure).registry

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

        val appended = useCase.append(useCase.build(emptyList(), policy), listOf(notes, hidden), exposure)

        assertEquals(listOf(notes.toToolRef()), appended.registry.declarations.map { it.ref })
        assertEquals(listOf(ExcludedTool(hidden.toToolRef(), ExclusionReason.HIDDEN)), appended.registry.excluded)
        assertNull(appended.registry.declarationFor(hidden.toToolRef()))
    }
}
