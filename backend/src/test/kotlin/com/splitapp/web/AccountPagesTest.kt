package com.splitapp.web

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import kotlin.test.assertTrue

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AccountPagesTest(@Autowired private val mockMvc: MockMvc) {

    @Test
    fun `pages are public and carry security headers`() {
        for (path in listOf("/verify-email", "/reset-password", "/account-deletion")) {
            mockMvc.get(path).andExpect {
                status { isOk() }
                header { string("Content-Security-Policy", org.hamcrest.Matchers.containsString("default-src 'none'")) }
                header { string("Cache-Control", "no-store") }
            }
        }
    }

    @Test
    fun `a malicious token in the URL is never written into the page`() {
        val html = mockMvc.get("/verify-email?token=<script>alert(1)</script>")
            .andReturn().response.contentAsString
        assertTrue("alert(1)" !in html)
    }
}
