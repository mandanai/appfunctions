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
package com.example.appfunctions.agent.llm.openai

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

internal fun ByteReadChannel.lines(): Flow<String> =
    flow {
        while (true) {
            emit(readUTF8Line() ?: break)
        }
    }

/**
 * Server-sent events: the joined `data:` payload of each event. Comment lines and other fields are
 * ignored, and an event still open when the stream ends is emitted.
 */
internal fun Flow<String>.sseEvents(): Flow<String> =
    flow {
        val data = mutableListOf<String>()
        collect { line ->
            when {
                line.isEmpty() -> {
                    if (data.isNotEmpty()) emit(data.joinToString("\n"))
                    data.clear()
                }
                line.startsWith("data:") -> data += line.removePrefix("data:").removePrefix(" ")
            }
        }
        if (data.isNotEmpty()) emit(data.joinToString("\n"))
    }
