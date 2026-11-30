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

import androidx.appfunctions.metadata.AppFunctionMetadata
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolPolicyResolverTest {
    private val ref = ToolRef("com.chat", "send")

    private fun declaration(
        kind: ToolKind,
        toolRef: ToolRef = ref,
    ): ToolDeclaration {
        val source = mockk<AppFunctionMetadata>(relaxed = true)
        every { source.packageName } returns toolRef.packageName
        every { source.id } returns toolRef.functionId
        return ToolDeclaration(
            "alias",
            ToolCandidate(toolRef, kind, "", ToolSchema.Obj(emptyMap(), emptyList()), null, emptyList(), source),
        )
    }

    @Test
    fun anAppFunctionIsSideEffectingSequentialAndUnconfirmedUntilTheUserSaysOtherwise() {
        val policy = ToolPolicyResolver().policyFor(declaration(ToolKind.APP_FUNCTION))

        assertTrue(policy.isSideEffecting)
        assertFalse(policy.runsInParallel)
        assertFalse(policy.requiresConfirmation)
        assertEquals(null, policy.idempotencyKeyParameter)
    }

    @Test
    fun anOverrideAppliesToThatFunctionOnly() {
        val custom = ToolPolicy(SideEffect.READ_ONLY, parallelSafe = true)
        val resolver = ToolPolicyResolver(ToolPolicySettings(mapOf(ref to custom)))

        assertEquals(custom, resolver.policyFor(declaration(ToolKind.APP_FUNCTION)))
        assertEquals(ToolPolicy.DEFAULT, resolver.policyFor(declaration(ToolKind.APP_FUNCTION, ToolRef("com.chat", "other"))))
    }

    @Test
    fun theAgentsOwnToolsAreReadOnlyNeverParallelAndCannotBeOverridden() {
        val resolver = ToolPolicyResolver(ToolPolicySettings(mapOf(ref to ToolPolicy(requiresConfirmation = true))))

        listOf(ToolKind.DISCOVERY, ToolKind.INTERNAL).forEach {
            val policy = resolver.policyFor(declaration(it))
            assertFalse(policy.isSideEffecting)
            assertFalse(policy.runsInParallel)
            assertFalse(policy.requiresConfirmation)
        }
    }

    @Test
    fun onlyAReadOnlyParallelSafeFunctionThatNeedsNoConfirmationRunsInParallel() {
        assertTrue(ToolPolicy(SideEffect.READ_ONLY, parallelSafe = true).runsInParallel)
        assertFalse(ToolPolicy(SideEffect.READ_ONLY, parallelSafe = false).runsInParallel)
        assertFalse(ToolPolicy(SideEffect.SIDE_EFFECTING, parallelSafe = true).runsInParallel)
        assertFalse(ToolPolicy(SideEffect.READ_ONLY, parallelSafe = true, requiresConfirmation = true).runsInParallel)
    }
}
