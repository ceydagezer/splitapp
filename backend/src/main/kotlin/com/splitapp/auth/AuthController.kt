package com.splitapp.auth

import com.splitapp.account.AccountService
import com.splitapp.account.PasswordResetConfirmRequest
import com.splitapp.account.PasswordResetRequest
import com.splitapp.account.TokenRequest
import com.splitapp.common.ApiTags
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// HTTP only: read JSON, validate it, call the service, return the result.
// Errors (invalid data, email taken, wrong password) are turned into responses by GlobalExceptionHandler.
// These endpoints are public (see SecurityConfig): the caller is not signed in yet.
@Tag(name = ApiTags.AUTH)
@RestController
@RequestMapping("/auth")
class AuthController(
    private val authService: AuthService,
    private val accountService: AccountService,
) {

    // @RequestBody: build a RegisterRequest from the JSON body.
    // @Valid: run its Bean Validation rules first; on failure the service is never called.
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    fun register(@Valid @RequestBody request: RegisterRequest): AuthResponse =
        authService.register(request)

    @PostMapping("/login")
    fun login(@Valid @RequestBody request: LoginRequest): AuthResponse =
        authService.login(request)

    @PostMapping("/google")
    fun google(@Valid @RequestBody request: GoogleSignInRequest): AuthResponse =
        authService.signInWithGoogle(request)

    @PostMapping("/refresh")
    fun refresh(@Valid @RequestBody request: RefreshRequest): AuthResponse =
        authService.refresh(request.refreshToken)

    // 204 No Content: success, nothing to send back.
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout(@Valid @RequestBody request: RefreshRequest) =
        authService.logout(request.refreshToken)

    @PostMapping("/verify-email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun verifyEmail(@Valid @RequestBody request: TokenRequest) =
        accountService.verifyEmail(request.token)

    // 202 Accepted whether or not the email exists, so the answer reveals nothing.
    @PostMapping("/password-reset/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun requestPasswordReset(@Valid @RequestBody request: PasswordResetRequest) =
        accountService.requestPasswordReset(request.email)

    @PostMapping("/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun confirmPasswordReset(@Valid @RequestBody request: PasswordResetConfirmRequest) =
        accountService.confirmPasswordReset(request.token, request.newPassword)
}
