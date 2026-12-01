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

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolExposureFilterTest {
    private fun function(
        pkg: String,
        id: String,
        description: String = "",
        availability: ToolAvailability = ToolAvailability.Exposed,
        hidden: Boolean = false,
        asks: Boolean = false,
        alias: String? = null,
    ) = InspectedFunction(
        ref = ToolRef(pkg, id),
        description = description,
        availability = availability,
        isHidden = hidden,
        needsConfirmation = asks,
        alias = alias,
    )

    private val chat =
        InspectedApp(
            packageName = "com.example.chatapp",
            label = "Chat",
            isConnected = true,
            isAllowed = true,
            isAgentTools = false,
            functions =
                listOf(
                    function("com.example.chatapp", "AppFunctions#send", "Sends a message to a contact", asks = true, alias = "chat_send"),
                    function("com.example.chatapp", "AppFunctions#listThreads", "Lists the conversations"),
                    function(
                        "com.example.chatapp",
                        "AppFunctions#delete",
                        "Deletes a message",
                        hidden = true,
                        availability = ToolAvailability.Excluded(ExclusionReason.HIDDEN),
                    ),
                ),
        )
    private val notes =
        InspectedApp(
            packageName = "com.example.notes",
            label = "โน้ต Notes",
            isConnected = true,
            isAllowed = false,
            isAgentTools = false,
            functions =
                listOf(
                    function("com.example.notes", "create", "สร้างบันทึกใหม่"),
                    function("com.example.notes", "broken", "x", availability = ToolAvailability.Rejected("bad schema")),
                    function("com.example.notes", "big", "y", availability = ToolAvailability.Excluded(ExclusionReason.BUDGET)),
                ),
        )
    private val apps = listOf(chat, notes)

    private fun List<InspectedApp>.ids() = flatMap { app -> app.functions.map { it.ref.functionId } }

    @Test
    fun noQueryAndNoFilter_returnsEverythingUnchanged() {
        assertEquals(apps, apps.filterBy("  ", FunctionFilter.ALL))
    }

    @Test
    fun aQueryMatchesTheFunctionIdAliasAndDescription_ignoringCase() {
        assertEquals(listOf("AppFunctions#send"), apps.filterBy("SEND", FunctionFilter.ALL).ids().filter { it.endsWith("send") })
        assertEquals(listOf("AppFunctions#send"), apps.filterBy("chat_send", FunctionFilter.ALL).ids())
        assertEquals(listOf("AppFunctions#listThreads"), apps.filterBy("conversations", FunctionFilter.ALL).ids())
    }

    @Test
    fun anAppThatMatchesByItself_keepsAllItsFunctions() {
        assertEquals(
            chat.functions.map {
                it.ref.functionId
            },
            apps.filterBy("com.example.chatapp", FunctionFilter.ALL).single().functions.map { it.ref.functionId },
        )
    }

    @Test
    fun everyWordOfTheQueryHasToMatch() {
        assertEquals(listOf("AppFunctions#send"), apps.filterBy("message contact", FunctionFilter.ALL).ids())
        assertEquals(emptyList<String>(), apps.filterBy("message nothing", FunctionFilter.ALL).ids())
    }

    @Test
    fun thaiTextIsFoundAsWritten() {
        assertEquals(listOf("create"), apps.filterBy("บันทึก", FunctionFilter.ALL).ids())
        assertEquals(listOf("create", "broken", "big"), apps.filterBy("โน้ต", FunctionFilter.ALL).ids())
    }

    @Test
    fun appsWithoutAMatchingFunctionAreLeftOut() {
        assertEquals(listOf("com.example.notes"), apps.filterBy("สร้าง", FunctionFilter.ALL).map { it.packageName })
    }

    @Test
    fun theFiltersSeparateOfferedBlockedUnavailableAndAsked() {
        assertEquals(listOf("AppFunctions#send", "AppFunctions#listThreads", "create"), apps.filterBy("", FunctionFilter.OFFERED).ids())
        assertEquals(listOf("AppFunctions#delete"), apps.filterBy("", FunctionFilter.BLOCKED).ids())
        assertEquals(listOf("broken", "big"), apps.filterBy("", FunctionFilter.UNAVAILABLE).ids())
        assertEquals(listOf("AppFunctions#send"), apps.filterBy("", FunctionFilter.ASKS).ids())
    }

    @Test
    fun aQueryAndAFilterApplyTogether() {
        assertEquals(listOf("create"), apps.filterBy("note", FunctionFilter.OFFERED).ids())
        assertEquals(emptyList<String>(), apps.filterBy("note", FunctionFilter.ASKS).ids())
    }
}
