package com.splitapp.finance

import com.splitapp.common.BadRequestException
import com.splitapp.common.ForbiddenException
import com.splitapp.common.NotFoundException
import com.splitapp.group.GroupAccess
import com.splitapp.group.GroupMember
import com.splitapp.group.GroupMemberDirectory
import com.splitapp.group.GroupMemberRepository
import com.splitapp.group.GroupRepository
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ExpenseService(
    private val expenseRepository: ExpenseRepository,
    private val partRepository: ExpensePartRepository,
    private val groupRepository: GroupRepository,
    private val memberRepository: GroupMemberRepository,
    private val directory: GroupMemberDirectory,
    private val access: GroupAccess,
    private val clock: Clock,
) {

    @Transactional
    fun create(groupId: Long, userId: Long, request: ExpenseRequest): ExpenseResponse {
        val me = access.requireMember(groupId, userId)
        val group = groupRepository.findById(groupId).orElseThrow { NotFoundException("Group not found") }
        val drafts = splitExpense(groupId, request, alreadyOnExpense = emptySet())
        val expense = expenseRepository.save(
            Expense(
                groupId = groupId,
                description = request.description,
                amount = request.amount,
                currency = group.currency,
                category = request.category,
                splitType = request.split.type,
                spentOn = request.date,
                note = request.note,
                createdByMember = checkNotNull(me.id),
                createdAt = clock.instant(),
            ),
        )
        val parts = partRepository.saveAll(drafts.map { it.toEntity(checkNotNull(expense.id)) })
        return expense.toResponse(parts, directory.names(groupId), me)
    }

    @Transactional(readOnly = true)
    fun list(groupId: Long, userId: Long, page: Int, size: Int): PageResponse<ExpenseResponse> {
        val me = access.requireMember(groupId, userId)
        val slice = expenseRepository.findByGroupIdOrderBySpentOnDescIdDesc(groupId, pageRequest(page, size))
        val ids = slice.content.mapNotNull { it.id }
        val parts = if (ids.isEmpty()) emptyMap() else partRepository.findByExpenseIdInOrderById(ids).groupBy { it.expenseId }
        val names = directory.names(groupId)
        return PageResponse(
            items = slice.content.map { it.toResponse(parts[it.id].orEmpty(), names, me) },
            page = slice.number,
            hasMore = slice.hasNext(),
        )
    }

    @Transactional(readOnly = true)
    fun get(groupId: Long, userId: Long, expenseId: Long): ExpenseResponse {
        val me = access.requireMember(groupId, userId)
        val expense = findExpense(groupId, expenseId)
        return expense.toResponse(partRepository.findByExpenseIdOrderById(expenseId), directory.names(groupId), me)
    }

    // Replaces the whole expense, including who paid and how it is split.
    @Transactional
    fun update(groupId: Long, userId: Long, expenseId: Long, request: ExpenseRequest): ExpenseResponse {
        val me = access.requireMember(groupId, userId)
        val expense = findExpense(groupId, expenseId)
        requireCanChange(expense.createdByMember, me)

        val oldParts = partRepository.findByExpenseIdOrderById(expenseId)
        // People who already were on this expense may stay even if they left the group since.
        val drafts = splitExpense(groupId, request, alreadyOnExpense = oldParts.map { it.memberId }.toSet())

        // Delete and flush *before* inserting: on flush Hibernate runs inserts before deletes, which
        // would break the UNIQUE (expense_id, member_id) constraint for people who are in both versions.
        partRepository.deleteAll(oldParts)
        partRepository.flush()

        expense.description = request.description
        expense.amount = request.amount
        expense.category = request.category
        expense.splitType = request.split.type
        expense.spentOn = request.date
        expense.note = request.note
        expense.updatedAt = clock.instant()

        val parts = partRepository.saveAll(drafts.map { it.toEntity(expenseId) })
        return expense.toResponse(parts, directory.names(groupId), me)
    }

    @Transactional
    fun delete(groupId: Long, userId: Long, expenseId: Long) {
        val me = access.requireMember(groupId, userId)
        val expense = findExpense(groupId, expenseId)
        requireCanChange(expense.createdByMember, me)
        // Its parts are deleted by the database (ON DELETE CASCADE).
        expenseRepository.delete(expense)
    }

    // Checks the request against the money rules and works out each person's paid and owed amounts.
    // Bean Validation already checked the simple field rules (amount range, text lengths...).
    private fun splitExpense(groupId: Long, request: ExpenseRequest, alreadyOnExpense: Set<Long>): List<PartDraft> {
        val total = request.amount
        val payerIds = request.paidBy.map { it.memberId }
        val sharerIds = request.split.parts.map { it.memberId }
        if (payerIds.distinct().size != payerIds.size || sharerIds.distinct().size != sharerIds.size) {
            throw BadRequestException("A person can be listed only once among payers and once in the split")
        }
        requireMembers(groupId, (payerIds + sharerIds).toSet(), alreadyOnExpense)

        val paid = if (request.paidBy.size == 1 && request.paidBy[0].amount == null) {
            listOf(total)
        } else {
            // Each amount must also be <= total, so a huge value can't overflow the sum back to `total`.
            request.paidBy.map { it.amount?.takeIf { amount -> amount in 1..total } ?: throw BadRequestException(PAID_MESSAGE) }
        }
        if (paid.sum() != total) throw BadRequestException(PAID_MESSAGE)

        // For EQUAL everyone simply weighs 1; storing that keeps "is in the split" = "splitValue != null".
        val values = request.split.parts.map { if (request.split.type == SplitType.EQUAL) 1L else it.value }
        val shares = when (request.split.type) {
            SplitType.EQUAL -> SplitCalculator.allocate(total, values.map { 1L })
            SplitType.EXACT -> {
                val amounts = values.map { it?.takeIf { v -> v in 0..total } ?: throw BadRequestException(EXACT_MESSAGE) }
                if (amounts.sum() != total) throw BadRequestException(EXACT_MESSAGE)
                amounts
            }
            SplitType.PERCENTAGE -> {
                val basisPoints = values.map { it?.takeIf { v -> v in 0..FULL_PERCENT } ?: throw BadRequestException(PERCENT_MESSAGE) }
                if (basisPoints.sum() != FULL_PERCENT) throw BadRequestException(PERCENT_MESSAGE)
                SplitCalculator.allocate(total, basisPoints)
            }
            SplitType.SHARES -> {
                val weights = values.map { it?.takeIf { v -> v in 1..MAX_SHARES } ?: throw BadRequestException(SHARES_MESSAGE) }
                SplitCalculator.allocate(total, weights)
            }
        }

        // Merge both lists into one row per person.
        val drafts = linkedMapOf<Long, PartDraft>()
        payerIds.forEachIndexed { i, id -> drafts.getOrPut(id) { PartDraft(id) }.paid = paid[i] }
        sharerIds.forEachIndexed { i, id ->
            val draft = drafts.getOrPut(id) { PartDraft(id) }
            draft.owed = shares[i]
            draft.splitValue = values[i]
        }
        return drafts.values.toList()
    }

    // New money can only involve current members. A member id from another group gets the same
    // message as an unknown id, so nobody can probe other groups' member ids.
    private fun requireMembers(groupId: Long, memberIds: Set<Long>, alreadyOnExpense: Set<Long>) {
        val members = memberRepository.findAllById(memberIds).associateBy { it.id }
        val allValid = memberIds.all { id ->
            val member = members[id]
            member != null && member.groupId == groupId && (member.active || id in alreadyOnExpense)
        }
        if (!allValid) throw BadRequestException("Everyone in the expense must be a member of this group")
    }

    private fun findExpense(groupId: Long, expenseId: Long): Expense =
        expenseRepository.findByIdAndGroupId(expenseId, groupId) ?: throw NotFoundException("Expense not found")

    private fun Expense.toResponse(parts: List<ExpensePart>, names: Map<Long, String>, me: GroupMember): ExpenseResponse {
        fun ref(memberId: Long) = MemberRef(memberId, names.getValue(memberId))
        val mine = parts.firstOrNull { it.memberId == me.id }
        return ExpenseResponse(
            id = checkNotNull(id),
            description = description,
            amount = amount,
            currency = currency,
            category = category,
            date = spentOn,
            note = note,
            splitType = splitType,
            paidBy = parts.filter { it.paid > 0 }.map { PaidLine(it.memberId, names.getValue(it.memberId), it.paid) },
            split = parts.filter { it.splitValue != null }
                .map { ShareLine(it.memberId, names.getValue(it.memberId), it.owed, it.splitValue) },
            myNet = mine?.let { it.paid - it.owed } ?: 0,
            createdBy = ref(createdByMember),
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }

    private class PartDraft(val memberId: Long, var paid: Long = 0, var owed: Long = 0, var splitValue: Long? = null) {
        fun toEntity(expenseId: Long) = ExpensePart(expenseId, memberId, paid, owed, splitValue)
    }

    companion object {
        const val FULL_PERCENT = 10_000L
        const val MAX_SHARES = 1_000L
        const val PAID_MESSAGE = "Paid amounts must add up to the total"
        const val EXACT_MESSAGE = "Split amounts must add up to the total"
        const val PERCENT_MESSAGE = "Percentages must add up to 100"
        const val SHARES_MESSAGE = "Shares must be whole numbers from 1 to 1000"
    }
}

// Who may edit or delete a money record: the person who added it, or a group owner/admin.
internal fun requireCanChange(createdByMember: Long, me: GroupMember) {
    if (createdByMember != me.id && !me.canManage) {
        throw ForbiddenException("Only the person who added this or a group admin can change it")
    }
}

internal fun pageRequest(page: Int, size: Int): PageRequest =
    PageRequest.of(page.coerceAtLeast(0), size.coerceIn(1, MAX_PAGE_SIZE))
