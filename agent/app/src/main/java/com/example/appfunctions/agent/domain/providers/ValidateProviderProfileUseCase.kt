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

import com.example.appfunctions.agent.llm.configuration.ProfileValidation
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProviderProfileValidator
import com.example.appfunctions.agent.llm.configuration.ProviderResolver
import com.example.appfunctions.agent.security.TransportPolicy
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/** Validates a profile being edited, taking into account the credential it has or is about to get. */
class ValidateProviderProfileUseCase
    @Inject
    constructor(
        private val profiles: ProviderProfileRepository,
        private val resolver: ProviderResolver,
        private val transportPolicy: TransportPolicy = TransportPolicy(),
    ) {
        /**
         * @param hasNewCredential a credential was typed and will be stored on save
         * @param clearCredential the stored credential will be removed on save
         * @param missingSecretHeaders the draft's secret headers that will have no value once it is saved
         */
        suspend operator fun invoke(
            draft: ProviderProfile,
            hasNewCredential: Boolean,
            clearCredential: Boolean,
            missingSecretHeaders: Collection<String> = emptyList(),
        ): ProfileValidation {
            val hasStored = resolver.credentialFor(draft) != null
            val otherNames = profiles.profiles.first().filter { it.id != draft.id }.map { it.displayName }
            return ProviderProfileValidator.validate(
                draft,
                hasNewCredential || (hasStored && !clearCredential),
                otherNames,
                transportPolicy,
                missingSecretHeaders,
            )
        }
    }
