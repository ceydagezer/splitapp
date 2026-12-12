package com.splitapp.finance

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

// Money inside a group. Like GroupController, every service call first checks that the caller
// is an active member of the group in the URL (GroupAccess); outsiders get 404.
@Tag(name = ApiTags.MONEY)
@RestController
@RequestMapping("/groups/{groupId}")
class FinanceController(
    private val expenseService: ExpenseService,
    private val settlementService: SettlementService,
    private val balanceService: BalanceService,
) {
    // --- expenses ---

    @PostMapping("/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    fun createExpense(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @Valid @RequestBody request: ExpenseRequest): ExpenseResponse =
        expenseService.create(groupId, jwt.userId(), request)

    // Newest first: ?page=0&size=20
    @GetMapping("/expenses")
    fun expenses(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable groupId: Long,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): PageResponse<ExpenseResponse> = expenseService.list(groupId, jwt.userId(), page, size)

    @GetMapping("/expenses/{expenseId}")
    fun expense(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable expenseId: Long): ExpenseResponse =
        expenseService.get(groupId, jwt.userId(), expenseId)

    @PutMapping("/expenses/{expenseId}")
    fun updateExpense(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable groupId: Long,
        @PathVariable expenseId: Long,
        @Valid @RequestBody request: ExpenseRequest,
    ): ExpenseResponse = expenseService.update(groupId, jwt.userId(), expenseId, request)

    @DeleteMapping("/expenses/{expenseId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteExpense(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable expenseId: Long) =
        expenseService.delete(groupId, jwt.userId(), expenseId)

    // --- payments between members ---

    @PostMapping("/settlements")
    @ResponseStatus(HttpStatus.CREATED)
    fun createSettlement(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @Valid @RequestBody request: SettlementRequest): SettlementResponse =
        settlementService.create(groupId, jwt.userId(), request)

    @GetMapping("/settlements")
    fun settlements(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable groupId: Long,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): PageResponse<SettlementResponse> = settlementService.list(groupId, jwt.userId(), page, size)

    @DeleteMapping("/settlements/{settlementId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteSettlement(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable settlementId: Long) =
        settlementService.delete(groupId, jwt.userId(), settlementId)

    // --- who owes whom ---

    @GetMapping("/balances")
    fun balances(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long): BalancesResponse =
        balanceService.balances(groupId, jwt.userId())
}
