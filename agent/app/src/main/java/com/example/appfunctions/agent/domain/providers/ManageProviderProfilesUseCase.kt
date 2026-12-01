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
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.llm.configuration.BuiltInGeminiKey
import com.example.appfunctions.agent.llm.configuration.CredentialRepository
import com.example.appfunctions.agent.llm.configuration.ProfileProblem
import com.example.appfunctions.agent.llm.configuration.ProfileValidation
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProviderProfileValidator
import com.example.appfunctions.agent.llm.configuration.ProviderResolution
import com.example.appfunctions.agent.llm.configuration.ProviderResolver
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.configuration.effectiveCredentialRef
import com.example.appfunctions.agent.llm.configuration.endpointKey
import com.example.appfunctions.agent.llm.configuration.secretHeaderRef
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.security.BaseUrlValidator
import com.example.appfunctions.agent.security.TransportPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import java.util.UUID
import javax.inject.Inject

/** Whether a profile can be used right now. */
enum class ProfileStatus { READY, INCOMPLETE, CREDENTIAL_MISSING }

data class ProviderProfileItem(
    val profile: ProviderProfile,
    val status: ProfileStatus,
    val isActive: Boolean,
    /** How the last test of this profile went, while the profile and its credentials are still as tested. */
    val lastTest: ConnectionTestSummary? = null,
)

/**
 * Where a profile's credential comes from; the credential itself is never exposed to the UI.
 * [INVALIDATED] means one was stored but could not be recovered, so it has to be entered again.
 */
enum class CredentialState { NONE, STORED, PROVIDED_BY_BUILD, INVALIDATED }

sealed interface ModelListOutcome {
    data class Loaded(val models: List<String>) : ModelListOutcome

    /** The server has no model listing, so the model ID has to be typed. */
    data object Unsupported : ModelListOutcome

    data class Invalid(val problems: List<ProfileProblem>) : ModelListOutcome

    data class Failed(val error: LlmError) : ModelListOutcome
}

/** A draft checked and turned into something a provider can be built from, or the reasons it can't be. */
internal sealed interface PreparedProvider {
    data class Ready(val configuration: ProviderConfiguration) : PreparedProvider

    data class Invalid(val problems: List<ProfileProblem>) : PreparedProvider
}

/** Everything the provider screens do with profiles and their credentials. */
class ManageProviderProfilesUseCase
    @Inject
    constructor(
        private val profiles: ProviderProfileRepository,
        private val credentials: CredentialRepository,
        private val resolver: ProviderResolver,
        private val providerFactory: LlmProviderFactory,
        private val builtInGeminiKey: BuiltInGeminiKey,
        private val transportPolicy: TransportPolicy = TransportPolicy(),
        private val testResults: ConnectionTestResultStore = ConnectionTestResultStore(),
    ) {
        val cleartextAvailable: Boolean get() = transportPolicy.cleartextAvailable

        /** Every profile with its current status; emits again when a profile, the active choice or a credential changes. */
        fun observeItems(): Flow<List<ProviderProfileItem>> =
            combine(profiles.profiles, profiles.activeProfile, credentials.versions(), testResults.changes) { all, active, versions, _ ->
                all.map {
                    ProviderProfileItem(
                        it,
                        statusOf(it),
                        isActive = it.id == active.id,
                        lastTest = testResults.summaryFor(it, versions),
                    )
                }
            }.distinctUntilChanged()

        suspend fun get(id: String): ProviderProfile? = profiles.get(id)

        /** A new unsaved profile of [type] with a name no other profile has. */
        suspend fun newDraft(type: LlmProviderName): ProviderProfile {
            val taken = profiles.profiles.first().map { it.displayName.trim().lowercase() }.toSet()
            val name =
                generateSequence(1) { it + 1 }
                    .map { n -> if (n == 1) type.displayName else "${type.displayName} $n" }
                    .first { it.lowercase() !in taken }
            return ProviderProfile(
                id = UUID.randomUUID().toString(),
                displayName = name,
                providerType = type,
                baseUrl = ProviderProfile.OPENAI_BASE_URL.takeIf { type == LlmProviderName.OPENAI_COMPATIBLE },
            )
        }

        suspend fun credentialState(profile: ProviderProfile): CredentialState =
            when {
                profile.isBuiltIn && builtInGeminiKey.overridesStored && builtInGeminiKey.secret != null ->
                    CredentialState.PROVIDED_BY_BUILD
                profile.effectiveCredentialRef in credentials.storedRefs().first() -> CredentialState.STORED
                credentials.isInvalidated(profile.effectiveCredentialRef) -> CredentialState.INVALIDATED
                else -> CredentialState.NONE
            }

        /**
         * Saves [profile]. A [newSecret] is stored first, so a profile never points at a credential that
         * isn't there; [clearCredential] removes the stored one.
         */
        suspend fun save(
            profile: ProviderProfile,
            newSecret: Secret? = null,
            clearCredential: Boolean = false,
            headerSecrets: Map<String, SecretEdit> = emptyMap(),
        ) {
            val endpointChanged = profiles.get(profile.id)?.let { it.endpointKey != profile.endpointKey } == true
            // A credential was given for the old address; sending it to a new one would hand it to another server.
            val headerEdits =
                if (endpointChanged) {
                    profile.secretHeaderNames.associateWith { name -> headerSecrets[name] as? SecretEdit.Replace ?: SecretEdit.Clear }
                } else {
                    headerSecrets
                }
            storeHeaderSecrets(profile, headerEdits)
            val ref = profile.effectiveCredentialRef
            val toSave =
                when {
                    newSecret != null -> {
                        credentials.put(ref, newSecret)
                        profile.copy(credentialRef = ref)
                    }
                    endpointChanged -> {
                        credentials.delete(ref)
                        profile.copy(credentialRef = ref.takeIf { profile.isBuiltIn })
                    }
                    clearCredential -> {
                        credentials.delete(ref)
                        profile.copy(credentialRef = ref.takeIf { profile.isBuiltIn })
                    }
                    else -> profile
                }
            profiles.upsert(toSave)
        }

        /** Applies [edits] to the profile's secret headers, and removes the values of headers the profile no longer lists. */
        private suspend fun storeHeaderSecrets(
            profile: ProviderProfile,
            edits: Map<String, SecretEdit>,
        ) {
            profile.secretHeaderNames.forEach { name ->
                val ref = profile.secretHeaderRef(name)
                when (val edit = edits[name] ?: SecretEdit.Keep) {
                    SecretEdit.Keep -> Unit
                    is SecretEdit.Replace -> credentials.put(ref, edit.secret)
                    SecretEdit.Clear -> credentials.delete(ref)
                }
            }
            val kept = profile.secretHeaderNames.map { it.lowercase() }.toSet()
            profiles.get(profile.id)?.secretHeaderNames.orEmpty()
                .filter { it.lowercase() !in kept }
                .forEach { credentials.delete(profile.secretHeaderRef(it)) }
        }

        suspend fun duplicate(id: String): ProviderProfile? = profiles.duplicate(id)

        suspend fun delete(id: String): Boolean {
            testResults.forget(id)
            return profiles.delete(id)
        }

        /** Remembers how [report]'s test of [profile] went, for the profile list, until the profile or its credentials change. */
        suspend fun recordDiagnostics(
            profile: ProviderProfile,
            report: DiagnosticsReport,
            nowMillis: Long = System.currentTimeMillis(),
        ) {
            testResults.record(profile, credentials.versions().first(), ConnectionTestSummary(report.outcome(), report.scope, nowMillis))
        }

        suspend fun setActive(id: String) = profiles.setActive(id)

        suspend fun restoreDefaultGemini() = profiles.restoreDefaultGemini()

        suspend fun clearAllCredentials() = credentials.clearAll()

        /** Asks the server of [draft] which models it offers, with typed secrets used instead of stored ones. */
        suspend fun listModels(
            draft: ProviderProfile,
            typedSecret: Secret?,
            headerSecrets: Map<String, SecretEdit> = emptyMap(),
        ): ModelListOutcome =
            when (val prepared = prepare(draft, typedSecret, headerSecrets)) {
                is PreparedProvider.Invalid -> ModelListOutcome.Invalid(prepared.problems)
                is PreparedProvider.Ready ->
                    when (val result = providerFactory.create(prepared.configuration).listModels()) {
                        is ModelDiscoveryResult.Success -> ModelListOutcome.Loaded(result.models.map { it.id })
                        is ModelDiscoveryResult.Unsupported -> ModelListOutcome.Unsupported
                        is ModelDiscoveryResult.Failure -> ModelListOutcome.Failed(result.error)
                    }
            }

        /** The names of [profile]'s secret headers that have a stored value; the values themselves are never exposed. */
        suspend fun storedSecretHeaders(profile: ProviderProfile): Set<String> =
            credentials.storedRefs().first().let {
                    stored ->
                profile.secretHeaderNames.filter { profile.secretHeaderRef(it) in stored }.toSet()
            }

        /** Validates [draft] and turns it into a configuration, with typed secrets taking the place of stored ones. */
        internal suspend fun prepare(
            draft: ProviderProfile,
            typedSecret: Secret?,
            headerSecrets: Map<String, SecretEdit>,
        ): PreparedProvider {
            val storedAddress = profiles.get(draft.id)?.endpointKey
            // Stored credentials belong to the saved address; a draft that points elsewhere must be given its own.
            val useStored = storedAddress == null || storedAddress == draft.endpointKey
            val secret = typedSecret ?: resolver.credentialFor(draft).takeIf { useStored }
            val headerValues = headerSecretValues(draft, headerSecrets, useStored)
            val missingHeaders = draft.secretHeaderNames.filterNot { it in headerValues }
            (
                ProviderProfileValidator.validate(
                    draft,
                    hasCredential = secret != null,
                    policy = transportPolicy,
                    missingSecretHeaders = missingHeaders,
                ) as? ProfileValidation.Invalid
            )?.let {
                return PreparedProvider.Invalid(it.problems)
            }
            val configuration =
                when (draft.providerType) {
                    LlmProviderName.GEMINI -> ProviderConfiguration.Gemini(draft, requireNotNull(secret))
                    LlmProviderName.OPENAI_COMPATIBLE -> {
                        val url =
                            BaseUrlValidator.validate(
                                draft.baseUrl.orEmpty(),
                                allowCleartext = transportPolicy.cleartextAvailable && draft.allowCleartextHttp,
                            ) as BaseUrlValidator.Result.Valid
                        ProviderConfiguration.OpenAiCompatible(draft, url.normalizedUrl, secret, headerValues)
                    }
                }
            return PreparedProvider.Ready(configuration)
        }

        private suspend fun headerSecretValues(
            draft: ProviderProfile,
            edits: Map<String, SecretEdit>,
            useStored: Boolean,
        ): Map<String, Secret> =
            draft.secretHeaderNames.mapNotNull { name ->
                val value =
                    when (val edit = edits[name] ?: SecretEdit.Keep) {
                        is SecretEdit.Replace -> edit.secret
                        SecretEdit.Keep -> credentials.get(draft.secretHeaderRef(name)).takeIf { useStored }
                        SecretEdit.Clear -> null
                    }
                value?.let { name to it }
            }.toMap()

        private suspend fun statusOf(profile: ProviderProfile): ProfileStatus =
            when (resolver.resolve(profile)) {
                is ProviderResolution.Ready -> ProfileStatus.READY
                is ProviderResolution.Invalid -> ProfileStatus.INCOMPLETE
                is ProviderResolution.CredentialMissing -> ProfileStatus.CREDENTIAL_MISSING
                is ProviderResolution.EndpointChanged -> ProfileStatus.INCOMPLETE
                is ProviderResolution.StorageUnavailable -> ProfileStatus.INCOMPLETE
            }
    }
