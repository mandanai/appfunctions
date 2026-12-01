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
import com.example.appfunctions.agent.domain.policy.AppDataRow
import com.example.appfunctions.agent.domain.policy.DataSharingState
import com.example.appfunctions.agent.domain.policy.InternalToolRow
import com.example.appfunctions.agent.domain.policy.MetadataLevel
import com.example.appfunctions.agent.domain.policy.ResultLevel
import com.example.appfunctions.agent.ui.theme.AppFunctionsAgentTheme

/** Screenshot test for the data-sharing screen with limits set by the developers and by the person. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun DataSharingPolicyScreenshotPreview() {
    AppFunctionsAgentTheme {
        DataSharingPolicyScreenContent(
            uiState =
                DataSharingState(
                    apps =
                        listOf(
                            AppDataRow(
                                "com.example.notes",
                                MetadataLevel.MINIMAL,
                                ResultLevel.REDACTED,
                                MetadataLevel.MINIMAL,
                                ResultLevel.FULL,
                            ),
                            AppDataRow("com.example.chat", MetadataLevel.FULL, ResultLevel.FULL, MetadataLevel.FULL, ResultLevel.FULL),
                        ),
                    internalTools =
                        listOf(
                            InternalToolRow("getCurrentLocation", enabled = true, lockedOff = false),
                            InternalToolRow("geocodeAddress", enabled = false, lockedOff = false),
                            InternalToolRow("generateImage", enabled = false, lockedOff = true),
                        ),
                ),
            onBack = {},
        )
    }
}

/** Screenshot test for the data-sharing screen when no app offers functions. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun DataSharingPolicyEmptyScreenshotPreview() {
    AppFunctionsAgentTheme {
        DataSharingPolicyScreenContent(
            uiState =
                DataSharingState(
                    internalTools = listOf(InternalToolRow("getCurrentLocation", enabled = true, lockedOff = false)),
                ),
            onBack = {},
        )
    }
}
