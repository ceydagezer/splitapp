package com.splitapp.auth

import com.splitapp.common.EmailAlreadyExistsException
import com.splitapp.user.User
import com.splitapp.user.UserRepository
import com.splitapp.user.UserResponse
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

// Business rules for sign-up. Knows nothing about HTTP: it returns data or throws exceptions.
@Service
class AuthService(
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
) {

    @Transactional
    fun register(request: RegisterRequest): UserResponse {
        // Fast, friendly check for the normal case.
        if (userRepository.existsByEmail(request.email)) throw EmailAlreadyExistsException()

        val user = User(
            name = request.name,
            email = request.email,
            passwordHash = checkNotNull(passwordEncoder.encode(request.password)),
        )

        // Two requests with the same email can both pass the check above at the same time.
        // The UNIQUE constraint in the database then rejects the second insert.
        // saveAndFlush sends the INSERT now (not at commit time), so the error happens here where we can catch it.
        val saved = try {
            userRepository.saveAndFlush(user)
        } catch (ex: DataIntegrityViolationException) {
            // Only the email UNIQUE violation means "email taken"; anything else is a real error.
            if (isEmailUniqueViolation(ex)) throw EmailAlreadyExistsException()
            throw ex
        }

        return UserResponse(
            id = checkNotNull(saved.id) { "Saved user has no id" },
            name = saved.name,
            email = saved.email,
        )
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
