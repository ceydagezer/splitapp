package com.splitapp.auth.session

import com.splitapp.common.InvalidRefreshTokenException
import com.splitapp.common.SecureTokens
import com.splitapp.security.TokenIssuer
import com.splitapp.security.JwtProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

// The pair of tokens the app keeps after signing in.
data class SessionTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresIn: Long,
)

// A "session" = one sign-in on one device. It lives as a chain (family) of refresh tokens:
// every refresh replaces the current token with a new one (rotation).
@Service
class SessionService(
    private val refreshTokenRepository: RefreshTokenRepository,
    private val tokenIssuer: TokenIssuer,
    private val jwtProperties: JwtProperties,
    private val clock: Clock,
) {

    @Transactional
    fun startSession(userId: Long): SessionTokens = issue(userId, familyId = UUID.randomUUID())

    // Returns the user id and a fresh pair of tokens.
    // noRollbackFor: when we detect reuse we revoke the family and then throw. Without this, the
    // exception would roll the transaction back and undo the revocation we just made.
    @Transactional(noRollbackFor = [InvalidRefreshTokenException::class])
    fun refresh(rawRefreshToken: String): Pair<Long, SessionTokens> {
        val now = clock.instant()
        val token = refreshTokenRepository.findByTokenHash(SecureTokens.sha256(rawRefreshToken))
            ?: throw InvalidRefreshTokenException()

        if (token.revokedAt != null) {
            // A token that was already used came back: someone has a copy. Sign that device out completely.
            refreshTokenRepository.revokeFamily(token.familyId, now)
            throw InvalidRefreshTokenException()
        }
        if (!token.expiresAt.isAfter(now)) throw InvalidRefreshTokenException()

        token.revokedAt = now
        return token.userId to issue(token.userId, token.familyId)
    }

    // Sign out on this device. Unknown or already revoked tokens are ignored: the result is the same.
    @Transactional
    fun revoke(rawRefreshToken: String) {
        val token = refreshTokenRepository.findByTokenHash(SecureTokens.sha256(rawRefreshToken)) ?: return
        if (token.revokedAt == null) token.revokedAt = clock.instant()
    }

    // Sign out everywhere (password change/reset, account deletion).
    @Transactional
    fun revokeAll(userId: Long) {
        refreshTokenRepository.revokeAllForUser(userId, clock.instant())
    }

    private fun issue(userId: Long, familyId: UUID): SessionTokens {
        val now = clock.instant()
        val rawRefreshToken = SecureTokens.random()
        refreshTokenRepository.save(
            RefreshToken(
                userId = userId,
                tokenHash = SecureTokens.sha256(rawRefreshToken),
                familyId = familyId,
                expiresAt = now.plus(jwtProperties.refreshTokenTtl),
                createdAt = now,
            ),
        )
        return SessionTokens(
            accessToken = tokenIssuer.createAccessToken(userId),
            refreshToken = rawRefreshToken,
            expiresIn = tokenIssuer.accessTokenTtlSeconds,
        )
    }
}
