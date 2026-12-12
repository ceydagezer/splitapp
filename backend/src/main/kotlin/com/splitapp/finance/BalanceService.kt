package com.splitapp.finance

import com.splitapp.common.ConflictException
import com.splitapp.common.NotFoundException
import com.splitapp.group.GroupAccess
import com.splitapp.group.GroupMember
import com.splitapp.group.GroupMemberDirectory
import com.splitapp.group.GroupMemberRepository
import com.splitapp.group.GroupRepository
import com.splitapp.group.MemberRef
import com.splitapp.group.MemberStatus
import com.splitapp.group.MembershipExitCheck
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

// Balances are never stored: they are summed from expense_parts and settlements every time.
// Three small GROUP BY queries, whatever the number of expenses. Because nothing is cached,
// editing or deleting an old expense can never leave a stale total behind.
@Service
class BalanceService(
    private val partRepository: ExpensePartRepository,
    private val settlementRepository: SettlementRepository,
    private val groupRepository: GroupRepository,
    private val memberRepository: GroupMemberRepository,
    private val directory: GroupMemberDirectory,
    private val access: GroupAccess,
) {

    @Transactional(readOnly = true)
    fun balances(groupId: Long, userId: Long): BalancesResponse {
        access.requireMember(groupId, userId)
        val group = groupRepository.findById(groupId).orElseThrow { NotFoundException("Group not found") }
        val ledgers = ledgers(groupId)
        val names = directory.names(groupId)

        // Everyone in the group now, plus former members who still owe or are owed something.
        val activeIds = memberRepository.findByGroupIdAndStatusOrderByJoinedAt(groupId, MemberStatus.ACTIVE).mapNotNull { it.id }
        val shownIds = (activeIds + ledgers.filterValues { it.net != 0L }.keys).distinct()

        fun ref(memberId: Long) = MemberRef(memberId, names.getValue(memberId))
        return BalancesResponse(
            currency = group.currency,
            members = shownIds.map { id ->
                val ledger = ledgers[id] ?: Ledger()
                BalanceLine(id, names.getValue(id), id in activeIds, ledger.paid, ledger.owed, ledger.sent, ledger.received, ledger.net)
            },
            suggestedPayments = DebtSimplifier.simplify(ledgers.mapValues { it.value.net })
                .map { TransferLine(ref(it.fromMemberId), ref(it.toMemberId), it.amount) },
        )
    }

    @Transactional(readOnly = true)
    fun netOf(groupId: Long, memberId: Long): Long = ledgers(groupId)[memberId]?.net ?: 0

    private fun ledgers(groupId: Long): Map<Long, Ledger> {
        val ledgers = mutableMapOf<Long, Ledger>()
        fun of(memberId: Long) = ledgers.getOrPut(memberId) { Ledger() }
        partRepository.totalsForGroup(groupId).forEach { of(it.memberId).apply { paid = it.paid; owed = it.owed } }
        settlementRepository.sentByMember(groupId).forEach { of(it.memberId).sent = it.amount }
        settlementRepository.receivedByMember(groupId).forEach { of(it.memberId).received = it.amount }
        return ledgers
    }

    private class Ledger(var paid: Long = 0, var owed: Long = 0, var sent: Long = 0, var received: Long = 0) {
        // Paying someone back is like lending them money: it raises the payer's net and lowers the receiver's.
        val net: Long get() = paid - owed + sent - received
    }
}

// Plugs into GroupService.leave (see MembershipExitCheck): nobody can walk away from a debt, and
// nobody leaves while others still owe them, since they couldn't record those payments any more.
// Not applied when an admin removes someone or an account is deleted; their balance stays visible.
@Component
class UnsettledBalanceExitCheck(private val balanceService: BalanceService) : MembershipExitCheck {
    override fun checkCanLeave(member: GroupMember) {
        if (balanceService.netOf(member.groupId, checkNotNull(member.id)) != 0L) {
            throw ConflictException("Settle up before leaving: your balance in this group is not zero")
        }
    }
}
