package com.splitapp.mail

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.util.concurrent.CopyOnWriteArrayList

// Test double: keeps emails in memory instead of sending them, so tests can read the links inside.
class RecordingEmailSender : EmailSender {
    data class Sent(val to: String, val subject: String, val body: String)

    val sent = CopyOnWriteArrayList<Sent>()

    override fun send(to: String, subject: String, body: String) {
        sent += Sent(to, subject, body)
    }

    fun lastTo(email: String): Sent? = sent.lastOrNull { it.to == email }

    // The raw token from the "...?token=XYZ" link in the last email to this address.
    fun lastTokenFor(email: String): String? =
        lastTo(email)?.let { Regex("token=([A-Za-z0-9_-]+)").find(it.body)?.groupValues?.get(1) }
}

@TestConfiguration
class RecordingEmailConfig {
    @Bean
    @Primary
    fun recordingEmailSender() = RecordingEmailSender()
}
