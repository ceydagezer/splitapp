package com.splitapp.web

import io.swagger.v3.oas.annotations.Hidden
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

// Small web pages opened from links in emails, plus the public account-deletion page Google Play requires.
//
// Security notes:
// - Opening a page never changes anything. Email scanners open links automatically, so the action
//   only happens when the person presses the button (a POST to the JSON API).
// - The token is read by JavaScript from the address bar; it is never written into the HTML,
//   so a crafted token can't inject markup (XSS).
// - Content-Security-Policy only allows our own inline script and same-origin requests.
// Hidden from the API docs: these are web pages opened from email links, not API endpoints.
@Hidden
@RestController
class AccountPagesController {

    @GetMapping("/verify-email", produces = [MediaType.TEXT_HTML_VALUE])
    fun verifyEmailPage(): ResponseEntity<String> = page(
        title = "E-posta doğrulama · Email verification",
        body = """
            <h1>E-posta adresini doğrula</h1>
            <p class="en">Confirm your email address</p>
            <button id="go">Doğrula · Confirm</button>
            <p id="result" role="status"></p>
        """,
        script = """
            const token = new URLSearchParams(location.search).get('token') || '';
            document.getElementById('go').onclick = async () => {
              const r = await fetch('/auth/verify-email', {method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify({token})});
              document.getElementById('result').textContent = r.ok
                ? 'E-posta doğrulandı. Uygulamaya dönebilirsin. · Email verified.'
                : 'Bağlantı geçersiz veya süresi dolmuş. · This link is invalid or has expired.';
            };
        """,
    )

    @GetMapping("/reset-password", produces = [MediaType.TEXT_HTML_VALUE])
    fun resetPasswordPage(): ResponseEntity<String> = page(
        title = "Şifre sıfırlama · Reset password",
        body = """
            <h1>Yeni şifre belirle</h1>
            <p class="en">Choose a new password (at least 8 characters)</p>
            <label for="pw">Yeni şifre · New password</label>
            <input id="pw" type="password" autocomplete="new-password" minlength="8">
            <button id="go">Kaydet · Save</button>
            <p id="result" role="status"></p>
        """,
        script = """
            const token = new URLSearchParams(location.search).get('token') || '';
            document.getElementById('go').onclick = async () => {
              const newPassword = document.getElementById('pw').value;
              const r = await fetch('/auth/password-reset/confirm', {method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify({token, newPassword})});
              const data = r.ok ? null : await r.json().catch(() => ({}));
              document.getElementById('result').textContent = r.ok
                ? 'Şifren değişti. Uygulamada yeni şifrenle giriş yap. · Password changed.'
                : (data && data.error) || 'Bir hata oluştu. · Something went wrong.';
            };
        """,
    )

    // Required by Google Play: a public page explaining how to delete the account and its data,
    // reachable without installing the app.
    @GetMapping("/account-deletion", produces = [MediaType.TEXT_HTML_VALUE])
    fun accountDeletionPage(): ResponseEntity<String> = page(
        title = "SplitApp – Hesap silme · Account deletion",
        body = """
            <h1>SplitApp hesabını silme</h1>
            <p>Uygulamada: <b>Profil → Hesap → Hesabı sil</b>. Onay için <code>DELETE</code> yazman ve şifreni girmen istenir.</p>
            <p>Uygulamaya erişimin yoksa, hesabına kayıtlı e-posta adresinden <a href="mailto:privacy@splitapp.example">privacy@splitapp.example</a>
               adresine "Hesap silme talebi" konulu bir e-posta gönder. Talep 30 gün içinde işlenir.</p>
            <h2>Silinen veriler</h2>
            <p>Ad, e-posta, kullanıcı adı, avatar, tercihler, oturumlar ve doğrulama bağlantıları kalıcı olarak silinir.
               Grup harcamalarında senin adına girilmiş kayıtlar, diğer üyelerin hesaplarının tutarlı kalması için
               "Silinmiş kullanıcı" olarak anonimleştirilir.</p>
            <hr>
            <h1 class="en-h">Deleting your SplitApp account</h1>
            <p>In the app: <b>Profile → Account → Delete account</b>. You will be asked to type <code>DELETE</code> and enter your password.</p>
            <p>Without access to the app, email <a href="mailto:privacy@splitapp.example">privacy@splitapp.example</a> from your account's
               email address with the subject "Account deletion request". Requests are handled within 30 days.</p>
            <p>Your name, email, username, avatar, preferences, sessions and verification links are deleted permanently.
               Shared expense records you created are anonymized as "Deleted user" so other members' balances stay correct.</p>
        """,
        script = "",
    )

    private fun page(title: String, body: String, script: String): ResponseEntity<String> {
        val html = """
            <!doctype html>
            <html lang="tr"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>$title</title>
            <style>
              body{font-family:system-ui,sans-serif;max-width:34rem;margin:3rem auto;padding:0 1.25rem;line-height:1.5;color:#1d2321}
              h1{font-size:1.4rem;margin-bottom:.25rem} .en{color:#5b6662;margin-top:0} .en-h{margin-top:2rem}
              input{display:block;width:100%;padding:.6rem;margin:.4rem 0 1rem;font-size:1rem;border:1px solid #b8c2be;border-radius:.4rem}
              button{background:#2f6f5e;color:#fff;border:0;border-radius:.4rem;padding:.65rem 1.2rem;font-size:1rem;cursor:pointer}
              @media (prefers-color-scheme: dark){body{background:#141917;color:#e3e9e6}.en{color:#9aa7a2}}
            </style></head>
            <body>$body<script>$script</script></body></html>
        """.trimIndent()
        return ResponseEntity.ok()
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'")
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header("Referrer-Policy", "no-referrer")
            .body(html)
    }
}
