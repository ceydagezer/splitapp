package com.splitapp.group

import com.splitapp.common.ForbiddenException
import com.splitapp.common.NotFoundException
import org.springframework.stereotype.Component

// The single gatekeeper for group data. Every feature that reads or writes something inside a
// group (members, expenses, tasks, shopping lists...) must call one of these first.
//
// A non-member gets 404, not 403: "you may not see this" would already confirm the group exists.
@Component
class GroupAccess(private val memberRepository: GroupMemberRepository) {

    fun requireMember(groupId: Long, userId: Long): GroupMember {
        val member = memberRepository.findByGroupIdAndUserId(groupId, userId)
        if (member == null || !member.active) throw NotFoundException("Group not found")
        return member
    }

    fun requireManager(groupId: Long, userId: Long): GroupMember =
        requireMember(groupId, userId).also {
            if (!it.canManage) throw ForbiddenException("Only the group owner or an admin can do this")
        }

    fun requireOwner(groupId: Long, userId: Long): GroupMember =
        requireMember(groupId, userId).also {
            if (it.role != GroupRole.OWNER) throw ForbiddenException("Only the group owner can do this")
        }
}

// Who may edit or delete something a member added to the group (an expense, a payment, a task...):
// the person who added it, or a group owner/admin.
fun requireCanChange(createdByMember: Long, me: GroupMember) {
    if (createdByMember != me.id && !me.canManage) {
        throw ForbiddenException("Only the person who added this or a group admin can change it")
    }
}
