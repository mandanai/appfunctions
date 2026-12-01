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
import com.example.appfunctions.agent.llm.core.ReasoningEffort
import com.example.appfunctions.agent.security.BaseUrlValidator
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Identifies a secret in the credential store; never the secret itself. */
@JvmInline
@Serializable
value class CredentialRef(val id: String)

/** How the stored credential is attached to a request. */
@Serializable
sealed interface AuthHeader {
    @Serializable
    @SerialName("bearer")
    data object Bearer : AuthHeader

    /** Sends the bare credential under [headerName], as api-key style servers expect. */
    @Serializable
    @SerialName("named")
    data class Named(val headerName: String) : AuthHeader

    /** Sends [valuePrefix] followed by the credential under [headerName], for gateways with their own scheme. */
    @Serializable
    @SerialName("custom")
    data class Custom(
        val headerName: String,
        val valuePrefix: String = "",
    ) : AuthHeader

    /** Sends no credential at all, even if one is stored; chosen explicitly for gateways that need none. */
    @Serializable
    @SerialName("none")
    data object None : AuthHeader
}

/** The profile-level reasoning choice; [DEFAULT] sends nothing so the server's own default applies. */
@Serializable
enum class ReasoningEffortSetting { DEFAULT, LOW, MEDIUM, HIGH }

/** The wire-level effort for this setting, or null for [ReasoningEffortSetting.DEFAULT] so nothing is sent. */
fun ReasoningEffortSetting.toReasoningEffort(): ReasoningEffort? =
    when (this) {
        ReasoningEffortSetting.DEFAULT -> null
        ReasoningEffortSetting.LOW -> ReasoningEffort.LOW
        ReasoningEffortSetting.MEDIUM -> ReasoningEffort.MEDIUM
        ReasoningEffortSetting.HIGH -> ReasoningEffort.HIGH
    }

/** Which JSON field carries the output limit; [AUTO] follows the endpoint (`max_completion_tokens` only on OpenAI). */
@Serializable
enum class TokenLimitParameter(val wireName: String?) {
    AUTO(null),
    MAX_TOKENS("max_tokens"),
    MAX_COMPLETION_TOKENS("max_completion_tokens"),
}

@Serializable
enum class ToolCallingMode { AUTO, DISABLED }

/**
 * @property maxTools Most functions one request declares, the agent's own tools included.
 * @property maxToolMetadataChars Most characters the declarations of one request take up as sent.
 * @property strictSchemas Sends each tool whose schema allows it with `strict: true` (OpenAI-compatible servers only).
 */
@Serializable
data class ToolCallingSettings(
    val mode: ToolCallingMode = ToolCallingMode.AUTO,
    val parallelToolCalls: Boolean? = null,
    val sendToolChoice: Boolean = true,
    val maxTools: Int = DEFAULT_MAX_TOOLS,
    val maxToolMetadataChars: Int = DEFAULT_MAX_TOOL_METADATA_CHARS,
    val strictSchemas: Boolean = false,
) {
    companion object {
        const val DEFAULT_MAX_TOOLS = 64
        const val DEFAULT_MAX_TOOL_METADATA_CHARS = 60_000
        const val MAX_TOOLS_LIMIT = 512
        const val MIN_TOOL_METADATA_CHARS = 1_000
        const val MAX_TOOL_METADATA_CHARS_LIMIT = 2_000_000
    }
}

@Serializable
data class ProviderTimeouts(
    val connectMillis: Long = DEFAULT_CONNECT_MILLIS,
    val readMillis: Long = DEFAULT_READ_MILLIS,
    val requestMillis: Long = DEFAULT_REQUEST_MILLIS,
) {
    companion object {
        const val DEFAULT_CONNECT_MILLIS = 30_000L
        const val DEFAULT_READ_MILLIS = 120_000L
        const val DEFAULT_REQUEST_MILLIS = 300_000L
    }
}

/**
 * One named provider setup. It holds no secret, so it is safe to log, persist and copy onto a
 * thread; the credential is looked up through [credentialRef]. Null generation fields are omitted
 * from requests.
 */
@Serializable
data class ProviderProfile(
    val id: String,
    val displayName: String,
    val providerType: LlmProviderName,
    val baseUrl: String? = null,
    val modelId: String? = null,
    val credentialRef: CredentialRef? = null,
    val authHeader: AuthHeader = AuthHeader.Bearer,
    val reasoningEffort: ReasoningEffortSetting = ReasoningEffortSetting.DEFAULT,
    val temperature: Double? = null,
    val topP: Double? = null,
    val maxOutputTokens: Int? = null,
    val tokenLimitParameter: TokenLimitParameter = TokenLimitParameter.AUTO,
    val contextWindowHint: Int? = null,
    val timeouts: ProviderTimeouts = ProviderTimeouts(),
    val streaming: Boolean = false,
    val toolCalling: ToolCallingSettings = ToolCallingSettings(),
    val customHeaders: Map<String, String> = emptyMap(),
    val extraBody: JsonObject? = null,
    val allowCleartextHttp: Boolean = false,
    val secretHeaderNames: Set<String> = emptySet(),
    /** Most tokens one request may carry; bounds [contextWindowHint], never raises it. */
    val contextBudgetTokens: Int? = null,
) {
    val isBuiltIn: Boolean get() = id == DEFAULT_GEMINI_ID

    override fun toString(): String =
        "ProviderProfile(id=$id, displayName=$displayName, providerType=$providerType, baseUrl=$baseUrl, modelId=$modelId, " +
            "authHeader=${authHeader.javaClass.simpleName}, customHeaders=${customHeaders.keys}, secretHeaderNames=$secretHeaderNames)"

    companion object {
        const val DEFAULT_GEMINI_ID = "gemini-default"
        const val DEFAULT_OPENAI_COMPATIBLE_ID = "openai-compatible-default"
        const val OPENAI_BASE_URL = "https://api.openai.com/v1"
        const val OPENAI_HOST = "api.openai.com"

        fun defaultGemini(): ProviderProfile =
            ProviderProfile(
                id = DEFAULT_GEMINI_ID,
                displayName = "Gemini",
                providerType = LlmProviderName.GEMINI,
                credentialRef = CredentialRef(DEFAULT_GEMINI_ID),
            )
    }
}

/** What to call the place this profile sends conversations to, for telling the person where their data goes. */
val ProviderProfile.destinationLabel: String
    get() =
        when (providerType) {
            LlmProviderName.GEMINI -> "Google Gemini"
            LlmProviderName.OPENAI_COMPATIBLE ->
                (BaseUrlValidator.validate(baseUrl.orEmpty(), allowCleartext = true) as? BaseUrlValidator.Result.Valid)?.host
                    ?: displayName
        }

/**
 * Where this profile sends its credential: the whole normalized base URL, path included, because
 * gateways route by path. Gemini's host is fixed, so every Gemini profile shares one endpoint.
 */
val ProviderProfile.endpointKey: String
    get() =
        when (providerType) {
            LlmProviderName.GEMINI -> "gemini"
            LlmProviderName.OPENAI_COMPATIBLE ->
                (BaseUrlValidator.validate(baseUrl.orEmpty(), allowCleartext = true) as? BaseUrlValidator.Result.Valid)?.normalizedUrl
                    ?: baseUrl.orEmpty().trim().lowercase()
        }

/**
 * Where this profile's credential is stored: its own reference when set, otherwise its id, which is
 * where every credential is written, so a key added after the profile was copied onto a thread is found.
 */
val ProviderProfile.effectiveCredentialRef: CredentialRef get() = credentialRef ?: CredentialRef(id)

/** Where the value of the secret header [name] is stored; header names compare case-insensitively. */
fun ProviderProfile.secretHeaderRef(name: String): CredentialRef = CredentialRef("$id/header/${name.lowercase()}")

/** Serializer settings shared by every place a profile is persisted, so old rows survive new fields. */
val ProviderProfileJson: Json =
    Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
