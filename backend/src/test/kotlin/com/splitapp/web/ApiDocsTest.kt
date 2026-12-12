package com.splitapp.web

import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

// The API docs open without a token and describe the real endpoints.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ApiDocsTest(@Autowired private val mockMvc: MockMvc) {

    @Test
    fun `the OpenAPI description is public and lists the endpoints`() {
        mockMvc.get("/v3/api-docs").andExpect {
            status { isOk() }
            jsonPath("$.info.title") { value("SplitApp API") }
            jsonPath("$.components.securitySchemes.bearer.scheme") { value("bearer") }
            jsonPath("$.paths['/groups/{groupId}/shopping/checkout'].post") { exists() }
            jsonPath("$.paths['/groups/{groupId}/expenses'].post.tags[0]") { value("Expenses, payments & balances") }
            // The verified token is injected by Spring Security; it must not show up as an input field.
            jsonPath("$.paths['/groups/{groupId}/expenses'].post.parameters[*].name") { value(not(hasItem("jwt"))) }
            // Kotlin nullability reaches the docs: non-null fields are required, nullable ones optional.
            jsonPath("$.components.schemas.ExpenseRequest.required") { value(hasItem("amount")) }
            jsonPath("$.components.schemas.ExpenseRequest.required") { value(hasItem("split")) }
            jsonPath("$.components.schemas.ExpenseRequest.required") { value(not(hasItem("note"))) }
            // Web pages for email links are not part of the API.
            jsonPath("$.paths['/account-deletion']") { doesNotExist() }
        }
    }

    @Test
    fun `the Swagger UI page is public`() {
        mockMvc.get("/swagger-ui/index.html").andExpect { status { isOk() } }
    }
}
