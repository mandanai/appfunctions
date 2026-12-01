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

import com.example.appfunctions.agent.data.AgentInternalTools
import com.example.appfunctions.agent.domain.policy.AppFunctionDataPolicy
import com.example.appfunctions.agent.domain.policy.DataRule
import com.example.appfunctions.agent.domain.policy.MetadataLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolExposurePolicyTest {
    private val notes = ToolRef("com.notes", "create")
    private val chat = ToolRef("com.chat", "send")

    @Test
    fun open_permitsEverything() {
        assertTrue(ToolExposurePolicy.OPEN.permits(notes))
        assertTrue(ToolExposurePolicy.OPEN.permits(chat))
    }

    @Test
    fun allowlist_permitsOnlyAllowedPackages() {
        val policy = ToolExposurePolicy(ToolExposureSettings(ToolExposureMode.ALLOWLIST, allowedPackages = setOf("com.notes")))

        assertNull(policy.denial(notes))
        assertEquals(ExclusionReason.NOT_ALLOWLISTED, policy.denial(chat))
    }

    @Test
    fun emptyAllowlist_permitsNoApp() {
        val policy = ToolExposurePolicy(ToolExposureSettings(ToolExposureMode.ALLOWLIST))

        assertEquals(ExclusionReason.NOT_ALLOWLISTED, policy.denial(notes))
    }

    @Test
    fun allowedPackages_areIgnoredWhileEverythingIsDiscovered() {
        val policy = ToolExposurePolicy(ToolExposureSettings(ToolExposureMode.ALL_DISCOVERED, allowedPackages = setOf("com.notes")))

        assertTrue(policy.permits(chat))
    }

    @Test
    fun hiddenFunction_isDeniedInBothModes() {
        for (mode in ToolExposureMode.entries) {
            val policy =
                ToolExposurePolicy(
                    ToolExposureSettings(mode, allowedPackages = setOf("com.notes", "com.chat"), hiddenFunctions = setOf(notes)),
                )

            assertEquals(mode.name, ExclusionReason.HIDDEN, policy.denial(notes))
            assertTrue(mode.name, policy.permits(chat))
            assertTrue(mode.name, policy.permits(ToolRef("com.notes", "delete")))
        }
    }

    @Test
    fun disconnectedApp_isDeniedBeforeAnythingElse() {
        val policy =
            ToolExposurePolicy(
                ToolExposureSettings(ToolExposureMode.ALLOWLIST, allowedPackages = setOf("com.notes"), hiddenFunctions = setOf(notes)),
                disconnectedPackages = setOf("com.notes"),
            )

        assertEquals(ExclusionReason.DISCONNECTED, policy.denial(notes))
    }

    @Test
    fun agentOwnTools_areAlwaysPermitted() {
        val internal = ToolRef(AgentInternalTools.INTERNAL_TOOL_PACKAGE, "getCurrentLocation")
        val policy =
            ToolExposurePolicy(
                ToolExposureSettings(ToolExposureMode.ALLOWLIST, hiddenFunctions = setOf(internal)),
                disconnectedPackages = setOf(AgentInternalTools.INTERNAL_TOOL_PACKAGE),
            )

        assertTrue(policy.permits(internal))
    }

    @Test
    fun dataPolicy_withholdsAFunctionWhoseMetadataMayNotBeSent() {
        val limits = AppFunctionDataPolicy(functions = mapOf("com.notes/create" to DataRule(metadata = MetadataLevel.NONE)))
        val policy = ToolExposurePolicy(dataPolicy = limits)

        assertEquals(ExclusionReason.DATA_POLICY, policy.denial(notes))
        assertNull(policy.denial(ToolRef("com.notes", "list")))
        assertNull(policy.denial(chat))
    }

    @Test
    fun dataPolicy_minimalMetadataStillOffersTheFunction() {
        val limits = AppFunctionDataPolicy(packages = mapOf("com.notes" to DataRule(metadata = MetadataLevel.MINIMAL)))
        val policy = ToolExposurePolicy(dataPolicy = limits)

        assertNull(policy.denial(notes))
        assertEquals(MetadataLevel.MINIMAL, policy.metadataLevel(notes))
        assertEquals(MetadataLevel.FULL, policy.metadataLevel(chat))
    }

    @Test
    fun dataPolicy_canSwitchOffTheAgentsOwnTools_andNoOtherTool() {
        val policy = ToolExposurePolicy(dataPolicy = AppFunctionDataPolicy(disabledInternalTools = setOf("generateImage")))
        val internal = AgentInternalTools.INTERNAL_TOOL_PACKAGE

        assertEquals(ExclusionReason.DATA_POLICY, policy.denial(ToolRef(internal, "generateImage")))
        assertNull(policy.denial(ToolRef(internal, "getCurrentLocation")))
        assertNull(policy.denial(ToolRef("com.example.generateImage", "generateImage")))
    }

    @Test
    fun dataPolicy_stillAppliesInAllowlistMode() {
        val limits = AppFunctionDataPolicy(packages = mapOf("com.notes" to DataRule(metadata = MetadataLevel.NONE)))
        val policy = ToolExposurePolicy(ToolExposureSettings(ToolExposureMode.ALLOWLIST, setOf("com.notes")), dataPolicy = limits)

        assertEquals(ExclusionReason.DATA_POLICY, policy.denial(notes))
    }
}
