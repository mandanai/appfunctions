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
package com.example.appfunctions.agent.security

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class NetworkSecurityConfigTest {
    private fun load(path: String): Element =
        DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(File(path))
            .documentElement

    private val release = load("src/main/res/xml/network_security_config.xml")
    private val debug = load("src/debug/res/xml/network_security_config.xml")

    private fun Element.children(tag: String): List<Element> =
        (0 until getElementsByTagName(tag).length).map {
            getElementsByTagName(tag).item(it) as Element
        }

    private fun Element.cleartextDomains(): Set<String> =
        children("domain-config")
            .filter { it.getAttribute("cleartextTrafficPermitted") == "true" }
            .flatMap { it.children("domain") }
            .map { it.textContent.trim() }
            .toSet()

    private fun Element.trustSources(): Set<String> = children("certificates").map { it.getAttribute("src") }.toSet()

    @Test
    fun `release permits cleartext for no host`() {
        assertEquals(emptySet<String>(), release.cleartextDomains())
    }

    @Test
    fun `debug permits cleartext for exactly the hosts the validator allows`() {
        assertEquals(BaseUrlValidator.CLEARTEXT_HOSTS, debug.cleartextDomains())
    }

    @Test
    fun `both base configurations forbid cleartext`() {
        listOf(release, debug).forEach {
            assertEquals("false", it.children("base-config").single().getAttribute("cleartextTrafficPermitted"))
        }
    }

    @Test
    fun `both trust the system and user certificate stores and never disable verification`() {
        listOf(release, debug).forEach {
            assertEquals(setOf("system", "user"), it.trustSources())
        }
    }
}
