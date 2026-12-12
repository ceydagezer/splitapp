package com.splitapp.finance

import com.splitapp.common.ApiTags
import com.splitapp.security.userId
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@Tag(name = ApiTags.BILLS)
@RestController
@RequestMapping("/groups/{groupId}/bills")
class BillController(private val billService: BillService) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @Valid @RequestBody request: BillRequest): BillResponse =
        billService.create(groupId, jwt.userId(), request)

    @GetMapping
    fun list(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long): List<BillResponse> =
        billService.list(groupId, jwt.userId())

    @GetMapping("/{billId}")
    fun get(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable billId: Long): BillResponse =
        billService.get(groupId, jwt.userId(), billId)

    @PutMapping("/{billId}")
    fun update(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable groupId: Long,
        @PathVariable billId: Long,
        @Valid @RequestBody request: BillRequest,
    ): BillResponse = billService.update(groupId, jwt.userId(), billId, request)

    @PostMapping("/{billId}/pause")
    fun pause(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable billId: Long): BillResponse =
        billService.pause(groupId, jwt.userId(), billId)

    @PostMapping("/{billId}/resume")
    fun resume(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable billId: Long): BillResponse =
        billService.resume(groupId, jwt.userId(), billId)

    @DeleteMapping("/{billId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable billId: Long) =
        billService.delete(groupId, jwt.userId(), billId)
}
