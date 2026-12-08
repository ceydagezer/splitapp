package com.splitapp.mail

import com.splitapp.common.AppProperties
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.mail.SimpleMailMessage
import org.springframework.mail.javamail.JavaMailSender

// The rest of the app only knows this interface, not how emails are delivered.
interface EmailSender {
    fun send(to: String, subject: String, body: String)
}

// Real delivery over SMTP. Used when spring.mail.host is configured (MAIL_HOST env variable).
class SmtpEmailSender(
    private val mailSender: JavaMailSender,
    private val appProperties: AppProperties,
) : EmailSender {
    override fun send(to: String, subject: String, body: String) {
        val message = SimpleMailMessage().apply {
            from = appProperties.mailFrom
            setTo(to)
            setSubject(subject)
            text = body
        }
        mailSender.send(message)
    }
}

// Local development without an SMTP server: the email is written to the log instead.
// It contains sign-in links, so it must never be used on a real server (it only runs when no SMTP is set).
class LoggingEmailSender : EmailSender {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun send(to: String, subject: String, body: String) {
        log.warn("No SMTP server configured. Email NOT sent, logging it instead.\nTo: {}\nSubject: {}\n{}", to, subject, body)
    }
}

@Configuration
class EmailConfig {

    // application.yml always defines spring.mail.host (as "" when MAIL_HOST is unset), so we decide on
    // the value itself: a real host -> SMTP, empty -> log only.
    @Bean
    fun emailSender(
        @Value("\${spring.mail.host:}") host: String,
        mailSender: ObjectProvider<JavaMailSender>,
        appProperties: AppProperties,
    ): EmailSender =
        if (host.isBlank()) LoggingEmailSender()
        else SmtpEmailSender(mailSender.getObject(), appProperties)
}
