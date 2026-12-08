package com.splitapp.user

import jakarta.persistence.Column
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

// An entity is a Kotlin class that mirrors a database table: one object = one row.
// This one matches the `users` table (V1__create_users.sql, extended in V3).
// It stays inside the server: it contains the password hash, so it is never sent as JSON.
@Entity
@Table(name = "users")
class User(
    @Column(nullable = false, length = 100)
    var name: String,

    @Column(nullable = false, unique = true)
    var email: String,

    // Kotlin uses camelCase, the table uses snake_case, so we give the column name explicitly.
    // Null for accounts that only sign in with Google.
    @Column(name = "password_hash")
    var passwordHash: String?,
) {
    // PostgreSQL generates the id (GENERATED ALWAYS AS IDENTITY), so it is null until the user is saved.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant = Instant.now()

    @Column(unique = true, length = 30)
    var username: String? = null

    @Column(name = "email_verified_at")
    var emailVerifiedAt: Instant? = null

    @Column(name = "terms_accepted_at")
    var termsAcceptedAt: Instant? = null

    @Column(name = "google_subject", unique = true)
    var googleSubject: String? = null

    @Column(nullable = false, length = 10)
    var locale: String = "tr"

    @Column(name = "time_zone", nullable = false, length = 64)
    var timeZone: String = "Europe/Istanbul"

    // @Embedded: the fields of Avatar / Preferences are columns of this same table,
    // grouped into their own classes to keep User readable.
    @Embedded
    var avatar: Avatar = Avatar()

    @Embedded
    var preferences: Preferences = Preferences()

    val emailVerified: Boolean get() = emailVerifiedAt != null
}
