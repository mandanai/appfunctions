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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRegistryTest {
    private val openAi = ToolNamingPolicy.OPENAI_COMPATIBLE
    private val gemini = ToolNamingPolicy.GEMINI
    private val validName = Regex("^[A-Za-z_][A-Za-z0-9_-]*$")

    private fun aliases(registry: ToolRegistry) = registry.declarations.associate { it.ref to it.alias }

    @Test
    fun hash_isStableSha256Prefix() {
        assertEquals("c14cddc0", ToolAliasGenerator.hash(ToolRef("a", "b"), 8))
        assertEquals("f1f310bbba72", ToolAliasGenerator.hash(ToolRef("com.example.chat", "com.example.chat.Svc#send"), 12))
    }

    @Test
    fun serviceFunctions_shareReadablePrefix() {
        val registry =
            ToolRegistry.build(
                listOf(
                    candidate("com.example.chat.ChatService#send", "com.example.chat"),
                    candidate("com.example.chat.ChatService#list", "com.example.chat"),
                ),
                openAi,
            )

        assertEquals(
            setOf("com_example_chat_ChatService_send", "com_example_chat_ChatService_list"),
            registry.declarations.map { it.alias }.toSet(),
        )
    }

    @Test
    fun sameSet_inAnyOrder_givesSameAliases() {
        val candidates =
            listOf(
                candidate("a.Svc#go", "pkg.one"),
                candidate("a.Svc#go", "pkg.two"),
                candidate("a.Svc#stop", "pkg.one"),
                candidate("b.Svc#go", "pkg.three"),
            )

        val forward = aliases(ToolRegistry.build(candidates, openAi))
        val backward = aliases(ToolRegistry.build(candidates.reversed(), openAi))
        val shuffled = aliases(ToolRegistry.build(listOf(candidates[2], candidates[0], candidates[3], candidates[1]), openAi))

        assertEquals(forward, backward)
        assertEquals(forward, shuffled)
    }

    @Test
    fun sameIdInTwoPackages_bothGetDistinctHashedAliases() {
        val one = candidate("com.example.Svc#send", "pkg.one")
        val two = candidate("com.example.Svc#send", "pkg.two")

        val registry = ToolRegistry.build(listOf(one, two), openAi)

        val aliases = aliases(registry)
        assertEquals(2, aliases.values.toSet().size)
        assertEquals("com_example_Svc_send_${ToolAliasGenerator.hash(one.ref, 8)}", aliases.getValue(one.ref))
        assertEquals("com_example_Svc_send_${ToolAliasGenerator.hash(two.ref, 8)}", aliases.getValue(two.ref))
        assertTrue(registry.rejected.isEmpty())
    }

    @Test
    fun collision_keepsInternalToolsReadable() {
        val internal = candidate("expand_tool_description", "internal", ToolKind.DISCOVERY)
        val app = candidate("expand_tool_description", "pkg.app")

        val aliases = aliases(ToolRegistry.build(listOf(app, internal), openAi))

        assertEquals("expand_tool_description", aliases.getValue(internal.ref))
        assertEquals("expand_tool_description_${ToolAliasGenerator.hash(app.ref, 8)}", aliases.getValue(app.ref))
    }

    @Test
    fun duplicateRefs_collapseToOne() {
        val registry = ToolRegistry.build(listOf(candidate("f"), candidate("f")), openAi)

        assertEquals(1, registry.declarations.size)
    }

    @Test
    fun longAndInvalidIds_fitBothPolicies() {
        val ids =
            listOf(
                "com.example.verylongpackagename.that.exceeds.onehundredtwentyeight.chars." +
                    "which.is.the.maximum.length.of.gemini.function.names.Svc#doSomethingReallyLong",
                "weird id/with:chars-and.dots#na me",
                "9startsWithDigit",
                "",
                "#",
            )
        for (policy in listOf(openAi, gemini)) {
            val registry = ToolRegistry.build(ids.map { candidate(it) }, policy)

            assertEquals(ids.size, registry.declarations.size)
            for (declaration in registry.declarations) {
                assertTrue("${declaration.alias} too long", declaration.alias.length <= policy.maxLength)
                assertTrue("${declaration.alias} invalid", validName.matches(declaration.alias))
                assertFalse("${declaration.alias} has a hyphen", !policy.allowHyphen && '-' in declaration.alias)
            }
            assertEquals(ids.size, registry.declarations.map { it.alias }.toSet().size)
        }
    }

    @Test
    fun longNames_areCutAndHashedUniquely() {
        val prefix = "com.example." + "x".repeat(80)
        val one = candidate("$prefix.Svc#aVeryLongFunctionNameNumberOne", "p")
        val two = candidate("$prefix.Svc#aVeryLongFunctionNameNumberTwo", "p")

        val aliases = aliases(ToolRegistry.build(listOf(one, two), openAi))

        assertNotEquals(aliases.getValue(one.ref), aliases.getValue(two.ref))
        assertTrue(aliases.values.all { it.length <= openAi.maxLength })
    }

    @Test
    fun resolve_isExactAndOnlyKnowsDeclaredAliases() {
        val tool = candidate("com.example.Svc#send", "pkg.one")
        val registry = ToolRegistry.build(listOf(tool), openAi)

        assertEquals(tool.ref, registry.resolve("com_example_Svc_send")!!.ref)
        assertNull(registry.resolve("COM_EXAMPLE_SVC_SEND"))
        assertNull(registry.resolve("com.example.Svc#send"))
        assertNull(registry.resolve("pkg.one/com.example.Svc#send"))
        assertNull(registry.resolve(""))
        assertEquals("com_example_Svc_send", registry.aliasFor(tool.ref))
        assertNull(registry.aliasFor(ToolRef("pkg.other", "com.example.Svc#send")))
    }

    @Test
    fun append_neverRenamesDeclaredTools() {
        val first = candidate("com.example.Svc#send", "pkg.one")
        val registry = ToolRegistry.build(listOf(first), openAi)
        val second = candidate("com.example.Svc#send", "pkg.two")

        val appended = registry.append(listOf(second))

        assertEquals("com_example_Svc_send", appended.aliasFor(first.ref))
        assertEquals("com_example_Svc_send_${ToolAliasGenerator.hash(second.ref, 8)}", appended.aliasFor(second.ref))
        assertEquals(first.ref, appended.resolve("com_example_Svc_send")!!.ref)
    }

    @Test
    fun append_isIdempotentAndLeavesTheOriginalAlone() {
        val tool = candidate("f", "pkg.one")
        val registry = ToolRegistry.build(listOf(tool), openAi)

        val once = registry.append(listOf(candidate("g", "pkg.one")))
        val twice = once.append(listOf(candidate("g", "pkg.one")))

        assertEquals(1, registry.declarations.size)
        assertEquals(2, once.declarations.size)
        assertEquals(aliases(once), aliases(twice))
    }

    @Test
    fun append_aliasDoesNotDependOnLoadOrderForUnrelatedTools() {
        val base = ToolRegistry.empty(openAi)

        val ab = base.append(listOf(candidate("a"))).append(listOf(candidate("b")))
        val ba = base.append(listOf(candidate("b"))).append(listOf(candidate("a")))

        assertEquals(aliases(ab), aliases(ba))
    }

    @Test
    fun excluded_isCarriedWithoutDeclaring() {
        val ref = ToolRef("pkg", "f")

        val registry = ToolRegistry.empty(openAi).withExcluded(listOf(ExcludedTool(ref, ExclusionReason.BUDGET)))

        assertEquals(listOf(ExcludedTool(ref, ExclusionReason.BUDGET)), registry.excluded)
        assertFalse(ref in registry)
    }

    @Test(expected = IllegalArgumentException::class)
    fun policy_rejectsLimitsTooSmallForAHash() {
        ToolNamingPolicy(maxLength = 10, allowHyphen = false)
    }

    @Test
    fun sanitize_keepsReplayedNamesValid() {
        assertEquals("a_b_c", openAi.sanitize("a.b.c"))
        assertEquals("a-b", openAi.sanitize("a-b"))
        assertEquals("a_b", gemini.sanitize("a-b"))
        assertEquals(64, openAi.sanitize("x".repeat(100)).length)
    }
}
