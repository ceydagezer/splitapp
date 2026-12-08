package com.splitapp.auth

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder

// @Configuration + @Bean: "create this object once and let others ask for it in their constructor".
// AuthService depends on the PasswordEncoder interface, not on BCrypt directly.
@Configuration
class PasswordConfig {

    // Cost 12 = bcrypt repeats its work 2^12 times. Higher is slower to crack but also slower to log in.
    @Bean
    fun passwordEncoder(): PasswordEncoder = BCryptPasswordEncoder(12)
}
