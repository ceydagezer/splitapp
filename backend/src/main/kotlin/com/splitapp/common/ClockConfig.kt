package com.splitapp.common

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

// Code asks for a Clock instead of calling Instant.now() directly,
// so tests can replace it and check things like "this token has expired".
@Configuration
class ClockConfig {
    @Bean
    fun clock(): Clock = Clock.systemUTC()
}
