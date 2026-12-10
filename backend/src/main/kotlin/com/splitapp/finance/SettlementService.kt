package com.splitapp.finance

import com.splitapp.common.BadRequestException
import com.splitapp.common.ForbiddenException
import com.splitapp.common.NotFoundException
import com.splitapp.group.GroupAccess
import com.splitapp.group.GroupMemberDirectory
import com.splitapp.group.GroupMemberRepository
import com.splitapp.group.GroupRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

// Payments between two members ("Ali paid Ayşe 150 TL"). They change balances exactly like an
// expense would, but are listed separately so the expense list stays about spending.
@Service
class SettlementService(
    private val settlementRepository: SettlementRepository,
    private val groupRepository: GroupRepository,
    private val memberRepository: GroupMemberRepository,
    private val directory: GroupMemberDirectory,
    private val access: GroupAccess,
    private val clock: Clock,
) {

    @Transactional
    fun create(groupId: Long, userId: Long, request: SettlementRequest): SettlementResponse {
        val me = access.requireMember(groupId, userId)
        if (request.fromMemberId == request.toMemberId) throw BadRequestException("A payment needs two different people")

        // Unlike new expenses, people who already left are allowed here: paying back someone who
        // moved out is exactly how their old debts get settled.
        val members = memberRepository.findAllById(listOf(request.fromMemberId, request.toMemberId))
        if (members.size != 2 || members.any { it.groupId != groupId }) {
            throw BadRequestException("Both people must be members of this group")
        }
        // Otherwise anyone could write "X paid me" and wipe out their own debt.
        if (me.id != request.fromMemberId && me.id != request.toMemberId && !me.canManage) {
            throw ForbiddenException("Only the payer, the receiver or a group admin can record a payment")
        }

        val group = groupRepository.findById(groupId).orElseThrow { NotFoundException("Group not found") }
        val settlement = settlementRepository.save(
            Settlement(
                groupId = groupId,
                fromMember = request.fromMemberId,
                toMember = request.toMemberId,
                amount = request.amount,
                currency = group.currency,
                paidOn = request.date,
                note = request.note,
                createdByMember = checkNotNull(me.id),
                createdAt = clock.instant(),
            ),
        )
        return settlement.toResponse(directory.names(groupId))
    }

    @Transactional(readOnly = true)
    fun list(groupId: Long, userId: Long, page: Int, size: Int): PageResponse<SettlementResponse> {
        access.requireMember(groupId, userId)
        val slice = settlementRepository.findByGroupIdOrderByPaidOnDescIdDesc(groupId, pageRequest(page, size))
        val names = directory.names(groupId)
        return PageResponse(slice.content.map { it.toResponse(names) }, slice.number, slice.hasNext())
    }

    @Transactional
    fun delete(groupId: Long, userId: Long, settlementId: Long) {
        val me = access.requireMember(groupId, userId)
        val settlement = settlementRepository.findByIdAndGroupId(settlementId, groupId)
            ?: throw NotFoundException("Payment not found")
        requireCanChange(settlement.createdByMember, me)
        settlementRepository.delete(settlement)
    }

    private fun Settlement.toResponse(names: Map<Long, String>): SettlementResponse {
        fun ref(memberId: Long) = MemberRef(memberId, names.getValue(memberId))
        return SettlementResponse(
            id = checkNotNull(id),
            from = ref(fromMember),
            to = ref(toMember),
            amount = amount,
            currency = currency,
            date = paidOn,
            note = note,
            createdBy = ref(createdByMember),
            createdAt = createdAt,
        )
    }
}
