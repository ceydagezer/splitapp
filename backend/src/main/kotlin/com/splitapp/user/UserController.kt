package com.splitapp.user

import com.splitapp.common.InvalidRefreshTokenException
import com.splitapp.security.userId
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class UserController(private val userRepository: UserRepository) {

    // Reaching this method means Spring Security already verified the token.
    // @AuthenticationPrincipal hands us that verified token; its "sub" is the user id.
    @GetMapping("/me")
    fun me(@AuthenticationPrincipal jwt: Jwt): UserResponse =
        userRepository.findById(jwt.userId())
            // A valid token for a user that no longer exists (account deleted): treat as signed out.
            .orElseThrow { InvalidRefreshTokenException() }
            .toResponse()
}
