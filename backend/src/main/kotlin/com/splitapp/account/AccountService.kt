package com.splitapp.account

import com.splitapp.auth.LoginAttemptLimiter
import com.splitapp.auth.session.SessionService
import com.splitapp.common.BadRequestException
import com.splitapp.common.ForbiddenException
import com.splitapp.common.SessionExpiredException
import com.splitapp.common.TooManyAttemptsException
import com.splitapp.mail.AccountEmails
import com.splitapp.user.User
import com.splitapp.user.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

// Published inside the delete transaction, before the user row is removed. Other features
// (groups, expenses...) listen to it and clean up or anonymize their own data, so this class
// doesn't need to know about all of them.
data class AccountDeletingEvent(val userId: Long)

@Service
class AccountService(
    private val userRepository: UserRepository,
    private val accountTokenService: AccountTokenService,
    private val accountEmails: AccountEmails,
    private val sessionService: SessionService,
    private val passwordEncoder: PasswordEncoder,
    private val loginAttemptLimiter: LoginAttemptLimiter,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // --- email verification ---

    // Called right after sign-up. A failing mail server must not make the sign-up itself fail,
    // so errors are logged; the user can ask for a new email later.
    fun sendVerificationEmail(user: User) {
        val userId = checkNotNull(user.id)
        runCatching {
            accountEmails.sendVerification(user, accountTokenService.create(userId, AccountTokenPurpose.VERIFY_EMAIL))
        }.onFailure { log.error("Could not send verification email to user {}", userId, it) }
    }

    @Transactional
    fun resendVerificationEmail(userId: Long) {
        val user = findUser(userId)
        if (user.emailVerified) throw BadRequestException("Email is already verified")
        if (accountTokenService.sentRecently(userId, AccountTokenPurpose.VERIFY_EMAIL)) throw TooManyAttemptsException()
        accountEmails.sendVerification(user, accountTokenService.create(userId, AccountTokenPurpose.VERIFY_EMAIL))
    }

    @Transactional
    fun verifyEmail(rawToken: String) {
        val user = findUser(accountTokenService.consume(rawToken, AccountTokenPurpose.VERIFY_EMAIL))
        if (user.emailVerifiedAt == null) user.emailVerifiedAt = clock.instant()
    }

    // --- password reset ("forgot password") ---

    // Always succeeds from the caller's point of view, even for unknown emails:
    // otherwise this endpoint would tell anyone which emails have an account.
    @Transactional
    fun requestPasswordReset(email: String) {
        val user = userRepository.findByEmail(email) ?: return
        val userId = checkNotNull(user.id)
        if (accountTokenService.sentRecently(userId, AccountTokenPurpose.RESET_PASSWORD)) return
        accountEmails.sendPasswordReset(user, accountTokenService.create(userId, AccountTokenPurpose.RESET_PASSWORD))
    }

    @Transactional
    fun confirmPasswordReset(rawToken: String, newPassword: String) {
        val user = findUser(accountTokenService.consume(rawToken, AccountTokenPurpose.RESET_PASSWORD))
        user.passwordHash = passwordEncoder.encode(newPassword)
        // Opening the link proved the user controls the inbox.
        if (user.emailVerifiedAt == null) user.emailVerifiedAt = clock.instant()
        // Whoever knew the old password must not stay signed in anywhere.
        sessionService.revokeAll(checkNotNull(user.id))
        loginAttemptLimiter.reset(user.email)
    }

    // --- signed-in account management ---

    @Transactional
    fun changePassword(userId: Long, currentPassword: String, newPassword: String) {
        val user = findUser(userId)
        val hash = user.passwordHash ?: throw BadRequestException("This account signs in with Google and has no password")
        // 403, not 401: the app treats 401 as "signed out", but this user is signed in and only typed a wrong password.
        if (!passwordEncoder.matches(currentPassword, hash)) throw ForbiddenException("Current password is incorrect")
        user.passwordHash = passwordEncoder.encode(newPassword)
        sessionService.revokeAll(userId)
    }

    @Transactional
    fun deleteAccount(userId: Long, confirm: String, password: String?) {
        if (confirm != DELETE_CONFIRMATION) throw BadRequestException("Type $DELETE_CONFIRMATION to confirm")
        val user = findUser(userId)
        val hash = user.passwordHash
        if (hash != null && (password == null || !passwordEncoder.matches(password, hash))) {
            throw ForbiddenException("Password is incorrect")
        }
        events.publishEvent(AccountDeletingEvent(userId))
        // Refresh tokens and account tokens are removed by ON DELETE CASCADE in the database.
        userRepository.delete(user)
        userRepository.flush()
    }

    private fun findUser(id: Long): User =
        userRepository.findById(id).orElseThrow { SessionExpiredException() }

    companion object {
        const val DELETE_CONFIRMATION = "DELETE"
    }
}
