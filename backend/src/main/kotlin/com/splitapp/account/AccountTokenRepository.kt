package com.splitapp.account

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface AccountTokenRepository : JpaRepository<AccountToken, Long> {

    // Locked so the same link can't be used twice by two simultaneous requests.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findByTokenHashAndPurpose(tokenHash: String, purpose: AccountTokenPurpose): AccountToken?

    fun findFirstByUserIdAndPurposeOrderByCreatedAtDesc(userId: Long, purpose: AccountTokenPurpose): AccountToken?

    // When a new link is sent, older unused links of the same kind stop working.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
        "update AccountToken t set t.usedAt = :now " +
            "where t.userId = :userId and t.purpose = :purpose and t.usedAt is null",
    )
    fun invalidateAll(userId: Long, purpose: AccountTokenPurpose, now: Instant): Int
}
