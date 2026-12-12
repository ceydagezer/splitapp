package com.splitapp.shopping

import com.splitapp.common.BadRequestException
import com.splitapp.common.ConflictException
import com.splitapp.common.LIMIT_WINDOW
import com.splitapp.common.NotFoundException
import com.splitapp.common.PageResponse
import com.splitapp.common.pageRequest
import com.splitapp.common.requireUnderHourlyLimit
import com.splitapp.finance.ExpenseRequest
import com.splitapp.finance.ExpenseService
import com.splitapp.finance.PayerInput
import com.splitapp.group.GroupAccess
import com.splitapp.group.GroupMember
import com.splitapp.group.GroupMemberDirectory
import com.splitapp.group.MemberRef
import com.splitapp.group.requireCanChange
import com.splitapp.user.UserRepository
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

// A shared list is edited by everyone: any member may add, change, tick off or remove what is still
// needed. Bought items are history (and may be part of an expense), so undoing or deleting those is
// for the buyer or a group owner/admin.
@Service
class ShoppingService(
    private val itemRepository: ShoppingItemRepository,
    private val expenseService: ExpenseService,
    private val userRepository: UserRepository,
    private val directory: GroupMemberDirectory,
    private val access: GroupAccess,
    private val clock: Clock,
) {

    @Transactional
    fun add(groupId: Long, userId: Long, request: ShoppingItemRequest): ShoppingItemResponse {
        val me = access.requireMember(groupId, userId)
        requireUnderHourlyLimit(itemRepository.countByAddedByMemberAndAddedAtAfter(checkNotNull(me.id), clock.instant().minus(LIMIT_WINDOW)))
        if (itemRepository.countByGroupIdAndStatus(groupId, ShoppingStatus.NEEDED) >= MAX_NEEDED_ITEMS) {
            throw ConflictException("The shopping list can have at most $MAX_NEEDED_ITEMS items")
        }
        requireNotOnList(groupId, request.name)
        val item = ShoppingItem(groupId, request.name, request.quantity, request.note, request.category, checkNotNull(me.id), clock.instant())
        saveCheckingDuplicates(item)
        return item.toResponse(directory.names(groupId))
    }

    // Still needed: grouped by category in market order, oldest first within a category.
    @Transactional(readOnly = true)
    fun needed(groupId: Long, userId: Long): List<ShoppingItemResponse> {
        access.requireMember(groupId, userId)
        val names = directory.names(groupId)
        return itemRepository.findByGroupIdAndStatus(groupId, ShoppingStatus.NEEDED)
            .sortedWith(compareBy({ it.category.ordinal }, { it.addedAt }, { it.id }))
            .map { it.toResponse(names) }
    }

    // Bought: most recent first, page by page.
    @Transactional(readOnly = true)
    fun bought(groupId: Long, userId: Long, page: Int, size: Int): PageResponse<ShoppingItemResponse> {
        access.requireMember(groupId, userId)
        val slice = itemRepository.findByGroupIdAndStatusOrderByBoughtAtDescIdDesc(groupId, ShoppingStatus.BOUGHT, pageRequest(page, size))
        val names = directory.names(groupId)
        return PageResponse(slice.content.map { it.toResponse(names) }, slice.number, slice.hasNext())
    }

    @Transactional
    fun update(groupId: Long, userId: Long, itemId: Long, request: ShoppingItemRequest): ShoppingItemResponse {
        access.requireMember(groupId, userId)
        val item = lockItem(groupId, itemId)
        if (item.status != ShoppingStatus.NEEDED) throw ConflictException("Bought items can't be edited")
        if (!item.name.equals(request.name, ignoreCase = true)) requireNotOnList(groupId, request.name)
        item.name = request.name
        item.quantity = request.quantity
        item.note = request.note
        item.category = request.category
        saveCheckingDuplicates(item)
        return item.toResponse(directory.names(groupId))
    }

    // Ticked off without recording a price (someone just picked it up). Checkout does both at once.
    @Transactional
    fun markBought(groupId: Long, userId: Long, itemId: Long): ShoppingItemResponse {
        val me = access.requireMember(groupId, userId)
        val item = lockItem(groupId, itemId)
        if (item.status == ShoppingStatus.BOUGHT) throw ConflictException("This item is already bought")
        item.setBought(me)
        return item.toResponse(directory.names(groupId))
    }

    // Puts a bought item back on the list (a mis-tap, or it turned out to be sold out).
    @Transactional
    fun undoBought(groupId: Long, userId: Long, itemId: Long): ShoppingItemResponse {
        val me = access.requireMember(groupId, userId)
        val item = lockItem(groupId, itemId)
        if (item.status != ShoppingStatus.BOUGHT) throw ConflictException("This item is not bought")
        requireCanChange(checkNotNull(item.boughtByMember), me)
        // Otherwise the item would look unbought while its price is still in someone's balance.
        if (item.expenseId != null) throw ConflictException("This item is part of an expense; delete the expense first")
        requireNotOnList(groupId, item.name)
        item.status = ShoppingStatus.NEEDED
        item.boughtByMember = null
        item.boughtAt = null
        saveCheckingDuplicates(item)
        return item.toResponse(directory.names(groupId))
    }

    @Transactional
    fun delete(groupId: Long, userId: Long, itemId: Long) {
        val me = access.requireMember(groupId, userId)
        val item = lockItem(groupId, itemId)
        if (item.status == ShoppingStatus.BOUGHT) requireCanChange(checkNotNull(item.boughtByMember), me)
        itemRepository.delete(item)
    }

    // Marks the items bought and records what was paid as one expense, in one transaction:
    // if the expense is invalid (bad split, wrong total...), no item is marked either.
    @Transactional
    fun checkout(groupId: Long, userId: Long, request: CheckoutRequest): CheckoutResponse {
        val me = access.requireMember(groupId, userId)
        val ids = request.itemIds
        if (ids.distinct().size != ids.size) throw BadRequestException("An item can be listed only once")

        // Locked so that two people checking out the same milk at the same moment can't both turn it
        // into an expense: the second one waits, then sees it already belongs to an expense.
        val items = itemRepository.lockByIds(groupId, ids)
        if (items.size != ids.size) throw BadRequestException("Every item must be on this group's shopping list")
        if (items.any { it.expenseId != null }) throw ConflictException("Some of these items are already part of an expense")

        val today = LocalDate.now(clock.withZone(ZoneId.of(userRepository.findById(userId).orElseThrow().timeZone)))
        // ExpenseService checks everything an expense needs (members, split, date, hourly limit).
        val expense = expenseService.create(
            groupId,
            userId,
            ExpenseRequest(
                description = request.description ?: defaultDescription(items),
                amount = request.amount,
                category = request.category,
                date = request.date ?: today,
                paidBy = request.paidBy ?: listOf(PayerInput(checkNotNull(me.id))),
                split = request.split,
            ),
        )
        items.forEach {
            if (it.status == ShoppingStatus.NEEDED) it.setBought(me)
            it.expenseId = expense.id
        }
        val names = directory.names(groupId)
        return CheckoutResponse(expense, items.map { it.toResponse(names) })
    }

    private fun ShoppingItem.setBought(me: GroupMember) {
        status = ShoppingStatus.BOUGHT
        boughtByMember = me.id
        boughtAt = clock.instant()
    }

    private fun requireNotOnList(groupId: Long, name: String) {
        itemRepository.findNeededByName(groupId, name)?.let { throw alreadyOnList(it.name) }
    }

    // The friendly check above covers the normal case; two people adding "süt" at the same moment both
    // pass it, and then the unique index decides (same pattern as usernames in ProfileService).
    private fun saveCheckingDuplicates(item: ShoppingItem) {
        try {
            itemRepository.saveAndFlush(item)
        } catch (ex: DataIntegrityViolationException) {
            val constraint = (ex.cause as? ConstraintViolationException)?.constraintName
            if (constraint.equals("shopping_items_needed_name_key", ignoreCase = true)) throw alreadyOnList(item.name)
            throw ex
        }
    }

    private fun alreadyOnList(name: String) = ConflictException("$name is already on the list")

    private fun lockItem(groupId: Long, itemId: Long): ShoppingItem =
        itemRepository.lockByIds(groupId, listOf(itemId)).singleOrNull() ?: throw NotFoundException("Item not found")

    // "Süt, Ekmek, Yumurta" cut to the 100 characters an expense description may have.
    private fun defaultDescription(items: List<ShoppingItem>): String {
        val text = items.joinToString(", ") { it.name }
        return if (text.length <= 100) text else text.take(99).trimEnd(',', ' ') + "…"
    }
}

internal fun ShoppingItem.toResponse(names: Map<Long, String>): ShoppingItemResponse {
    fun ref(memberId: Long?) = memberId?.let { MemberRef(it, names.getValue(it)) }
    return ShoppingItemResponse(
        id = checkNotNull(id),
        name = name,
        quantity = quantity,
        note = note,
        category = category,
        status = status,
        addedBy = checkNotNull(ref(addedByMember)),
        addedAt = addedAt,
        boughtBy = ref(boughtByMember),
        boughtAt = boughtAt,
        expenseId = expenseId,
    )
}
