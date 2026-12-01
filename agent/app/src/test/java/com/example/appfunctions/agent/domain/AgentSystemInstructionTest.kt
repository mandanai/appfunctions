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
package com.example.appfunctions.agent.domain

import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AgentSystemInstructionTest {
    private val instruction = AgentSystemInstruction.build(LocalDate.of(2026, 3, 4))

    @Test
    fun theModelIsToAnswerInTheLanguageOfTheUser_notAssumeEnglish() {
        assertTrue(instruction.contains("language of the user's latest message"))
        assertTrue(instruction.contains("Thai"))
    }

    @Test
    fun valuesFromToolsAreKeptAsTheyAreWhateverTheLanguage() {
        assertTrue(instruction.contains("exactly as they are"))
    }

    @Test
    fun todaysDateIsStated() {
        assertTrue(instruction.contains("2026-03-04"))
    }
}
