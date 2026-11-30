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
package com.example.appfunctions.agent.llm.transport

import java.time.Duration
import kotlin.random.Random
import kotlin.time.TimeSource

/** Bounds on retrying one HTTP exchange; the same request is repeated, never a different one. */
data class RetryPolicy(
    val maxAttempts: Int = 3,
    val baseDelay: Duration = Duration.ofSeconds(1),
    val maxDelay: Duration = Duration.ofSeconds(8),
    val maxRetryAfter: Duration = Duration.ofSeconds(30),
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be at least 1" }
    }

    companion object {
        val NONE = RetryPolicy(maxAttempts = 1)
    }
}

/** What to do with one attempt's outcome. */
sealed interface RetryDecision<out T> {
    data class Done<T>(val value: T) : RetryDecision<T>

    /** [retryAfter] is the server's own wait, used instead of the backoff when present. */
    data class Retry<T>(val value: T, val retryAfter: Duration? = null) : RetryDecision<T>
}

/** [remaining] is what is left of the overall deadline, so one attempt can't outlast it. */
data class AttemptInfo(
    val number: Int,
    val remaining: Duration,
)

/**
 * Runs [attempt] until it is [RetryDecision.Done], attempts run out, or waiting would pass [deadline]
 * (which spans every attempt and wait). The last outcome is returned when retrying stops. A wait is
 * full-jitter exponential backoff, or the server's Retry-After when that fits under the policy's cap;
 * a longer Retry-After ends retrying so the caller can report it.
 */
suspend fun <T> retrying(
    policy: RetryPolicy,
    deadline: Duration,
    random: Random = Random.Default,
    sleep: suspend (Duration) -> Unit,
    attempt: suspend (AttemptInfo) -> RetryDecision<T>,
): T {
    val start = TimeSource.Monotonic.markNow()
    var number = 1
    while (true) {
        val remaining = deadline - Duration.ofMillis(start.elapsedNow().inWholeMilliseconds)
        when (val decision = attempt(AttemptInfo(number, remaining))) {
            is RetryDecision.Done -> return decision.value
            is RetryDecision.Retry -> {
                if (number >= policy.maxAttempts) return decision.value
                val wait = decision.retryAfter ?: backoff(policy, number, random)
                if (decision.retryAfter != null && wait > policy.maxRetryAfter) return decision.value
                val elapsed = Duration.ofMillis(start.elapsedNow().inWholeMilliseconds)
                if (elapsed + wait >= deadline) return decision.value
                sleep(wait)
                number++
            }
        }
    }
}

private fun backoff(
    policy: RetryPolicy,
    failedAttempts: Int,
    random: Random,
): Duration {
    val exponential = policy.baseDelay.toMillis().coerceAtLeast(1) shl (failedAttempts - 1).coerceAtMost(MAX_SHIFT)
    val capped = minOf(exponential, policy.maxDelay.toMillis())
    return Duration.ofMillis(random.nextLong(capped + 1))
}

private const val MAX_SHIFT = 20
