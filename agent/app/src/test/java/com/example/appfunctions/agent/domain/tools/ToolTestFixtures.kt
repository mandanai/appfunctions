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

import androidx.appfunctions.metadata.AppFunctionComponentsMetadata
import androidx.appfunctions.metadata.AppFunctionDataTypeMetadata
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionParameterMetadata
import androidx.appfunctions.metadata.AppFunctionResponseMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata

internal fun parameter(
    name: String,
    type: AppFunctionDataTypeMetadata,
    required: Boolean = true,
    description: String = "",
) = AppFunctionParameterMetadata(name = name, isRequired = required, dataType = type, description = description)

internal fun metadata(
    id: String,
    packageName: String = "com.example.app",
    parameters: List<AppFunctionParameterMetadata> = emptyList(),
    response: AppFunctionDataTypeMetadata = AppFunctionStringTypeMetadata(isNullable = false),
    components: Map<String, AppFunctionDataTypeMetadata> = emptyMap(),
    description: String = "",
) = AppFunctionMetadata(
    id = id,
    packageName = packageName,
    isEnabled = true,
    schema = null,
    parameters = parameters,
    response = AppFunctionResponseMetadata(valueType = response, description = ""),
    components = AppFunctionComponentsMetadata(components),
    description = description,
    deprecation = null,
)

internal fun mapped(
    tool: AppFunctionMetadata,
    kind: ToolKind = ToolKind.APP_FUNCTION,
): ToolCandidate =
    when (val mapping = AppFunctionSchemaMapper().map(tool, kind)) {
        is ToolMapping.Mapped -> mapping.candidate
        is ToolMapping.Rejected -> error("Expected ${tool.id} to map but it was rejected: ${mapping.rejection}")
    }

internal fun candidate(
    id: String,
    packageName: String = "com.example.app",
    kind: ToolKind = ToolKind.APP_FUNCTION,
): ToolCandidate = mapped(metadata(id, packageName), kind)

internal fun buildToolSetUseCase() = BuildToolSetUseCase(AppFunctionSchemaMapper())

internal fun toolSetOf(
    tools: List<AppFunctionMetadata>,
    policy: ToolNamingPolicy = ToolNamingPolicy.GEMINI,
): ToolSet = buildToolSetUseCase().build(tools, policy)

internal fun aliasOf(
    tool: AppFunctionMetadata,
    policy: ToolNamingPolicy = ToolNamingPolicy.GEMINI,
): String = toolSetOf(listOf(tool), policy).registry.aliasFor(tool.toToolRef()) ?: error("${tool.id} was not declared")

internal val ToolSet.sources: List<AppFunctionMetadata> get() = registry.declarations.map { it.source }
