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

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.llm.security.Redactor
import com.example.appfunctions.agent.security.BaseUrlValidator
import com.example.appfunctions.agent.security.TransportPolicy

sealed interface ProfileProblem {
    data object BlankName : ProfileProblem

    data object DuplicateName : ProfileProblem

    data class BaseUrl(val problem: BaseUrlValidator.Problem) : ProfileProblem

    data object MissingCredential : ProfileProblem

    data object TemperatureOutOfRange : ProfileProblem

    data object TopPOutOfRange : ProfileProblem

    data object NonPositiveMaxOutputTokens : ProfileProblem

    data object NonPositiveContextWindow : ProfileProblem

    data object NonPositiveContextBudget : ProfileProblem

    data object ToolCountLimitOutOfRange : ProfileProblem

    data object ToolMetadataLimitOutOfRange : ProfileProblem

    data object NonPositiveTimeout : ProfileProblem

    data object RequestTimeoutBelowReadTimeout : ProfileProblem

    data class InvalidHeaderName(val name: String) : ProfileProblem

    data class ReservedHeaderName(val name: String) : ProfileProblem

    data class InvalidHeaderValue(val name: String) : ProfileProblem

    data class HeaderDefinedTwice(val name: String) : ProfileProblem

    data class MissingSecretHeader(val name: String) : ProfileProblem

    data class ReservedBodyKey(val key: String) : ProfileProblem

    /** The extra body is stored unencrypted, so it may not carry a credential. */
    data class SensitiveBodyKey(val key: String) : ProfileProblem
}

sealed interface ProfileValidation {
    data object Valid : ProfileValidation

    data class Invalid(val problems: List<ProfileProblem>) : ProfileValidation
}

val ProfileValidation.isValid: Boolean get() = this is ProfileValidation.Valid

/** Checks a profile before it is saved or used, without touching the network or the credential store. */
object ProviderProfileValidator {
    /** Header names that carry credentials; their values would be stored unencrypted as custom headers. */
    val AUTH_LIKE_HEADERS: Set<String> =
        setOf(
            "authorization",
            "proxy-authorization",
            "api-key",
            "api_key",
            "apikey",
            "x-api-key",
            "x-goog-api-key",
            "x-auth-token",
            "x-access-token",
            "x-csrf-token",
            "access_token",
            "refresh_token",
            "cookie",
            "set-cookie",
        )

    /** Headers that govern framing, routing and connection handling; a custom value could corrupt or redirect the request. */
    val TRANSPORT_HEADERS: Set<String> =
        setOf(
            "host",
            "content-length",
            "content-type",
            "transfer-encoding",
            "connection",
            "keep-alive",
            "te",
            "trailer",
            "upgrade",
            "expect",
            "accept-encoding",
        )

    fun isValidHeaderName(name: String): Boolean = HEADER_TOKEN.matches(name)

    fun isTransportHeader(name: String): Boolean = name.lowercase().let { it in TRANSPORT_HEADERS || it.startsWith("proxy-") }

    /** Whether [value] is safe to send: no line breaks, NUL or other control characters (tab is allowed), and not huge. */
    fun isValidHeaderValue(value: String): Boolean =
        value.length <= MAX_HEADER_VALUE_LENGTH && value.none { it != '\t' && (it.isISOControl() || it == '\u007f') }

    /** Body keys the request builder sets itself; extensions may not override them. */
    val RESERVED_BODY_KEYS: Set<String> =
        setOf(
            "model",
            "messages",
            "tools",
            "tool_choice",
            "parallel_tool_calls",
            "temperature",
            "top_p",
            "max_tokens",
            "max_completion_tokens",
            "reasoning_effort",
            "stream",
            "stream_options",
        )

    private val HEADER_TOKEN = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")

    /**
     * @param hasCredential whether a usable credential exists for the profile, including any built-in fallback
     * @param otherProfileNames names of the other saved profiles, for the uniqueness check
     * @param missingSecretHeaders the profile's secret headers that have no stored value
     */
    fun validate(
        profile: ProviderProfile,
        hasCredential: Boolean,
        otherProfileNames: Collection<String> = emptyList(),
        policy: TransportPolicy = TransportPolicy(),
        missingSecretHeaders: Collection<String> = emptyList(),
    ): ProfileValidation {
        val problems = mutableListOf<ProfileProblem>()
        val name = profile.displayName.trim()
        if (name.isEmpty()) {
            problems += ProfileProblem.BlankName
        } else if (otherProfileNames.any { it.trim().equals(name, ignoreCase = true) }) {
            problems += ProfileProblem.DuplicateName
        }

        when (profile.providerType) {
            LlmProviderName.GEMINI -> if (!hasCredential) problems += ProfileProblem.MissingCredential
            LlmProviderName.OPENAI_COMPATIBLE -> validateOpenAiCompatible(profile, hasCredential, policy, problems)
        }

        profile.temperature?.let { if (it.isNaN() || it < 0.0 || it > MAX_TEMPERATURE) problems += ProfileProblem.TemperatureOutOfRange }
        profile.topP?.let { if (it.isNaN() || it <= 0.0 || it > 1.0) problems += ProfileProblem.TopPOutOfRange }
        profile.maxOutputTokens?.let { if (it <= 0) problems += ProfileProblem.NonPositiveMaxOutputTokens }
        profile.contextWindowHint?.let { if (it <= 0) problems += ProfileProblem.NonPositiveContextWindow }
        profile.contextBudgetTokens?.let { if (it <= 0) problems += ProfileProblem.NonPositiveContextBudget }

        val toolCalling = profile.toolCalling
        if (toolCalling.maxTools !in 1..ToolCallingSettings.MAX_TOOLS_LIMIT) problems += ProfileProblem.ToolCountLimitOutOfRange
        if (toolCalling.maxToolMetadataChars !in
            ToolCallingSettings.MIN_TOOL_METADATA_CHARS..ToolCallingSettings.MAX_TOOL_METADATA_CHARS_LIMIT
        ) {
            problems += ProfileProblem.ToolMetadataLimitOutOfRange
        }

        val timeouts = profile.timeouts
        if (timeouts.connectMillis <= 0 || timeouts.readMillis <= 0 || timeouts.requestMillis <= 0) {
            problems += ProfileProblem.NonPositiveTimeout
        } else if (timeouts.requestMillis < timeouts.readMillis) {
            problems += ProfileProblem.RequestTimeoutBelowReadTimeout
        }

        validateHeaders(profile, problems)
        if (profile.providerType == LlmProviderName.OPENAI_COMPATIBLE) {
            validateSecretHeaders(profile, problems)
            missingSecretHeaders.sorted().forEach { problems += ProfileProblem.MissingSecretHeader(it) }
        }
        profile.extraBody?.keys?.filter { it in RESERVED_BODY_KEYS }?.sorted()?.forEach { problems += ProfileProblem.ReservedBodyKey(it) }
        profile.extraBody?.keys?.filter {
            Redactor.Default.isSensitiveKey(it)
        }?.sorted()?.forEach { problems += ProfileProblem.SensitiveBodyKey(it) }

        return if (problems.isEmpty()) ProfileValidation.Valid else ProfileValidation.Invalid(problems)
    }

    private fun validateOpenAiCompatible(
        profile: ProviderProfile,
        hasCredential: Boolean,
        policy: TransportPolicy,
        problems: MutableList<ProfileProblem>,
    ) {
        val allowCleartext = policy.cleartextAvailable && profile.allowCleartextHttp
        when (val url = BaseUrlValidator.validate(profile.baseUrl.orEmpty(), allowCleartext)) {
            is BaseUrlValidator.Result.Invalid -> problems += ProfileProblem.BaseUrl(url.problem)
            is BaseUrlValidator.Result.Valid -> Unit
        }
        if (profile.authHeader != AuthHeader.None && !hasCredential) problems += ProfileProblem.MissingCredential
    }

    /**
     * The name the credential header goes under; a secret header may not share it. [AuthHeader.None]
     * sends no credential, so it leaves every name free, including the ones auth-like headers use.
     */
    fun credentialHeaderName(authHeader: AuthHeader): String? =
        when (authHeader) {
            AuthHeader.Bearer -> "authorization"
            is AuthHeader.Named -> authHeader.headerName
            is AuthHeader.Custom -> authHeader.headerName
            AuthHeader.None -> null
        }

    /** Secret headers may carry credential-like names, since their values are encrypted; transport names stay off limits. */
    private fun validateSecretHeaders(
        profile: ProviderProfile,
        problems: MutableList<ProfileProblem>,
    ) {
        val credentialName = credentialHeaderName(profile.authHeader)
        val plainNames = profile.customHeaders.keys.map { it.lowercase() }.toSet()
        val seen = mutableSetOf<String>()
        profile.secretHeaderNames.forEach { name ->
            val lower = name.lowercase()
            when {
                !HEADER_TOKEN.matches(name) -> problems += ProfileProblem.InvalidHeaderName(name)
                isTransportHeader(name) || lower == credentialName?.lowercase() -> problems += ProfileProblem.ReservedHeaderName(name)
                lower in plainNames || !seen.add(lower) -> problems += ProfileProblem.HeaderDefinedTwice(name)
            }
        }
    }

    private fun validateHeaders(
        profile: ProviderProfile,
        problems: MutableList<ProfileProblem>,
    ) {
        profile.customHeaders.forEach { (name, value) ->
            when {
                !HEADER_TOKEN.matches(name) -> problems += ProfileProblem.InvalidHeaderName(name)
                name.lowercase() in AUTH_LIKE_HEADERS || isTransportHeader(name) -> problems += ProfileProblem.ReservedHeaderName(name)
            }
            if (!isValidHeaderValue(value)) problems += ProfileProblem.InvalidHeaderValue(name)
        }
        val authName =
            when (val auth = profile.authHeader) {
                is AuthHeader.Named -> auth.headerName
                is AuthHeader.Custom -> auth.headerName
                AuthHeader.Bearer, AuthHeader.None -> null
            }
        if (authName != null) {
            when {
                !HEADER_TOKEN.matches(authName) -> problems += ProfileProblem.InvalidHeaderName(authName)
                isTransportHeader(authName) || profile.customHeaders.keys.any { it.equals(authName, ignoreCase = true) } ->
                    problems += ProfileProblem.ReservedHeaderName(authName)
            }
        }
        (profile.authHeader as? AuthHeader.Custom)?.let { custom ->
            if (!isValidHeaderValue(custom.valuePrefix)) problems += ProfileProblem.InvalidHeaderValue(custom.headerName)
        }
    }

    private const val MAX_TEMPERATURE = 2.0
    private const val MAX_HEADER_VALUE_LENGTH = 8 * 1024
}
