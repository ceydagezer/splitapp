package com.splitapp.security

import com.nimbusds.jose.jwk.source.ImmutableSecret
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.AccessDeniedHandler
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

// Who may call what. Every HTTP request passes through the SecurityFilterChain before reaching a controller.
@Configuration
@EnableConfigurationProperties(JwtProperties::class)
class SecurityConfig(private val jwtProperties: JwtProperties) {

    private val log = LoggerFactory.getLogger(javaClass)

    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http {
            // CSRF protects cookie-based browser sessions. This API uses Bearer tokens sent by the app,
            // which a malicious website can't attach automatically, so CSRF protection isn't needed.
            csrf { disable() }
            // No server-side HTTP session: every request proves who it is with its own token.
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
            authorizeHttpRequests {
                authorize("/health", permitAll)
                authorize(HttpMethod.POST, "/auth/register", permitAll)
                authorize(HttpMethod.POST, "/auth/login", permitAll)
                authorize(HttpMethod.POST, "/auth/google", permitAll)
                authorize(HttpMethod.POST, "/auth/refresh", permitAll)
                authorize(HttpMethod.POST, "/auth/logout", permitAll)
                authorize(HttpMethod.POST, "/auth/verify-email", permitAll)
                authorize(HttpMethod.POST, "/auth/password-reset/**", permitAll)
                // Web pages opened from email links (they only call the public endpoints above).
                authorize(HttpMethod.GET, "/verify-email", permitAll)
                authorize(HttpMethod.GET, "/reset-password", permitAll)
                authorize(HttpMethod.GET, "/account-deletion", permitAll)
                // API docs (OpenApiConfig). Reading them needs no token; trying an endpoint in them still does.
                // With API_DOCS_ENABLED=false these paths simply don't exist (404).
                authorize(HttpMethod.GET, "/v3/api-docs/**", permitAll)
                authorize(HttpMethod.GET, "/swagger-ui/**", permitAll)
                authorize(HttpMethod.GET, "/swagger-ui.html", permitAll)
                authorize("/error", permitAll)
                // Default: deny unless signed in. New endpoints are protected unless we open them on purpose.
                authorize(anyRequest, authenticated)
            }
            // Read "Authorization: Bearer <JWT>", verify signature + expiry with the JwtDecoder below.
            oauth2ResourceServer {
                jwt { }
                authenticationEntryPoint = jsonAuthenticationEntryPoint()
            }
            exceptionHandling {
                authenticationEntryPoint = jsonAuthenticationEntryPoint()
                accessDeniedHandler = jsonAccessDeniedHandler()
            }
        }
        return http.build()
    }

    // 401 in our {"error": "..."} format instead of Spring's default empty body.
    private fun jsonAuthenticationEntryPoint() = AuthenticationEntryPoint { _, response, _ ->
        writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "Authentication required")
    }

    private fun jsonAccessDeniedHandler() = AccessDeniedHandler { _, response, _ ->
        writeError(response, HttpServletResponse.SC_FORBIDDEN, "Access denied")
    }

    private fun writeError(response: HttpServletResponse, status: Int, message: String) {
        response.status = status
        response.contentType = "application/json"
        response.characterEncoding = "UTF-8"
        response.writer.write("""{"error":"$message"}""")
    }

    private val signingKey: SecretKey by lazy {
        val bytes = if (jwtProperties.secret.isBlank()) {
            log.warn("JWT_SECRET is not set: using a random key. Tokens will not survive a restart. Never do this in production.")
            ByteArray(32).also { SecureRandom().nextBytes(it) }
        } else {
            Base64.getDecoder().decode(jwtProperties.secret)
        }
        require(bytes.size >= 32) { "JWT_SECRET must be at least 32 bytes (256 bits) after Base64 decoding" }
        SecretKeySpec(bytes, "HmacSHA256")
    }

    @Bean
    fun jwtDecoder(): JwtDecoder =
        NimbusJwtDecoder.withSecretKey(signingKey).macAlgorithm(MacAlgorithm.HS256).build().apply {
            // Checks expiry ("exp") and that the token was issued by us ("iss").
            setJwtValidator(JwtValidators.createDefaultWithIssuer(TokenIssuer.ISSUER))
        }

    @Bean
    fun jwtEncoder(): JwtEncoder = NimbusJwtEncoder(ImmutableSecret(signingKey))

    // Cost 12 = bcrypt repeats its work 2^12 times. Higher is slower to crack but also slower to log in.
    @Bean
    fun passwordEncoder(): PasswordEncoder = BCryptPasswordEncoder(12)
}
