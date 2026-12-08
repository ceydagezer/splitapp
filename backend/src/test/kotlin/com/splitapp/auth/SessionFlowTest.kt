package com.splitapp.auth

import com.splitapp.auth.session.RefreshTokenRepository
import com.splitapp.common.SecureTokens
import com.splitapp.security.TokenIssuer
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.json.JsonCompareMode
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.util.UUID
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// Integration test of the whole sign-in lifecycle: login -> /me -> refresh -> logout.
// Every test uses its own email because the login limiter keeps its counters in memory between tests.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SessionFlowTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val refreshTokenRepository: RefreshTokenRepository,
    @Autowired private val jwtEncoder: JwtEncoder,
) {
    private val json = JsonMapper.builder().build()

    private fun uniqueEmail() = "user-${UUID.randomUUID()}@example.com"

    private fun post(path: String, body: String): ResultActionsDsl =
        mockMvc.post(path) {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun register(email: String, password: String = "password123"): Map<*, *> {
        val response = post("/auth/register", """{"name":"Ceyda","email":"$email","password":"$password","acceptTerms":true}""")
            .andExpect { status { isCreated() } }
            .andReturn().response.contentAsString
        return json.readValue(response, Map::class.java)
    }

    private fun login(email: String, password: String): ResultActionsDsl =
        post("/auth/login", """{"email":"$email","password":"$password"}""")

    private fun refresh(refreshToken: String): ResultActionsDsl =
        post("/auth/refresh", """{"refreshToken":"$refreshToken"}""")

    private fun me(accessToken: String?): ResultActionsDsl =
        mockMvc.get("/me") { if (accessToken != null) header("Authorization", "Bearer $accessToken") }

    private fun ResultActionsDsl.andExpectError(status: Int, message: String) = andExpect {
        status { isEqualTo(status) }
        content { json("""{"error":"$message"}""", JsonCompareMode.STRICT) }
    }

    private fun ResultActionsDsl.body(): Map<*, *> =
        json.readValue(andReturn().response.contentAsString, Map::class.java)

    // --- login ---

    @Test
    fun `login with correct password returns tokens and the user`() {
        val email = uniqueEmail()
        register(email)

        login(" ${email.uppercase()} ", "password123").andExpect {
            status { isOk() }
            jsonPath("$.accessToken") { isString() }
            jsonPath("$.refreshToken") { isString() }
            jsonPath("$.user.email") { value(email) }
        }
    }

    @Test
    fun `wrong password and unknown email get the same 401 message`() {
        val email = uniqueEmail()
        register(email)

        login(email, "wrong-password").andExpectError(401, "Email or password is incorrect")
        login(uniqueEmail(), "password123").andExpectError(401, "Email or password is incorrect")
    }

    @Test
    fun `too many wrong passwords block further attempts with 429, even the correct one`() {
        val email = uniqueEmail()
        register(email)

        repeat(LoginAttemptLimiter.MAX_FAILURES) { login(email, "wrong-password").andExpect { status { isUnauthorized() } } }

        login(email, "password123").andExpectError(429, "Too many attempts, please try again later")
    }

    @Test
    fun `login with missing fields returns 400`() {
        post("/auth/login", """{"email":"","password":""}""").andExpectError(400, "Email and password are required")
    }

    // --- /me and access tokens ---

    @Test
    fun `me without a token returns 401`() {
        me(null).andExpectError(401, "Authentication required")
    }

    @Test
    fun `me with a valid access token returns the signed-in user`() {
        val email = uniqueEmail()
        val accessToken = register(email)["accessToken"] as String

        me(accessToken).andExpect {
            status { isOk() }
            jsonPath("$.email") { value(email) }
            jsonPath("$.passwordHash") { doesNotExist() }
        }
    }

    @Test
    fun `tampered access token is rejected`() {
        val accessToken = register(uniqueEmail())["accessToken"] as String
        // Change one character of the signature part.
        val tampered = accessToken.dropLast(2) + if (accessToken.takeLast(2) == "AA") "BB" else "AA"

        me(tampered).andExpectError(401, "Authentication required")
    }

    @Test
    fun `expired access token is rejected`() {
        val userId = ((register(uniqueEmail())["user"] as Map<*, *>)["id"] as Number).toLong()
        val past = Instant.now().minusSeconds(3600)
        val claims = JwtClaimsSet.builder()
            .issuer(TokenIssuer.ISSUER).subject(userId.toString())
            .issuedAt(past.minusSeconds(900)).expiresAt(past)
            .build()
        val expired = jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).tokenValue

        me(expired).andExpectError(401, "Authentication required")
    }

    @Test
    fun `token from another issuer is rejected`() {
        val userId = ((register(uniqueEmail())["user"] as Map<*, *>)["id"] as Number).toLong()
        val claims = JwtClaimsSet.builder()
            .issuer("someone-else").subject(userId.toString())
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600))
            .build()
        val foreign = jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).tokenValue

        me(foreign).andExpectError(401, "Authentication required")
    }

    @Test
    fun `unknown paths still require authentication`() {
        mockMvc.get("/admin/anything").andExpect { status { isUnauthorized() } }
    }

    // --- refresh tokens ---

    @Test
    fun `refresh token is stored only as a hash`() {
        val refreshToken = register(uniqueEmail())["refreshToken"] as String

        val stored = assertNotNull(refreshTokenRepository.findByTokenHash(SecureTokens.sha256(refreshToken)))
        assertNotEquals(refreshToken, stored.tokenHash)
        assertTrue(refreshTokenRepository.findAll().none { it.tokenHash == refreshToken })
    }

    @Test
    fun `refresh returns a new token pair and the old refresh token stops working`() {
        val first = register(uniqueEmail())
        val oldRefresh = first["refreshToken"] as String

        val second = refresh(oldRefresh).andExpect { status { isOk() } }.body()
        val newRefresh = second["refreshToken"] as String
        assertNotEquals(oldRefresh, newRefresh)
        me(second["accessToken"] as String).andExpect { status { isOk() } }

        // Reusing the old token is treated as theft: 401, and the whole session (family) is revoked,
        // so even the newest token no longer works.
        refresh(oldRefresh).andExpectError(401, "Session expired, please sign in again")
        refresh(newRefresh).andExpectError(401, "Session expired, please sign in again")
    }

    @Test
    fun `random refresh token is rejected`() {
        refresh(SecureTokens.random()).andExpectError(401, "Session expired, please sign in again")
    }

    @Test
    fun `logout revokes the refresh token`() {
        val refreshToken = register(uniqueEmail())["refreshToken"] as String

        post("/auth/logout", """{"refreshToken":"$refreshToken"}""").andExpect { status { isNoContent() } }

        refresh(refreshToken).andExpectError(401, "Session expired, please sign in again")
    }

    @Test
    fun `logout with an unknown token still returns 204`() {
        post("/auth/logout", """{"refreshToken":"${SecureTokens.random()}"}""").andExpect { status { isNoContent() } }
    }

    @Test
    fun `logging in on a second device does not affect the first session`() {
        val email = uniqueEmail()
        val firstDevice = register(email)["refreshToken"] as String
        login(email, "password123").andExpect { status { isOk() } }

        refresh(firstDevice).andExpect { status { isOk() } }
    }
}
