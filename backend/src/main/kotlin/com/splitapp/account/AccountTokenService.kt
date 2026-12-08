package com.splitapp.account

import com.splitapp.common.BadRequestException
import com.splitapp.common.SecureTokens
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

@Service
class AccountTokenService(
    private val repository: AccountTokenRepository,
    private val clock: Clock,
) {
    // True if a link of this kind was sent very recently: prevents flooding someone's inbox.
    fun sentRecently(userId: Long, purpose: AccountTokenPurpose): Boolean {
        val last = repository.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(userId, purpose) ?: return false
        return last.createdAt.isAfter(clock.instant().minus(RESEND_COOLDOWN))
    }

    // Creates a new token (and cancels older ones of the same kind). Returns the raw token for the email link.
    @Transactional
    fun create(userId: Long, purpose: AccountTokenPurpose): String {
        val now = clock.instant()
        repository.invalidateAll(userId, purpose, now)
        val raw = SecureTokens.random()
        repository.save(
            AccountToken(
                userId = userId,
                purpose = purpose,
                tokenHash = SecureTokens.sha256(raw),
                expiresAt = now.plus(purpose.lifetime),
                createdAt = now,
            ),
        )
        return raw
    }

    // Marks the token as used and returns its user id. Unknown, used and expired tokens all get the
    // same message, so the response reveals nothing about which tokens exist.
    @Transactional
    fun consume(rawToken: String, purpose: AccountTokenPurpose): Long {
        val now = clock.instant()
        val token = repository.findByTokenHashAndPurpose(SecureTokens.sha256(rawToken), purpose)
        if (token == null || token.usedAt != null || !token.expiresAt.isAfter(now)) {
            throw BadRequestException("This link is invalid or has expired")
        }
        token.usedAt = now
        return token.userId
    }

    companion object {
        val RESEND_COOLDOWN: Duration = Duration.ofSeconds(60)
    }
}
