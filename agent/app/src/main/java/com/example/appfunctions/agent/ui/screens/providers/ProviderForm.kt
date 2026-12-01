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
package com.example.appfunctions.agent.ui.screens.providers

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.providers.SecretEdit
import com.example.appfunctions.agent.llm.configuration.AuthHeader
import com.example.appfunctions.agent.llm.configuration.ProfileProblem
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderProfileJson
import com.example.appfunctions.agent.llm.configuration.ProviderProfileValidator
import com.example.appfunctions.agent.llm.configuration.ProviderTimeouts
import com.example.appfunctions.agent.llm.configuration.ReasoningEffortSetting
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.configuration.TokenLimitParameter
import com.example.appfunctions.agent.llm.configuration.ToolCallingMode
import com.example.appfunctions.agent.llm.configuration.ToolCallingSettings
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

enum class AuthStyle { BEARER, NAMED_HEADER, CUSTOM_HEADER, NONE }

enum class ParallelToolCallsSetting { SERVER_DEFAULT, ON, OFF }

/** A form field whose text can fail to parse into the profile; the rest of the checks belong to the validator. */
enum class FormField {
    TEMPERATURE,
    TOP_P,
    MAX_OUTPUT_TOKENS,
    CONTEXT_WINDOW,
    CONTEXT_BUDGET,
    MAX_TOOLS,
    MAX_TOOL_METADATA_CHARS,
    CONNECT_TIMEOUT,
    READ_TIMEOUT,
    REQUEST_TIMEOUT,
    CUSTOM_HEADERS,
    EXTRA_BODY,
}

/** What the editor shows and edits, as text, so a half-typed number or JSON document is not lost. */
data class ProviderForm(
    val displayName: String = "",
    val baseUrl: String = "",
    val modelId: String = "",
    val authStyle: AuthStyle = AuthStyle.BEARER,
    val authHeaderName: String = "",
    val authValuePrefix: String = "",
    val allowCleartextHttp: Boolean = false,
    val sendToolChoice: Boolean = true,
    val reasoningEffort: ReasoningEffortSetting = ReasoningEffortSetting.DEFAULT,
    val temperature: String = "",
    val topP: String = "",
    val maxOutputTokens: String = "",
    val tokenLimitParameter: TokenLimitParameter = TokenLimitParameter.AUTO,
    val contextWindow: String = "",
    val contextBudget: String = "",
    val connectTimeoutSeconds: String = "",
    val readTimeoutSeconds: String = "",
    val requestTimeoutSeconds: String = "",
    val streaming: Boolean = false,
    val toolCallingEnabled: Boolean = true,
    val parallelToolCalls: ParallelToolCallsSetting = ParallelToolCallsSetting.SERVER_DEFAULT,
    val maxTools: String = ToolCallingSettings.DEFAULT_MAX_TOOLS.toString(),
    val maxToolMetadataChars: String = ToolCallingSettings.DEFAULT_MAX_TOOL_METADATA_CHARS.toString(),
    val strictToolSchemas: Boolean = false,
    val headers: List<HeaderRow> = emptyList(),
    val extraBody: String = "",
)

/**
 * One custom header. A secret row's [value] is only what was just typed: a stored value is never read
 * back, [storedAs] only says under which name one is stored.
 */
data class HeaderRow(
    val key: Long,
    val name: String = "",
    val value: String = "",
    val secret: Boolean = false,
    val storedAs: String? = null,
    val replacing: Boolean = false,
    val cleared: Boolean = false,
) {
    /** A stored value belongs to the name it was stored under, so renaming the row drops it. */
    val hasStoredValue: Boolean get() = storedAs != null && storedAs.equals(name.trim(), ignoreCase = true)

    // The value is a plain String the text field binds to, so keep it out of anything that prints the form.
    override fun toString(): String =
        "HeaderRow(key=$key, name=$name, secret=$secret, value=${if (value.isEmpty()) "" else "****"}, " +
            "storedAs=$storedAs, replacing=$replacing, cleared=$cleared)"
}

/** Renames the row; a name that normally carries a credential makes it a secret row. */
fun HeaderRow.renamed(name: String): HeaderRow =
    copy(name = name, secret = secret || name.trim().lowercase() in ProviderProfileValidator.AUTH_LIKE_HEADERS)

/** Switches the row between plain and secret; what was typed is dropped, since one is shown and the other masked. */
fun HeaderRow.withSecret(secret: Boolean): HeaderRow =
    if (secret == this.secret) this else copy(secret = secret, value = "", replacing = false, cleared = false)

/** The fields that decide which server a request goes to and how it is let in; a model list is only good for these. */
data class ServerIdentity(
    val baseUrl: String,
    val authStyle: AuthStyle,
    val authHeaderName: String,
    val authValuePrefix: String,
    val headers: List<HeaderRow>,
)

fun ProviderForm.serverIdentity() = ServerIdentity(baseUrl.trim(), authStyle, authHeaderName.trim(), authValuePrefix, headers)

fun ProviderForm.withNewHeaderRow(): ProviderForm = copy(headers = headers + HeaderRow(key = (headers.maxOfOrNull { it.key } ?: 0L) + 1L))

/** What to do with each secret header's stored value on save, by header name. */
fun ProviderForm.headerSecretEdits(): Map<String, SecretEdit> =
    headers.filter { it.secret && it.name.isNotBlank() }.associate { row ->
        val typed = row.value.trim()
        row.name.trim() to
            when {
                typed.isNotEmpty() -> SecretEdit.Replace(Secret(typed))
                row.cleared -> SecretEdit.Clear
                else -> SecretEdit.Keep
            }
    }

/** The secret headers that would have no value after saving: nothing typed and nothing stored under that name. */
fun ProviderForm.missingSecretHeaders(): List<String> =
    headers
        .filter { it.secret && it.name.isNotBlank() && it.value.trim().isEmpty() && !(it.hasStoredValue && !it.cleared) }
        .map { it.name.trim() }

/** Typed secret values that can't be sent in a header. */
fun ProviderForm.secretHeaderValueProblems(): List<ProfileProblem> =
    headers
        .filter { it.secret && it.name.isNotBlank() && !ProviderProfileValidator.isValidHeaderValue(it.value.trim()) }
        .map { ProfileProblem.InvalidHeaderValue(it.name.trim()) }

/** The profile the form describes, built on [ProviderForm.toProfile]'s base, and the fields that did not parse. */
data class ParsedForm(
    val profile: ProviderProfile,
    val errors: Set<FormField>,
)

private const val MILLIS_PER_SECOND = 1_000L
private const val MAX_TIMEOUT_SECONDS = 86_400L

/** [storedSecretHeaders] names the profile's secret headers that have a stored value. */
fun ProviderProfile.toForm(storedSecretHeaders: Set<String> = emptySet()): ProviderForm =
    ProviderForm(
        displayName = displayName,
        baseUrl = baseUrl.orEmpty(),
        modelId = modelId.orEmpty(),
        authStyle =
            when (authHeader) {
                AuthHeader.Bearer -> AuthStyle.BEARER
                is AuthHeader.Named -> AuthStyle.NAMED_HEADER
                is AuthHeader.Custom -> AuthStyle.CUSTOM_HEADER
                AuthHeader.None -> AuthStyle.NONE
            },
        authHeaderName =
            when (authHeader) {
                is AuthHeader.Named -> authHeader.headerName
                is AuthHeader.Custom -> authHeader.headerName
                AuthHeader.Bearer, AuthHeader.None -> ""
            },
        authValuePrefix = (authHeader as? AuthHeader.Custom)?.valuePrefix.orEmpty(),
        allowCleartextHttp = allowCleartextHttp,
        sendToolChoice = toolCalling.sendToolChoice,
        reasoningEffort = reasoningEffort,
        temperature = temperature?.toString().orEmpty(),
        topP = topP?.toString().orEmpty(),
        maxOutputTokens = maxOutputTokens?.toString().orEmpty(),
        tokenLimitParameter = tokenLimitParameter,
        contextWindow = contextWindowHint?.toString().orEmpty(),
        contextBudget = contextBudgetTokens?.toString().orEmpty(),
        connectTimeoutSeconds = (timeouts.connectMillis / MILLIS_PER_SECOND).toString(),
        readTimeoutSeconds = (timeouts.readMillis / MILLIS_PER_SECOND).toString(),
        requestTimeoutSeconds = (timeouts.requestMillis / MILLIS_PER_SECOND).toString(),
        streaming = streaming,
        toolCallingEnabled = toolCalling.mode == ToolCallingMode.AUTO,
        parallelToolCalls =
            when (toolCalling.parallelToolCalls) {
                null -> ParallelToolCallsSetting.SERVER_DEFAULT
                true -> ParallelToolCallsSetting.ON
                false -> ParallelToolCallsSetting.OFF
            },
        maxTools = toolCalling.maxTools.toString(),
        maxToolMetadataChars = toolCalling.maxToolMetadataChars.toString(),
        strictToolSchemas = toolCalling.strictSchemas,
        headers =
            customHeaders.entries.mapIndexed { index, (name, value) -> HeaderRow(key = index + 1L, name = name, value = value) } +
                secretHeaderNames.mapIndexed { index, name ->
                    HeaderRow(
                        key = customHeaders.size + index + 1L,
                        name = name,
                        secret = true,
                        storedAs = name.takeIf { it in storedSecretHeaders },
                    )
                },
        extraBody = extraBody?.toString().orEmpty(),
    )

/**
 * Applies the form to [base]. Only the fields the provider type uses are applied: Gemini keeps the
 * rest of [base] as it is, since its API ignores them.
 */
fun ProviderForm.toProfile(base: ProviderProfile): ParsedForm {
    val errors = mutableSetOf<FormField>()

    fun decimal(
        text: String,
        field: FormField,
    ): Double? =
        text.trim().takeIf { it.isNotEmpty() }?.let {
            it.toDoubleOrNull() ?: run {
                errors += field
                null
            }
        }

    fun whole(
        text: String,
        field: FormField,
    ): Int? =
        text.trim().takeIf { it.isNotEmpty() }?.let {
            it.toIntOrNull() ?: run {
                errors += field
                null
            }
        }

    fun seconds(
        text: String,
        field: FormField,
        default: Long,
    ): Long {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return default
        val value = trimmed.toLongOrNull()?.takeIf { it <= MAX_TIMEOUT_SECONDS }
        if (value == null) errors += field
        return (value ?: default / MILLIS_PER_SECOND) * MILLIS_PER_SECOND
    }

    val shared =
        base.copy(
            displayName = displayName.trim(),
            modelId = modelId.trim().ifEmpty { null },
            contextWindowHint = whole(contextWindow, FormField.CONTEXT_WINDOW),
            contextBudgetTokens = whole(contextBudget, FormField.CONTEXT_BUDGET),
            timeouts =
                ProviderTimeouts(
                    connectMillis = seconds(connectTimeoutSeconds, FormField.CONNECT_TIMEOUT, ProviderTimeouts.DEFAULT_CONNECT_MILLIS),
                    readMillis = seconds(readTimeoutSeconds, FormField.READ_TIMEOUT, ProviderTimeouts.DEFAULT_READ_MILLIS),
                    requestMillis = seconds(requestTimeoutSeconds, FormField.REQUEST_TIMEOUT, ProviderTimeouts.DEFAULT_REQUEST_MILLIS),
                ),
            toolCalling =
                base.toolCalling.copy(
                    mode = if (toolCallingEnabled) ToolCallingMode.AUTO else ToolCallingMode.DISABLED,
                    maxTools = whole(maxTools, FormField.MAX_TOOLS) ?: ToolCallingSettings.DEFAULT_MAX_TOOLS,
                    maxToolMetadataChars =
                        whole(
                            maxToolMetadataChars,
                            FormField.MAX_TOOL_METADATA_CHARS,
                        ) ?: ToolCallingSettings.DEFAULT_MAX_TOOL_METADATA_CHARS,
                ),
        )
    if (base.providerType == LlmProviderName.GEMINI) return ParsedForm(shared, errors)

    val parsedHeaders = parseHeaderRows(headers)
    if (parsedHeaders == null) errors += FormField.CUSTOM_HEADERS

    val profile =
        shared.copy(
            baseUrl = baseUrl.trim(),
            authHeader =
                when (authStyle) {
                    AuthStyle.BEARER -> AuthHeader.Bearer
                    AuthStyle.NAMED_HEADER -> AuthHeader.Named(authHeaderName.trim())
                    AuthStyle.CUSTOM_HEADER -> AuthHeader.Custom(authHeaderName.trim(), authValuePrefix)
                    AuthStyle.NONE -> AuthHeader.None
                },
            allowCleartextHttp = allowCleartextHttp,
            reasoningEffort = reasoningEffort,
            temperature = decimal(temperature, FormField.TEMPERATURE),
            topP = decimal(topP, FormField.TOP_P),
            maxOutputTokens = whole(maxOutputTokens, FormField.MAX_OUTPUT_TOKENS),
            tokenLimitParameter = tokenLimitParameter,
            streaming = streaming,
            toolCalling =
                shared.toolCalling.copy(
                    sendToolChoice = sendToolChoice,
                    strictSchemas = strictToolSchemas,
                    parallelToolCalls =
                        when (parallelToolCalls) {
                            ParallelToolCallsSetting.SERVER_DEFAULT -> null
                            ParallelToolCallsSetting.ON -> true
                            ParallelToolCallsSetting.OFF -> false
                        },
                ),
            customHeaders = parsedHeaders?.first ?: base.customHeaders,
            secretHeaderNames = parsedHeaders?.second ?: base.secretHeaderNames,
            extraBody =
                parseBody(extraBody) ?: run {
                    if (extraBody.isNotBlank()) errors += FormField.EXTRA_BODY
                    null
                },
        )
    return ParsedForm(profile, errors)
}

/** The plain headers and the secret header names of [rows]; null if a row has a value but no name, or a name is repeated. */
private fun parseHeaderRows(rows: List<HeaderRow>): Pair<Map<String, String>, Set<String>>? {
    val plain = linkedMapOf<String, String>()
    val secret = linkedSetOf<String>()
    val seen = mutableSetOf<String>()
    for (row in rows) {
        val name = row.name.trim()
        if (name.isEmpty()) {
            if (row.value.isNotBlank()) return null
            continue
        }
        if (!seen.add(name.lowercase())) return null
        if (row.secret) secret += name else plain[name] = row.value.trim()
    }
    return plain to secret
}

/** The JSON object in [text], or null if it is blank or not an object. */
private fun parseBody(text: String): JsonObject? {
    val trimmed = text.trim().ifEmpty { return null }
    return try {
        ProviderProfileJson.parseToJsonElement(trimmed) as? JsonObject
    } catch (e: SerializationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }
}
