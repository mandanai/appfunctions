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
    private val config: Element =
        DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(File("src/main/res/xml/network_security_config.xml"))
            .documentElement

    private fun Element.children(tag: String): List<Element> =
        (0 until getElementsByTagName(tag).length).map {
            getElementsByTagName(tag).item(it) as Element
        }

    @Test
    fun `cleartext is permitted for exactly the hosts the validator allows`() {
        val cleartextDomains =
            config.children("domain-config")
                .filter { it.getAttribute("cleartextTrafficPermitted") == "true" }
                .flatMap { it.children("domain") }
                .map { it.textContent.trim() }
                .toSet()

        assertEquals(BaseUrlValidator.CLEARTEXT_HOSTS, cleartextDomains)
    }

    @Test
    fun `the base configuration forbids cleartext`() {
        assertEquals("false", config.children("base-config").single().getAttribute("cleartextTrafficPermitted"))
    }
}
