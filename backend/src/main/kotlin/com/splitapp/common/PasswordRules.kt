package com.splitapp.common

// Password rules shared by register, password reset and password change.
object PasswordRules {
    const val MIN_CHARS = 8
    // bcrypt only uses the first 72 bytes of a password; longer ones would be silently cut.
    const val MAX_UTF8_BYTES = 72
    const val TOO_SHORT = "Password must be at least 8 characters"
    const val TOO_LONG = "Password must be at most 72 bytes"
}
