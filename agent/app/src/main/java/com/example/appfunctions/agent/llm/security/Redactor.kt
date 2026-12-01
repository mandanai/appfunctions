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
package com.example.appfunctions.agent.llm.security

import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfileValidator
import java.net.URLEncoder
import java.util.Locale

/**
 * Masks credentials in text that is logged, stored, shown or sent back to a model.
 *
 * Names alone are not enough: a gateway may echo the key in an error body under any field, so a
 * redactor built for a profile also masks the literal secret values it holds.
 */
class Redactor(
    sensitiveHeaderNames: Collection<String> = emptyList(),
    literalSecrets: Collection<String> = emptyList(),
) {
    private val headerNames: Set<String> =
        (BASE_HEADER_NAMES + sensitiveHeaderNames.map { it.trim().lowercase(Locale.ROOT) }).filter { it.isNotEmpty() }.toSet()

    private val literals: List<String> =
        literalSecrets
            .flatMap { listOf(it, URLEncoder.encode(it, "UTF-8")) }
            .filter { it.length >= MIN_LITERAL_LENGTH }
            .distinct()
            .sortedByDescending { it.length }

    private val jsonPair: Regex
    private val headerLine: Regex

    init {
        val headerAlternatives = headerNames.joinToString("|") { Regex.escape(it) }
        jsonPair =
            Regex(
                "(?i)(\"(?:$FIELD_PATTERN|$headerAlternatives)\"\\s*:\\s*)(\"(?:\\\\.|[^\"\\\\])*\"|[^,}\\]\\s]+)",
            )
        headerLine = Regex("(?im)(?<![A-Za-z0-9_-])($headerAlternatives)\\s*:[^\\r\\n]*")
    }

    fun isSensitiveHeader(name: String): Boolean = name.trim().lowercase(Locale.ROOT) in headerNames

    /** Whether a JSON or query field with this name carries a credential. */
    fun isSensitiveKey(name: String): Boolean = FIELD_NAME.matches(name.trim()) || isSensitiveHeader(name)

    /** Masks credentials in free text, JSON, form or query strings and URLs, including user info. */
    fun redactText(text: String): String {
        var result = text
        for (literal in literals) result = result.replace(literal, MASK)
        result = jsonPair.replace(result) { it.groupValues[1] + "\"$MASK\"" }
        result = QUERY_PAIR.replace(result) { it.groupValues[1] + "=" + MASK }
        result = headerLine.replace(result) { it.groupValues[1] + ": " + MASK }
        result = AUTH_SCHEME.replace(result) { it.groupValues[1] + " " + MASK }
        result = URL_USER_INFO.replace(result) { it.groupValues[1] + MASK + "@" }
        return result
    }

    /** Masks the values of credential headers and redacts text in the others. */
    fun redactHeaders(headers: Map<String, List<String>>): Map<String, List<String>> =
        headers.mapValues { (name, values) ->
            if (isSensitiveHeader(name)) listOf(MASK) else values.map(::redactText)
        }

    companion object {
        const val MASK = "***"

        private const val MIN_LITERAL_LENGTH = 6

        private val BASE_HEADER_NAMES = ProviderProfileValidator.AUTH_LIKE_HEADERS

        private const val FIELD_PATTERN =
            "api[_-]?key|access[_-]?token|refresh[_-]?token|id[_-]?token|client[_-]?secret|password|x-api-key"
        private val FIELD_NAME = Regex("(?i)$FIELD_PATTERN")

        private val QUERY_PAIR =
            Regex("(?i)(?<![A-Za-z0-9_-])((?:$FIELD_PATTERN|key))=[^&\\s\"'<>,;]+")
        private val AUTH_SCHEME = Regex("(?i)\\b(Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]{4,}")
        private val URL_USER_INFO = Regex("(?i)(\\b[a-z][a-z0-9+.-]*://)[^/\\s@]+:[^/\\s@]+@")

        /** Redacts by name and pattern only; use [forConfiguration] where the secret values are known. Declared last: it needs the patterns above. */
        val Default = Redactor()

        fun forConfiguration(configuration: ProviderConfiguration): Redactor {
            val profile = configuration.profile
            val secretHeaders = (configuration as? ProviderConfiguration.OpenAiCompatible)?.secretHeaders.orEmpty()
            val credentialHeader = ProviderProfileValidator.credentialHeaderName(profile.authHeader)
            return Redactor(
                sensitiveHeaderNames = listOfNotNull(credentialHeader) + profile.secretHeaderNames + secretHeaders.keys,
                literalSecrets = listOfNotNull(configuration.apiKey?.reveal()) + secretHeaders.values.map { it.reveal() },
            )
        }
    }
}
