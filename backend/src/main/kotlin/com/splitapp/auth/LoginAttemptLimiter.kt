package com.splitapp.auth

import com.splitapp.common.TooManyAttemptsException
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

// Slows down password guessing: after MAX_FAILURES wrong passwords for one email within WINDOW,
// further attempts for that email get 429 until the window passes.
//
// Kept in memory, so it is per server instance and resets on restart. That is enough for one
// instance; with several instances it would move to a shared store (e.g. Redis).
@Component
class LoginAttemptLimiter(private val clock: Clock) {

    private val failures = ConcurrentHashMap<String, List<Instant>>()

    fun checkAllowed(key: String) {
        if (recentFailures(key).size >= MAX_FAILURES) throw TooManyAttemptsException()
    }

    fun recordFailure(key: String) {
        val now = clock.instant()
        failures.compute(key) { _, old -> (old.orEmpty() + now).filter { it.isAfter(now - WINDOW) } }
        if (failures.size > MAX_TRACKED_KEYS) prune()
    }

    fun reset(key: String) {
        failures.remove(key)
    }

    private fun recentFailures(key: String): List<Instant> {
        val cutoff = clock.instant() - WINDOW
        return failures[key].orEmpty().filter { it.isAfter(cutoff) }
    }

    // Stops the map from growing forever if someone tries thousands of different emails.
    private fun prune() {
        val cutoff = clock.instant() - WINDOW
        failures.entries.removeIf { (_, times) -> times.none { it.isAfter(cutoff) } }
    }

    companion object {
        const val MAX_FAILURES = 5
        val WINDOW: Duration = Duration.ofMinutes(15)
        private const val MAX_TRACKED_KEYS = 10_000
    }
}
