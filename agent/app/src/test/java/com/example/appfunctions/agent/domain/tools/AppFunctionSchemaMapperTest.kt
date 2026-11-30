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
import androidx.appfunctions.metadata.AppFunctionDoubleTypeMetadata
import androidx.appfunctions.metadata.AppFunctionFloatTypeMetadata
import androidx.appfunctions.metadata.AppFunctionIntTypeMetadata
import androidx.appfunctions.metadata.AppFunctionLongTypeMetadata
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionObjectTypeMetadata
import androidx.appfunctions.metadata.AppFunctionOneOfTypeMetadata
import androidx.appfunctions.metadata.AppFunctionParcelableTypeMetadata
import androidx.appfunctions.metadata.AppFunctionReferenceTypeMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import androidx.appfunctions.metadata.AppFunctionUnitTypeMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppFunctionSchemaMapperTest {
    private val mapper = AppFunctionSchemaMapper()

    private fun rejection(tool: AppFunctionMetadata): RejectedTool = (mapper.map(tool) as ToolMapping.Rejected).rejection

    private val string = AppFunctionStringTypeMetadata(isNullable = false)

    @Test
    fun primitives_mapToNeutralTypes() {
        val input =
            mapped(
                metadata(
                    "f",
                    parameters =
                        listOf(
                            parameter("s", string),
                            parameter("i", AppFunctionIntTypeMetadata(isNullable = false)),
                            parameter("l", AppFunctionLongTypeMetadata(isNullable = false)),
                            parameter("b", AppFunctionBooleanTypeMetadata(isNullable = false)),
                            parameter("d", AppFunctionDoubleTypeMetadata(isNullable = false)),
                            parameter("f", AppFunctionFloatTypeMetadata(isNullable = false)),
                        ),
                ),
            ).input

        assertTrue(input.properties.getValue("s") is ToolSchema.Str)
        assertEquals(32, (input.properties.getValue("i") as ToolSchema.Integer).bits)
        assertEquals(64, (input.properties.getValue("l") as ToolSchema.Integer).bits)
        assertTrue(input.properties.getValue("b") is ToolSchema.Bool)
        assertEquals(64, (input.properties.getValue("d") as ToolSchema.Num).bits)
        assertEquals(32, (input.properties.getValue("f") as ToolSchema.Num).bits)
        assertEquals(listOf("s", "i", "l", "b", "d", "f"), input.properties.keys.toList())
    }

    @Test
    fun requiredAndOptionalParameters_areSplit() {
        val declaration =
            ToolDeclaration(
                "f",
                mapped(
                    metadata(
                        "f",
                        parameters = listOf(parameter("a", string, required = true), parameter("b", string, required = false)),
                    ),
                ),
            )

        assertEquals(listOf("a"), declaration.requiredParameters)
        assertEquals(listOf("b"), declaration.optionalParameters)
    }

    @Test
    fun parameterDescription_winsOverTypeDescription() {
        val input =
            mapped(
                metadata(
                    "f",
                    parameters =
                        listOf(
                            parameter("a", AppFunctionStringTypeMetadata(false, description = "type"), description = "param"),
                            parameter("b", AppFunctionStringTypeMetadata(false, description = "type only")),
                        ),
                ),
            ).input

        assertEquals("param", input.properties.getValue("a").description)
        assertEquals("type only", input.properties.getValue("b").description)
    }

    @Test
    fun enums_keepDeclaredOrder() {
        val input =
            mapped(
                metadata(
                    "f",
                    parameters =
                        listOf(
                            parameter("s", AppFunctionStringTypeMetadata(false, enumValues = linkedSetOf("low", "medium", "high"))),
                            parameter("i", AppFunctionIntTypeMetadata(false, enumValues = linkedSetOf(3, 1, 2))),
                        ),
                ),
            ).input

        assertEquals(listOf("low", "medium", "high"), (input.properties.getValue("s") as ToolSchema.Str).enumValues)
        assertEquals(listOf(3, 1, 2), (input.properties.getValue("i") as ToolSchema.Integer).enumValues)
    }

    @Test
    fun nullable_isCarried() {
        val input =
            mapped(
                metadata(
                    "f",
                    parameters = listOf(parameter("a", AppFunctionStringTypeMetadata(isNullable = true), required = false)),
                ),
            ).input

        assertTrue(input.properties.getValue("a").nullable)
    }

    @Test
    fun nestedObjectsAndArrays_areMapped() {
        val contact =
            AppFunctionObjectTypeMetadata(
                properties =
                    mapOf(
                        "name" to string,
                        "phones" to AppFunctionArrayTypeMetadata(string, isNullable = false),
                    ),
                required = listOf("name"),
                qualifiedName = "com.example.Contact",
                isNullable = false,
            )
        val input =
            mapped(
                metadata(
                    "f",
                    parameters = listOf(parameter("contacts", AppFunctionArrayTypeMetadata(contact, isNullable = false))),
                ),
            ).input

        val items = (input.properties.getValue("contacts") as ToolSchema.Arr).items as ToolSchema.Obj
        assertEquals(listOf("name"), items.required)
        assertEquals(listOf("phones"), items.optional)
        assertTrue((items.properties.getValue("phones") as ToolSchema.Arr).items is ToolSchema.Str)
    }

    @Test
    fun reference_resolvesThroughComponents() {
        val address =
            AppFunctionObjectTypeMetadata(
                properties = mapOf("city" to string),
                required = listOf("city"),
                qualifiedName = "com.example.Address",
                isNullable = false,
            )
        val input =
            mapped(
                metadata(
                    "f",
                    parameters = listOf(parameter("home", AppFunctionReferenceTypeMetadata("Address", isNullable = true))),
                    components = mapOf("Address" to address),
                ),
            ).input

        val home = input.properties.getValue("home") as ToolSchema.Obj
        assertEquals(listOf("city"), home.required)
        assertTrue("A nullable reference makes the resolved object nullable", home.nullable)
    }

    @Test
    fun uri_mapsToFileReference() {
        val uriObject = AppFunctionObjectTypeMetadata(mapOf("uri" to string), listOf("uri"), "android.net.Uri", isNullable = false)
        val input =
            mapped(
                metadata(
                    "f",
                    parameters =
                        listOf(
                            parameter("attachment", AppFunctionReferenceTypeMetadata("android.net.Uri", isNullable = false)),
                            parameter("coverUri", string),
                            parameter("title", string),
                        ),
                    components = mapOf("android.net.Uri" to uriObject),
                ),
            ).input

        assertTrue((input.properties.getValue("attachment") as ToolSchema.Str).isFileReference)
        assertTrue(
            "A parameter named like a Uri is a file reference",
            (input.properties.getValue("coverUri") as ToolSchema.Str).isFileReference,
        )
        assertEquals(false, (input.properties.getValue("title") as ToolSchema.Str).isFileReference)
    }

    @Test
    fun unsupportedTypes_areRejectedWithPathAndTypeName() {
        val unsupported =
            mapOf(
                "allOf" to AppFunctionAllOfTypeMetadata(listOf(string), "com.example.All", isNullable = false),
                "oneOf" to AppFunctionOneOfTypeMetadata(listOf(string), "com.example.One", isNullable = false),
                "bytes" to AppFunctionBytesTypeMetadata(isNullable = false),
                "parcelable" to AppFunctionParcelableTypeMetadata("android.os.Bundle", isNullable = false),
                "unit" to AppFunctionUnitTypeMetadata(),
            )
        for ((name, type) in unsupported) {
            val rejected = rejection(metadata("f", parameters = listOf(parameter(name, type))))

            assertEquals(name, "params.$name", rejected.path)
            assertEquals(name, type::class.simpleName, rejected.typeName)
            assertTrue(name, rejected.reason.isNotBlank())
        }
    }

    @Test
    fun unsupportedNestedType_reportsFullPath() {
        val contact =
            AppFunctionObjectTypeMetadata(
                properties = mapOf("photo" to AppFunctionBytesTypeMetadata(isNullable = false)),
                required = emptyList(),
                qualifiedName = null,
                isNullable = false,
            )
        val rejected = rejection(metadata("f", parameters = listOf(parameter("contacts", AppFunctionArrayTypeMetadata(contact, false)))))

        assertEquals("params.contacts[].photo", rejected.path)
    }

    @Test
    fun arrayOfArrays_isRejected() {
        val nested = AppFunctionArrayTypeMetadata(AppFunctionArrayTypeMetadata(string, false), false)

        assertEquals("params.grid[]", rejection(metadata("f", parameters = listOf(parameter("grid", nested)))).path)
    }

    @Test
    fun missingReference_isRejected() {
        val rejected = rejection(metadata("f", parameters = listOf(parameter("a", AppFunctionReferenceTypeMetadata("Missing", false)))))

        assertEquals("params.a", rejected.path)
        assertTrue(rejected.reason.contains("Missing"))
    }

    @Test
    fun recursiveReference_isRejectedNotFlattened() {
        val node =
            AppFunctionObjectTypeMetadata(
                properties = mapOf("next" to AppFunctionReferenceTypeMetadata("Node", isNullable = true)),
                required = emptyList(),
                qualifiedName = null,
                isNullable = false,
            )
        val rejected =
            rejection(
                metadata(
                    "f",
                    parameters = listOf(parameter("head", AppFunctionReferenceTypeMetadata("Node", false))),
                    components = mapOf("Node" to node),
                ),
            )

        assertEquals("params.head.next", rejected.path)
        assertTrue(rejected.reason.contains("itself"))
    }

    @Test
    fun referenceToNonObject_isRejected() {
        val rejected =
            rejection(
                metadata(
                    "f",
                    parameters = listOf(parameter("a", AppFunctionReferenceTypeMetadata("Shape", false))),
                    components = mapOf("Shape" to AppFunctionOneOfTypeMetadata(listOf(string), "com.example.Shape", false)),
                ),
            )

        assertTrue(rejected.reason.contains("AppFunctionOneOfTypeMetadata"))
    }

    @Test
    fun undeclaredRequiredProperty_isWarnedAbout() {
        val type = AppFunctionObjectTypeMetadata(mapOf("a" to string), listOf("a", "ghost"), null, isNullable = false)
        val candidate = mapped(metadata("f", parameters = listOf(parameter("o", type))))

        val warning = candidate.warnings.single()
        assertEquals("params.o", warning.path)
        assertTrue(warning.message.contains("ghost"))
        assertEquals(listOf("a"), (candidate.input.properties.getValue("o") as ToolSchema.Obj).required)
    }

    @Test
    fun output_neverDecidesExposure() {
        val voidOutput = mapped(metadata("a", response = AppFunctionUnitTypeMetadata())).output
        val pendingIntentOutput =
            mapped(metadata("b", response = AppFunctionParcelableTypeMetadata("android.app.PendingIntent", false))).output
        val oneOfOutput =
            mapped(metadata("c", response = AppFunctionOneOfTypeMetadata(listOf(string), "com.example.One", false))).output

        assertNull(voidOutput?.schema)
        assertEquals("Returns no value.", voidOutput?.note)
        assertEquals("Returns an action for the user to complete.", pendingIntentOutput?.note)
        assertNull(oneOfOutput?.schema)
        assertNotNull(oneOfOutput?.note)
    }

    @Test
    fun output_isDescribedWhenMappable() {
        val output = mapped(metadata("f", response = AppFunctionIntTypeMetadata(isNullable = false))).output

        assertTrue(output?.schema is ToolSchema.Integer)
        assertNull(output?.note)
    }

    @Test
    fun kindAndSource_arePreserved() {
        val tool = metadata("f", packageName = "p")
        val candidate = mapped(tool, ToolKind.DISCOVERY)

        assertEquals(ToolRef("p", "f"), candidate.ref)
        assertEquals(ToolKind.DISCOVERY, candidate.kind)
        assertTrue(candidate.source === tool)
    }
}
