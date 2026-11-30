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
package com.example.appfunctions.agent.data.db.entities

import android.util.Log
import androidx.room.TypeConverter
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderProfileJson
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/** Stores a thread's provider snapshot as JSON; an unreadable value reads as no snapshot, so the thread is re-bound on its next message. */
class ProviderProfileConverter {
    @TypeConverter
    fun fromProfile(profile: ProviderProfile?): String? = profile?.let { ProviderProfileJson.encodeToString(it) }

    @TypeConverter
    fun toProfile(json: String?): ProviderProfile? {
        if (json.isNullOrBlank()) return null
        return try {
            ProviderProfileJson.decodeFromString<ProviderProfile>(json)
        } catch (e: SerializationException) {
            Log.w(TAG, "Unreadable thread provider snapshot treated as absent: ${e.javaClass.simpleName}")
            null
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Unreadable thread provider snapshot treated as absent: ${e.javaClass.simpleName}")
            null
        }
    }

    private companion object {
        const val TAG = "ProviderProfileConverter"
    }
}
