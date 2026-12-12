package com.splitapp.finance

import com.splitapp.common.BadRequestException
import com.splitapp.group.GroupMemberRepository
import org.springframework.stereotype.Component

// One person's row in an expense (or in a recurring bill's template): what they paid, what their
// share is, and what was typed for them (see SplitPartInput). splitValue == null: only paid.
data class SplitPart(val memberId: Long, val paid: Long, val owed: Long, val splitValue: Long?)

// The money rules shared by one-off expenses and recurring bills: who paid, how it is divided,
// and whether everyone involved may be part of it. Bean Validation has already checked the simple
// field rules (amount range, text lengths...); this checks the rules that need several fields at once.
@Component
class ExpenseSplitter(private val memberRepository: GroupMemberRepository) {

    // `alreadyInvolved`: people who were on this record before an edit. They may stay even if they
    // left the group since; anyone new must be an active member. `kind` ("expense" or "bill") only
    // changes the wording of the error message.
    fun split(
        groupId: Long,
        total: Long,
        paidBy: List<PayerInput>,
        split: SplitInput,
        alreadyInvolved: Set<Long> = emptySet(),
        kind: String = "expense",
    ): List<SplitPart> {
        val payerIds = paidBy.map { it.memberId }
        val sharerIds = split.parts.map { it.memberId }
        if (payerIds.distinct().size != payerIds.size || sharerIds.distinct().size != sharerIds.size) {
            throw BadRequestException("A person can be listed only once among payers and once in the split")
        }
        requireMembers(groupId, (payerIds + sharerIds).toSet(), alreadyInvolved, kind)

        val paid = if (paidBy.size == 1 && paidBy[0].amount == null) {
            listOf(total)
        } else {
            // Each amount must also be <= total, so a huge value can't overflow the sum back to `total`.
            paidBy.map { it.amount?.takeIf { amount -> amount in 1..total } ?: throw BadRequestException(PAID_MESSAGE) }
        }
        if (paid.sum() != total) throw BadRequestException(PAID_MESSAGE)

        // For EQUAL everyone simply weighs 1; storing that keeps "is in the split" = "splitValue != null".
        val values = split.parts.map { if (split.type == SplitType.EQUAL) 1L else it.value }
        val shares = when (split.type) {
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

        // Merge both lists into one row per person, payers first.
        val paidById = payerIds.zip(paid).toMap()
        val shareById = sharerIds.indices.associate { sharerIds[it] to (shares[it] to values[it]) }
        return (payerIds + sharerIds).distinct().map { id ->
            SplitPart(id, paidById[id] ?: 0, shareById[id]?.first ?: 0, shareById[id]?.second)
        }
    }

    // New money can only involve current members. A member id from another group gets the same
    // message as an unknown id, so nobody can probe other groups' member ids.
    //
    // The member rows are locked (the same lock GroupService.leave takes) until the transaction ends.
    // Without it, Ali could press "leave" at the very moment someone adds an expense with him: the leave
    // check would still see a zero balance, and he would be gone with a debt. With the lock, one of
    // the two waits for the other: either the expense comes first (and leaving is refused because of
    // the new balance), or the leave comes first (and the expense is refused because he left).
    private fun requireMembers(groupId: Long, memberIds: Set<Long>, alreadyInvolved: Set<Long>, kind: String) {
        val members = memberRepository.lockAllForGroup(groupId).associateBy { it.id }
        val allValid = memberIds.all { id ->
            val member = members[id]
            member != null && (member.active || id in alreadyInvolved)
        }
        if (!allValid) throw BadRequestException("Everyone in the $kind must be a member of this group")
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
