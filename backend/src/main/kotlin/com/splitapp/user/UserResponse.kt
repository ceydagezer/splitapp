package com.splitapp.user

// What the API sends back about a user: {"id": 1, "name": "...", "email": "..."}
// It deliberately has no passwordHash, so the hash can never leak into JSON.
data class UserResponse(
    val id: Long,
    val name: String,
    val email: String,
)
