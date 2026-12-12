package com.splitapp.common

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import io.swagger.v3.oas.models.tags.Tag
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

// The header of the API docs at /swagger-ui.html. springdoc finds the endpoints by itself (it reads
// the controllers and DTOs); this only adds a title and tells it how we authenticate, which puts an
// "Authorize" button on the page: paste an access token once and every "Try it out" sends it.
@Configuration
class OpenApiConfig {

    @Bean
    fun openApi(): OpenAPI = OpenAPI()
        .info(
            Info()
                .title("SplitApp API")
                .version("0.1.0")
                .description(
                    """
                    Backend of SplitApp, a shared-living app: groups, expenses, bills, chores and a shopping list.

                    **How to try it:** call `POST /auth/register` or `POST /auth/login`, copy `accessToken` from the
                    response, press **Authorize** and paste it. Tokens last 15 minutes.

                    **Money** is always an integer in the currency's minor unit: 125.50 TL is `12550`.
                    **Errors** always look like `{"error": "message"}`.
                    """.trimIndent(),
                ),
        )
        .components(Components().addSecuritySchemes(BEARER, SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
        // Applies to every operation; the public ones (sign-up, login...) simply work without it.
        .addSecurityItem(SecurityRequirement().addList(BEARER))
        // Sections in the order a new user meets them (otherwise the order is whatever springdoc finds first).
        .tags(ApiTags.ORDER.map { (name, description) -> Tag().name(name).description(description) })

    companion object {
        const val BEARER = "bearer"
    }
}

// Section names on the docs page; each controller says which one it belongs to with @Tag(name = ...).
object ApiTags {
    const val AUTH = "Sign-up & sign-in"
    const val ACCOUNT = "My account"
    const val GROUPS = "Groups & members"
    const val INVITATIONS = "Joining a group"
    const val MONEY = "Expenses, payments & balances"
    const val BILLS = "Recurring bills"
    const val TASKS = "Tasks"
    const val CHORES = "Rotating chores"
    const val SHOPPING = "Shopping list"
    const val HEALTH = "Health"

    val ORDER = listOf(
        AUTH to "Public: get an access token here first.",
        ACCOUNT to "Profile, preferences, password, account deletion.",
        GROUPS to "Create a group, manage roles, invite links.",
        INVITATIONS to "The invited person's side: preview, accept, decline.",
        MONEY to "Amounts in minor units (12550 = 125.50 TL).",
        BILLS to "Turned into an expense on every due date.",
        TASKS to "One-off jobs and the done/missed scoreboard.",
        CHORES to "Recurring jobs that rotate between members.",
        SHOPPING to "The shared list; checkout turns a receipt into an expense.",
        HEALTH to "Public: is the server up?",
    )
}
