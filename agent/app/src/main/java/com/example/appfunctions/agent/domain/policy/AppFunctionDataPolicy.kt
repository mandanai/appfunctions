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

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.Locale

/** What the model may be told about a function. Later entries are stricter. */
@Serializable
enum class MetadataLevel {
    /** Descriptions, parameter descriptions and the app's instructions. */
    FULL,

    /** The function id and parameter names and types, without any description text. */
    MINIMAL,

    /** The function is not offered at all. */
    NONE,
}

/** What the model may be told about what a function returned. Later entries are stricter. */
@Serializable
enum class ResultLevel {
    FULL,

    /** The result without the named fields, and without images. */
    REDACTED,

    /** Only that the call finished; no values, no images, no error detail. */
    STATUS_ONLY,
}

/** One rule; a null level leaves that aspect to other rules. */
@Serializable
data class DataRule(
    val metadata: MetadataLevel? = null,
    val results: ResultLevel? = null,
    /** Field names, at any depth and ignoring case, that [ResultLevel.REDACTED] removes. */
    val redactFields: Set<String> = emptySet(),
)

/** The rule that applies to one function after every matching [DataRule] is combined. */
data class EffectiveDataRule(
    val metadata: MetadataLevel = MetadataLevel.FULL,
    val results: ResultLevel = ResultLevel.FULL,
    val redactFields: Set<String> = emptySet(),
)

/**
 * Limits on what AppFunctions data may be sent to the model, set by the developers of the agent and
 * made stricter by the person using it. Rules only ever accumulate: a function is subject to the
 * strictest of the [default], its package's and its own rule, so a more specific rule or a person's
 * setting can never loosen what was shipped.
 */
@Serializable
data class AppFunctionDataPolicy(
    val default: DataRule = DataRule(),
    val packages: Map<String, DataRule> = emptyMap(),
    /** Keyed by `package/functionId`. */
    val functions: Map<String, DataRule> = emptyMap(),
    /** Function ids of the agent's own tools that are not offered, such as `generateImage`. */
    val disabledInternalTools: Set<String> = emptySet(),
) {
    fun ruleFor(
        packageName: String,
        functionId: String,
    ): EffectiveDataRule = listOfNotNull(default, packages[packageName], functions[functionKey(packageName, functionId)]).combined()

    /** The strictest combination of this policy and [other], scope by scope. */
    fun stricterWith(other: AppFunctionDataPolicy): AppFunctionDataPolicy =
        AppFunctionDataPolicy(
            default = listOf(default, other.default).merged(),
            packages = mergeScopes(packages, other.packages),
            functions = mergeScopes(functions, other.functions),
            disabledInternalTools = disabledInternalTools + other.disabledInternalTools,
        )

    private fun mergeScopes(
        first: Map<String, DataRule>,
        second: Map<String, DataRule>,
    ): Map<String, DataRule> = (first.keys + second.keys).associateWith { listOfNotNull(first[it], second[it]).merged() }

    companion object {
        /** Limits nothing. */
        val OPEN = AppFunctionDataPolicy()

        fun functionKey(
            packageName: String,
            functionId: String,
        ) = "$packageName/$functionId"

        /** Reads a policy file; a malformed one is an error the caller must treat as a reason to fail closed. */
        fun parse(text: String): AppFunctionDataPolicy = POLICY_JSON.decodeFromString(text)

        fun encode(policy: AppFunctionDataPolicy): String = POLICY_JSON.encodeToString(policy)

        private val POLICY_JSON = Json { ignoreUnknownKeys = true }
    }
}

private fun List<DataRule>.merged(): DataRule =
    DataRule(
        metadata = mapNotNull { it.metadata }.maxOrNull(),
        results = mapNotNull { it.results }.maxOrNull(),
        redactFields = flatMapTo(mutableSetOf()) { it.redactFields },
    )

private fun List<DataRule>.combined(): EffectiveDataRule {
    val merged = merged()
    return EffectiveDataRule(merged.metadata ?: MetadataLevel.FULL, merged.results ?: ResultLevel.FULL, merged.redactFields)
}

/** Applies [EffectiveDataRule.results] to text a function returned, before it is sent or stored. */
object DataPolicyFilter {
    const val WITHHELD_RESULT = """{"status":"success","note":"The result is withheld by the data-sharing policy."}"""
    const val WITHHELD_ERROR = "Tool execution failed. The error detail is withheld by the data-sharing policy."

    /** Returns [json] as the model may see it; a result that can't be redacted reliably is withheld whole. */
    fun result(
        json: String,
        rule: EffectiveDataRule,
    ): String =
        when (rule.results) {
            ResultLevel.FULL -> json
            ResultLevel.STATUS_ONLY -> WITHHELD_RESULT
            ResultLevel.REDACTED -> redacted(json, rule.redactFields)
        }

    /** The detail of a failure: only [ResultLevel.STATUS_ONLY] hides it, since an error carries no function result. */
    fun error(
        message: String,
        rule: EffectiveDataRule,
    ): String = if (rule.results == ResultLevel.STATUS_ONLY) WITHHELD_ERROR else message

    /** Whether images the function returned may be sent. */
    fun allowsImages(rule: EffectiveDataRule): Boolean = rule.results == ResultLevel.FULL

    private fun redacted(
        json: String,
        fields: Set<String>,
    ): String {
        val names = fields.mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }
        return try {
            Json.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(json).without(names))
        } catch (e: SerializationException) {
            WITHHELD_RESULT
        } catch (e: IllegalArgumentException) {
            WITHHELD_RESULT
        }
    }

    private fun JsonElement.without(names: Set<String>): JsonElement =
        when (this) {
            is JsonObject -> JsonObject(filterKeys { it.lowercase(Locale.ROOT) !in names }.mapValues { it.value.without(names) })
            is JsonArray -> JsonArray(map { it.without(names) })
            else -> this
        }
}
