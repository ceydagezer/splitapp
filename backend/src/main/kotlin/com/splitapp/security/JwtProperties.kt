package com.splitapp.security

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

// Settings under `splitapp.jwt` in application.yml, bound to a typed object.
@ConfigurationProperties("splitapp.jwt")
data class JwtProperties(
    // Base64-encoded HMAC key, at least 32 bytes. Comes from the JWT_SECRET environment variable,
    // never from the code. Empty = generate a random key at startup (fine for local development only:
    // every restart signs everyone out).
    val secret: String = "",
    val accessTokenTtl: Duration = Duration.ofMinutes(15),
    val refreshTokenTtl: Duration = Duration.ofDays(30),
)
