package com.splitapp.account

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant

enum class AccountTokenPurpose(val lifetime: Duration) {
    VERIFY_EMAIL(Duration.ofHours(24)),
    RESET_PASSWORD(Duration.ofMinutes(30)),
}

// A single-use token sent by email (see account_tokens in V3). Only its SHA-256 hash is stored.
@Entity
@Table(name = "account_tokens")
class AccountToken(
    @Column(name = "user_id", nullable = false)
    var userId: Long,

    // EnumType.STRING stores "VERIFY_EMAIL", not 0/1: reordering the enum can't corrupt old rows.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var purpose: AccountTokenPurpose,

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    var tokenHash: String,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: Instant,

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "used_at")
    var usedAt: Instant? = null
}
