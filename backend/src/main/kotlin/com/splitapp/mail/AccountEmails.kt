package com.splitapp.mail

import com.splitapp.common.AppProperties
import com.splitapp.user.User
import org.springframework.stereotype.Component
import java.net.URLEncoder

// Texts of the account emails, in the user's language (Turkish or English).
@Component
class AccountEmails(
    private val emailSender: EmailSender,
    private val appProperties: AppProperties,
) {
    fun sendVerification(user: User, rawToken: String) {
        val link = link("/verify-email", rawToken)
        if (user.locale == "en") {
            emailSender.send(user.email, "Confirm your SplitApp email", """
                Hi ${user.name},

                Please confirm your email address by opening this link (valid for 24 hours):
                $link

                If you didn't create a SplitApp account, you can ignore this email.
            """.trimIndent())
        } else {
            emailSender.send(user.email, "SplitApp e-posta adresini doğrula", """
                Merhaba ${user.name},

                E-posta adresini doğrulamak için bu bağlantıyı aç (24 saat geçerli):
                $link

                Bir SplitApp hesabı oluşturmadıysan bu e-postayı yok sayabilirsin.
            """.trimIndent())
        }
    }

    fun sendPasswordReset(user: User, rawToken: String) {
        val link = link("/reset-password", rawToken)
        if (user.locale == "en") {
            emailSender.send(user.email, "Reset your SplitApp password", """
                Hi ${user.name},

                Open this link to choose a new password (valid for 30 minutes):
                $link

                If you didn't ask for this, ignore this email: your password stays the same.
            """.trimIndent())
        } else {
            emailSender.send(user.email, "SplitApp şifreni sıfırla", """
                Merhaba ${user.name},

                Yeni bir şifre belirlemek için bu bağlantıyı aç (30 dakika geçerli):
                $link

                Bu isteği sen yapmadıysan bu e-postayı yok say: şifren değişmez.
            """.trimIndent())
        }
    }

    private fun link(path: String, rawToken: String) =
        "${appProperties.publicBaseUrl.trimEnd('/')}$path?token=${URLEncoder.encode(rawToken, Charsets.UTF_8)}"
}
