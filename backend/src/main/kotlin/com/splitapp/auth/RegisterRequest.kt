package com.splitapp.auth

import com.splitapp.common.MaxUtf8Bytes
import com.splitapp.common.PasswordRules
import jakarta.validation.GroupSequence
import jakarta.validation.constraints.AssertTrue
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
    RegisterRequest.TermsChecks::class,
    RegisterRequest::class,
)
class RegisterRequest(name: String, email: String, password: String, acceptTerms: Boolean = false) {

    @NotBlank(message = NAME_MESSAGE, groups = [NameChecks::class])
    @Size(max = 100, message = NAME_MESSAGE, groups = [NameChecks::class])
    val name: String = name.trim()

    @NotBlank(message = EMAIL_MESSAGE, groups = [EmailChecks::class])
    @Email(message = EMAIL_MESSAGE, groups = [EmailChecks::class])
    @Size(max = 255, message = EMAIL_MESSAGE, groups = [EmailChecks::class])
    val email: String = email.trim().lowercase()

    @Size(min = PasswordRules.MIN_CHARS, message = PasswordRules.TOO_SHORT, groups = [PasswordChecks::class])
    @MaxUtf8Bytes(max = PasswordRules.MAX_UTF8_BYTES, message = PasswordRules.TOO_LONG, groups = [PasswordChecks::class])
    val password: String = password

    // Google Play's user-generated content policy: users accept the terms before they can create content.
    // Missing in the JSON = false = rejected.
    @AssertTrue(message = "You must accept the terms of use", groups = [TermsChecks::class])
    val acceptTerms: Boolean = acceptTerms

    interface NameChecks
    interface EmailChecks
    interface PasswordChecks
    interface TermsChecks

    private companion object {
        const val NAME_MESSAGE = "Name must be 1-100 characters"
        const val EMAIL_MESSAGE = "Email is not valid"
    }
}
