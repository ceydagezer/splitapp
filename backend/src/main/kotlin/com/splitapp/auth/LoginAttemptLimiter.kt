package com.splitapp.auth

import com.splitapp.common.FailureLimiter
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

// Slows down password guessing: after MAX_FAILURES wrong passwords for one email within WINDOW,
// further attempts for that email get 429 until the window passes.
@Component
class LoginAttemptLimiter(clock: Clock) : FailureLimiter(clock, MAX_FAILURES, WINDOW) {
    companion object {
        const val MAX_FAILURES = 5
        val WINDOW: Duration = Duration.ofMinutes(15)
    }
}
