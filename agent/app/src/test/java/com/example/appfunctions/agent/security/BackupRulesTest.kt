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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Conversations, tool results and credentials must stay on the device, so the backup rules are pinned. */
class BackupRulesTest {
    private fun load(path: String): Element = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path)).documentElement

    private fun Element.excludes(): Set<Pair<String, String>> =
        (0 until getElementsByTagName("exclude").length)
            .map { getElementsByTagName("exclude").item(it) as Element }
            .map { it.getAttribute("domain") to it.getAttribute("path") }
            .toSet()

    private val extraction = load("src/main/res/xml/data_extraction_rules.xml")
    private val legacy = load("src/main/res/xml/backup_rules.xml")

    private val required = setOf("database" to ".", "database" to "app_database", "file" to "datastore")

    @Test
    fun `cloud backup excludes the database and every datastore file`() {
        assertTrue(extraction.section("cloud-backup").excludes().containsAll(required))
    }

    @Test
    fun `device transfer excludes the database and every datastore file`() {
        assertTrue(extraction.section("device-transfer").excludes().containsAll(required))
    }

    @Test
    fun `the legacy full backup rules exclude the same things`() {
        assertTrue(legacy.excludes().containsAll(required))
    }

    @Test
    fun `no section backs up less than another`() {
        assertEquals(extraction.section("cloud-backup").excludes(), extraction.section("device-transfer").excludes())
        assertEquals(extraction.section("cloud-backup").excludes(), legacy.excludes())
    }

    @Test
    fun `the room database name in the rules is the one the app opens`() {
        val module = File("src/main/java/com/example/appfunctions/agent/di/DataModule.kt").readText()
        assertTrue(module.contains("\"app_database\""))
    }

    private fun Element.section(tag: String): Element = getElementsByTagName(tag).item(0) as Element
}
