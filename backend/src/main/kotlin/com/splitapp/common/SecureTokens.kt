package com.splitapp.common

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

// Random, unguessable tokens (refresh tokens, email verification and password reset links).
object SecureTokens {
    private val random = SecureRandom()

    // 32 random bytes = 256 bits: impossible to guess. URL-safe so it can go into links.
    fun random(byteCount: Int = 32): String {
        val bytes = ByteArray(byteCount).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    // We store only this hash. A fast hash (SHA-256) is fine here because the input is already
    // 256 random bits; slow hashes like bcrypt are for low-entropy human passwords.
    fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
