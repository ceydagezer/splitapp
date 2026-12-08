package com.splitapp.auth

import com.splitapp.common.MaxUtf8Bytes
import jakarta.validation.GroupSequence
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

// Body of POST /auth/register: {"name": "...", "email": "...", "password": "..."}
//
// Name and email are normalized right here, as the JSON is read, so that validation checks
// the same value we save (" Ceyda@Mail.com " -> "ceyda@mail.com" passes @Email).
// The password is kept exactly as typed: spaces can be part of a password.
//
// Not a data class on purpose: a data class toString() would print the password into logs.
//
// @GroupSequence checks the fields in a fixed order (name, then email, then password) and stops
// at the first field that fails, so the API always reports one predictable error.
@GroupSequence(
    RegisterRequest.NameChecks::class,
    RegisterRequest.EmailChecks::class,
    RegisterRequest.PasswordChecks::class,
    RegisterRequest::class,
)
class RegisterRequest(name: String, email: String, password: String) {

    @NotBlank(message = NAME_MESSAGE, groups = [NameChecks::class])
    @Size(max = 100, message = NAME_MESSAGE, groups = [NameChecks::class])
    val name: String = name.trim()

    @NotBlank(message = EMAIL_MESSAGE, groups = [EmailChecks::class])
    @Email(message = EMAIL_MESSAGE, groups = [EmailChecks::class])
    @Size(max = 255, message = EMAIL_MESSAGE, groups = [EmailChecks::class])
    val email: String = email.trim().lowercase()

    @Size(min = 8, message = "Password must be at least 8 characters", groups = [PasswordChecks::class])
    @MaxUtf8Bytes(max = 72, message = "Password must be at most 72 bytes", groups = [PasswordChecks::class])
    val password: String = password

    interface NameChecks
    interface EmailChecks
    interface PasswordChecks

    private companion object {
        const val NAME_MESSAGE = "Name must be 1-100 characters"
        const val EMAIL_MESSAGE = "Email is not valid"
    }
}
