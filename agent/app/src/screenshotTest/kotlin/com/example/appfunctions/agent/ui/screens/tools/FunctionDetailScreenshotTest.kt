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

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.example.appfunctions.agent.domain.tools.ClassificationSource
import com.example.appfunctions.agent.domain.tools.InspectedFunction
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.SchemaRow
import com.example.appfunctions.agent.domain.tools.SchemaType
import com.example.appfunctions.agent.domain.tools.StrictStatus
import com.example.appfunctions.agent.domain.tools.ToolAvailability
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.ui.theme.AppFunctionsAgentTheme

private const val OPENAI_JSON = """{
  "type": "function",
  "function": {
    "name": "com_example_chatapp_sendMessage",
    "description": "Send a text message to a contact or group.",
    "parameters": {
      "type": "object",
      "properties": {
        "endpointValue": { "type": "string", "description": "The recipient." },
        "text": { "type": "string", "description": "The message." }
      },
      "required": ["endpointValue", "text"]
    }
  }
}"""

private val parameters =
    listOf(
        SchemaRow(0, "endpointValue", SchemaType.STRING, required = true, nullable = false, description = "The recipient."),
        SchemaRow(0, "text", SchemaType.STRING, required = true, nullable = false, description = "The message."),
        SchemaRow(0, "attachments", SchemaType.ARRAY, required = false, nullable = true, description = "Files to send."),
        SchemaRow(1, null, SchemaType.STRING, required = true, nullable = false, description = "", isFileReference = true),
        SchemaRow(
            0,
            "priority",
            SchemaType.INTEGER,
            required = false,
            nullable = false,
            description = "",
            bits = 32,
            enumValues = listOf("1", "2", "3"),
        ),
    )

private fun function(description: String) =
    InspectedFunction(
        ref = ToolRef("com.example.chatapp", "com.example.chatapp.BaseChatAppFunctionService#sendMessage"),
        description = description,
        availability = ToolAvailability.Exposed,
        isHidden = false,
        alias = "com_example_chatapp_sendMessage",
        sizeChars = 412,
        strict = StrictStatus.Eligible,
        policy = ToolPolicy(RiskCategory.SENSITIVE),
        classification = ClassificationSource.BUNDLED,
        askedByRule = true,
        needsConfirmation = true,
    )

@Composable
private fun Detail(
    description: String,
    appLabel: String,
    darkTheme: Boolean,
) {
    AppFunctionsAgentTheme(darkTheme = darkTheme) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            FunctionDetailContent(
                state =
                    FunctionDetailUiState(
                        phase = DetailPhase.READY,
                        appLabel = appLabel,
                        function = function(description),
                        schemaLabel = "messaging/sendMessage v1",
                        parameters = parameters,
                        returns = ReturnsInfo("The id of the sent message.", null, emptyList()),
                        openAiJson = OPENAI_JSON,
                        geminiJson = OPENAI_JSON,
                    ),
                actions = FunctionDetailActions(),
            )
        }
    }
}

/** Screenshot test for the function detail screen: metadata, behavior, the parameter tree and the OpenAI tool schema. */
@PreviewTest
@Preview(showBackground = true, heightDp = 2600)
@Composable
fun FunctionDetailScreenshotPreview() {
    Detail("Send a text message to a contact or group.", "Chat App", darkTheme = false)
}

/** Screenshot test for the function detail screen in dark mode. */
@PreviewTest
@Preview(showBackground = true, heightDp = 2600, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun FunctionDetailDarkScreenshotPreview() {
    Detail("Send a text message to a contact or group.", "Chat App", darkTheme = true)
}

/** Screenshot test for the function detail screen with Thai text from the app. */
@PreviewTest
@Preview(showBackground = true, heightDp = 1300)
@Composable
fun FunctionDetailThaiScreenshotPreview() {
    Detail("ส่งข้อความถึงผู้ติดต่อหรือกลุ่ม โดยระบุผู้รับและเนื้อหาข้อความที่ต้องการส่ง", "แชท", darkTheme = false)
}
