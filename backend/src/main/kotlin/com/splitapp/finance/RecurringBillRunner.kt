package com.splitapp.finance

import com.splitapp.group.GroupMemberRepository
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

// Turns due occurrences of recurring bills into normal expenses.
//
// Three layers make sure an occurrence is created exactly once, even with several servers,
// restarts or crashes halfway:
//   1. the bill row is locked (SELECT ... FOR UPDATE) while it is processed,
//   2. after getting the lock, the schedule is read again, so a bill another server just handled
//      is no longer due,
//   3. UNIQUE (recurring_bill_id, bill_occurrence) in the database rejects a duplicate anyway.
// The expense and the schedule move forward in the same transaction: both happen, or neither.
@Component
class RecurringBillRunner(
    private val billRepository: RecurringBillRepository,
    private val billPartRepository: RecurringBillPartRepository,
    private val expenseRepository: ExpenseRepository,
    private val partRepository: ExpensePartRepository,
    private val memberRepository: GroupMemberRepository,
    transactionManager: PlatformTransactionManager,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // @Transactional would not work on a method called from inside this class (Spring's proxy is
    // bypassed), and we want one transaction *per bill* anyway, so we open them by hand.
    private val transactions = TransactionTemplate(transactionManager)

    // Returns how many expenses were created.
    fun runDue(): Int {
        val now = clock.instant()
        // The earliest time zones (UTC+14) are already one day ahead of UTC.
        val candidates = billRepository.findDueIds(LocalDate.ofInstant(now, ZoneOffset.UTC).plusDays(1))
        var created = 0
        for (billId in candidates) {
            try {
                created += transactions.execute { billRepository.lockById(billId)?.let { catchUp(it, now) } ?: 0 } ?: 0
            } catch (e: Exception) {
                // One broken bill is rolled back and logged; everyone else's rent still gets created.
                log.error("Recurring bill {} could not be processed", billId, e)
            }
        }
        return created
    }

    // Creates every occurrence that is due by today in the bill's time zone (several if the server
    // was down for a while, at most MAX_CATCH_UP per run). Runs in the caller's transaction; the bill
    // must be locked or brand new.
    fun catchUp(bill: RecurringBill, now: Instant = clock.instant()): Int {
        val billId = checkNotNull(bill.id)
        val today = LocalDate.ofInstant(now, ZoneId.of(bill.timeZone))
        val parts = billPartRepository.findByBillIdOrderById(billId)
        var created = 0
        while (bill.pausedReason == null && created < MAX_CATCH_UP) {
            val due = bill.nextDueOn ?: break
            if (due.isAfter(today)) break
            // Never charge someone who has left the group. The bill waits until someone edits it.
            if (!allActive(bill, parts)) {
                bill.pausedReason = BillPauseReason.MEMBER_LEFT
                break
            }
            val expense = expenseRepository.save(
                Expense(
                    groupId = bill.groupId,
                    description = bill.description,
                    amount = bill.amount,
                    currency = bill.currency,
                    category = bill.category,
                    splitType = bill.splitType,
                    spentOn = due,
                    note = bill.note,
                    createdByMember = bill.createdByMember,
                    createdAt = now,
                ).apply {
                    recurringBillId = billId
                    billOccurrence = bill.occurrencesCreated
                },
            )
            partRepository.saveAll(expenseParts(bill, parts, checkNotNull(expense.id)))
            bill.moveTo(bill.occurrencesCreated + 1)
            created++
        }
        return created
    }

    // The template's shares, with the leftover kuruş rotated by occurrence number (see SplitCalculator).
    // EXACT amounts are typed by the user and have nothing to round, so they are copied as they are.
    private fun expenseParts(bill: RecurringBill, parts: List<RecurringBillPart>, expenseId: Long): List<ExpensePart> {
        val sharers = parts.filter { it.splitValue != null }
        val owed = if (bill.splitType == SplitType.EXACT) {
            sharers.associate { it.memberId to it.owed }
        } else {
            val shares = SplitCalculator.allocate(bill.amount, sharers.map { checkNotNull(it.splitValue) }, rotate = bill.occurrencesCreated)
            sharers.indices.associate { sharers[it].memberId to shares[it] }
        }
        return parts.map { ExpensePart(expenseId, it.memberId, it.paid, owed[it.memberId] ?: 0, it.splitValue) }
    }

    // Same lock as ExpenseSplitter and GroupService.leave: nobody can leave while their rent is being created.
    private fun allActive(bill: RecurringBill, parts: List<RecurringBillPart>): Boolean {
        val members = memberRepository.lockAllForGroup(bill.groupId).associateBy { it.id }
        return parts.all { members[it.memberId]?.active == true }
    }

    companion object {
        const val MAX_CATCH_UP = 24
    }
}

// Runs the bills every hour (first time one minute after startup). Switched off in tests with
// splitapp.billing.scheduler-enabled=false; tests call RecurringBillRunner.runDue() themselves.
@Component
@ConditionalOnProperty(name = ["splitapp.billing.scheduler-enabled"], havingValue = "true", matchIfMissing = true)
class RecurringBillScheduler(private val runner: RecurringBillRunner) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1H")
    fun run() {
        val created = runner.runDue()
        if (created > 0) log.info("Created {} expenses from recurring bills", created)
    }
}
