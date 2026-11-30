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
package com.example.appfunctions.agent.ui.screens.tools

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.example.appfunctions.agent.domain.tools.ClassificationSource
import com.example.appfunctions.agent.domain.tools.ExclusionReason
import com.example.appfunctions.agent.domain.tools.FunctionFilter
import com.example.appfunctions.agent.domain.tools.InspectedApp
import com.example.appfunctions.agent.domain.tools.InspectedFunction
import com.example.appfunctions.agent.domain.tools.InspectedProfile
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.StrictStatus
import com.example.appfunctions.agent.domain.tools.ToolAvailability
import com.example.appfunctions.agent.domain.tools.ToolBudget
import com.example.appfunctions.agent.domain.tools.ToolExposureMode
import com.example.appfunctions.agent.domain.tools.ToolExposureSettings
import com.example.appfunctions.agent.domain.tools.ToolInspection
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.domain.tools.ToolUsage
import com.example.appfunctions.agent.domain.tools.filterBy

private const val SEND_JSON = """{
  "name": "com_example_chatapp_BaseChatAppFunctionService_sendMessage",
  "description": "Send a text message to a contact or group.",
  "parameters": {
    "type": "object",
    "properties": {
      "endpointValue": { "type": "string", "description": "The recipient." },
      "text": { "type": "string", "description": "The message." }
    },
    "required": ["endpointValue", "text"]
  }
}"""

private val send =
    InspectedFunction(
        ref = ToolRef("com.example.chatapp", "com.example.chatapp.BaseChatAppFunctionService#sendMessage"),
        description = "Send a text message to a contact or group.",
        availability = ToolAvailability.Exposed,
        isHidden = false,
        alias = "com_example_chatapp_BaseChatAppFunctionService_sendMessage",
        declarationJson = SEND_JSON,
        sizeChars = 412,
        strict = StrictStatus.Eligible,
        policy = ToolPolicy(RiskCategory.SENSITIVE, idempotencyKeyParameter = "clientRequestId"),
        classification = ClassificationSource.BUNDLED,
        keyParameters = listOf("recipient", "clientRequestId"),
    )
private val search =
    InspectedFunction(
        ref = ToolRef("com.example.chatapp", "com.example.chatapp.BaseChatAppFunctionService#searchContacts"),
        description = "Find contacts by name.",
        availability = ToolAvailability.Excluded(ExclusionReason.HIDDEN),
        isHidden = true,
        alias = "com_example_chatapp_BaseChatAppFunctionService_searchContacts",
        sizeChars = 288,
    )
private val upload =
    InspectedFunction(
        ref = ToolRef("com.example.notes", "com.example.notes.NotesService#uploadFile"),
        description = "Uploads a file.",
        availability = ToolAvailability.Rejected("BytesTypeMetadata can't be converted to function input (at params.blob)"),
        isHidden = false,
    )
private val create =
    InspectedFunction(
        ref = ToolRef("com.example.notes", "com.example.notes.NotesService#createNote"),
        description = "Creates a note.",
        availability = ToolAvailability.Excluded(ExclusionReason.NOT_ALLOWLISTED),
        isHidden = false,
        alias = "com_example_notes_NotesService_createNote",
        sizeChars = 301,
    )
private val location =
    InspectedFunction(
        ref = ToolRef("com.example.appfunctions.agent.internal", "getCurrentLocation"),
        description = "Gets the device location.",
        availability = ToolAvailability.Exposed,
        isHidden = false,
        alias = "getCurrentLocation",
        sizeChars = 150,
    )

private val chatApp =
    InspectedApp(
        "com.example.chatapp",
        "Chat App",
        isConnected = true,
        isAllowed = true,
        isAgentTools = false,
        functions = listOf(send, search),
    )
private val notesApp =
    InspectedApp(
        "com.example.notes",
        "Notes",
        isConnected = true,
        isAllowed = false,
        isAgentTools = false,
        functions = listOf(create, upload),
    )
private val agentTools =
    InspectedApp(
        "com.example.appfunctions.agent.internal",
        "",
        isConnected = true,
        isAllowed = false,
        isAgentTools = true,
        functions = listOf(location),
    )

private val profiles =
    listOf(InspectedProfile("gemini", "Gemini", isActive = true), InspectedProfile("local", "Local Ollama", isActive = false))

private fun inspection(
    mode: ToolExposureMode = ToolExposureMode.ALL_DISCOVERED,
    apps: List<InspectedApp> = listOf(chatApp, notesApp, agentTools),
) = ToolInspection(
    settings = ToolExposureSettings(mode, allowedPackages = setOf("com.example.chatapp")),
    apps = apps,
    profiles = profiles,
    selectedProfileId = "gemini",
    budget = ToolBudget(maxTools = 64, maxMetadataChars = 60_000),
    usage = ToolUsage(count = 2, chars = 562),
    progressiveToolDisclosure = false,
    refreshedAtMillis = 1L,
    isLoaded = true,
)

@Composable
private fun Screen(
    inspection: ToolInspection,
    expanded: Set<ToolRef> = emptySet(),
    isRefreshing: Boolean = false,
) {
    ToolExposureScreenContent(
        uiState = ToolExposureUiState(inspection, expanded, isRefreshing),
        onBack = {},
        onAllowlistOnlyChange = {},
        onPackageAllowedChange = { _, _ -> },
        onFunctionOfferedChange = { _, _ -> },
        onPolicyChange = { _, _ -> },
        onPolicyClear = {},
        onProfileSelected = {},
        onToggleExpanded = {},
        onRefresh = {},
        formatTime = { "12:00:00" },
    )
}

/** Screenshot test for [ToolExposureScreenContent] with every discovered app offered except what is hidden or can't be a tool. */
@PreviewTest
@Preview(showBackground = true, heightDp = 1100)
@Composable
fun ToolExposureScreenScreenshotPreview() {
    Screen(inspection())
}

/** Screenshot test for [ToolExposureScreenContent] in allowlist mode with one function's details open. */
@PreviewTest
@Preview(showBackground = true, heightDp = 1500)
@Composable
fun ToolExposureAllowlistScreenshotPreview() {
    Screen(inspection(ToolExposureMode.ALLOWLIST), expanded = setOf(send.ref))
}

/** Screenshot test for [ToolExposureScreenContent] when the functions don't fit the provider's limits. */
@PreviewTest
@Preview(showBackground = true, heightDp = 900)
@Composable
fun ToolExposureOverBudgetScreenshotPreview() {
    Screen(
        inspection(apps = listOf(chatApp)).copy(
            usage = ToolUsage(count = 64, chars = 59_800),
            wouldFallBackToDiscovery = true,
            error = "device unavailable",
        ),
        isRefreshing = true,
    )
}

/** Screenshot test for [ToolExposureScreenContent] before the first read of the device. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun ToolExposureEmptyScreenshotPreview() {
    Screen(inspection(apps = emptyList()).copy(isLoaded = true, refreshedAtMillis = 0))
}

private val sendThai =
    InspectedFunction(
        ref = ToolRef("com.example.chatapp", "com.example.chatapp.BaseChatAppFunctionService#sendThai"),
        description = "ส่งข้อความถึงผู้ติดต่อหรือกลุ่ม",
        availability = ToolAvailability.Exposed,
        isHidden = false,
        alias = "com_example_chatapp_sendThai",
        sizeChars = 300,
        policy = ToolPolicy(RiskCategory.STATE_CHANGING),
        askedByRule = false,
    )

/** Screenshot test for the search field and filters, with a Thai query matching a Thai description. */
@PreviewTest
@Preview(showBackground = true, heightDp = 1100)
@Composable
fun ToolExposureSearchScreenshotPreview() {
    val inspection = inspection(apps = listOf(chatApp.copy(functions = listOf(send, search, sendThai)), notesApp))
    ToolExposureScreenContent(
        uiState =
            ToolExposureUiState(
                inspection = inspection,
                query = "ข้อความ",
                filter = FunctionFilter.OFFERED,
                visibleApps = inspection.apps.filterBy("ข้อความ", FunctionFilter.OFFERED),
            ),
        onBack = {},
        onAllowlistOnlyChange = {},
        onPackageAllowedChange = { _, _ -> },
        onFunctionOfferedChange = { _, _ -> },
        onPolicyChange = { _, _ -> },
        onPolicyClear = {},
        onProfileSelected = {},
        onToggleExpanded = {},
        onRefresh = {},
        formatTime = { "12:00:00" },
    )
}
