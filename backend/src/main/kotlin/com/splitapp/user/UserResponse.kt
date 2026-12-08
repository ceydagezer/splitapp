package com.splitapp.user

// What the API sends back about a user: {"id": 1, "name": "...", "email": "..."}
// It deliberately has no passwordHash, so the hash can never leak into JSON.
data class UserResponse(
    val id: Long,
    val name: String,
    val email: String,
)

// Only call this on a saved user: a saved user always has an id, so null here is a programming error.
fun User.toResponse() = UserResponse(
    id = checkNotNull(id) { "User has no id: was it saved?" },
    name = name,
    email = email,
)
