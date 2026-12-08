package com.splitapp.security

import org.springframework.security.oauth2.jwt.Jwt

// Our access tokens carry the user's id in the standard "sub" (subject) claim.
// Controllers receive the verified token with @AuthenticationPrincipal jwt: Jwt and call jwt.userId().
// We issue every token with a numeric "sub", so a missing or non-numeric one is a programming error.
fun Jwt.userId(): Long = checkNotNull(subject?.toLongOrNull()) { "Access token has no numeric subject" }
