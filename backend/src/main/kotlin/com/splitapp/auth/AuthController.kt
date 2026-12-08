package com.splitapp.auth

import com.splitapp.user.UserResponse
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// HTTP only: read JSON, validate it, call the service, return 201 + JSON.
// Errors (invalid data, email taken) are turned into responses by GlobalExceptionHandler.
@RestController
@RequestMapping("/auth")
class AuthController(private val authService: AuthService) {

    // @RequestBody: build a RegisterRequest from the JSON body.
    // @Valid: run its Bean Validation rules first; on failure the service is never called.
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    fun register(@Valid @RequestBody request: RegisterRequest): UserResponse =
        authService.register(request)
}
