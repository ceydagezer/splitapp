package com.splitapp.common

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import java.time.Clock

// General settings under `splitapp` in application.yml.
@ConfigurationProperties("splitapp")
data class AppProperties(
    // Where this server is reachable from the internet; used to build links in emails.
    val publicBaseUrl: String = "http://localhost:8080",
    val mailFrom: String = "SplitApp <no-reply@splitapp.local>",
    // OAuth client ids allowed to sign in with Google (the Android and web client ids).
    // Empty = Google sign-in is switched off.
    val googleClientIds: List<String> = emptyList(),
)

@Configuration
@EnableConfigurationProperties(AppProperties::class)
// Lets @Scheduled methods run (the hourly recurring bill run).
@EnableScheduling
class AppConfig {

    // Code asks for a Clock instead of calling Instant.now() directly,
    // so tests can replace it and check things like "this token has expired".
    @Bean
    fun clock(): Clock = Clock.systemUTC()
}
