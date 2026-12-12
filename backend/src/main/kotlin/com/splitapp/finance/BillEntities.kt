package com.splitapp.finance

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.LockModeType
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.Instant
import java.time.LocalDate

enum class BillFrequency {
    WEEKLY, MONTHLY, YEARLY;

    // Occurrence n (0 = the first) is always counted from the start date, not from the previous one.
    // java.time clamps to the end of shorter months: Jan 31 + 1 month = Feb 28 (or 29),
    // but Jan 31 + 2 months = Mar 31 again. A yearly bill started on Feb 29 falls on Feb 28 in other years.
    fun occurrence(start: LocalDate, n: Int): LocalDate = when (this) {
        WEEKLY -> start.plusWeeks(n.toLong())
        MONTHLY -> start.plusMonths(n.toLong())
        YEARLY -> start.plusYears(n.toLong())
    }
}

enum class BillPauseReason { BY_USER, MEMBER_LEFT }

@Entity
@Table(name = "recurring_bills")
class RecurringBill(
    @Column(name = "group_id", nullable = false)
    var groupId: Long,

    @Column(nullable = false, length = 100)
    var description: String,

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

    @Column(length = 500)
    var note: String?,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    var frequency: BillFrequency,

    @Column(name = "start_date", nullable = false, updatable = false)
    var startDate: LocalDate,

    @Column(name = "end_date")
    var endDate: LocalDate?,

    @Column(name = "time_zone", nullable = false, length = 50)
    var timeZone: String,

    @Column(name = "created_by_member", nullable = false, updatable = false)
    var createdByMember: Long,

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "occurrences_created", nullable = false)
    var occurrencesCreated: Int = 0

    @Column(name = "next_due_on")
    var nextDueOn: LocalDate? = startDate

    @Enumerated(EnumType.STRING)
    @Column(name = "paused_reason", length = 20)
    var pausedReason: BillPauseReason? = null

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = createdAt

    // Moves the schedule to occurrence number n: its date, or NULL when that is past the end date.
    fun moveTo(n: Int) {
        occurrencesCreated = n
        nextDueOn = frequency.occurrence(startDate, n).takeIf { date -> endDate?.let { !date.isAfter(it) } ?: true }
    }
}

@Entity
@Table(name = "recurring_bill_parts")
class RecurringBillPart(
    @Column(name = "bill_id", nullable = false)
    var billId: Long,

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

interface RecurringBillRepository : JpaRepository<RecurringBill, Long> {

    fun findByIdAndGroupId(id: Long, groupId: Long): RecurringBill?

    fun findByGroupIdOrderByDescription(groupId: Long): List<RecurringBill>

    fun countByGroupId(groupId: Long): Long

    // Candidates only: the caller still checks each bill against "today" in its own time zone.
    @Query("select b.id from RecurringBill b where b.pausedReason is null and b.nextDueOn <= :date order by b.id")
    fun findDueIds(date: LocalDate): List<Long>

    // SELECT ... FOR UPDATE: a second server processing the same bill waits here until the first one
    // commits, then sees the already advanced schedule and creates nothing.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from RecurringBill b where b.id = :id")
    fun lockById(id: Long): RecurringBill?
}

interface RecurringBillPartRepository : JpaRepository<RecurringBillPart, Long> {

    fun findByBillIdOrderById(billId: Long): List<RecurringBillPart>

    fun findByBillIdInOrderById(billIds: Collection<Long>): List<RecurringBillPart>
}
