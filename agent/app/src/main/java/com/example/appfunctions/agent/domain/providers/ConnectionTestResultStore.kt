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

import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderProfileJson
import com.example.appfunctions.agent.llm.configuration.effectiveCredentialRef
import com.example.appfunctions.agent.llm.configuration.secretHeaderRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.encodeToString
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** The worst outcome among a test's steps. */
enum class TestOutcome { PASSED, WARNING, FAILED }

/** What the last connection test of a profile came to; the details are not kept. */
data class ConnectionTestSummary(
    val outcome: TestOutcome,
    val scope: DiagnosticScope,
    val completedAtMillis: Long,
)

fun DiagnosticsReport.outcome(): TestOutcome =
    when {
        steps.any { it.status == DiagnosticStatus.FAILED } -> TestOutcome.FAILED
        steps.any { it.status == DiagnosticStatus.WARNING } -> TestOutcome.WARNING
        else -> TestOutcome.PASSED
    }

/**
 * Remembers, until the app closes, how each profile's last test went. A result only counts while the
 * profile and its credentials are as they were when it was tested, so any edit or key change drops it
 * from view; nothing here ever contacts a server.
 */
@Singleton
class ConnectionTestResultStore
    @Inject
    constructor() {
        private class Entry(val fingerprint: String, val summary: ConnectionTestSummary)

        private val entries = MutableStateFlow<Map<String, Entry>>(emptyMap())

        /** Changes whenever a result is recorded or forgotten; look results up with [summaryFor]. */
        val changes: StateFlow<Map<String, Any>> get() = entries.asStateFlow()

        fun record(
            profile: ProviderProfile,
            versions: Map<CredentialRef, Int>,
            summary: ConnectionTestSummary,
        ) {
            entries.update { it + (profile.id to Entry(fingerprintOf(profile, versions), summary)) }
        }

        fun summaryFor(
            profile: ProviderProfile,
            versions: Map<CredentialRef, Int>,
        ): ConnectionTestSummary? = entries.value[profile.id]?.takeIf { it.fingerprint == fingerprintOf(profile, versions) }?.summary

        fun forget(profileId: String) {
            entries.update { it - profileId }
        }

        companion object {
            /** Not a number, so a credential that does not exist yet never matches a version, whatever the first one is. */
            private const val ABSENT = "none"

            /** Everything a test result depends on: the profile as saved, and the version of each credential it reads. */
            fun fingerprintOf(
                profile: ProviderProfile,
                versions: Map<CredentialRef, Int>,
            ): String {
                val refs = listOf(profile.effectiveCredentialRef) + profile.secretHeaderNames.sorted().map(profile::secretHeaderRef)
                val credentialPart = refs.joinToString(",") { "${it.id}=${versions[it]?.toString() ?: ABSENT}" }
                val bytes = "${ProviderProfileJson.encodeToString(profile)}|$credentialPart".toByteArray()
                return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            }
        }
    }
