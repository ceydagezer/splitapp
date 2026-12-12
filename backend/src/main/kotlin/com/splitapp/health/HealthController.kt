package com.splitapp.health

import com.splitapp.common.ApiTags
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

// A controller is the "front door" of the API: it receives HTTP requests and returns responses.
// @RestController = whatever a function returns is turned into JSON automatically.
@Tag(name = ApiTags.HEALTH)
@RestController
class HealthController {

    // GET /health -> {"status":"ok"}
    @GetMapping("/health")
    fun health(): Map<String, String> = mapOf("status" to "ok")
}
