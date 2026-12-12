package com.splitapp.finance

import com.splitapp.group.MAX_GROUP_MEMBERS
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant
import java.time.LocalDate

// Every amount in this API is an integer in the currency's minor unit: 125.50 TL is sent as 12550.
// The app formats it for display (java.util.Currency knows TRY has 2 decimals, JPY has 0).

// --- requests ---

// Example: Ceyda paid 300.00 TL for groceries, shared equally by three members:
// {"description":"Market","amount":30000,"category":"GROCERIES","date":"2026-12-10",
//  "paidBy":[{"memberId":1}],"split":{"type":"EQUAL","parts":[{"memberId":1},{"memberId":2},{"memberId":3}]}}
class ExpenseRequest(
    description: String,
    @field:Min(1, message = AMOUNT_MESSAGE)
    @field:Max(MAX_AMOUNT, message = AMOUNT_MESSAGE)
    val amount: Long,
    val category: ExpenseCategory = ExpenseCategory.OTHER,
    val date: LocalDate,
    note: String? = null,
    @field:Size(min = 1, max = MAX_GROUP_MEMBERS, message = "Choose who paid")
    @field:Valid
    val paidBy: List<PayerInput>,
    @field:Valid
    val split: SplitInput,
) {
    @NotBlank(message = "Description must be 1-100 characters")
    @Size(max = 100, message = "Description must be 1-100 characters")
    val description: String = description.trim()

    @Size(max = 500, message = "Note can be at most 500 characters")
    val note: String? = note?.trim()?.ifEmpty { null }
}

// `amount` may be left out when there is a single payer: they paid everything.
class PayerInput(val memberId: Long, val amount: Long? = null)

// `value` per part depends on the split type: ignored for EQUAL, an amount for EXACT,
// basis points for PERCENTAGE (33.5% = 3350), a share count for SHARES.
class SplitInput(
    val type: SplitType,
    @field:Size(min = 1, max = MAX_GROUP_MEMBERS, message = "Choose who shares this expense")
    val parts: List<SplitPartInput>,
)

class SplitPartInput(val memberId: Long, val value: Long? = null)

class SettlementRequest(
    val fromMemberId: Long,
    val toMemberId: Long,
    @field:Min(1, message = AMOUNT_MESSAGE)
    @field:Max(MAX_AMOUNT, message = AMOUNT_MESSAGE)
    val amount: Long,
    val date: LocalDate,
    note: String? = null,
) {
    @Size(max = 200, message = "Note can be at most 200 characters")
    val note: String? = note?.trim()?.ifEmpty { null }
}

// A recurring bill: the same fields as an expense, plus a schedule. Example, rent on the 1st of every month:
// {..."frequency":"MONTHLY","startDate":"2027-01-01"}   (endDate: optional last possible due date)
// frequency and startDate are fixed once the bill exists; to change them, create a new bill.
class BillRequest(
    description: String,
    @field:Min(1, message = AMOUNT_MESSAGE)
    @field:Max(MAX_AMOUNT, message = AMOUNT_MESSAGE)
    val amount: Long,
    val category: ExpenseCategory = ExpenseCategory.OTHER,
    note: String? = null,
    @field:Size(min = 1, max = MAX_GROUP_MEMBERS, message = "Choose who paid")
    @field:Valid
    val paidBy: List<PayerInput>,
    @field:Valid
    val split: SplitInput,
    val frequency: BillFrequency,
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
) {
    @NotBlank(message = "Description must be 1-100 characters")
    @Size(max = 100, message = "Description must be 1-100 characters")
    val description: String = description.trim()

    @Size(max = 500, message = "Note can be at most 500 characters")
    val note: String? = note?.trim()?.ifEmpty { null }
}

// --- responses ---

data class MemberRef(val memberId: Long, val name: String)

data class PaidLine(val memberId: Long, val name: String, val amount: Long)

// `value` is what was typed for this person (see SplitPartInput); 1 for EQUAL.
data class ShareLine(val memberId: Long, val name: String, val amount: Long, val value: Long?)

data class ExpenseResponse(
    val id: Long,
    val description: String,
    val amount: Long,
    val currency: String,
    val category: ExpenseCategory,
    val date: LocalDate,
    val note: String?,
    val splitType: SplitType,
    val paidBy: List<PaidLine>,
    val split: List<ShareLine>,
    // What this expense means for the caller: > 0 they lent money, < 0 they borrowed, 0 not involved.
    val myNet: Long,
    // Which recurring bill created this expense; null when it was added by hand.
    val recurringBillId: Long?,
    val createdBy: MemberRef,
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class BillResponse(
    val id: Long,
    val description: String,
    val amount: Long,
    val currency: String,
    val category: ExpenseCategory,
    val note: String?,
    val splitType: SplitType,
    val paidBy: List<PaidLine>,
    val split: List<ShareLine>,
    val frequency: BillFrequency,
    val startDate: LocalDate,
    val endDate: LocalDate?,
    // null when the bill has ended.
    val nextDueOn: LocalDate?,
    // null while running.
    val pausedReason: BillPauseReason?,
    val createdBy: MemberRef,
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class SettlementResponse(
    val id: Long,
    val from: MemberRef,
    val to: MemberRef,
    val amount: Long,
    val currency: String,
    val date: LocalDate,
    val note: String?,
    val createdBy: MemberRef,
    val createdAt: Instant,
)

// paid/owed come from expenses, sent/received from payments.
// net = paid - owed + sent - received: > 0 the group owes them, < 0 they owe the group.
data class BalanceLine(
    val memberId: Long,
    val name: String,
    val active: Boolean,
    val paid: Long,
    val owed: Long,
    val sent: Long,
    val received: Long,
    val net: Long,
)

data class TransferLine(val from: MemberRef, val to: MemberRef, val amount: Long)

data class BalancesResponse(
    val currency: String,
    val members: List<BalanceLine>,
    // The fewest payments (see DebtSimplifier) that would bring everyone to zero.
    val suggestedPayments: List<TransferLine>,
)

data class PageResponse<T>(val items: List<T>, val page: Int, val hasMore: Boolean)

// 1 billion in major units (1,000,000,000.00 TL). Keeps all sums far away from Long overflow.
const val MAX_AMOUNT = 100_000_000_000L
const val AMOUNT_MESSAGE = "Amount must be between 0.01 and 1,000,000,000"
const val MAX_PAGE_SIZE = 100
