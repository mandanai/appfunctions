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

import androidx.appfunctions.AppFunctionName
import androidx.appfunctions.metadata.AppFunctionComponentsMetadata
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionPackageMetadata
import androidx.appfunctions.metadata.AppFunctionParameterMetadata
import androidx.appfunctions.metadata.AppFunctionResponseMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import com.example.appfunctions.agent.domain.tools.BuildToolSetUseCase
import com.example.appfunctions.agent.domain.tools.ToolNamingPolicy
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.domain.tools.ToolSet
import javax.inject.Inject

/**
 * The one tool a connection test declares to see whether a model calls tools. It belongs to no app
 * and nothing can execute it: the test only reads which tool a reply names and with what arguments.
 */
class SyntheticTestTool
    @Inject
    constructor(
        private val buildToolSet: BuildToolSetUseCase,
    ) {
        /** A tool set holding only the test tool, named the way the provider's [policy] requires. */
        fun toolSet(policy: ToolNamingPolicy): ToolSet = buildToolSet.build(listOf(metadata), policy)

        companion object {
            /** Not an installed package, so a call to it can never resolve to a real function. */
            const val PACKAGE = "com.example.appfunctions.agent.connectiontest"
            const val FUNCTION_ID = "echo"
            const val PARAM_VALUE = "value"
            const val EXPECTED_ARGUMENT = "ping"
            val REF = ToolRef(PACKAGE, FUNCTION_ID)

            private val metadata =
                AppFunctionMetadata(
                    name = AppFunctionName(PACKAGE, FUNCTION_ID),
                    schema = null,
                    parameters =
                        listOf(
                            AppFunctionParameterMetadata(
                                name = PARAM_VALUE,
                                isRequired = true,
                                dataType = AppFunctionStringTypeMetadata(isNullable = false),
                                description = "The text to echo back.",
                            ),
                        ),
                    response =
                        AppFunctionResponseMetadata(
                            valueType = AppFunctionStringTypeMetadata(isNullable = false),
                            description = "The same text.",
                        ),
                    description = "Echoes a short text. Only used to check that tool calling works; it does nothing else.",
                    deprecation = null,
                    packageMetadata = AppFunctionPackageMetadata(PACKAGE, AppFunctionComponentsMetadata()),
                )
        }
    }
