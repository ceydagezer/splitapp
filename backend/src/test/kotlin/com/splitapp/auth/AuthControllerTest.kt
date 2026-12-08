package com.splitapp.auth

import com.splitapp.user.UserRepository
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.json.JsonCompareMode
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// Integration test: the whole app (controller -> service -> repository -> PostgreSQL splitapp_test).
// @Transactional: MockMvc runs in the test's thread, so the request joins the test transaction
// and everything it wrote is rolled back after each test.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AuthControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {

    private fun register(body: String): ResultActionsDsl =
        mockMvc.post("/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun body(name: String = "Ceyda", email: String = "ceyda@example.com", password: String = "password123") =
        """{"name": "$name", "email": "$email", "password": "$password", "acceptTerms": true}"""

    private fun ResultActionsDsl.andExpectError(status: Int, message: String) = andExpect {
        status { isEqualTo(status) }
        content { json("""{"error": "$message"}""", JsonCompareMode.STRICT) }
    }

    @Test
    fun `successful registration returns 201 with tokens and the user without secrets`() {
        val response = register(body()).andExpect {
            status { isCreated() }
            jsonPath("$.accessToken") { isString() }
            jsonPath("$.refreshToken") { isString() }
            jsonPath("$.tokenType") { value("Bearer") }
            jsonPath("$.expiresIn") { value(900) }
            jsonPath("$.user.id") { isNumber() }
            jsonPath("$.user.name") { value("Ceyda") }
            jsonPath("$.user.email") { value("ceyda@example.com") }
            jsonPath("$.user.passwordHash") { doesNotExist() }
            jsonPath("$.user.emailVerified") { value(false) }
        }.andReturn().response.contentAsString

        val user = assertNotNull(userRepository.findByEmail("ceyda@example.com"))
        val hash = assertNotNull(user.passwordHash)
        assertTrue("passwordHash" !in response && "password123" !in response && hash !in response)
    }

    @Test
    fun `password is stored as a cost-12 BCrypt hash`() {
        register(body(password = "password123")).andExpect { status { isCreated() } }

        val user = assertNotNull(userRepository.findByEmail("ceyda@example.com"))
        val hash = assertNotNull(user.passwordHash)
        assertNotEquals("password123", hash)
        assertTrue(hash.startsWith("\$2a\$12\$"), "hash was $hash")
        assertTrue(passwordEncoder.matches("password123", user.passwordHash))
        assertTrue(!passwordEncoder.matches("wrong-password", user.passwordHash))
    }

    @Test
    fun `name and email are normalized before saving`() {
        register(body(name = "  Ceyda  ", email = "  Ceyda@Example.COM ")).andExpect {
            status { isCreated() }
            jsonPath("$.user.name") { value("Ceyda") }
            jsonPath("$.user.email") { value("ceyda@example.com") }
        }
        assertNotNull(userRepository.findByEmail("ceyda@example.com"))
    }

    @Test
    fun `existing email returns 409`() {
        register(body()).andExpect { status { isCreated() } }

        register(body(name = "Someone Else")).andExpectError(409, "Email already exists")
        assertEquals(1, userRepository.count())
    }

    @Test
    fun `existing email with different case and spaces returns 409`() {
        register(body(email = "ceyda@example.com")).andExpect { status { isCreated() } }

        register(body(email = " CEYDA@example.com ")).andExpectError(409, "Email already exists")
    }

    @Test
    fun `invalid name returns 400`() {
        register(body(name = "")).andExpectError(400, "Name must be 1-100 characters")
    }

    @Test
    fun `invalid email returns 400`() {
        register(body(email = "not-an-email")).andExpectError(400, "Email is not valid")
    }

    @Test
    fun `too short password returns 400`() {
        register(body(password = "1234567")).andExpectError(400, "Password must be at least 8 characters")
    }

    @Test
    fun `password over 72 UTF-8 bytes returns 400 even if it has fewer than 72 characters`() {
        register(body(password = "ç".repeat(37))).andExpectError(400, "Password must be at most 72 bytes")
    }

    @Test
    fun `password of 72 multi-byte bytes is accepted and can be verified`() {
        val password = "ç".repeat(36)
        register(body(password = password)).andExpect { status { isCreated() } }

        val user = assertNotNull(userRepository.findByEmail("ceyda@example.com"))
        assertTrue(passwordEncoder.matches(password, user.passwordHash))
    }

    @Test
    fun `several invalid fields report the name error first`() {
        register(body(name = "", email = "bad", password = "short")).andExpectError(400, "Name must be 1-100 characters")
    }

    @Test
    fun `registration without accepting the terms returns 400`() {
        register("""{"name": "Ceyda", "email": "ceyda@example.com", "password": "password123"}""")
            .andExpectError(400, "You must accept the terms of use")
        register("""{"name": "Ceyda", "email": "ceyda@example.com", "password": "password123", "acceptTerms": false}""")
            .andExpectError(400, "You must accept the terms of use")
    }

    @Test
    fun `accepting the terms is recorded`() {
        register(body()).andExpect { status { isCreated() } }
        assertNotNull(assertNotNull(userRepository.findByEmail("ceyda@example.com")).termsAcceptedAt)
    }

    @Test
    fun `invalid request is not saved`() {
        register(body(email = "not-an-email")).andExpect { status { isBadRequest() } }
        assertEquals(0, userRepository.count())
    }

    @Test
    fun `malformed JSON returns 400`() {
        register("""{"name": "Ceyda", """).andExpectError(400, "Request body is invalid")
    }

    @Test
    fun `missing field returns 400`() {
        register("""{"name": "Ceyda", "email": "ceyda@example.com"}""").andExpectError(400, "Request body is invalid")
    }

    @Test
    fun `null field returns 400`() {
        register("""{"name": null, "email": "ceyda@example.com", "password": "password123"}""")
            .andExpectError(400, "Request body is invalid")
    }

    @Test
    fun `empty body returns 400`() {
        register("").andExpectError(400, "Request body is invalid")
    }
}
