package com.splitapp.finance

import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Slice
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.time.Instant

// Results of the SUM ... GROUP BY queries below. `select new ...` makes Hibernate fill these
// directly, so the database does the adding up and only one row per member comes back.
data class ExpenseTotals(val memberId: Long, val paid: Long, val owed: Long)

data class MemberAmount(val memberId: Long, val amount: Long)

interface ExpenseRepository : JpaRepository<Expense, Long> {

    fun findByIdAndGroupId(id: Long, groupId: Long): Expense?

    // Slice instead of Page: tells whether there is a next page without an extra COUNT(*) query.
    fun findByGroupIdOrderBySpentOnDescIdDesc(groupId: Long, pageable: Pageable): Slice<Expense>

    // Expenses someone added by hand recently (those created by recurring bills don't count).
    fun countByCreatedByMemberAndRecurringBillIdIsNullAndCreatedAtAfter(memberId: Long, after: Instant): Long
}

interface ExpensePartRepository : JpaRepository<ExpensePart, Long> {

    fun findByExpenseIdOrderById(expenseId: Long): List<ExpensePart>

    // Loads the parts of a whole page of expenses in one query, not one query per expense (N+1).
    fun findByExpenseIdInOrderById(expenseIds: Collection<Long>): List<ExpensePart>

    @Query(
        "select new com.splitapp.finance.ExpenseTotals(p.memberId, sum(p.paid), sum(p.owed)) " +
            "from ExpensePart p join Expense e on e.id = p.expenseId " +
            "where e.groupId = :groupId group by p.memberId",
    )
    fun totalsForGroup(groupId: Long): List<ExpenseTotals>
}

interface SettlementRepository : JpaRepository<Settlement, Long> {

    fun findByIdAndGroupId(id: Long, groupId: Long): Settlement?

    fun findByGroupIdOrderByPaidOnDescIdDesc(groupId: Long, pageable: Pageable): Slice<Settlement>

    fun countByCreatedByMemberAndCreatedAtAfter(memberId: Long, after: Instant): Long

    @Query(
        "select new com.splitapp.finance.MemberAmount(s.fromMember, sum(s.amount)) " +
            "from Settlement s where s.groupId = :groupId group by s.fromMember",
    )
    fun sentByMember(groupId: Long): List<MemberAmount>

    @Query(
        "select new com.splitapp.finance.MemberAmount(s.toMember, sum(s.amount)) " +
            "from Settlement s where s.groupId = :groupId group by s.toMember",
    )
    fun receivedByMember(groupId: Long): List<MemberAmount>
}
