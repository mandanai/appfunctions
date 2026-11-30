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

import androidx.appfunctions.metadata.AppFunctionAllOfTypeMetadata
import androidx.appfunctions.metadata.AppFunctionArrayTypeMetadata
import androidx.appfunctions.metadata.AppFunctionBooleanTypeMetadata
import androidx.appfunctions.metadata.AppFunctionBytesTypeMetadata
import androidx.appfunctions.metadata.AppFunctionDataTypeMetadata
import androidx.appfunctions.metadata.AppFunctionDoubleTypeMetadata
import androidx.appfunctions.metadata.AppFunctionFloatTypeMetadata
import androidx.appfunctions.metadata.AppFunctionIntTypeMetadata
import androidx.appfunctions.metadata.AppFunctionLongTypeMetadata
import androidx.appfunctions.metadata.AppFunctionObjectTypeMetadata
import androidx.appfunctions.metadata.AppFunctionOneOfTypeMetadata
import androidx.appfunctions.metadata.AppFunctionParcelableTypeMetadata
import androidx.appfunctions.metadata.AppFunctionReferenceTypeMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import androidx.appfunctions.metadata.AppFunctionUnitTypeMetadata
import com.example.appfunctions.agent.domain.appfunction.ConvertInputToAppFunctionDataUseCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The mapper must expose exactly the types the input converter can populate, no more and no fewer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExecutableTypeParityTest {
    private val mapper = AppFunctionSchemaMapper()
    private val converter = ConvertInputToAppFunctionDataUseCase()
    private val string = AppFunctionStringTypeMetadata(isNullable = false)
    private val person =
        AppFunctionObjectTypeMetadata(mapOf("name" to string), listOf("name"), "com.example.Person", isNullable = false)

    private class Case(
        val type: AppFunctionDataTypeMetadata,
        val value: Any,
        val components: Map<String, AppFunctionDataTypeMetadata> = emptyMap(),
    )

    private val accepted =
        listOf(
            Case(string, "x"),
            Case(AppFunctionIntTypeMetadata(false), 7),
            Case(AppFunctionLongTypeMetadata(false), 8L),
            Case(AppFunctionBooleanTypeMetadata(false), true),
            Case(AppFunctionDoubleTypeMetadata(false), 1.5),
            Case(AppFunctionFloatTypeMetadata(false), 2.5f),
            Case(AppFunctionArrayTypeMetadata(string, false), listOf("a")),
            Case(AppFunctionArrayTypeMetadata(person, false), listOf(mapOf("name" to "n"))),
            Case(person, mapOf("name" to "n")),
            Case(AppFunctionReferenceTypeMetadata("Person", false), mapOf("name" to "n"), mapOf("Person" to person)),
            Case(
                AppFunctionArrayTypeMetadata(AppFunctionReferenceTypeMetadata("Person", false), false),
                listOf(mapOf("name" to "n")),
                mapOf("Person" to person),
            ),
        )

    private val rejected =
        listOf(
            Case(AppFunctionAllOfTypeMetadata(listOf(string), "com.example.All", false), mapOf("a" to "b")),
            Case(AppFunctionOneOfTypeMetadata(listOf(string), "com.example.One", false), mapOf("a" to "b")),
            Case(AppFunctionBytesTypeMetadata(false), "bytes"),
            Case(AppFunctionParcelableTypeMetadata("android.os.Bundle", false), "bundle"),
            Case(AppFunctionUnitTypeMetadata(), "unit"),
            Case(AppFunctionArrayTypeMetadata(AppFunctionArrayTypeMetadata(string, false), false), listOf(listOf("a"))),
            Case(AppFunctionReferenceTypeMetadata("Missing", false), mapOf("name" to "n")),
            Case(
                AppFunctionReferenceTypeMetadata("Shape", false),
                mapOf("a" to "b"),
                mapOf("Shape" to AppFunctionOneOfTypeMetadata(listOf(string), "com.example.Shape", false)),
            ),
        )

    private fun tool(case: Case) = metadata("f", parameters = listOf(parameter("p", case.type)), components = case.components)

    private fun executorPopulates(case: Case): Boolean {
        val tool = tool(case)
        val result = converter(tool.parameters, tool.components, mapOf("p" to case.value))
        return result.isSuccess && result.getOrThrow().containsKey("p")
    }

    @Test
    fun acceptedTypes_areMappedAndPopulatedByTheExecutor() {
        for (case in accepted) {
            val name = case.type::class.simpleName
            assertTrue("$name should map", mapper.map(tool(case)) is ToolMapping.Mapped)
            assertTrue("$name should be populated by the executor", executorPopulates(case))
        }
    }

    @Test
    fun rejectedTypes_areNotMappedAndNotPopulatedByTheExecutor() {
        for (case in rejected) {
            val name = case.type::class.simpleName
            assertTrue("$name should be rejected", mapper.map(tool(case)) is ToolMapping.Rejected)
            assertTrue("$name should not be populated by the executor", !executorPopulates(case))
        }
    }

    @Test
    fun everyAcceptedTypeClass_isCovered() {
        assertEquals(AppFunctionSchemaMapper.INPUT_TYPE_CLASSES, accepted.map { it.type::class }.toSet())
    }
}
