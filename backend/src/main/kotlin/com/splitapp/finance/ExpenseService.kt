package com.splitapp.finance

import com.splitapp.common.LIMIT_WINDOW
import com.splitapp.common.NotFoundException
import com.splitapp.common.PageResponse
import com.splitapp.common.pageRequest
import com.splitapp.common.requireSensibleDate
import com.splitapp.common.requireUnderHourlyLimit
import com.splitapp.group.GroupAccess
import com.splitapp.group.GroupMember
import com.splitapp.group.GroupMemberDirectory
import com.splitapp.group.GroupMemberRepository
import com.splitapp.group.GroupRepository
import com.splitapp.group.MemberRef
import com.splitapp.group.requireCanChange
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ExpenseService(
    private val expenseRepository: ExpenseRepository,
    private val partRepository: ExpensePartRepository,
    private val groupRepository: GroupRepository,
    private val memberRepository: GroupMemberRepository,
    private val splitter: ExpenseSplitter,
    private val directory: GroupMemberDirectory,
    private val access: GroupAccess,
    private val clock: Clock,
) {

    @Transactional
    fun create(groupId: Long, userId: Long, request: ExpenseRequest): ExpenseResponse {
        val me = access.requireMember(groupId, userId)
        requireSensibleDate(request.date, clock)
        requireUnderHourlyLimit(
            expenseRepository.countByCreatedByMemberAndRecurringBillIdIsNullAndCreatedAtAfter(checkNotNull(me.id), clock.instant().minus(LIMIT_WINDOW)),
        )
        val group = groupRepository.findById(groupId).orElseThrow { NotFoundException("Group not found") }
        val split = splitter.split(groupId, request.amount, request.paidBy, request.split)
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
        val parts = partRepository.saveAll(split.map { it.toExpensePart(checkNotNull(expense.id)) })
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
        requireSensibleDate(request.date, clock)

        val oldParts = partRepository.findByExpenseIdOrderById(expenseId)
        val split = splitter.split(groupId, request.amount, request.paidBy, request.split, oldParts.map { it.memberId }.toSet())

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

        val parts = partRepository.saveAll(split.map { it.toExpensePart(expenseId) })
        return expense.toResponse(parts, directory.names(groupId), me)
    }

    @Transactional
    fun delete(groupId: Long, userId: Long, expenseId: Long) {
        val me = access.requireMember(groupId, userId)
        val expense = findExpense(groupId, expenseId)
        requireCanChange(expense.createdByMember, me)
        // Deleting changes balances just like adding does, so it takes the same lock as GroupService.leave
        // (see ExpenseSplitter): nobody can leave on a zero balance that this delete is about to change.
        memberRepository.lockAllForGroup(groupId)
        // Its parts are deleted by the database (ON DELETE CASCADE).
        expenseRepository.delete(expense)
    }

    private fun findExpense(groupId: Long, expenseId: Long): Expense =
        expenseRepository.findByIdAndGroupId(expenseId, groupId) ?: throw NotFoundException("Expense not found")

    private fun Expense.toResponse(parts: List<ExpensePart>, names: Map<Long, String>, me: GroupMember): ExpenseResponse {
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
            recurringBillId = recurringBillId,
            createdBy = MemberRef(createdByMember, names.getValue(createdByMember)),
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }
}

internal fun SplitPart.toExpensePart(expenseId: Long) = ExpensePart(expenseId, memberId, paid, owed, splitValue)
