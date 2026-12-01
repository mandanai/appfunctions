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
package com.example.appfunctions.agent.llm.configuration

import com.example.appfunctions.agent.BuildConfig
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.security.BaseUrlValidator
import com.example.appfunctions.agent.security.TransportPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The Gemini key baked into the build, which is empty outside retail builds. In a retail build
 * ([overridesStored]) it is the built-in profile's only credential, as it was before profiles
 * existed, so a rotated key reaches users whose old key was stored; otherwise it only fills in
 * when nothing is stored.
 */
class BuiltInGeminiKey(
    value: String?,
    val overridesStored: Boolean = false,
) {
    val secret: Secret? = value?.takeIf { it.isNotBlank() }?.let(::Secret)

    companion object {
        fun fromBuildConfig() = BuiltInGeminiKey(BuildConfig.GEMINI_API_KEY, overridesStored = BuildConfig.IS_RETAIL)
    }
}

/** What turning a profile into something a provider can be built from came to. */
sealed interface ProviderResolution {
    data class Ready(val configuration: ProviderConfiguration) : ProviderResolution

    data class Invalid(val profileName: String, val problems: List<ProfileProblem>) : ProviderResolution

    /**
     * The profile expects a credential that isn't stored, or that was lost for good because it could no
     * longer be decrypted ([invalidated]). [profileDeleted] means the profile itself is gone, for
     * instance after a restore from backup.
     */
    data class CredentialMissing(
        val profileName: String,
        val profileDeleted: Boolean = false,
        val invalidated: Boolean = false,
    ) : ProviderResolution

    /** The credential store failed in a way that may pass, so nothing was removed; trying again may work. */
    data class StorageUnavailable(val profileName: String) : ProviderResolution

    /**
     * A thread still holds the address the profile had when it was bound, but the profile now points
     * elsewhere. Its credential belongs to the new address, so it is never sent to the old one.
     */
    data class EndpointChanged(val profileName: String) : ProviderResolution
}

/** A sentence for the user saying why the profile can't be used; null when it is [ProviderResolution.Ready]. */
val ProviderResolution.failureMessage: String?
    get() =
        when (this) {
            is ProviderResolution.Ready -> null
            is ProviderResolution.CredentialMissing ->
                when {
                    profileDeleted -> "$profileName was deleted. Pick another model for this conversation."
                    invalidated ->
                        "The stored credential of $profileName could not be recovered, for instance after the device's secure " +
                            "storage changed. Enter it again in its settings."
                    else -> "$profileName has no stored credential. Add one in its settings, or pick another model for this conversation."
                }
            is ProviderResolution.StorageUnavailable ->
                "Secure storage is temporarily unavailable, so the credential of $profileName could not be read. Try again in a moment."
            is ProviderResolution.Invalid -> "$profileName is not configured correctly (${problems.joinToString { it.describe() }})."
            is ProviderResolution.EndpointChanged ->
                "The server address of $profileName changed after this conversation started, so its credential is not sent " +
                    "to the old address. Pick the model again to use the new address."
        }

private fun ProfileProblem.describe(): String =
    when (this) {
        ProfileProblem.BlankName -> "its name is blank"
        ProfileProblem.DuplicateName -> "its name is already used"
        is ProfileProblem.BaseUrl -> "its base URL is invalid: ${problem.name.lowercase().replace('_', ' ')}"
        ProfileProblem.MissingCredential -> "it needs a credential"
        ProfileProblem.TemperatureOutOfRange -> "temperature must be between 0 and 2"
        ProfileProblem.TopPOutOfRange -> "top P must be above 0 and at most 1"
        ProfileProblem.NonPositiveMaxOutputTokens -> "the output token limit must be positive"
        ProfileProblem.NonPositiveContextWindow -> "the context window must be positive"
        ProfileProblem.NonPositiveContextBudget -> "the context budget must be positive"
        ProfileProblem.ToolCountLimitOutOfRange -> "the most tools per request is out of range"
        ProfileProblem.ToolMetadataLimitOutOfRange -> "the most characters of tool declarations per request is out of range"
        ProfileProblem.NonPositiveTimeout -> "timeouts must be positive"
        ProfileProblem.RequestTimeoutBelowReadTimeout -> "the request timeout is shorter than the read timeout"
        is ProfileProblem.InvalidHeaderName -> "'$name' is not a valid header name"
        is ProfileProblem.ReservedHeaderName -> "the header '$name' is reserved"
        is ProfileProblem.InvalidHeaderValue -> "the value for header '$name' contains invalid characters"
        is ProfileProblem.HeaderDefinedTwice -> "the header '$name' is defined more than once"
        is ProfileProblem.MissingSecretHeader -> "the secret header '$name' has no stored value"
        is ProfileProblem.ReservedBodyKey -> "the body field '$key' is set by the app"
        is ProfileProblem.SensitiveBodyKey -> "the body field '$key' looks like a credential and is not stored securely"
    }

/** Turns stored profiles and credentials into [ProviderConfiguration]s, reading both live on every call. */
interface ProviderResolver {
    suspend fun resolve(profile: ProviderProfile): ProviderResolution

    /** The configurations of every profile that is currently usable, in profile order; emits on any change. */
    fun readyConfigurations(): Flow<List<ProviderConfiguration>>

    /**
     * The profile a thread without its own profile falls back to for [providerName]: the active
     * profile when it has that type, otherwise the first profile of that type.
     */
    suspend fun profileFor(providerName: LlmProviderName): ProviderProfile?

    /** A Gemini credential for features that always call Gemini, such as image generation. */
    suspend fun geminiCredentialForTools(): Secret?

    /** The credential [profile] would use right now, from the credential store or the key baked into the build. */
    suspend fun credentialFor(profile: ProviderProfile): Secret?

    /**
     * The profile a new thread of [providerName] should be bound to when it must work immediately, such
     * as a Live thread: the active profile if it has that type and is usable, else the first usable one.
     */
    suspend fun readyProfileFor(providerName: LlmProviderName): ProviderProfile?
}

@Singleton
class DefaultProviderResolver
    @Inject
    constructor(
        private val profiles: ProviderProfileRepository,
        private val credentials: CredentialRepository,
        private val builtInGeminiKey: BuiltInGeminiKey,
        private val transportPolicy: TransportPolicy = TransportPolicy(),
    ) : ProviderResolver {
        override suspend fun resolve(profile: ProviderProfile): ProviderResolution {
            endpointChangeOf(profile)?.let { return it }
            val credentialRead = readFor(profile)
            val secret = (credentialRead as? CredentialRead.Present)?.secret
            val effective = ProviderProfileUpgrade.apply(profile, hasCredential = secret != null, policy = transportPolicy)
            val headerReads = secretHeaderNamesFor(effective).associateWith { credentials.read(effective.secretHeaderRef(it)) }
            if (credentialRead is CredentialRead.Unavailable || headerReads.values.any { it is CredentialRead.Unavailable }) {
                return ProviderResolution.StorageUnavailable(effective.displayName)
            }
            val headerSecrets =
                headerReads.mapNotNull {
                        (name, read) ->
                    (read as? CredentialRead.Present)?.let { name to it.secret }
                }.toMap()
            val invalidated = credentialRead is CredentialRead.Invalidated || headerReads.values.any { it is CredentialRead.Invalidated }
            val missingHeaders = secretHeaderNamesFor(effective).filterNot { it in headerSecrets }
            val problems =
                (
                    ProviderProfileValidator.validate(
                        effective,
                        hasCredential = secret != null,
                        policy = transportPolicy,
                        missingSecretHeaders = missingHeaders,
                    ) as? ProfileValidation.Invalid
                )?.problems
            val otherProblems =
                problems.orEmpty().filterNot { it == ProfileProblem.MissingCredential || it is ProfileProblem.MissingSecretHeader }
            return when {
                otherProblems.isNotEmpty() -> ProviderResolution.Invalid(effective.displayName, otherProblems)
                (secret == null && (problems != null || effective.credentialRef != null)) || missingHeaders.isNotEmpty() ->
                    ProviderResolution.CredentialMissing(
                        effective.displayName,
                        profileDeleted = profiles.get(effective.id) == null,
                        invalidated = invalidated,
                    )
                else -> ProviderResolution.Ready(configurationFor(effective, secret, headerSecrets))
            }
        }

        /** A profile copied onto a thread no longer matches the saved one's address; the credential is looked up live, so it must not follow. */
        private suspend fun endpointChangeOf(snapshot: ProviderProfile): ProviderResolution? {
            val saved = profiles.get(snapshot.id) ?: return null
            return ProviderResolution.EndpointChanged(snapshot.displayName).takeIf { saved.endpointKey != snapshot.endpointKey }
        }

        override fun readyConfigurations(): Flow<List<ProviderConfiguration>> =
            combine(profiles.profiles, credentials.versions()) { all, _ ->
                all.mapNotNull { (resolve(it) as? ProviderResolution.Ready)?.configuration }
            }.distinctUntilChanged()

        override suspend fun profileFor(providerName: LlmProviderName): ProviderProfile? {
            val active = profiles.activeProfile.first()
            if (active.providerType == providerName) return active
            return profiles.profiles.first().firstOrNull { it.providerType == providerName }
        }

        override suspend fun credentialFor(profile: ProviderProfile): Secret? = secretFor(profile)

        override suspend fun readyProfileFor(providerName: LlmProviderName): ProviderProfile? {
            val active = profiles.activeProfile.first()
            val candidates = listOf(active) + profiles.profiles.first()
            return candidates.firstOrNull { it.providerType == providerName && resolve(it) is ProviderResolution.Ready }
        }

        override suspend fun geminiCredentialForTools(): Secret? {
            val active = profiles.activeProfile.first()
            val geminiProfiles = profiles.profiles.first().filter { it.providerType == LlmProviderName.GEMINI }
            val ordered = listOf(active).filter { it.providerType == LlmProviderName.GEMINI } + geminiProfiles
            return ordered.firstNotNullOfOrNull { secretFor(it) } ?: builtInGeminiKey.secret
        }

        /**
         * A credential is looked up by reference on every use, so one added after a profile was
         * snapshotted onto a thread is found; the reference defaults to the profile id, which is where
         * every credential is stored.
         */
        private suspend fun secretFor(profile: ProviderProfile): Secret? = (readFor(profile) as? CredentialRead.Present)?.secret

        private suspend fun readFor(profile: ProviderProfile): CredentialRead {
            val baked = builtInGeminiKey.secret.takeIf { profile.isBuiltIn }
            if (baked != null && builtInGeminiKey.overridesStored) return CredentialRead.Present(baked)
            val stored = credentials.read(profile.effectiveCredentialRef)
            return if (stored is CredentialRead.Present || baked == null) stored else CredentialRead.Present(baked)
        }

        private fun secretHeaderNamesFor(profile: ProviderProfile): Set<String> =
            if (profile.providerType == LlmProviderName.OPENAI_COMPATIBLE) profile.secretHeaderNames else emptySet()

        private fun configurationFor(
            profile: ProviderProfile,
            secret: Secret?,
            headerSecrets: Map<String, Secret>,
        ): ProviderConfiguration =
            when (profile.providerType) {
                LlmProviderName.GEMINI -> ProviderConfiguration.Gemini(profile, requireNotNull(secret))
                LlmProviderName.OPENAI_COMPATIBLE -> {
                    val url =
                        BaseUrlValidator.validate(
                            profile.baseUrl.orEmpty(),
                            allowCleartext = transportPolicy.cleartextAvailable && profile.allowCleartextHttp,
                        ) as BaseUrlValidator.Result.Valid
                    ProviderConfiguration.OpenAiCompatible(profile, url.normalizedUrl, secret, headerSecrets)
                }
            }
    }
