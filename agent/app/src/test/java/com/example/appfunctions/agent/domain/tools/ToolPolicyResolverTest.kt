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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolPolicyResolverTest {
    private val ref = ToolRef("com.chat", "send")
    private val other = ToolRef("com.chat", "other")

    private fun resolver(
        user: Map<ToolRef, ToolPolicy> = emptyMap(),
        bundled: Map<ToolRef, ToolPolicy> = emptyMap(),
        rules: ConfirmationRules = ConfirmationRules(),
        alwaysAllowed: Set<ToolRef> = emptySet(),
    ) = ToolPolicyResolver(ToolPolicySettings(user, alwaysAllowed), bundled, rules)

    @Test
    fun anUnclassifiedFunctionIsUnknownSequentialAndAskedAbout() {
        val resolved = resolver().resolve(ref, ToolKind.APP_FUNCTION)

        assertEquals(RiskCategory.UNKNOWN, resolved.risk)
        assertEquals(ClassificationSource.NONE, resolved.source)
        assertTrue(resolved.isSideEffecting)
        assertTrue(resolved.needsConfirmation)
        assertFalse(resolved.runsInParallel)
    }

    @Test
    fun thePersonsClassificationBeatsTheBundledOneWhichBeatsNone() {
        val resolver =
            resolver(
                user = mapOf(ref to ToolPolicy(RiskCategory.DESTRUCTIVE)),
                bundled = mapOf(ref to ToolPolicy(RiskCategory.READ_ONLY), other to ToolPolicy(RiskCategory.STATE_CHANGING)),
            )

        assertEquals(ClassificationSource.USER, resolver.resolve(ref, ToolKind.APP_FUNCTION).source)
        assertEquals(RiskCategory.DESTRUCTIVE, resolver.resolve(ref, ToolKind.APP_FUNCTION).risk)
        assertEquals(ClassificationSource.BUNDLED, resolver.resolve(other, ToolKind.APP_FUNCTION).source)
        assertEquals(ClassificationSource.NONE, resolver.resolve(ToolRef("com.x", "y"), ToolKind.APP_FUNCTION).source)
    }

    @Test
    fun anExplicitUnknownFromThePersonStillBeatsABundledClassification() {
        val resolver =
            resolver(user = mapOf(ref to ToolPolicy(RiskCategory.UNKNOWN)), bundled = mapOf(ref to ToolPolicy(RiskCategory.READ_ONLY)))

        assertEquals(RiskCategory.UNKNOWN, resolver.resolve(ref, ToolKind.APP_FUNCTION).risk)
    }

    @Test
    fun unknownSensitiveAndDestructiveAlwaysAskWhateverTheRulesSay() {
        val lenient = ConfirmationRules(readOnly = false, stateChanging = false)

        listOf(RiskCategory.UNKNOWN, RiskCategory.SENSITIVE, RiskCategory.DESTRUCTIVE).forEach {
            val resolved = resolver(user = mapOf(ref to ToolPolicy(it)), rules = lenient).resolve(ref, ToolKind.APP_FUNCTION)
            assertTrue("$it must ask", resolved.needsConfirmation)
        }
    }

    @Test
    fun readOnlyAndStateChangingFollowTheRules() {
        val read = mapOf(ref to ToolPolicy(RiskCategory.READ_ONLY))
        val change = mapOf(ref to ToolPolicy(RiskCategory.STATE_CHANGING))

        assertFalse(resolver(user = read).resolve(ref, ToolKind.APP_FUNCTION).needsConfirmation)
        assertTrue(resolver(user = read, rules = ConfirmationRules(readOnly = true)).resolve(ref, ToolKind.APP_FUNCTION).needsConfirmation)
        assertTrue(resolver(user = change).resolve(ref, ToolKind.APP_FUNCTION).needsConfirmation)
        assertFalse(
            resolver(user = change, rules = ConfirmationRules(stateChanging = false)).resolve(ref, ToolKind.APP_FUNCTION).needsConfirmation,
        )
    }

    @Test
    fun theFunctionsOwnAskFirstFlagOnlyAddsConfirmation() {
        val resolved =
            resolver(
                user = mapOf(ref to ToolPolicy(RiskCategory.READ_ONLY, requiresConfirmation = true)),
                rules = ConfirmationRules(readOnly = false),
            ).resolve(ref, ToolKind.APP_FUNCTION)

        assertTrue(resolved.needsConfirmation)
    }

    @Test
    fun aCallThatMustBeApprovedNeverRunsInParallel() {
        val parallel = ToolPolicy(RiskCategory.READ_ONLY, parallelSafe = true)

        assertTrue(resolver(user = mapOf(ref to parallel)).resolve(ref, ToolKind.APP_FUNCTION).runsInParallel)
        assertFalse(
            resolver(
                user = mapOf(ref to parallel),
                rules = ConfirmationRules(readOnly = true),
            ).resolve(ref, ToolKind.APP_FUNCTION).runsInParallel,
        )
        assertFalse(
            resolver(user = mapOf(ref to parallel.copy(requiresConfirmation = true))).resolve(ref, ToolKind.APP_FUNCTION).runsInParallel,
        )
    }

    @Test
    fun theAgentsOwnToolsAreReadOnlyNeverAskedAboutAndCannotBeOverridden() {
        val resolver =
            resolver(
                user = mapOf(ref to ToolPolicy(RiskCategory.DESTRUCTIVE, requiresConfirmation = true)),
                rules = ConfirmationRules(readOnly = true),
            )

        listOf(ToolKind.DISCOVERY, ToolKind.INTERNAL).forEach {
            val resolved = resolver.resolve(ref, it)
            assertEquals(ClassificationSource.AGENT, resolved.source)
            assertFalse(resolved.isSideEffecting)
            assertFalse(resolved.needsConfirmation)
            assertFalse(resolved.runsInParallel)
        }
    }

    @Test
    fun askedByRule_isSeparateFromTheFunctionsOwnFlag() {
        val ref = ToolRef("com.notes", "create")
        val own = ToolPolicyResolver(ToolPolicySettings(mapOf(ref to ToolPolicy(RiskCategory.READ_ONLY, requiresConfirmation = true))))
        val rule = ToolPolicyResolver(ToolPolicySettings(mapOf(ref to ToolPolicy(RiskCategory.DESTRUCTIVE))))

        val byOwnFlag = own.resolve(ref, ToolKind.APP_FUNCTION)
        assertEquals(true, byOwnFlag.needsConfirmation)
        assertEquals(false, byOwnFlag.askedByRule)

        val byRule = rule.resolve(ref, ToolKind.APP_FUNCTION)
        assertEquals(true, byRule.needsConfirmation)
        assertEquals(true, byRule.askedByRule)
    }

    @Test
    fun anAlwaysAllowedFunctionIsNotAskedAboutWhateverItsRisk() {
        RiskCategory.entries.forEach { risk ->
            val resolved = resolver(user = mapOf(ref to ToolPolicy(risk)), alwaysAllowed = setOf(ref)).resolve(ref, ToolKind.APP_FUNCTION)

            assertFalse(risk.name, resolved.needsConfirmation)
            assertTrue(risk.name, resolved.alwaysAllowed)
        }
    }

    @Test
    fun anAlwaysAllowedFunctionKeepsBeingAskedByRuleSoTheChoiceCanBeShownAndRevoked() {
        val resolved = resolver(alwaysAllowed = setOf(ref)).resolve(ref, ToolKind.APP_FUNCTION)

        assertTrue(resolved.askedByRule)
        assertFalse(resolved.needsConfirmation)
    }

    @Test
    fun anAlwaysAllowedFunctionOnlyCoversItself() {
        val resolver = resolver(alwaysAllowed = setOf(ref))

        assertTrue(resolver.resolve(other, ToolKind.APP_FUNCTION).needsConfirmation)
        assertFalse(resolver.resolve(other, ToolKind.APP_FUNCTION).alwaysAllowed)
    }

    @Test
    fun anAlwaysAllowedConfirmationFlagDoesNotAsk() {
        val resolved =
            resolver(
                user = mapOf(ref to ToolPolicy(RiskCategory.READ_ONLY, requiresConfirmation = true)),
                alwaysAllowed = setOf(ref),
            ).resolve(ref, ToolKind.APP_FUNCTION)

        assertFalse(resolved.needsConfirmation)
    }
}
