package com.splitapp.common

import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.json.JsonCompareMode
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

// No Spring context here: standaloneSetup wires only the controller and advice we pass in.
// That lets us use a throwaway controller that exists only in this test and never in the real app.
class GlobalExceptionHandlerTest {

    // Nested inside a test class, so Spring Boot's test scanning skips it: it never
    // shows up in @SpringBootTest contexts, only here.
    @RestController
    class ThrowingController {
        @GetMapping("/test/email-already-exists")
        fun throwEmailAlreadyExists() {
            throw EmailAlreadyExistsException()
        }
    }

    private val mockMvc: MockMvc = MockMvcBuilders
        .standaloneSetup(ThrowingController())
        .setControllerAdvice(GlobalExceptionHandler())
        .build()

    @Test
    fun `EmailAlreadyExistsException returns 409 with error body`() {
        mockMvc.get("/test/email-already-exists").andExpect {
            status { isConflict() }
            content { contentTypeCompatibleWith(MediaType.APPLICATION_JSON) }
            // STRICT: the body must be exactly this JSON, with no extra fields
            content { json("""{"error":"Email already exists"}""", JsonCompareMode.STRICT) }
        }
    }
}
