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
package com.example.appfunctions.agent.llm.gemini.live

import com.example.appfunctions.agent.domain.tools.ToolDeclaration
import com.example.appfunctions.agent.domain.tools.candidate
import com.example.appfunctions.agent.llm.gemini.GeminiToolRenderer
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class GeminiLiveToolRendererTest {
    private lateinit var geminiToolRenderer: GeminiToolRenderer
    private lateinit var renderer: GeminiLiveToolRenderer
    private lateinit var declaration: ToolDeclaration

    @Before
    fun setUp() {
        geminiToolRenderer = mockk()
        renderer = GeminiLiveToolRenderer(geminiToolRenderer)
        declaration = ToolDeclaration("com_example_fn", candidate("fn"))
    }

    @Test
    fun convert_stringEnum_replacesEnumsKeyWithEnum() {
        every { geminiToolRenderer.render(declaration, any()) } returns
            Json.parseToJsonElement(
                """
                {
                    "name": "com_example_fn",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "mode": {
                                "type": "string",
                                "enums": ["A", "B"]
                            }
                        }
                    }
                }
                """.trimIndent(),
            ).jsonObject

        val expected =
            Json.parseToJsonElement(
                """
                {
                    "name": "com_example_fn",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "mode": {
                                "type": "string",
                                "enum": ["A", "B"]
                            }
                        }
                    }
                }
                """.trimIndent(),
            ).jsonObject

        assertEquals(expected, renderer.render(declaration))
    }

    @Test
    fun convert_nonStringEnum_omitsEnumsKey() {
        every { geminiToolRenderer.render(declaration, any()) } returns
            Json.parseToJsonElement(
                """
                {
                    "name": "com_example_fn",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "priority": {
                                "type": "integer",
                                "enums": [1, 2, 3]
                            }
                        }
                    }
                }
                """.trimIndent(),
            ).jsonObject

        val expected =
            Json.parseToJsonElement(
                """
                {
                    "name": "com_example_fn",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "priority": {
                                "type": "integer"
                            }
                        }
                    }
                }
                """.trimIndent(),
            ).jsonObject

        assertEquals(expected, renderer.render(declaration))
    }

    @Test
    fun convert_fileReferenceFormat_stripsFileReferenceRecursivelyAndKeepsOtherFormats() {
        every { geminiToolRenderer.render(declaration, any()) } returns
            Json.parseToJsonElement(
                """
                {
                    "name": "com_example_fn",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "wallpaperUri": {
                                "type": "string",
                                "format": "file_reference"
                            },
                            "nested": {
                                "type": "object",
                                "properties": {
                                    "attachmentUri": {
                                        "type": "string",
                                        "format": "file_reference"
                                    },
                                    "createdAt": {
                                        "type": "string",
                                        "format": "date-time"
                                    }
                                }
                            }
                        }
                    }
                }
                """.trimIndent(),
            ).jsonObject

        val expected =
            Json.parseToJsonElement(
                """
                {
                    "name": "com_example_fn",
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "wallpaperUri": {
                                "type": "string"
                            },
                            "nested": {
                                "type": "object",
                                "properties": {
                                    "attachmentUri": {
                                        "type": "string"
                                    },
                                    "createdAt": {
                                        "type": "string",
                                        "format": "date-time"
                                    }
                                }
                            }
                        }
                    }
                }
                """.trimIndent(),
            ).jsonObject

        assertEquals(expected, renderer.render(declaration))
    }
}
