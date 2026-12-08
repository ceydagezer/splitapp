package com.splitapp.common

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

// Counts failures per key (an email, a user id...) in a sliding time window and blocks the key
// with 429 once it has too many. Used against guessing: passwords, invite codes.
//
// Kept in memory, so it is per server instance and resets on restart. That is enough for one
// instance; with several instances it would move to a shared store (e.g. Redis).
open class FailureLimiter(
    private val clock: Clock,
    private val maxFailures: Int,
    private val window: Duration,
) {
    private val failures = ConcurrentHashMap<String, List<Instant>>()

    fun checkAllowed(key: String) {
        if (recentFailures(key).size >= maxFailures) throw TooManyAttemptsException()
    }

    fun recordFailure(key: String) {
        val now = clock.instant()
        failures.compute(key) { _, old -> (old.orEmpty() + now).filter { it.isAfter(now - window) } }
        if (failures.size > MAX_TRACKED_KEYS) prune()
    }

    fun reset(key: String) {
        failures.remove(key)
    }

    private fun recentFailures(key: String): List<Instant> {
        val cutoff = clock.instant() - window
        return failures[key].orEmpty().filter { it.isAfter(cutoff) }
    }

    // Stops the map from growing forever if someone tries thousands of different keys.
    private fun prune() {
        val cutoff = clock.instant() - window
        failures.entries.removeIf { (_, times) -> times.none { it.isAfter(cutoff) } }
    }

    private companion object {
        const val MAX_TRACKED_KEYS = 10_000
    }
}
