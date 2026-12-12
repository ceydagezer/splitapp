package com.splitapp.finance

import com.splitapp.common.BadRequestException
import com.splitapp.common.ConflictException
import com.splitapp.common.NotFoundException
import com.splitapp.group.GroupAccess
import com.splitapp.group.GroupMemberDirectory
import com.splitapp.group.GroupMemberRepository
import com.splitapp.group.GroupRepository
import com.splitapp.group.MemberRef
import com.splitapp.group.requireCanChange
import com.splitapp.user.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

// Setting up, changing, pausing and deleting recurring bills. Turning them into expenses is
// RecurringBillRunner's job. Same permissions as expenses: any member may create one; only its
// creator or a group owner/admin may change it.
@Service
class BillService(
    private val billRepository: RecurringBillRepository,
    private val billPartRepository: RecurringBillPartRepository,
    private val groupRepository: GroupRepository,
    private val memberRepository: GroupMemberRepository,
    private val userRepository: UserRepository,
    private val splitter: ExpenseSplitter,
    private val runner: RecurringBillRunner,
    private val directory: GroupMemberDirectory,
    private val access: GroupAccess,
    private val clock: Clock,
) {

    @Transactional
    fun create(groupId: Long, userId: Long, request: BillRequest): BillResponse {
        val me = access.requireMember(groupId, userId)
        val group = groupRepository.findById(groupId).orElseThrow { NotFoundException("Group not found") }
        val timeZone = userRepository.findById(userId).orElseThrow().timeZone
        val today = today(timeZone)
        checkEndDate(request)
        if (request.startDate.isBefore(today.minusDays(MAX_DAYS_IN_PAST))) {
            throw BadRequestException("Start date can't be more than $MAX_DAYS_IN_PAST days in the past")
        }
        if (request.startDate.isAfter(today.plusYears(1))) throw BadRequestException("Start date can be at most 1 year ahead")
        // Every bill is checked by the hourly run; this keeps one member from flooding it.
        if (billRepository.countByGroupId(groupId) >= MAX_BILLS_PER_GROUP) {
            throw ConflictException("A group can have at most $MAX_BILLS_PER_GROUP recurring bills")
        }
        // A bill creates expenses in the future, so everyone on it must be an active member.
        val split = splitter.split(groupId, request.amount, request.paidBy, request.split, kind = "bill")

        val bill = billRepository.save(
            RecurringBill(
                groupId = groupId,
                description = request.description,
                amount = request.amount,
                currency = group.currency,
                category = request.category,
                splitType = request.split.type,
                note = request.note,
                frequency = request.frequency,
                startDate = request.startDate,
                endDate = request.endDate,
                timeZone = timeZone,
                createdByMember = checkNotNull(me.id),
                createdAt = clock.instant(),
            ),
        )
        billPartRepository.saveAll(split.map { it.toBillPart(checkNotNull(bill.id)) })
        // A bill that starts today (or a few days ago) becomes an expense right away.
        runner.catchUp(bill)
        return toResponses(groupId, listOf(bill)).single()
    }

    @Transactional(readOnly = true)
    fun list(groupId: Long, userId: Long): List<BillResponse> {
        access.requireMember(groupId, userId)
        return toResponses(groupId, billRepository.findByGroupIdOrderByDescription(groupId))
    }

    @Transactional(readOnly = true)
    fun get(groupId: Long, userId: Long, billId: Long): BillResponse {
        access.requireMember(groupId, userId)
        val bill = billRepository.findByIdAndGroupId(billId, groupId) ?: throw NotFoundException("Bill not found")
        return toResponses(groupId, listOf(bill)).single()
    }

    // Changes what future occurrences will look like. Expenses already created stay as they are
    // (they can be edited one by one like any expense).
    @Transactional
    fun update(groupId: Long, userId: Long, billId: Long, request: BillRequest): BillResponse {
        val bill = lockForChange(groupId, userId, billId)
        if (request.frequency != bill.frequency || request.startDate != bill.startDate) {
            throw BadRequestException("Frequency and start date can't be changed; create a new bill instead")
        }
        checkEndDate(request)
        val split = splitter.split(groupId, request.amount, request.paidBy, request.split, kind = "bill")
        val hadEnded = bill.nextDueOn == null

        // Same delete-flush-insert order as ExpenseService.update, for the same UNIQUE constraint.
        billPartRepository.deleteAll(billPartRepository.findByBillIdOrderById(billId))
        billPartRepository.flush()
        billPartRepository.saveAll(split.map { it.toBillPart(billId) })

        bill.description = request.description
        bill.amount = request.amount
        bill.category = request.category
        bill.splitType = request.split.type
        bill.note = request.note
        bill.endDate = request.endDate
        bill.updatedAt = clock.instant()

        when {
            // The splitter just checked that everyone on the bill is an active member again.
            bill.pausedReason == BillPauseReason.MEMBER_LEFT -> restart(bill)
            // A bill that had ended and got a later end date continues from today. Continuing from where
            // it stopped would bill every month in the gap at once, like resuming after a pause would.
            hadEnded && bill.pausedReason == null -> {
                skipMissed(bill)
                runner.catchUp(bill)
            }
            // Re-apply the (possibly new) end date to the next occurrence.
            else -> bill.moveTo(bill.occurrencesCreated)
        }
        return toResponses(groupId, listOf(bill)).single()
    }

    @Transactional
    fun pause(groupId: Long, userId: Long, billId: Long): BillResponse {
        val bill = lockForChange(groupId, userId, billId)
        if (bill.pausedReason == null) bill.pausedReason = BillPauseReason.BY_USER
        return toResponses(groupId, listOf(bill)).single()
    }

    @Transactional
    fun resume(groupId: Long, userId: Long, billId: Long): BillResponse {
        val bill = lockForChange(groupId, userId, billId)
        if (bill.pausedReason != null) {
            val memberIds = billPartRepository.findByBillIdOrderById(billId).map { it.memberId }
            if (memberRepository.findAllById(memberIds).any { !it.active }) {
                throw ConflictException("Someone on this bill is no longer in the group; edit the bill first")
            }
            restart(bill)
        }
        return toResponses(groupId, listOf(bill)).single()
    }

    // Expenses the bill already created are kept; they just stop pointing at it (ON DELETE SET NULL).
    @Transactional
    fun delete(groupId: Long, userId: Long, billId: Long) {
        billRepository.delete(lockForChange(groupId, userId, billId))
    }

    // Starts a paused bill again. Occurrences that fell into the pause are skipped, not billed
    // afterwards: pausing means "we didn't pay this". Today's occurrence is created right away.
    private fun restart(bill: RecurringBill) {
        bill.pausedReason = null
        skipMissed(bill)
        runner.catchUp(bill)
    }

    // Moves the schedule to the first occurrence that is today or later.
    private fun skipMissed(bill: RecurringBill) {
        val today = today(bill.timeZone)
        var n = bill.occurrencesCreated
        while (bill.frequency.occurrence(bill.startDate, n).isBefore(today)) n++
        bill.moveTo(n)
    }

    // Locked like in RecurringBillRunner, so an edit and the hourly run never work on the bill at once.
    private fun lockForChange(groupId: Long, userId: Long, billId: Long): RecurringBill {
        val me = access.requireMember(groupId, userId)
        val bill = billRepository.lockById(billId)?.takeIf { it.groupId == groupId } ?: throw NotFoundException("Bill not found")
        requireCanChange(bill.createdByMember, me)
        return bill
    }

    private fun checkEndDate(request: BillRequest) {
        if (request.endDate?.isBefore(request.startDate) == true) throw BadRequestException("End date can't be before the start date")
    }

    private fun today(timeZone: String): LocalDate = LocalDate.now(clock.withZone(ZoneId.of(timeZone)))

    private fun toResponses(groupId: Long, bills: List<RecurringBill>): List<BillResponse> {
        if (bills.isEmpty()) return emptyList()
        val names = directory.names(groupId)
        val parts = billPartRepository.findByBillIdInOrderById(bills.mapNotNull { it.id }).groupBy { it.billId }
        return bills.map { bill ->
            val billParts = parts[bill.id].orEmpty()
            BillResponse(
                id = checkNotNull(bill.id),
                description = bill.description,
                amount = bill.amount,
                currency = bill.currency,
                category = bill.category,
                note = bill.note,
                splitType = bill.splitType,
                paidBy = billParts.filter { it.paid > 0 }.map { PaidLine(it.memberId, names.getValue(it.memberId), it.paid) },
                split = billParts.filter { it.splitValue != null }
                    .map { ShareLine(it.memberId, names.getValue(it.memberId), it.owed, it.splitValue) },
                frequency = bill.frequency,
                startDate = bill.startDate,
                endDate = bill.endDate,
                nextDueOn = bill.nextDueOn,
                pausedReason = bill.pausedReason,
                createdBy = MemberRef(bill.createdByMember, names.getValue(bill.createdByMember)),
                createdAt = bill.createdAt,
                updatedAt = bill.updatedAt,
            )
        }
    }

    companion object {
        const val MAX_DAYS_IN_PAST = 31L
        const val MAX_BILLS_PER_GROUP = 100
    }
}

private fun SplitPart.toBillPart(billId: Long) = RecurringBillPart(billId, memberId, paid, owed, splitValue)
