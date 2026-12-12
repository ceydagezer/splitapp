package com.splitapp.shopping

import com.splitapp.common.ApiTags
import com.splitapp.common.PageResponse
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
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@Tag(name = ApiTags.SHOPPING)
@RestController
@RequestMapping("/groups/{groupId}/shopping")
class ShoppingController(private val shoppingService: ShoppingService) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun add(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @Valid @RequestBody request: ShoppingItemRequest): ShoppingItemResponse =
        shoppingService.add(groupId, jwt.userId(), request)

    // The list itself: everything still needed, in market order.
    @GetMapping
    fun needed(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long): List<ShoppingItemResponse> =
        shoppingService.needed(groupId, jwt.userId())

    // History: ?page=0&size=20
    @GetMapping("/bought")
    fun bought(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable groupId: Long,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): PageResponse<ShoppingItemResponse> = shoppingService.bought(groupId, jwt.userId(), page, size)

    @PostMapping("/checkout")
    @ResponseStatus(HttpStatus.CREATED)
    fun checkout(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @Valid @RequestBody request: CheckoutRequest): CheckoutResponse =
        shoppingService.checkout(groupId, jwt.userId(), request)

    @PutMapping("/{itemId}")
    fun update(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable groupId: Long,
        @PathVariable itemId: Long,
        @Valid @RequestBody request: ShoppingItemRequest,
    ): ShoppingItemResponse = shoppingService.update(groupId, jwt.userId(), itemId, request)

    // Tick off / untick.
    @PostMapping("/{itemId}/bought")
    fun markBought(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable itemId: Long): ShoppingItemResponse =
        shoppingService.markBought(groupId, jwt.userId(), itemId)

    @DeleteMapping("/{itemId}/bought")
    fun undoBought(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable itemId: Long): ShoppingItemResponse =
        shoppingService.undoBought(groupId, jwt.userId(), itemId)

    @DeleteMapping("/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable itemId: Long) =
        shoppingService.delete(groupId, jwt.userId(), itemId)
}
