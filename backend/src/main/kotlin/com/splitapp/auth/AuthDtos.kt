package com.splitapp.auth

import com.splitapp.user.UserResponse
import jakarta.validation.constraints.NotBlank

// Body of POST /auth/login. Only "is something there" is checked: the real check is the password hash.
// Not a data class, so toString() can't print the password into logs.
class LoginRequest(email: String, password: String) {
    @NotBlank(message = REQUIRED_MESSAGE)
    val email: String = email.trim().lowercase()

    @NotBlank(message = REQUIRED_MESSAGE)
    val password: String = password

    // One shared message: when both are empty the error is the same whichever is checked first.
    private companion object {
        const val REQUIRED_MESSAGE = "Email and password are required"
    }
}

// Body of POST /auth/refresh and POST /auth/logout.
class RefreshRequest(
    @NotBlank(message = "Refresh token is required")
    val refreshToken: String,
)

// Returned after register, login and refresh.
//   accessToken  -> send as "Authorization: Bearer <accessToken>" on every request (valid expiresIn seconds)
//   refreshToken -> keep in secure storage, use only to get a new access token
data class AuthResponse(
    val accessToken: String,
    val refreshToken: String,
    val tokenType: String = "Bearer",
    val expiresIn: Long,
    val user: UserResponse,
)
