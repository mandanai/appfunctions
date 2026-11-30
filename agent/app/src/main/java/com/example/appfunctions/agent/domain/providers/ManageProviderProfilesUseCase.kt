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
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.llm.core.LlmError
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
)

/** Where a profile's credential comes from; the credential itself is never exposed to the UI. */
enum class CredentialState { NONE, STORED, PROVIDED_BY_BUILD }

sealed interface ConnectionTestOutcome {
    data class Success(val latencyMillis: Long) : ConnectionTestOutcome

    /** The draft can't be tested until these are fixed. */
    data class Invalid(val problems: List<ProfileProblem>) : ConnectionTestOutcome

    data class Failed(val error: LlmError) : ConnectionTestOutcome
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
    ) {
        val cleartextAvailable: Boolean get() = transportPolicy.cleartextAvailable

        /** Every profile with its current status; emits again when a profile, the active choice or a credential changes. */
        fun observeItems(): Flow<List<ProviderProfileItem>> =
            combine(profiles.profiles, profiles.activeProfile, credentials.versions()) { all, active, _ ->
                all.map { ProviderProfileItem(it, statusOf(it), isActive = it.id == active.id) }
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
                credentials.get(profile.effectiveCredentialRef) != null -> CredentialState.STORED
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
        ) {
            val ref = profile.effectiveCredentialRef
            val toSave =
                when {
                    newSecret != null -> {
                        credentials.put(ref, newSecret)
                        profile.copy(credentialRef = ref)
                    }
                    clearCredential -> {
                        credentials.delete(ref)
                        profile.copy(credentialRef = ref.takeIf { profile.isBuiltIn })
                    }
                    else -> profile
                }
            profiles.upsert(toSave)
        }

        suspend fun duplicate(id: String): ProviderProfile? = profiles.duplicate(id)

        suspend fun delete(id: String): Boolean = profiles.delete(id)

        suspend fun setActive(id: String) = profiles.setActive(id)

        suspend fun restoreDefaultGemini() = profiles.restoreDefaultGemini()

        suspend fun clearAllCredentials() = credentials.clearAll()

        /** Tests [draft] against its server without saving anything; a [typedSecret] is used instead of the stored one. */
        suspend fun testConnection(
            draft: ProviderProfile,
            typedSecret: Secret?,
        ): ConnectionTestOutcome {
            val secret = typedSecret ?: resolver.credentialFor(draft)
            (
                ProviderProfileValidator.validate(
                    draft,
                    hasCredential = secret != null,
                    policy = transportPolicy,
                ) as? ProfileValidation.Invalid
            )?.let {
                return ConnectionTestOutcome.Invalid(it.problems)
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
                        ProviderConfiguration.OpenAiCompatible(draft, url.normalizedUrl, secret)
                    }
                }
            return when (val result = providerFactory.create(configuration).testConnection()) {
                is ConnectionTestResult.Success -> ConnectionTestOutcome.Success(result.latencyMillis)
                is ConnectionTestResult.Failure -> ConnectionTestOutcome.Failed(result.error)
            }
        }

        private suspend fun statusOf(profile: ProviderProfile): ProfileStatus =
            when (resolver.resolve(profile)) {
                is ProviderResolution.Ready -> ProfileStatus.READY
                is ProviderResolution.Invalid -> ProfileStatus.INCOMPLETE
                is ProviderResolution.CredentialMissing -> ProfileStatus.CREDENTIAL_MISSING
            }
    }
