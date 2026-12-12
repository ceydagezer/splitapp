package com.splitapp.shopping

import com.splitapp.finance.AMOUNT_MESSAGE
import com.splitapp.finance.ExpenseCategory
import com.splitapp.finance.ExpenseResponse
import com.splitapp.finance.MAX_AMOUNT
import com.splitapp.finance.PayerInput
import com.splitapp.finance.SplitInput
import com.splitapp.group.MAX_GROUP_MEMBERS
import com.splitapp.group.MemberRef
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant
import java.time.LocalDate

// --- requests ---

// Adding and editing an item.
class ShoppingItemRequest(
    name: String,
    quantity: String? = null,
    note: String? = null,
    val category: ShoppingCategory = ShoppingCategory.OTHER,
) {
    @NotBlank(message = "Name must be 1-100 characters")
    @Size(max = 100, message = "Name must be 1-100 characters")
    val name: String = name.trim()

    @Size(max = 30, message = "Quantity can be at most 30 characters")
    val quantity: String? = quantity?.trim()?.ifEmpty { null }

    @Size(max = 200, message = "Note can be at most 200 characters")
    val note: String? = note?.trim()?.ifEmpty { null }
}

// "I bought these and paid 245.90 TL, split it equally between us": marks the items bought and
// records one expense. paidBy defaults to the caller; date defaults to today; description defaults
// to the item names ("Süt, Ekmek, Yumurta").
// {"itemIds":[4,7,9],"amount":24590,"split":{"type":"EQUAL","parts":[{"memberId":1},{"memberId":2}]}}
class CheckoutRequest(
    @field:Size(min = 1, max = MAX_CHECKOUT_ITEMS, message = "Choose the items you bought")
    val itemIds: List<Long>,
    @field:Min(1, message = AMOUNT_MESSAGE)
    @field:Max(MAX_AMOUNT, message = AMOUNT_MESSAGE)
    val amount: Long,
    @field:Size(min = 1, max = MAX_GROUP_MEMBERS, message = "Choose who paid")
    val paidBy: List<PayerInput>? = null,
    @field:Valid
    val split: SplitInput,
    val date: LocalDate? = null,
    val category: ExpenseCategory = ExpenseCategory.GROCERIES,
    description: String? = null,
) {
    @Size(max = 100, message = "Description must be 1-100 characters")
    val description: String? = description?.trim()?.ifEmpty { null }
}

// --- responses ---

data class ShoppingItemResponse(
    val id: Long,
    val name: String,
    val quantity: String?,
    val note: String?,
    val category: ShoppingCategory,
    val status: ShoppingStatus,
    val addedBy: MemberRef,
    val addedAt: Instant,
    val boughtBy: MemberRef?,
    val boughtAt: Instant?,
    // The expense this purchase was recorded in; null if it wasn't (or the expense was deleted).
    val expenseId: Long?,
)

data class CheckoutResponse(val expense: ExpenseResponse, val items: List<ShoppingItemResponse>)

const val MAX_CHECKOUT_ITEMS = 100
const val MAX_NEEDED_ITEMS = 300
