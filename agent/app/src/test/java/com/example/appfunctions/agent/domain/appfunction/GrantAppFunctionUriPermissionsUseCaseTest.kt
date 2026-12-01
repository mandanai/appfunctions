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
package com.example.appfunctions.agent.domain.appfunction

import android.content.Context
import android.content.Intent
import androidx.appfunctions.AppFunctionData
import androidx.appfunctions.AppFunctionName
import androidx.appfunctions.metadata.AppFunctionArrayTypeMetadata
import androidx.appfunctions.metadata.AppFunctionComponentsMetadata
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionObjectTypeMetadata
import androidx.appfunctions.metadata.AppFunctionPackageMetadata
import androidx.appfunctions.metadata.AppFunctionParameterMetadata
import androidx.appfunctions.metadata.AppFunctionResponseMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GrantAppFunctionUriPermissionsUseCaseTest {
    private val context =
        mockk<Context>(relaxed = true) {
            every { packageName } returns "com.example.appfunctions.agent"
        }
    private val useCase = GrantAppFunctionUriPermissionsUseCase(context)

    @Test
    fun `invoke grants recursive read URI permissions for content URIs in AppFunctionData`() {
        val uriObjectType =
            AppFunctionObjectTypeMetadata(
                properties = mapOf("uri" to AppFunctionStringTypeMetadata(false)),
                required = listOf("uri"),
                qualifiedName = "android.net.Uri",
                isNullable = false,
            )
        val payloadObjectType =
            AppFunctionObjectTypeMetadata(
                properties =
                    mapOf(
                        "nestedUris" to
                            AppFunctionArrayTypeMetadata(
                                itemType = AppFunctionStringTypeMetadata(false),
                                isNullable = false,
                            ),
                    ),
                required = listOf("nestedUris"),
                qualifiedName = null,
                isNullable = false,
            )
        val parametersMeta =
            listOf(
                AppFunctionParameterMetadata(
                    name = "directUri",
                    isRequired = true,
                    dataType = AppFunctionStringTypeMetadata(false),
                ),
                AppFunctionParameterMetadata(
                    name = "uriObj",
                    isRequired = true,
                    dataType = uriObjectType,
                ),
                AppFunctionParameterMetadata(
                    name = "payload",
                    isRequired = true,
                    dataType = payloadObjectType,
                ),
                AppFunctionParameterMetadata(
                    name = "plainText",
                    isRequired = true,
                    dataType = AppFunctionStringTypeMetadata(false),
                ),
            )
        val components = AppFunctionComponentsMetadata()
        val function =
            AppFunctionMetadata(
                name = AppFunctionName("com.example.notes", "attachMedia"),
                schema = null,
                parameters = parametersMeta,
                response =
                    AppFunctionResponseMetadata(
                        valueType = AppFunctionStringTypeMetadata(false),
                        description = "",
                    ),
                description = "Attach media",
                deprecation = null,
                packageMetadata =
                    AppFunctionPackageMetadata(
                        packageName = "com.example.notes",
                        components = components,
                    ),
            )

        val directUri = "content://com.example.appfunctions.agent.fileprovider/images/direct.png"
        val objectUri = "content://com.example.appfunctions.agent.fileprovider/file_references/object.png"
        val nestedUri = "content://com.example.appfunctions.agent.fileprovider/images/nested.jpg"

        val uriObjData =
            AppFunctionData.Builder(uriObjectType, components)
                .setString("uri", objectUri)
                .build()
        val payloadData =
            AppFunctionData.Builder(payloadObjectType, components)
                .setStringList("nestedUris", listOf(nestedUri, "https://example.com/ignore"))
                .build()
        val inputData =
            AppFunctionData.Builder(parametersMeta, components)
                .setString("directUri", directUri)
                .setAppFunctionData("uriObj", uriObjData)
                .setAppFunctionData("payload", payloadData)
                .setString("plainText", "hello world")
                .build()

        useCase(function, inputData)

        for (expectedUri in listOf(directUri, objectUri, nestedUri)) {
            verify(exactly = 1) {
                context.grantUriPermission(
                    eq("com.example.notes"),
                    match { it.toString() == expectedUri },
                    eq(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                )
            }
        }
    }

    @Test
    fun `invoke refuses private app files foreign authorities and traversal`() {
        val function = singleUriFunction()
        val refused =
            listOf(
                "content://com.example.appfunctions.agent.fileprovider/files/datastore/credentials.preferences_pb",
                "content://com.example.appfunctions.agent.fileprovider/cache/old.png",
                "content://com.example.appfunctions.agent.fileprovider/images/../../files/datastore/settings.preferences_pb",
                "content://com.example.appfunctions.agent.fileprovider/images/%2e%2e/%2e%2e/databases/app_database",
                "content://com.example.appfunctions.agent.fileprovider/images",
                "content://com.other.app.fileprovider/images/a.png",
                "content://media/external/images/media/1",
            )

        for (uri in refused) {
            useCase(function, singleUriData(function, uri))
        }

        verify(exactly = 0) { context.grantUriPermission(any<String>(), any(), any()) }
    }

    @Test
    fun `invoke still grants a generated image after a refused URI in the same call`() {
        val function = singleUriFunction()
        val refused = "content://com.example.appfunctions.agent.fileprovider/files/datastore/settings.preferences_pb"
        val allowed = "content://com.example.appfunctions.agent.fileprovider/images/generated_1.png"

        useCase(function, singleUriData(function, refused))
        useCase(function, singleUriData(function, allowed))

        verify(exactly = 1) {
            context.grantUriPermission(
                eq("com.example.notes"),
                match { it.toString() == allowed },
                eq(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }
        verify(exactly = 1) { context.grantUriPermission(any<String>(), any(), any()) }
    }

    private fun singleUriFunction(): AppFunctionMetadata {
        val components = AppFunctionComponentsMetadata()
        return AppFunctionMetadata(
            name = AppFunctionName("com.example.notes", "attachMedia"),
            schema = null,
            parameters =
                listOf(
                    AppFunctionParameterMetadata(
                        name = "uri",
                        isRequired = true,
                        dataType = AppFunctionStringTypeMetadata(false),
                    ),
                ),
            response =
                AppFunctionResponseMetadata(
                    valueType = AppFunctionStringTypeMetadata(false),
                    description = "",
                ),
            description = "Attach media",
            deprecation = null,
            packageMetadata =
                AppFunctionPackageMetadata(
                    packageName = "com.example.notes",
                    components = components,
                ),
        )
    }

    private fun singleUriData(
        function: AppFunctionMetadata,
        uri: String,
    ): AppFunctionData =
        AppFunctionData.Builder(function.parameters, function.components)
            .setString("uri", uri)
            .build()
}
