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
package com.example.appfunctions.agent.domain.tools

import java.security.MessageDigest

/**
 * Derives the wire name of a function from its identity alone, so a name never depends on which
 * other tools are declared.
 *
 * App function IDs have the form `<service>#<function>`. All functions of a service share one
 * prefix, made of the trailing parts of the service name that leave [RESERVED_FUNCTION_NAME_LENGTH]
 * characters for the function name (or its class name, if that is longer). A name too long to fit
 * is cut and followed by a hash of the reference.
 */
object ToolAliasGenerator {
    const val DEFAULT_HASH_LENGTH = 8
    private const val SEPARATOR = "_"
    private const val FUNCTION_ID_SEPARATOR = '#'
    private const val RESERVED_FUNCTION_NAME_LENGTH = 31
    private const val EMPTY_ID_NAME = "tool"
    private val INVALID_CHARS = Regex("[^a-zA-Z0-9_]")

    /** The readable alias, or the cut-and-hashed one when it doesn't fit the policy. */
    fun baseAlias(
        ref: ToolRef,
        policy: ToolNamingPolicy,
    ): String = readableAlias(ref, policy).startingWithLetterOrUnderscore().take(policy.maxLength)

    private fun String.startingWithLetterOrUnderscore(): String =
        if (first() == '_' || first() in 'a'..'z' || first() in 'A'..'Z') this else SEPARATOR + this

    private fun readableAlias(
        ref: ToolRef,
        policy: ToolNamingPolicy,
    ): String {
        val maxLength = policy.maxLength
        val id = ref.functionId
        val serviceName = id.substringBeforeLast(FUNCTION_ID_SEPARATOR, missingDelimiterValue = "")
        if (serviceName.isEmpty()) {
            val baseName = id.toValidName()
            return keepTrailingParts(baseName, maxLength).ifEmpty { baseName.takeLast(maxLength) }.ifEmpty { EMPTY_ID_NAME }
        }
        val validServiceName = serviceName.toValidName()
        val prefix =
            keepTrailingParts(validServiceName, maxLength - SEPARATOR.length - RESERVED_FUNCTION_NAME_LENGTH)
                .ifEmpty {
                    validServiceName.substringAfterLast(SEPARATOR).take(lengthBeforeHash(maxLength, DEFAULT_HASH_LENGTH))
                }
        val name = prefix + SEPARATOR + id.substringAfterLast(FUNCTION_ID_SEPARATOR).toValidName()
        return if (name.length <= maxLength) name else hashed(name, ref, policy, DEFAULT_HASH_LENGTH)
    }

    /** [name] cut to leave room for the first [hashLength] hex characters of a SHA-256 of [ref]. */
    fun hashed(
        name: String,
        ref: ToolRef,
        policy: ToolNamingPolicy,
        hashLength: Int,
    ): String = name.take(lengthBeforeHash(policy.maxLength, hashLength)) + SEPARATOR + hash(ref, hashLength)

    fun hash(
        ref: ToolRef,
        length: Int,
    ): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(ref.key.toByteArray(Charsets.UTF_8))
            .joinToString(separator = "") { "%02x".format(it) }
            .take(length)

    private fun lengthBeforeHash(
        maxLength: Int,
        hashLength: Int,
    ): Int = maxLength - SEPARATOR.length - hashLength

    private fun String.toValidName(): String = replace(INVALID_CHARS, SEPARATOR)

    private fun keepTrailingParts(
        name: String,
        maxLength: Int,
    ): String {
        var result = ""
        for (part in name.split(SEPARATOR).asReversed()) {
            val separator = if (result.isEmpty()) "" else SEPARATOR
            if (result.length + separator.length + part.length > maxLength) break
            result = part + separator + result
        }
        return result
    }
}
