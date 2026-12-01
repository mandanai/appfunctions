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
package com.example.appfunctions.agent.domain.providers

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionTestResultStoreTest {
    private val store = ConnectionTestResultStore()
    private val profile =
        ProviderProfile(
            id = "p",
            displayName = "P",
            providerType = LlmProviderName.OPENAI_COMPATIBLE,
            baseUrl = "https://api.example.com/v1",
            secretHeaderNames = setOf("X-Token"),
        )
    private val summary = ConnectionTestSummary(TestOutcome.WARNING, DiagnosticScope.FULL, 5)

    private fun report(vararg statuses: DiagnosticStatus) =
        DiagnosticsReport(
            DiagnosticScope.FULL,
            "m",
            statuses.mapIndexed { index, status -> StepResult(DiagnosticStep.entries[index], status) },
            null,
            ObservedFacts(),
        )

    @Test
    fun aResult_isOnlyFoundForTheProfileAndCredentialsItWasRecordedFor() {
        val versions = mapOf(CredentialRef("p") to 1, CredentialRef("p/header/x-token") to 1)
        store.record(profile, versions, summary)

        assertEquals(summary, store.summaryFor(profile, versions))
        assertNull(store.summaryFor(profile.copy(modelId = "other"), versions))
        assertNull(store.summaryFor(profile, versions + (CredentialRef("p") to 2)))
        assertNull(store.summaryFor(profile, versions + (CredentialRef("p/header/x-token") to 2)))
    }

    @Test
    fun addingTheFirstCredential_invalidatesAResultTestedWithoutOne_whateverNumberItGetsFirst() {
        store.record(profile, emptyMap(), summary)

        assertNull(store.summaryFor(profile, mapOf(CredentialRef("p") to 0)))
    }

    @Test
    fun aCredentialOfAnotherProfile_doesNotInvalidateTheResult() {
        store.record(profile, mapOf(CredentialRef("p") to 1), summary)

        assertEquals(summary, store.summaryFor(profile, mapOf(CredentialRef("p") to 1, CredentialRef("q") to 9)))
    }

    @Test
    fun forgetting_removesTheResult() {
        store.record(profile, emptyMap(), summary)

        store.forget("p")

        assertNull(store.summaryFor(profile, emptyMap()))
    }

    @Test
    fun theFingerprint_neverContainsTheProfileOrAnySecret() {
        val fingerprint = ConnectionTestResultStore.fingerprintOf(profile.copy(customHeaders = mapOf("X-Org" to "acme")), emptyMap())

        assertEquals(64, fingerprint.length)
        assertNotEquals("acme", fingerprint)
    }

    @Test
    fun theOutcome_isTheWorstStep() {
        assertEquals(TestOutcome.PASSED, report(DiagnosticStatus.PASSED, DiagnosticStatus.SKIPPED, DiagnosticStatus.NOT_RUN).outcome())
        assertEquals(TestOutcome.WARNING, report(DiagnosticStatus.PASSED, DiagnosticStatus.WARNING).outcome())
        assertEquals(TestOutcome.FAILED, report(DiagnosticStatus.WARNING, DiagnosticStatus.FAILED).outcome())
    }
}
