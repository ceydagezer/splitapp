package com.splitapp.account

import com.splitapp.auth.google.GoogleIdTokenVerifier
import com.splitapp.auth.google.GoogleIdentity
import com.splitapp.auth.session.RefreshTokenRepository
import com.splitapp.mail.RecordingEmailConfig
import com.splitapp.mail.RecordingEmailSender
import com.splitapp.user.UserRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.json.JsonCompareMode
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

// Integration tests for email verification, password reset, profile, preferences,
// account deletion and Google sign-in. Emails are captured by RecordingEmailSender.
// GoogleIdTokenVerifier is replaced by a Mockito mock: tests can't get real Google tokens.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@Import(RecordingEmailConfig::class)
class AccountFlowTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val emails: RecordingEmailSender,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val refreshTokenRepository: RefreshTokenRepository,
) {
    @MockitoBean
    private lateinit var google: GoogleIdTokenVerifier

    private val json = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        emails.sent.clear()
        Mockito.`when`(google.enabled).thenReturn(true)
    }

    private data class Account(val email: String, val accessToken: String, val refreshToken: String, val id: Long)

    private fun uniqueEmail() = "user-${UUID.randomUUID()}@example.com"

    private fun send(method: String, path: String, body: String? = null, token: String? = null): ResultActionsDsl {
        val setup: org.springframework.test.web.servlet.MockHttpServletRequestDsl.() -> Unit = {
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = body
            }
            if (token != null) header("Authorization", "Bearer $token")
        }
        return when (method) {
            "GET" -> mockMvc.get(path, dsl = setup)
            "POST" -> mockMvc.post(path, dsl = setup)
            "PUT" -> mockMvc.put(path, dsl = setup)
            "PATCH" -> mockMvc.patch(path, dsl = setup)
            "DELETE" -> mockMvc.delete(path, dsl = setup)
            else -> error(method)
        }
    }

    private fun ResultActionsDsl.json(): Map<*, *> = json.readValue(andReturn().response.contentAsString, Map::class.java)

    private fun ResultActionsDsl.andExpectError(status: Int, message: String) = andExpect {
        status { isEqualTo(status) }
        content { json("""{"error":"$message"}""", JsonCompareMode.STRICT) }
    }

    private fun register(email: String = uniqueEmail(), password: String = "password123"): Account {
        val body = send("POST", "/auth/register", """{"name":"Ceyda","email":"$email","password":"$password","acceptTerms":true}""")
            .andExpect { status { isCreated() } }.json()
        val user = body["user"] as Map<*, *>
        return Account(email, body["accessToken"] as String, body["refreshToken"] as String, (user["id"] as Number).toLong())
    }

    // --- email verification ---

    @Test
    fun `registration sends a verification email and the link verifies the address once`() {
        val account = register()
        val token = assertNotNull(emails.lastTokenFor(account.email))

        send("POST", "/auth/verify-email", """{"token":"$token"}""").andExpect { status { isNoContent() } }
        send("GET", "/me", token = account.accessToken).andExpect { jsonPath("$.emailVerified") { value(true) } }

        // Single use.
        send("POST", "/auth/verify-email", """{"token":"$token"}""").andExpectError(400, "This link is invalid or has expired")
    }

    @Test
    fun `a random verification token is rejected`() {
        send("POST", "/auth/verify-email", """{"token":"nope"}""").andExpectError(400, "This link is invalid or has expired")
    }

    @Test
    fun `resending verification right away is rate limited`() {
        val account = register()
        send("POST", "/me/email-verification", token = account.accessToken)
            .andExpectError(429, "Too many attempts, please try again later")
    }

    // --- password reset ---

    @Test
    fun `password reset for an unknown email returns 202 and sends nothing`() {
        send("POST", "/auth/password-reset/request", """{"email":"${uniqueEmail()}"}""").andExpect { status { isAccepted() } }
        assertEquals(0, emails.sent.size)
    }

    @Test
    fun `password reset changes the password and signs out every session`() {
        val account = register()
        send("POST", "/auth/password-reset/request", """{"email":"${account.email.uppercase()}"}""").andExpect { status { isAccepted() } }
        val token = assertNotNull(emails.lastTokenFor(account.email))

        send("POST", "/auth/password-reset/confirm", """{"token":"$token","newPassword":"brand-new-pass"}""")
            .andExpect { status { isNoContent() } }

        send("POST", "/auth/refresh", """{"refreshToken":"${account.refreshToken}"}""")
            .andExpectError(401, "Session expired, please sign in again")
        send("POST", "/auth/login", """{"email":"${account.email}","password":"password123"}""").andExpect { status { isUnauthorized() } }
        send("POST", "/auth/login", """{"email":"${account.email}","password":"brand-new-pass"}""").andExpect { status { isOk() } }
        // The link can't be used twice.
        send("POST", "/auth/password-reset/confirm", """{"token":"$token","newPassword":"another-pass-1"}""")
            .andExpectError(400, "This link is invalid or has expired")
    }

    @Test
    fun `password reset applies the password rules`() {
        val account = register()
        send("POST", "/auth/password-reset/request", """{"email":"${account.email}"}""")
        val token = assertNotNull(emails.lastTokenFor(account.email))

        send("POST", "/auth/password-reset/confirm", """{"token":"$token","newPassword":"short"}""")
            .andExpectError(400, "Password must be at least 8 characters")
    }

    // --- change password ---

    @Test
    fun `changing the password needs the current one`() {
        val account = register()
        send("POST", "/me/password", """{"currentPassword":"wrong-one","newPassword":"brand-new-pass"}""", account.accessToken)
            .andExpectError(403, "Current password is incorrect")

        send("POST", "/me/password", """{"currentPassword":"password123","newPassword":"brand-new-pass"}""", account.accessToken)
            .andExpect { status { isNoContent() } }
        send("POST", "/auth/refresh", """{"refreshToken":"${account.refreshToken}"}""").andExpect { status { isUnauthorized() } }
    }

    // --- profile ---

    @Test
    fun `profile can be updated partially`() {
        val account = register()
        send(
            "PATCH", "/me",
            """{"name":"  Ceyda G  ","username":"Ceyda.G","locale":"en","timeZone":"Europe/Berlin",
               "avatar":{"skin":2,"hair":3,"hairColor":"#aa0000","outfitColor":"#00AA00","accessory":1}}""",
            account.accessToken,
        ).andExpect {
            status { isOk() }
            jsonPath("$.name") { value("Ceyda G") }
            jsonPath("$.username") { value("ceyda.g") }
            jsonPath("$.locale") { value("en") }
            jsonPath("$.timeZone") { value("Europe/Berlin") }
            jsonPath("$.avatar.hairColor") { value("#AA0000") }
        }
        // Fields that are not sent stay the same.
        send("PATCH", "/me", """{"locale":"tr"}""", account.accessToken).andExpect {
            jsonPath("$.name") { value("Ceyda G") }
            jsonPath("$.locale") { value("tr") }
        }
    }

    @Test
    fun `username must be unique and well formed`() {
        val first = register()
        val second = register()
        send("PATCH", "/me", """{"username":"taken_name"}""", first.accessToken).andExpect { status { isOk() } }

        send("PATCH", "/me", """{"username":"TAKEN_NAME"}""", second.accessToken).andExpectError(409, "Username is already taken")
        send("PATCH", "/me", """{"username":"a b"}""", second.accessToken)
            .andExpectError(400, "Username must be 3-30 characters: letters, digits, _ or .")
    }

    @Test
    fun `invalid profile values are rejected`() {
        val account = register()
        send("PATCH", "/me", """{"timeZone":"Mars/Base"}""", account.accessToken).andExpectError(400, "Unknown time zone")
        send("PATCH", "/me", """{"locale":"de"}""", account.accessToken).andExpectError(400, "Language must be tr or en")
        send("PATCH", "/me", """{"name":"   "}""", account.accessToken).andExpectError(400, "Name must be 1-100 characters")
    }

    @Test
    fun `preferences are saved and quiet hours need both ends`() {
        val account = register()
        val prefs = """{"notifyExpenses":true,"notifyPayments":false,"notifyTasks":true,"notifyShopping":false,
            "notifyInvites":true,"quietHoursStart":"22:00","quietHoursEnd":"07:30","showEmailToGroups":true}"""
        send("PUT", "/me/preferences", prefs, account.accessToken).andExpect { status { isOk() } }
        send("GET", "/me/preferences", token = account.accessToken).andExpect {
            jsonPath("$.notifyPayments") { value(false) }
            jsonPath("$.quietHoursStart") { value("22:00:00") }
            jsonPath("$.showEmailToGroups") { value(true) }
        }

        val half = prefs.replace(""""quietHoursEnd":"07:30",""", "")
        send("PUT", "/me/preferences", half, account.accessToken).andExpectError(400, "Quiet hours need both a start and an end time")
    }

    @Test
    fun `profile endpoints need a signed-in user`() {
        send("GET", "/me/preferences").andExpect { status { isUnauthorized() } }
        send("PATCH", "/me", """{"name":"x"}""").andExpect { status { isUnauthorized() } }
    }

    // --- account deletion ---

    @Test
    fun `deleting the account needs the confirmation word and the password`() {
        val account = register()
        send("DELETE", "/me", """{"confirm":"yes","password":"password123"}""", account.accessToken)
            .andExpectError(400, "Type DELETE to confirm")
        send("DELETE", "/me", """{"confirm":"DELETE","password":"wrong-pass"}""", account.accessToken)
            .andExpectError(403, "Password is incorrect")
        assertNotNull(userRepository.findByEmail(account.email))
    }

    @Test
    fun `deleted account and its sessions are gone`() {
        val account = register()
        send("DELETE", "/me", """{"confirm":"DELETE","password":"password123"}""", account.accessToken)
            .andExpect { status { isNoContent() } }

        assertNull(userRepository.findByEmail(account.email))
        assertEquals(0, refreshTokenRepository.findAll().count { it.userId == account.id })
        // The access token is still validly signed for a few minutes, but the account no longer exists.
        send("GET", "/me", token = account.accessToken).andExpectError(401, "Session expired, please sign in again")
        send("POST", "/auth/login", """{"email":"${account.email}","password":"password123"}""").andExpect { status { isUnauthorized() } }
    }

    // --- Google sign-in ---

    private fun googleSaysValid(token: String, subject: String, email: String, verified: Boolean = true) {
        Mockito.`when`(google.verify(token)).thenReturn(GoogleIdentity(subject, email, verified, "Google User"))
    }

    @Test
    fun `Google sign-in creates a verified account without a password, then signs in again`() {
        val email = uniqueEmail()
        googleSaysValid("t1", "google-sub-1", email)

        send("POST", "/auth/google", """{"idToken":"t1"}""").andExpectError(400, "You must accept the terms of use")
        val first = send("POST", "/auth/google", """{"idToken":"t1","acceptTerms":true}""").andExpect {
            status { isOk() }
            jsonPath("$.user.emailVerified") { value(true) }
            jsonPath("$.user.hasPassword") { value(false) }
        }.json()

        // Second time: same user, no terms needed.
        val second = send("POST", "/auth/google", """{"idToken":"t1"}""").andExpect { status { isOk() } }.json()
        assertEquals((first["user"] as Map<*, *>)["id"], (second["user"] as Map<*, *>)["id"])

        // A Google-only account can't sign in with a password.
        send("POST", "/auth/login", """{"email":"$email","password":"anything-at-all"}""").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `Google sign-in links to an existing account with the same email`() {
        val account = register()
        googleSaysValid("t2", "google-sub-2", account.email)

        send("POST", "/auth/google", """{"idToken":"t2"}""").andExpect {
            status { isOk() }
            jsonPath("$.user.id") { value(account.id) }
            jsonPath("$.user.emailVerified") { value(true) }
        }
    }

    @Test
    fun `invalid or unverified Google tokens are rejected`() {
        Mockito.`when`(google.verify("bad")).thenThrow(BadJwtException("bad signature"))
        send("POST", "/auth/google", """{"idToken":"bad","acceptTerms":true}""").andExpectError(401, "Google sign-in failed")

        googleSaysValid("t3", "google-sub-3", uniqueEmail(), verified = false)
        send("POST", "/auth/google", """{"idToken":"t3","acceptTerms":true}""").andExpectError(401, "Google account email is not verified")
    }

    @Test
    fun `Google sign-in answers 503 when it is not configured`() {
        Mockito.`when`(google.enabled).thenReturn(false)
        send("POST", "/auth/google", """{"idToken":"x","acceptTerms":true}""").andExpectError(503, "Google sign-in is not configured")
    }
}
