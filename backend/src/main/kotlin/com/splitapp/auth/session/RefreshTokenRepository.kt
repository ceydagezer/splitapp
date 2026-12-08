package com.splitapp.auth.session

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant
import java.util.UUID

interface RefreshTokenRepository : JpaRepository<RefreshToken, Long> {

    // PESSIMISTIC_WRITE = SELECT ... FOR UPDATE: the row stays locked until our transaction ends.
    // If the app sends the same refresh token twice at the same moment, the second request waits
    // and then sees it as already used, instead of both getting new tokens.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findByTokenHash(tokenHash: String): RefreshToken?

    // A bulk UPDATE goes straight to the database and skips Hibernate's in-memory copies of the rows.
    // flushAutomatically: write pending changes first. clearAutomatically: forget cached rows afterwards,
    // so a later read in the same transaction sees revoked_at from the database, not a stale copy.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update RefreshToken t set t.revokedAt = :now where t.familyId = :familyId and t.revokedAt is null")
    fun revokeFamily(familyId: UUID, now: Instant): Int

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update RefreshToken t set t.revokedAt = :now where t.userId = :userId and t.revokedAt is null")
    fun revokeAllForUser(userId: Long, now: Instant): Int
}
