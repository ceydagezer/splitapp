package com.splitapp.account

import com.splitapp.common.MaxUtf8Bytes
import com.splitapp.common.PasswordRules
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

class TokenRequest(
    @NotBlank(message = "Token is required")
    val token: String,
)

class PasswordResetRequest(email: String) {
    @NotBlank(message = "Email is required")
    val email: String = email.trim().lowercase()
}

// Not data classes: their toString() must not print passwords.
class PasswordResetConfirmRequest(
    @NotBlank(message = "Token is required")
    val token: String,

    @Size(min = PasswordRules.MIN_CHARS, message = PasswordRules.TOO_SHORT)
    @MaxUtf8Bytes(max = PasswordRules.MAX_UTF8_BYTES, message = PasswordRules.TOO_LONG)
    val newPassword: String,
)

class ChangePasswordRequest(
    val currentPassword: String,

    @Size(min = PasswordRules.MIN_CHARS, message = PasswordRules.TOO_SHORT)
    @MaxUtf8Bytes(max = PasswordRules.MAX_UTF8_BYTES, message = PasswordRules.TOO_LONG)
    val newPassword: String,
)

// Deleting an account is permanent, so the app must send the typed word and (if the account has one) the password.
class DeleteAccountRequest(
    val confirm: String,
    val password: String? = null,
)
