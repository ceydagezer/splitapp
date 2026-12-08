package com.splitapp.security

import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.stereotype.Component
import java.time.Clock

// Creates short-lived access tokens (JWT). A JWT is a signed JSON document:
//   header.payload.signature   e.g. {"alg":"HS256"} . {"sub":"42","exp":...} . <HMAC signature>
// Anyone can read the payload, but only the server (which knows the secret) can create a valid signature,
// so the server can trust "sub" without a database lookup.
@Component
class TokenIssuer(
    private val jwtEncoder: JwtEncoder,
    private val jwtProperties: JwtProperties,
    private val clock: Clock,
) {
    val accessTokenTtlSeconds: Long get() = jwtProperties.accessTokenTtl.seconds

    fun createAccessToken(userId: Long): String {
        val now = clock.instant()
        val claims = JwtClaimsSet.builder()
            .issuer(ISSUER)
            .subject(userId.toString())
            .issuedAt(now)
            .expiresAt(now.plus(jwtProperties.accessTokenTtl))
            .build()
        val header = JwsHeader.with(MacAlgorithm.HS256).build()
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).tokenValue
    }

    companion object {
        const val ISSUER = "splitapp"
    }
}
