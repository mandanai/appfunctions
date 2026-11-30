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
package com.example.appfunctions.agent.data

import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.ToolRef
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BundledToolPolicyParserTest {
    private val ref = ToolRef("com.chat", "send")

    @Test
    fun `reads classifications with their notes`() {
        val policies =
            BundledToolPolicyParser.parse(
                """{"version":1,"functions":[{"package":"com.chat","function":"send","risk":"SENSITIVE","note":"Sends a message."}]}""",
            )

        assertEquals(RiskCategory.SENSITIVE, policies.getValue(ref).risk)
        assertEquals("Sends a message.", policies.getValue(ref).note)
    }

    @Test
    fun `an unknown risk value counts as unknown`() {
        val policies = BundledToolPolicyParser.parse("""{"functions":[{"package":"com.chat","function":"send","risk":"HARMLESS"}]}""")

        assertEquals(RiskCategory.UNKNOWN, policies.getValue(ref).risk)
    }

    @Test
    fun `a missing risk counts as unknown`() {
        val policies = BundledToolPolicyParser.parse("""{"functions":[{"package":"com.chat","function":"send"}]}""")

        assertEquals(RiskCategory.UNKNOWN, policies.getValue(ref).risk)
    }

    @Test
    fun `the first entry for a function wins`() {
        val policies =
            BundledToolPolicyParser.parse(
                """{"functions":[
                    {"package":"com.chat","function":"send","risk":"READ_ONLY"},
                    {"package":"com.chat","function":"send","risk":"DESTRUCTIVE"}]}""",
            )

        assertEquals(RiskCategory.READ_ONLY, policies.getValue(ref).risk)
    }

    @Test
    fun `entries without a package or function are skipped`() {
        val policies = BundledToolPolicyParser.parse("""{"functions":[{"package":"","function":"send"},{"package":"com.chat"}]}""")

        assertTrue(policies.isEmpty())
    }

    @Test
    fun `only a read-only function can be marked parallel-safe`() {
        val policies =
            BundledToolPolicyParser.parse(
                """{"functions":[
                    {"package":"com.chat","function":"send","risk":"SENSITIVE","parallelSafe":true},
                    {"package":"com.chat","function":"read","risk":"READ_ONLY","parallelSafe":true}]}""",
            )

        assertFalse(policies.getValue(ref).parallelSafe)
        assertTrue(policies.getValue(ToolRef("com.chat", "read")).parallelSafe)
    }

    @Test(expected = SerializationException::class)
    fun `malformed JSON is reported so the caller can ignore the file`() {
        BundledToolPolicyParser.parse("{ not json")
    }

    @Test
    fun `the shipped file parses and classifies the ChatApp functions`() {
        val text = File("src/main/assets/${AssetBundledToolPolicySource.ASSET}").readText()

        val policies = BundledToolPolicyParser.parse(text)

        val send = ToolRef("com.example.chatapp", "com.example.chatapp.appfunctions.BaseChatAppFunctionService#sendMessage")
        assertEquals(RiskCategory.SENSITIVE, policies.getValue(send).risk)
        assertNull(policies[ToolRef("com.example.chatapp", "missing")])
        assertTrue(policies.values.none { it.risk == RiskCategory.UNKNOWN })
    }
}
