package com.splitapp.auth

import jakarta.validation.Validation
import jakarta.validation.Validator
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

// Unit test: no Spring, no database. We run the Bean Validation rules on RegisterRequest directly.
class RegisterRequestValidationTest {

    companion object {
        private val factory = Validation.buildDefaultValidatorFactory()
        private val validator: Validator = factory.validator

        @JvmStatic
        @AfterAll
        fun closeFactory() = factory.close()
    }

    private fun errors(request: RegisterRequest): List<String> =
        validator.validate(request).map { it.message }

    private fun request(
        name: String = "Ceyda",
        email: String = "ceyda@example.com",
        password: String = "password123",
    ) = RegisterRequest(name, email, password, acceptTerms = true)

    @Test
    fun `valid request has no errors`() {
        assertEquals(emptyList(), errors(request()))
    }

    // --- name ---

    @Test
    fun `blank name is rejected`() {
        assertEquals(listOf("Name must be 1-100 characters"), errors(request(name = "   ")))
    }

    @Test
    fun `name longer than 100 characters is rejected`() {
        assertEquals(listOf("Name must be 1-100 characters"), errors(request(name = "a".repeat(101))))
    }

    @Test
    fun `name is trimmed before the length check`() {
        val request = request(name = "  " + "a".repeat(100) + "  ")
        assertEquals(emptyList(), errors(request))
        assertEquals("a".repeat(100), request.name)
    }

    // --- email ---

    @Test
    fun `email is trimmed and lowercased`() {
        val request = request(email = "  Ceyda@Example.COM ")
        assertEquals(emptyList(), errors(request))
        assertEquals("ceyda@example.com", request.email)
    }

    @Test
    fun `blank email is rejected`() {
        assertEquals(listOf("Email is not valid"), errors(request(email = "  ")))
    }

    @Test
    fun `badly formatted email is rejected`() {
        assertEquals(listOf("Email is not valid"), errors(request(email = "not-an-email")))
    }

    @Test
    fun `email longer than 255 characters is rejected`() {
        // 64 (max local part) + "@" + 63 + "." + 63 + "." + 59 + ".com" = 256 characters, still a well-formed address
        val email = "a".repeat(64) + "@" + "b".repeat(63) + "." + "b".repeat(63) + "." + "b".repeat(59) + ".com"
        assertEquals(256, email.length)
        // The same message can appear once per failing rule; we only care that it is the email message.
        assertEquals(setOf("Email is not valid"), errors(request(email = email)).toSet())
    }

    // --- password ---

    @Test
    fun `password shorter than 8 characters is rejected`() {
        assertEquals(listOf("Password must be at least 8 characters"), errors(request(password = "1234567")))
    }

    @Test
    fun `password is not trimmed`() {
        val request = request(password = "  pass  ")
        assertEquals(emptyList(), errors(request))   // 8 characters including the spaces
        assertEquals("  pass  ", request.password)
    }

    @Test
    fun `password of exactly 72 ASCII bytes is accepted`() {
        assertEquals(emptyList(), errors(request(password = "a".repeat(72))))
    }

    @Test
    fun `password of 73 ASCII bytes is rejected`() {
        assertEquals(listOf("Password must be at most 72 bytes"), errors(request(password = "a".repeat(73))))
    }

    @Test
    fun `multi-byte characters are counted in bytes, not characters`() {
        // "ç" is 2 bytes in UTF-8: 36 x "ç" = 72 bytes (ok), 37 x "ç" = 74 bytes (too long, only 37 characters)
        assertEquals(emptyList(), errors(request(password = "ç".repeat(36))))
        assertEquals(listOf("Password must be at most 72 bytes"), errors(request(password = "ç".repeat(37))))
    }

    // --- order ---

    @Test
    fun `when every field is invalid only the name error is reported`() {
        assertEquals(listOf("Name must be 1-100 characters"), errors(RegisterRequest("", "bad", "short")))
    }

    @Test
    fun `when email and password are invalid only the email error is reported`() {
        assertEquals(listOf("Email is not valid"), errors(request(email = "bad", password = "short")))
    }
}
