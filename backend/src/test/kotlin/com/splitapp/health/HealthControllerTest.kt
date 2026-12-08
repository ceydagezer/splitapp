package com.splitapp.health

import com.splitapp.security.SecurityConfig
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

// @WebMvcTest starts only the web layer (controllers + JSON), not the whole app, so it's fast.
// MockMvc sends fake HTTP requests to our controllers without opening a real network port.
// @Import(SecurityConfig): the slice doesn't load @Configuration classes, so without this it would use
// Spring Security's defaults (everything locked) instead of our rules (/health is public).
@WebMvcTest(HealthController::class)
@Import(SecurityConfig::class)
class HealthControllerTest(@Autowired private val mockMvc: MockMvc) {

    @Test
    fun `GET health returns status ok`() {
        mockMvc.get("/health").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("ok") }
        }
    }
}
