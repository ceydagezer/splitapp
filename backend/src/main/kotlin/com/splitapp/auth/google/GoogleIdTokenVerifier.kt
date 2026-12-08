package com.splitapp.auth.google

import com.splitapp.common.AppProperties
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.JwtTimestampValidator
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.stereotype.Component

// What we learn from a valid Google ID token.
data class GoogleIdentity(
    val subject: String,
    val email: String,
    val emailVerified: Boolean,
    val name: String?,
)

// The Android app signs the user in with Google (Credential Manager) and sends us the resulting ID token.
// We must verify it ourselves: anyone can send us a JSON string claiming to be someone.
interface GoogleIdTokenVerifier {
    val enabled: Boolean

    // Throws JwtException if the token is not a valid Google ID token for our app.
    fun verify(idToken: String): GoogleIdentity
}

@Component
class NimbusGoogleIdTokenVerifier(private val appProperties: AppProperties) : GoogleIdTokenVerifier {

    override val enabled: Boolean get() = appProperties.googleClientIds.isNotEmpty()

    // Google signs ID tokens with RSA keys published at this URL; the decoder downloads and caches them.
    // Created lazily so the app can start without network access.
    private val decoder by lazy {
        NimbusJwtDecoder.withJwkSetUri(GOOGLE_JWKS_URL).build().apply {
            setJwtValidator(
                DelegatingOAuth2TokenValidator(
                    JwtTimestampValidator(),     // not expired
                    { jwt: Jwt -> check(jwt.issuer?.toString() in GOOGLE_ISSUERS, "Wrong issuer") },
                    // "aud" must be one of OUR client ids: a token Google issued for another app is not valid here.
                    { jwt: Jwt -> check(jwt.audience.orEmpty().any { it in appProperties.googleClientIds }, "Wrong audience") },
                ),
            )
        }
    }

    override fun verify(idToken: String): GoogleIdentity {
        val jwt = decoder.decode(idToken)
        return GoogleIdentity(
            subject = jwt.subject ?: throw JwtException("No subject"),
            email = jwt.getClaimAsString("email")?.trim()?.lowercase() ?: throw JwtException("No email"),
            emailVerified = jwt.getClaim<Any>("email_verified")?.toString() == "true",
            name = jwt.getClaimAsString("name"),
        )
    }

    private fun check(ok: Boolean, message: String): OAuth2TokenValidatorResult =
        if (ok) OAuth2TokenValidatorResult.success()
        else OAuth2TokenValidatorResult.failure(OAuth2Error("invalid_token", message, null))

    private companion object {
        const val GOOGLE_JWKS_URL = "https://www.googleapis.com/oauth2/v3/certs"
        val GOOGLE_ISSUERS = setOf("accounts.google.com", "https://accounts.google.com")
    }
}
