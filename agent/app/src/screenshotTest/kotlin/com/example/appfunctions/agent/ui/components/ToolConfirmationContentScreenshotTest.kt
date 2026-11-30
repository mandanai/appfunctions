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
package com.example.appfunctions.agent.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.example.appfunctions.agent.domain.execution.ConfirmationReason
import com.example.appfunctions.agent.domain.execution.ConfirmationRequest
import com.example.appfunctions.agent.domain.execution.ShownArgument
import com.example.appfunctions.agent.domain.tools.ClassificationSource
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.ui.theme.AppFunctionsAgentTheme

private fun request(
    risk: RiskCategory,
    source: ClassificationSource,
    arguments: List<ShownArgument>,
    reason: ConfirmationReason = ConfirmationReason.POLICY,
    note: String? = null,
) = ConfirmationRequest(
    threadId = "thread-1",
    callId = "call-1",
    ref = ToolRef("com.example.chatapp", "com.example.chatapp.appfunctions.BaseChatAppFunctionService#sendMessage"),
    risk = risk,
    source = source,
    note = note,
    arguments = arguments,
    reason = reason,
    timeoutMillis = 60_000,
)

@Composable
private fun Preview(request: ConfirmationRequest) {
    AppFunctionsAgentTheme {
        Surface { ToolConfirmationContent(request, Modifier.padding(16.dp)) }
    }
}

/** An unclassified function: the unknown category and no source. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun ToolConfirmationUnknownPreview() {
    Preview(
        request(RiskCategory.UNKNOWN, ClassificationSource.NONE, listOf(ShownArgument("recipient", "Alice"), ShownArgument("text", "hi"))),
    )
}

/** A destructive function with a long argument, shown in full, and a key the agent added. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun ToolConfirmationDestructiveLongArgumentPreview() {
    Preview(
        request(
            RiskCategory.DESTRUCTIVE,
            ClassificationSource.USER,
            listOf(
                ShownArgument("query", "delete everything older than a year ".repeat(12)),
                ShownArgument("clientRequestId", "idem-0123456789abcdef", addedByAgent = true),
            ),
            note = "Deletes the matching messages for good.",
        ),
    )
}

/** A call that may already have gone through once. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun ToolConfirmationRetryPreview() {
    Preview(
        request(
            RiskCategory.SENSITIVE,
            ClassificationSource.BUNDLED,
            listOf(ShownArgument("recipient", "Alice")),
            reason = ConfirmationReason.PREVIOUS_OUTCOME_UNKNOWN,
        ),
    )
}
