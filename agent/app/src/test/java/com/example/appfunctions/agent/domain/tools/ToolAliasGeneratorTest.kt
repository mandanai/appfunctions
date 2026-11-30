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
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionResponseMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolAliasGeneratorTest {
    @Test
    fun getToolName_shortName_returnsCombinedName() {
        val tool =
            AppFunctionMetadata(
                id = "com.example.my_function",
                packageName = "com.example",
                isEnabled = true,
                schema = null,
                parameters = emptyList(),
                response =
                    AppFunctionResponseMetadata(
                        valueType = AppFunctionStringTypeMetadata(isNullable = false),
                        description = "",
                    ),
                components = AppFunctionComponentsMetadata(emptyMap()),
                description = "",
                deprecation = null,
            )

        val name = aliasOf(tool)
        assertEquals("com_example_my_function", name)
    }

    @Test
    fun getToolName_longName_returnsTruncatedName() {
        val longPackageName =
            "com.example.verylongpackagename.that.exceeds.onehundredtwentyeight.chars.which.is.the.maximum.length.of.gemini.function.names"
        val tool =
            AppFunctionMetadata(
                id = "$longPackageName.my_function",
                packageName = longPackageName,
                isEnabled = true,
                schema = null,
                parameters = emptyList(),
                response =
                    AppFunctionResponseMetadata(
                        valueType = AppFunctionStringTypeMetadata(isNullable = false),
                        description = "",
                    ),
                components = AppFunctionComponentsMetadata(emptyMap()),
                description = "",
                deprecation = null,
            )

        val name = aliasOf(tool)
        val expectedGeminiName =
            "verylongpackagename_that_exceeds_onehundredtwentyeight_chars_which_is_the_maximum_length_of_gemini_function_names_my_function"
        assertEquals(expectedGeminiName, name)
    }

    @Test
    fun getToolName_functionsOfOneService_returnsSharedServicePrefix() {
        val names =
            listOf("addNote", "getNoteFieldDescriptions", "getConversationParticipantsWithPresenceDetails").map { function ->
                aliasOf(createTool("$LONG_SERVICE#$function"))
            }

        assertEquals(
            listOf(
                "${LONG_SERVICE_PREFIX}_addNote",
                "${LONG_SERVICE_PREFIX}_getNoteFieldDescriptions",
                "${LONG_SERVICE_PREFIX}_getConversationPartici_" +
                    ToolAliasGenerator.hash(ToolRef("com.example", "$LONG_SERVICE#getConversationParticipantsWithPresenceDetails"), 8),
            ),
            names,
        )
    }

    @Test
    fun getToolName_serviceThatFitsInPrefix_returnsFullSanitizedIds() {
        val names =
            listOf("addNote", "updateNoteSettings", "getNoteFieldDescriptions").map { function ->
                aliasOf(createTool("$NOTES_SERVICE#$function"))
            }

        assertEquals(
            listOf(
                "com_example_app_feature_notes_ExampleNotesAppFunctionService_addNote",
                "com_example_app_feature_notes_ExampleNotesAppFunctionService_updateNoteSettings",
                "com_example_app_feature_notes_ExampleNotesAppFunctionService_getNoteFieldDescriptions",
            ),
            names,
        )
    }

    @Test
    fun getToolName_chatAppFunctions_returnsSharedServicePrefix() {
        val functions =
            listOf(
                "searchContacts",
                "fetchSendMessageDetails",
                "sendMessage",
                "makeCall",
                "updateChatWallpaper",
                "searchMessages",
            )

        val names = functions.map { aliasOf(createTool("$CHAT_SERVICE#$it")) }

        assertEquals(functions.map { "com_example_chatapp_appfunctions_BaseChatAppFunctionService_$it" }, names)
    }

    @Test
    fun getToolName_otherToolsConvertedFirst_returnsSameName() {
        val tools =
            listOf(
                createTool("$NOTES_SERVICE#addNote"),
                createTool("$NOTES_SERVICE#getNoteFieldDescriptions"),
                createTool("$LONG_SERVICE#getConversationParticipantsWithPresenceDetails"),
                createTool("generateImage"),
            )
        val namesOfToolsAlone = tools.map { aliasOf(it) }

        val registry = toolSetOf(tools.reversed()).registry
        val namesAfterOtherTools = tools.map { registry.aliasFor(it.toToolRef()) }

        assertEquals(namesOfToolsAlone, namesAfterOtherTools)
    }

    @Test
    fun getToolName_functionNameFitsAfterPrefix_keepsFullFunctionName() {
        // 96-character prefix + "_" + 31-character function name = 128 characters.
        val tool = createTool("$LONG_SERVICE#getConversationParticipantsList")

        val name = aliasOf(tool)

        assertEquals("${LONG_SERVICE_PREFIX}_getConversationParticipantsList", name)
    }

    @Test
    fun getToolName_functionNameTooLongToFit_returnsCutNameWithHash() {
        val id = "$LONG_SERVICE#getConversationParticipantsWithPresenceDetails"

        val name = aliasOf(createTool(id))

        assertEquals(128, name.length)
        assertEquals("${LONG_SERVICE_PREFIX}_getConversationPartici_", name.dropLast(8))
        assertTrue(name.takeLast(8).matches(Regex("[0-9a-f]{8}")))
        assertEquals(name, aliasOf(createTool(id)))
    }

    @Test
    fun getToolName_longFunctionNamesWithSameStart_returnsDistinctNames() {
        val presenceDetailsName =
            aliasOf(
                createTool("$LONG_SERVICE#getConversationParticipantsWithPresenceDetails"),
            )
        val presenceHistoryName =
            aliasOf(
                createTool("$LONG_SERVICE#getConversationParticipantsWithPresenceHistory"),
            )

        assertNotEquals(presenceDetailsName, presenceHistoryName)
        assertEquals(presenceDetailsName.dropLast(8), presenceHistoryName.dropLast(8))
    }

    @Test
    fun getToolName_cutName_endsWithTheHashOfThePackageAndId() {
        val id = "$LONG_SERVICE#fetchChatParticipantsWithNicknames"

        val name = aliasOf(createTool(id))

        assertEquals(
            "${LONG_SERVICE_PREFIX}_fetchChatParticipantsW_${ToolAliasGenerator.hash(ToolRef("com.example", id), 8)}",
            name,
        )
    }

    @Test
    fun getToolName_classNameLongerThanPrefixLimit_usesClassNameAsPrefix() {
        // The class name has 106 characters, more than the 96 kept of a service name.
        val className = "Example${"VeryLong".repeat(12)}Svc"
        val service = "com.example.verbose.$className"

        val names =
            listOf("addNote", "updateNoteSettings", "getNoteFieldDescriptions").map { function ->
                aliasOf(createTool("$service#$function"))
            }

        assertEquals("${className}_addNote", names[0])
        assertEquals("${className}_updateNoteSettings", names[1])
        assertEquals(128, names[2].length)
        assertTrue(names[2].startsWith("${className}_getNoteField_"))
    }

    @Test
    fun getToolName_classNameTooLongToFitBeforeHash_usesCutClassNameAsPrefix() {
        // The class name has 121 characters, 2 more than fit before the hash of a cut name.
        val cutClassName = "Example${"VeryLong".repeat(14)}"
        val service = "com.example.verbose.${cutClassName}Ab"

        val names =
            listOf("share", "shareNote").map { function ->
                aliasOf(createTool("$service#$function"))
            }

        assertEquals("${cutClassName}_share", names[0])
        assertEquals(128, names[1].length)
        assertTrue(names[1].startsWith("${cutClassName}_"))
    }

    @Test
    fun getToolName_variousIds_returnsDistinctValidNames() {
        val longClassNameService =
            "com.example.huge.NotesAppFunctionServiceWithAnExtremelyLongClassNameExceedingTheLimit"
        val ids =
            listOf(
                "$NOTES_SERVICE#addNote",
                "$NOTES_SERVICE#updateNoteSettings",
                "$NOTES_SERVICE#getNoteFieldDescriptions",
                "$CHAT_SERVICE#sendMessage",
                "$CHAT_SERVICE#getConversationParticipantsWithPresenceDetails",
                "$CHAT_SERVICE#getConversationParticipantsWithPresenceHistory",
                "$CHAT_SERVICE#getConversationParticipantsWithDeliveryStatus",
                "$LONG_SERVICE#getConversationParticipantsWithPresenceDetails",
                "$LONG_SERVICE#getConversationParticipantsWithPresenceHistory",
                "$LONG_SERVICE#fetchChatParticipantsWithNicknames",
                "com.example.verbose.ExampleVeryLongNotesAppFunctionServiceName#getNoteFieldDescriptions",
                "com.example.verbose.Example${"VeryLong".repeat(12)}Svc#getNoteFieldDescriptions",
                "com.example.verbose.Example${"VeryLong".repeat(14)}Ab#shareNote",
                "$longClassNameService#addNote",
                "$longClassNameService#getNoteFieldDescriptions",
                "com.example.notes.NotesApp\$FunctionService#add-note",
                "com.example.notes.NoteFunctions#createNote",
                "generateImage",
                "com.example.verylongpackagename.that.exceeds.sixtyfour.chars.my_function",
                "com.example.${"a".repeat(134)}",
            )

        val names = ids.map { aliasOf(createTool(it)) }

        ids.zip(names).forEach { (id, name) ->
            assertTrue("Invalid name $name for $id", name.matches(VALID_NAME))
        }
        assertEquals(ids.size, names.toSet().size)
    }

    @Test
    fun getToolName_servicePartFitsInPrefix_keepsFullName() {
        val shortServiceName = aliasOf(createTool("com.example.notes.NoteFunctions#createNote"))
        // The service part has exactly 96 characters, the maximum prefix length.
        val maxService = "com.example.enterprise.productivity.workspace.notes.sync.appfunctionz.ExampleNotesAppFunctionSvc"
        val maxServiceName = aliasOf(createTool("$maxService#createNote"))

        assertEquals("com_example_notes_NoteFunctions_createNote", shortServiceName)
        assertEquals(
            "com_example_enterprise_productivity_workspace_notes_sync_appfunctionz_ExampleNotesAppFunctionSvc_createNote",
            maxServiceName,
        )
    }

    @Test
    fun getToolName_idWithoutSeparatorAndLastPartTooLong_returnsLast128Chars() {
        val tool = createTool("com.example.${"a".repeat(134)}")

        val name = aliasOf(tool)

        assertEquals("a".repeat(128), name)
    }

    private fun createTool(id: String): AppFunctionMetadata =
        AppFunctionMetadata(
            id = id,
            packageName = "com.example",
            isEnabled = true,
            schema = null,
            parameters = emptyList(),
            response =
                AppFunctionResponseMetadata(
                    valueType = AppFunctionStringTypeMetadata(isNullable = false),
                    description = "",
                ),
            components = AppFunctionComponentsMetadata(emptyMap()),
            description = "",
            deprecation = null,
        )

    private companion object {
        const val NOTES_SERVICE = "com.example.app.feature.notes.ExampleNotesAppFunctionService"
        const val CHAT_SERVICE = "com.example.chatapp.appfunctions.BaseChatAppFunctionService"

        // 100 characters, more than the 96 kept whole, so the prefix drops its first part.
        const val LONG_SERVICE = "com.example.enterprise.productivity.workspace.notes.sync.appfunctions.ExampleNotesAppFunctionService"
        const val LONG_SERVICE_PREFIX = "example_enterprise_productivity_workspace_notes_sync_appfunctions_ExampleNotesAppFunctionService"
        val VALID_NAME = Regex("[a-zA-Z_][a-zA-Z0-9_]{0,127}")
    }
}
