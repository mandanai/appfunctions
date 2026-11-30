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
package com.example.appfunctions.agent.domain.providers

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.llm.configuration.AuthHeader
import com.example.appfunctions.agent.llm.configuration.BuiltInGeminiKey
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.DefaultProviderResolver
import com.example.appfunctions.agent.llm.configuration.FakeCredentialRepository
import com.example.appfunctions.agent.llm.configuration.FakeProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProfileProblem
import com.example.appfunctions.agent.llm.configuration.ProfileValidation
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.security.TransportPolicy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ValidateProviderProfileUseCaseTest {
    private val credentials = FakeCredentialRepository()
    private val other =
        ProviderProfile(
            id = "other",
            displayName = "Other",
            providerType = LlmProviderName.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:11434/v1",
            authHeader = AuthHeader.None,
            allowCleartextHttp = true,
        )
    private val profiles = FakeProviderProfileRepository(listOf(other))
    private val devPolicy = TransportPolicy(cleartextAvailable = true)
    private val validate =
        ValidateProviderProfileUseCase(
            profiles,
            DefaultProviderResolver(profiles, credentials, BuiltInGeminiKey(null), devPolicy),
            devPolicy,
        )

    @Test
    fun aNameTakenByAnotherProfile_isADuplicate_butItsOwnNameIsNot() =
        runTest {
            val clash = other.copy(id = "new", displayName = " other ")

            assertEquals(
                ProfileValidation.Invalid(listOf(ProfileProblem.DuplicateName)),
                validate(clash, hasNewCredential = false, clearCredential = false),
            )
            assertEquals(ProfileValidation.Valid, validate(other, hasNewCredential = false, clearCredential = false))
        }

    @Test
    fun geminiNeedsACredential_storedOrAboutToBeSaved() =
        runTest {
            val gemini = ProviderProfile.defaultGemini()
            val missing = ProfileValidation.Invalid(listOf(ProfileProblem.MissingCredential))

            assertEquals(missing, validate(gemini, hasNewCredential = false, clearCredential = false))
            assertEquals(ProfileValidation.Valid, validate(gemini, hasNewCredential = true, clearCredential = false))

            credentials.put(CredentialRef(gemini.id), Secret("stored"))
            assertEquals(ProfileValidation.Valid, validate(gemini, hasNewCredential = false, clearCredential = false))
            assertEquals(missing, validate(gemini, hasNewCredential = false, clearCredential = true))
            assertEquals(ProfileValidation.Valid, validate(gemini, hasNewCredential = true, clearCredential = true))
        }
}
