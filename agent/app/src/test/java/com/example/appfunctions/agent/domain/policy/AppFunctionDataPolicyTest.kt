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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppFunctionDataPolicyTest {
    private val notes = "com.example.notes"

    @Test
    fun `no rule means no limit`() {
        assertEquals(EffectiveDataRule(), AppFunctionDataPolicy.OPEN.ruleFor(notes, "list"))
    }

    @Test
    fun `a function is subject to the strictest of the default, its package and its own rule`() {
        val policy =
            AppFunctionDataPolicy(
                default = DataRule(results = ResultLevel.REDACTED, redactFields = setOf("email")),
                packages = mapOf(notes to DataRule(metadata = MetadataLevel.MINIMAL, redactFields = setOf("phone"))),
                functions = mapOf("$notes/list" to DataRule(results = ResultLevel.FULL)),
            )

        val rule = policy.ruleFor(notes, "list")

        assertEquals(MetadataLevel.MINIMAL, rule.metadata)
        assertEquals(ResultLevel.REDACTED, rule.results)
        assertEquals(setOf("email", "phone"), rule.redactFields)
    }

    @Test
    fun `a more specific rule can tighten but never loosen`() {
        val policy =
            AppFunctionDataPolicy(
                packages = mapOf(notes to DataRule(results = ResultLevel.STATUS_ONLY)),
                functions = mapOf("$notes/list" to DataRule(results = ResultLevel.FULL, metadata = MetadataLevel.NONE)),
            )

        val rule = policy.ruleFor(notes, "list")

        assertEquals(ResultLevel.STATUS_ONLY, rule.results)
        assertEquals(MetadataLevel.NONE, rule.metadata)
        assertEquals(ResultLevel.STATUS_ONLY, policy.ruleFor(notes, "other").results)
    }

    @Test
    fun `what a person adds is combined with the shipped limits and never relaxes them`() {
        val shipped =
            AppFunctionDataPolicy(
                packages = mapOf(notes to DataRule(results = ResultLevel.STATUS_ONLY, metadata = MetadataLevel.MINIMAL)),
                disabledInternalTools = setOf("generateImage"),
            )
        val person =
            AppFunctionDataPolicy(
                packages =
                    mapOf(
                        notes to DataRule(results = ResultLevel.FULL, metadata = MetadataLevel.FULL),
                        "com.example.chat" to DataRule(results = ResultLevel.REDACTED),
                    ),
                disabledInternalTools = setOf("getCurrentLocation"),
            )

        val effective = shipped.stricterWith(person)

        assertEquals(ResultLevel.STATUS_ONLY, effective.ruleFor(notes, "x").results)
        assertEquals(MetadataLevel.MINIMAL, effective.ruleFor(notes, "x").metadata)
        assertEquals(ResultLevel.REDACTED, effective.ruleFor("com.example.chat", "x").results)
        assertEquals(setOf("generateImage", "getCurrentLocation"), effective.disabledInternalTools)
    }

    @Test
    fun `a policy survives being saved and read`() {
        val policy =
            AppFunctionDataPolicy(
                packages = mapOf(notes to DataRule(MetadataLevel.NONE, ResultLevel.REDACTED, setOf("ssn"))),
                disabledInternalTools = setOf("geocodeAddress"),
            )

        assertEquals(policy, AppFunctionDataPolicy.parse(AppFunctionDataPolicy.encode(policy)))
    }

    @Test
    fun `the policy file shipped in assets can be read and limits nothing`() {
        val shipped = AppFunctionDataPolicy.parse(File("src/main/assets/appfunction_data_policy.json").readText())

        assertEquals(AppFunctionDataPolicy.OPEN, shipped)
    }

    @Test
    fun `status only keeps every value and every image out`() {
        val rule = EffectiveDataRule(results = ResultLevel.STATUS_ONLY)

        val result = DataPolicyFilter.result("""{"title":"secret plan","phone":"123"}""", rule)

        assertEquals(DataPolicyFilter.WITHHELD_RESULT, result)
        assertFalse(DataPolicyFilter.allowsImages(rule))
        assertEquals(DataPolicyFilter.WITHHELD_ERROR, DataPolicyFilter.error("The note 'secret plan' was locked", rule))
    }

    @Test
    fun `redaction removes the named fields at any depth, ignoring case, and keeps the rest`() {
        val rule = EffectiveDataRule(results = ResultLevel.REDACTED, redactFields = setOf("phone", "SSN"))

        val result =
            DataPolicyFilter.result(
                """{"name":"Ann","Phone":"1","contacts":[{"ssn":"2","city":"Oslo"},{"nested":{"PHONE":"3","ok":true}}]}""",
                rule,
            )

        assertEquals("""{"name":"Ann","contacts":[{"city":"Oslo"},{"nested":{"ok":true}}]}""", result)
        assertFalse(DataPolicyFilter.allowsImages(rule))
    }

    @Test
    fun `a result that cannot be redacted reliably is withheld whole`() {
        val rule = EffectiveDataRule(results = ResultLevel.REDACTED, redactFields = setOf("phone"))

        assertEquals(DataPolicyFilter.WITHHELD_RESULT, DataPolicyFilter.result("phone: 123 (not json", rule))
    }

    @Test
    fun `full results pass through untouched and keep their images and errors`() {
        val rule = EffectiveDataRule()

        assertEquals("""{"a":1}""", DataPolicyFilter.result("""{"a":1}""", rule))
        assertTrue(DataPolicyFilter.allowsImages(rule))
        assertEquals("boom", DataPolicyFilter.error("boom", rule))
    }

    @Test
    fun `a redacted rule keeps error detail, which carries no function result`() {
        assertEquals("boom", DataPolicyFilter.error("boom", EffectiveDataRule(results = ResultLevel.REDACTED)))
    }
}
