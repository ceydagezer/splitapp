package com.splitapp.finance

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.time.LocalDate

enum class ExpenseCategory { RENT, UTILITIES, GROCERIES, FOOD, TRANSPORT, HOUSEHOLD, ENTERTAINMENT, HEALTH, OTHER }

// EQUAL: same share for everyone chosen. EXACT: an amount per person.
// PERCENTAGE: basis points per person (12.5% = 1250, all together 10000). SHARES: weights (2 shares pays twice 1).
enum class SplitType { EQUAL, EXACT, PERCENTAGE, SHARES }

// Like the group entities, these store ids (groupId, memberId) instead of JPA relationships.
// People are referenced by *membership* id, not user id: the membership row survives leaving the group
// and account deletion, so old expenses keep pointing at the right person.
@Entity
@Table(name = "expenses")
class Expense(
    @Column(name = "group_id", nullable = false)
    var groupId: Long,

    @Column(nullable = false, length = 100)
    var description: String,

    // Minor units (kuruş).
    @Column(nullable = false)
    var amount: Long,

    @Column(nullable = false, length = 3)
    var currency: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var category: ExpenseCategory,

    @Enumerated(EnumType.STRING)
    @Column(name = "split_type", nullable = false, length = 10)
    var splitType: SplitType,

    @Column(name = "spent_on", nullable = false)
    var spentOn: LocalDate,

    @Column(length = 500)
    var note: String?,

    @Column(name = "created_by_member", nullable = false, updatable = false)
    var createdByMember: Long,

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = createdAt

    // Set when a recurring bill created this expense (see BillService). NULL for expenses added by hand.
    @Column(name = "recurring_bill_id", updatable = false)
    var recurringBillId: Long? = null

    // Which occurrence of that bill (0 = the first). UNIQUE together with recurringBillId.
    @Column(name = "bill_occurrence", updatable = false)
    var billOccurrence: Int? = null
}

@Entity
@Table(name = "expense_parts")
class ExpensePart(
    @Column(name = "expense_id", nullable = false)
    var expenseId: Long,

    @Column(name = "member_id", nullable = false)
    var memberId: Long,

    @Column(nullable = false)
    var paid: Long,

    @Column(nullable = false)
    var owed: Long,

    @Column(name = "split_value")
    var splitValue: Long?,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
}

@Entity
@Table(name = "settlements")
class Settlement(
    @Column(name = "group_id", nullable = false)
    var groupId: Long,

    @Column(name = "from_member", nullable = false)
    var fromMember: Long,

    @Column(name = "to_member", nullable = false)
    var toMember: Long,

    @Column(nullable = false)
    var amount: Long,

    @Column(nullable = false, length = 3)
    var currency: String,

    @Column(name = "paid_on", nullable = false)
    var paidOn: LocalDate,

    @Column(length = 200)
    var note: String?,

    @Column(name = "created_by_member", nullable = false, updatable = false)
    var createdByMember: Long,

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
}
