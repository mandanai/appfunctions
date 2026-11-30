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

import androidx.appfunctions.metadata.AppFunctionArrayTypeMetadata
import androidx.appfunctions.metadata.AppFunctionBooleanTypeMetadata
import androidx.appfunctions.metadata.AppFunctionComponentsMetadata
import androidx.appfunctions.metadata.AppFunctionDataTypeMetadata
import androidx.appfunctions.metadata.AppFunctionDoubleTypeMetadata
import androidx.appfunctions.metadata.AppFunctionFloatTypeMetadata
import androidx.appfunctions.metadata.AppFunctionIntTypeMetadata
import androidx.appfunctions.metadata.AppFunctionLongTypeMetadata
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionObjectTypeMetadata
import androidx.appfunctions.metadata.AppFunctionParcelableTypeMetadata
import androidx.appfunctions.metadata.AppFunctionReferenceTypeMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import androidx.appfunctions.metadata.AppFunctionUnitTypeMetadata
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.reflect.KClass

sealed interface ToolMapping {
    data class Mapped(val candidate: ToolCandidate) : ToolMapping

    data class Rejected(val rejection: RejectedTool) : ToolMapping
}

/**
 * Maps AppFunctions metadata to a [ToolCandidate].
 *
 * Only input types that `ConvertInputToAppFunctionDataUseCase` can populate are accepted
 * ([INPUT_TYPE_CLASSES]); anything else rejects the whole function with the path of the offending
 * type, because exposing it would let the model send a value that is silently dropped at execution.
 */
@Singleton
class AppFunctionSchemaMapper
    @Inject
    constructor() {
        fun map(
            tool: AppFunctionMetadata,
            kind: ToolKind = ToolKind.APP_FUNCTION,
        ): ToolMapping {
            val ref = tool.toToolRef()
            val warnings = mutableListOf<ToolWarning>()
            val walk = Walk(tool.components, warnings)
            return try {
                val properties = LinkedHashMap<String, ToolSchema>()
                for (parameter in tool.parameters) {
                    val schema =
                        walk.map(
                            type = parameter.dataType,
                            path = "$ROOT_PATH.${parameter.name}",
                            visiting = emptySet(),
                            propertyName = parameter.name,
                        )
                    properties[parameter.name] = schema.withDescription(parameter.description.ifBlank { schema.description })
                }
                ToolMapping.Mapped(
                    ToolCandidate(
                        ref = ref,
                        kind = kind,
                        description = tool.description,
                        input = ToolSchema.Obj(properties, tool.parameters.filter { it.isRequired }.map { it.name }),
                        output = mapOutput(tool),
                        warnings = warnings.toList(),
                        source = tool,
                    ),
                )
            } catch (e: SchemaRejectedException) {
                ToolMapping.Rejected(RejectedTool(ref, e.path, e.typeName, e.reason))
            }
        }

        /** Never throws: a return type that can't be described is reported in [ToolOutputInfo.note]. */
        private fun mapOutput(tool: AppFunctionMetadata): ToolOutputInfo {
            val response = tool.response
            val type = response.valueType
            val fixedNote =
                when {
                    type is AppFunctionUnitTypeMetadata -> "Returns no value."
                    type is AppFunctionParcelableTypeMetadata && type.qualifiedName == PENDING_INTENT ->
                        "Returns an action for the user to complete."
                    type is AppFunctionParcelableTypeMetadata -> "Returns a platform object (${type.qualifiedName})."
                    else -> null
                }
            if (fixedNote != null) return ToolOutputInfo(response.description, schema = null, note = fixedNote)
            return try {
                val schema = Walk(tool.components, mutableListOf()).map(type, "response", emptySet(), propertyName = null)
                ToolOutputInfo(response.description, schema)
            } catch (e: SchemaRejectedException) {
                ToolOutputInfo(response.description, schema = null, note = "${e.reason} (at ${e.path})")
            }
        }

        private class Walk(
            private val components: AppFunctionComponentsMetadata,
            private val warnings: MutableList<ToolWarning>,
        ) {
            fun map(
                type: AppFunctionDataTypeMetadata,
                path: String,
                visiting: Set<String>,
                propertyName: String?,
            ): ToolSchema {
                if (type::class !in INPUT_TYPE_CLASSES) {
                    throw SchemaRejectedException(path, type::class.simpleName, rejectionReason(type))
                }
                return when (type) {
                    is AppFunctionStringTypeMetadata ->
                        ToolSchema.Str(
                            enumValues = type.enumValues?.toList(),
                            pattern = type.regexPattern,
                            format = type.format,
                            isFileReference = isFileReferenceName(propertyName),
                            description = type.description,
                            nullable = type.isNullable,
                        )
                    is AppFunctionIntTypeMetadata ->
                        ToolSchema.Integer(
                            bits = INT_BITS,
                            enumValues = type.enumValues?.toList(),
                            description = type.description,
                            nullable = type.isNullable,
                        )
                    is AppFunctionLongTypeMetadata ->
                        ToolSchema.Integer(bits = LONG_BITS, description = type.description, nullable = type.isNullable)
                    is AppFunctionBooleanTypeMetadata ->
                        ToolSchema.Bool(description = type.description, nullable = type.isNullable)
                    is AppFunctionDoubleTypeMetadata ->
                        ToolSchema.Num(bits = DOUBLE_BITS, description = type.description, nullable = type.isNullable)
                    is AppFunctionFloatTypeMetadata ->
                        ToolSchema.Num(bits = FLOAT_BITS, description = type.description, nullable = type.isNullable)
                    is AppFunctionArrayTypeMetadata -> {
                        if (type.itemType is AppFunctionArrayTypeMetadata) {
                            throw SchemaRejectedException(
                                "$path[]",
                                AppFunctionArrayTypeMetadata::class.simpleName,
                                "Arrays of arrays can't be converted to function input",
                            )
                        }
                        ToolSchema.Arr(
                            items = map(type.itemType, "$path[]", visiting, propertyName),
                            description = type.description,
                            nullable = type.isNullable,
                        )
                    }
                    is AppFunctionObjectTypeMetadata -> mapObject(type, path, visiting)
                    is AppFunctionReferenceTypeMetadata -> mapReference(type, path, visiting, propertyName)
                    else -> throw SchemaRejectedException(path, type::class.simpleName, rejectionReason(type))
                }
            }

            private fun mapObject(
                type: AppFunctionObjectTypeMetadata,
                path: String,
                visiting: Set<String>,
            ): ToolSchema {
                if (type.qualifiedName == URI) {
                    return ToolSchema.Str(isFileReference = true, description = type.description, nullable = type.isNullable)
                }
                val properties = LinkedHashMap<String, ToolSchema>()
                for ((name, propertyType) in type.properties) {
                    properties[name] = map(propertyType, "$path.$name", visiting, name)
                }
                val undeclared = type.required.filter { it !in properties }
                undeclared.forEach { warnings += ToolWarning(path, "Required property '$it' is not declared and was ignored") }
                return ToolSchema.Obj(
                    properties = properties,
                    required = type.required.filter { it in properties },
                    description = type.description,
                    nullable = type.isNullable,
                )
            }

            private fun mapReference(
                type: AppFunctionReferenceTypeMetadata,
                path: String,
                visiting: Set<String>,
                propertyName: String?,
            ): ToolSchema {
                val key = type.referenceDataType
                val typeName = AppFunctionReferenceTypeMetadata::class.simpleName
                if (key in visiting) {
                    throw SchemaRejectedException(path, typeName, "Reference '$key' refers back to itself")
                }
                val target =
                    components.dataTypes[key]
                        ?: throw SchemaRejectedException(path, typeName, "Reference '$key' is not declared in the function's components")
                if (target !is AppFunctionObjectTypeMetadata) {
                    throw SchemaRejectedException(
                        path,
                        typeName,
                        "Reference '$key' resolves to ${target::class.simpleName}, which can't be converted to function input",
                    )
                }
                val resolved = map(target, path, visiting + key, propertyName)
                return resolved
                    .withNullable(type.isNullable || resolved.nullable)
                    .withDescription(type.description.ifBlank { resolved.description })
            }

            private fun rejectionReason(type: AppFunctionDataTypeMetadata): String =
                "${type::class.simpleName} can't be converted to function input"
        }

        private class SchemaRejectedException(
            val path: String,
            val typeName: String?,
            val reason: String,
        ) : Exception(reason)

        companion object {
            const val ROOT_PATH = "params"
            private const val URI = "android.net.Uri"
            private const val PENDING_INTENT = "android.app.PendingIntent"
            private const val INT_BITS = 32
            private const val LONG_BITS = 64
            private const val FLOAT_BITS = 32
            private const val DOUBLE_BITS = 64

            /** The metadata types the input converter can populate; the parity test keeps both in step. */
            val INPUT_TYPE_CLASSES: Set<KClass<out AppFunctionDataTypeMetadata>> =
                setOf(
                    AppFunctionStringTypeMetadata::class,
                    AppFunctionIntTypeMetadata::class,
                    AppFunctionLongTypeMetadata::class,
                    AppFunctionBooleanTypeMetadata::class,
                    AppFunctionDoubleTypeMetadata::class,
                    AppFunctionFloatTypeMetadata::class,
                    AppFunctionArrayTypeMetadata::class,
                    AppFunctionObjectTypeMetadata::class,
                    AppFunctionReferenceTypeMetadata::class,
                )

            private val KNOWN_FILE_REFERENCE_NAMES =
                setOf("wallpaperUri", "imageUri", "attachmentUri", "ringtoneUri", "profilePictureUri", "audioUri")

            private fun isFileReferenceName(name: String?): Boolean =
                name != null &&
                    (
                        name in KNOWN_FILE_REFERENCE_NAMES ||
                            name.endsWith("Uri", ignoreCase = true) ||
                            name.endsWith("Uris", ignoreCase = true)
                    )
        }
    }
