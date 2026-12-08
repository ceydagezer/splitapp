package com.splitapp.auth

import com.splitapp.account.AccountService
import com.splitapp.auth.google.GoogleIdTokenVerifier
import com.splitapp.auth.session.SessionService
import com.splitapp.common.BadRequestException
import com.splitapp.common.EmailAlreadyExistsException
import com.splitapp.common.InvalidCredentialsException
import com.splitapp.common.ServiceUnavailableException
import com.splitapp.common.SessionExpiredException
import com.splitapp.common.UnauthorizedException
import com.splitapp.user.User
import com.splitapp.user.UserRepository
import com.splitapp.user.toResponse
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

// Business rules for sign-up and sign-in. Knows nothing about HTTP: it returns data or throws exceptions.
@Service
class AuthService(
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val sessionService: SessionService,
    private val loginAttemptLimiter: LoginAttemptLimiter,
    private val accountService: AccountService,
    private val googleIdTokenVerifier: GoogleIdTokenVerifier,
    private val clock: Clock,
) {

    // A real bcrypt hash of a random password. Used when the email doesn't exist, so a failed login
    // takes the same time either way and response timing doesn't reveal which emails are registered.
    private val dummyHash: String by lazy { checkNotNull(passwordEncoder.encode("not-a-real-password-0000")) }

    @Transactional
    fun register(request: RegisterRequest): AuthResponse {
        // Fast, friendly check for the normal case.
        if (userRepository.existsByEmail(request.email)) throw EmailAlreadyExistsException()

        val user = User(
            name = request.name,
            email = request.email,
            passwordHash = checkNotNull(passwordEncoder.encode(request.password)),
        ).apply { termsAcceptedAt = clock.instant() }

        val saved = saveNewUser(user)
        accountService.sendVerificationEmail(saved)
        return authResponse(saved)
    }

    // noRollbackFor is not needed: a failed login writes nothing to the database.
    @Transactional
    fun login(request: LoginRequest): AuthResponse {
        loginAttemptLimiter.checkAllowed(request.email)

        val user = userRepository.findByEmail(request.email)
        // Google-only accounts have no hash: compare against the dummy so they fail the same way.
        val passwordMatches = passwordEncoder.matches(request.password, user?.passwordHash ?: dummyHash)
        if (user == null || user.passwordHash == null || !passwordMatches) {
            loginAttemptLimiter.recordFailure(request.email)
            throw InvalidCredentialsException()
        }

        loginAttemptLimiter.reset(request.email)
        return authResponse(user)
    }

    @Transactional
    fun signInWithGoogle(request: GoogleSignInRequest): AuthResponse {
        if (!googleIdTokenVerifier.enabled) throw ServiceUnavailableException("Google sign-in is not configured")
        val identity = try {
            googleIdTokenVerifier.verify(request.idToken)
        } catch (_: JwtException) {
            throw UnauthorizedException("Google sign-in failed")
        }
        if (!identity.emailVerified) throw UnauthorizedException("Google account email is not verified")

        // 1. Already linked to this Google account.
        userRepository.findByGoogleSubject(identity.subject)?.let { return authResponse(it) }

        // 2. An account with the same email exists: Google has verified that this person owns the
        //    email, so it is safe to link the Google account to it.
        userRepository.findByEmail(identity.email)?.let { existing ->
            existing.googleSubject = identity.subject
            if (existing.emailVerifiedAt == null) existing.emailVerifiedAt = clock.instant()
            return authResponse(existing)
        }

        // 3. Brand-new user.
        if (!request.acceptTerms) throw BadRequestException("You must accept the terms of use")
        val now = clock.instant()
        val user = User(
            name = identity.name?.trim()?.take(100)?.ifBlank { null } ?: identity.email.substringBefore('@'),
            email = identity.email,
            passwordHash = null,
        ).apply {
            googleSubject = identity.subject
            emailVerifiedAt = now
            termsAcceptedAt = now
        }
        return authResponse(saveNewUser(user))
    }

    // Deliberately NOT @Transactional: sessionService.refresh runs in its own transaction that must
    // commit a family revocation even when it throws. If we wrapped it in an outer transaction here,
    // the exception passing through this method would roll that revocation back.
    fun refresh(refreshToken: String): AuthResponse {
        val (userId, tokens) = sessionService.refresh(refreshToken)
        val user = userRepository.findById(userId).orElseThrow { SessionExpiredException() }
        return AuthResponse(tokens.accessToken, tokens.refreshToken, expiresIn = tokens.expiresIn, user = user.toResponse())
    }

    fun logout(refreshToken: String) = sessionService.revoke(refreshToken)

    // Two requests with the same email can both pass the existsByEmail check at the same time.
    // The UNIQUE constraint in the database then rejects the second insert.
    // saveAndFlush sends the INSERT now (not at commit time), so the error happens here where we can catch it.
    private fun saveNewUser(user: User): User = try {
        userRepository.saveAndFlush(user)
    } catch (ex: DataIntegrityViolationException) {
        // Only the email UNIQUE violation means "email taken"; anything else is a real error.
        if (isEmailUniqueViolation(ex)) throw EmailAlreadyExistsException()
        throw ex
    }

    private fun authResponse(user: User): AuthResponse {
        val tokens = sessionService.startSession(checkNotNull(user.id) { "Saved user has no id" })
        return AuthResponse(tokens.accessToken, tokens.refreshToken, expiresIn = tokens.expiresIn, user = user.toResponse())
    }

    private fun isEmailUniqueViolation(ex: DataIntegrityViolationException): Boolean {
        val cause = ex.cause as? ConstraintViolationException ?: return false
        return cause.constraintName.equals(USERS_EMAIL_UNIQUE_CONSTRAINT, ignoreCase = true)
    }

    private companion object {
        // PostgreSQL's automatic name for `email ... UNIQUE` in V1__create_users.sql (<table>_<column>_key).
        const val USERS_EMAIL_UNIQUE_CONSTRAINT = "users_email_key"
    }
}
