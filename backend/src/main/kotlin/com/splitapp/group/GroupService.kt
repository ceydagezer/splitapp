package com.splitapp.group

import com.splitapp.common.BadRequestException
import com.splitapp.common.ConflictException
import com.splitapp.common.ForbiddenException
import com.splitapp.common.NotFoundException
import com.splitapp.user.UserRepository
import com.splitapp.user.toDto
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class GroupService(
    private val groupRepository: GroupRepository,
    private val memberRepository: GroupMemberRepository,
    private val userRepository: UserRepository,
    private val access: GroupAccess,
    private val exitChecks: List<MembershipExitCheck>,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {

    @Transactional
    fun create(userId: Long, request: CreateGroupRequest): GroupDetail {
        checkGroupLimit(userId)
        val group = groupRepository.saveAndFlush(Group(request.name, request.type, request.currency))
        val groupId = checkNotNull(group.id)
        memberRepository.saveAndFlush(GroupMember(groupId, userId, GroupRole.OWNER, clock.instant()))
        return detail(groupId, userId)
    }

    // Three queries in total however many groups (memberships, their groups, member counts), instead of
    // two extra queries per group (the "N+1" problem). This is one of the first screens the app opens.
    @Transactional(readOnly = true)
    fun listMine(userId: Long): List<GroupSummary> {
        val memberships = memberRepository.findByUserIdAndStatus(userId, MemberStatus.ACTIVE)
        if (memberships.isEmpty()) return emptyList()
        val groupIds = memberships.map { it.groupId }
        val groups = groupRepository.findAllById(groupIds).associateBy { it.id }
        val counts = memberRepository.countActiveByGroupIds(groupIds).associate { it.groupId to it.count }
        return memberships.map { member ->
            val group = groups.getValue(member.groupId)
            GroupSummary(
                id = member.groupId,
                name = group.name,
                type = group.type,
                currency = group.currency,
                myRole = member.role,
                memberCount = counts[member.groupId] ?: 0,
            )
        }.sortedBy { it.name.lowercase() }
    }

    @Transactional(readOnly = true)
    fun detail(groupId: Long, userId: Long): GroupDetail {
        val me = access.requireMember(groupId, userId)
        val group = groupRepository.findById(groupId).orElseThrow { NotFoundException("Group not found") }
        val members = memberRepository.findByGroupIdAndStatusOrderByJoinedAt(groupId, MemberStatus.ACTIVE)
        val users = userRepository.findAllById(members.mapNotNull { it.userId }).associateBy { it.id }
        return GroupDetail(
            id = groupId,
            name = group.name,
            type = group.type,
            currency = group.currency,
            membersCanInvite = group.membersCanInvite,
            myRole = me.role,
            myMemberId = checkNotNull(me.id),
            members = members.map { m ->
                val user = m.userId?.let { users[it] }
                MemberResponse(
                    memberId = checkNotNull(m.id),
                    userId = user?.id,
                    name = user?.name ?: DELETED_USER_NAME,
                    username = user?.username,
                    email = user?.takeIf { it.preferences.showEmailToGroups }?.email,
                    avatar = user?.avatar?.toDto(),
                    role = m.role,
                    joinedAt = m.joinedAt,
                )
            },
        )
    }

    @Transactional
    fun update(groupId: Long, userId: Long, request: UpdateGroupRequest): GroupDetail {
        access.requireManager(groupId, userId)
        val group = groupRepository.findById(groupId).orElseThrow { NotFoundException("Group not found") }
        request.name?.let { group.name = it }
        request.type?.let { group.type = it }
        request.membersCanInvite?.let { group.membersCanInvite = it }
        return detail(groupId, userId)
    }

    @Transactional
    fun delete(groupId: Long, userId: Long) {
        access.requireOwner(groupId, userId)
        // Members, invites, expenses and payments go with it through ON DELETE CASCADE.
        groupRepository.deleteById(groupId)
    }

    // Adds the user to the group, or re-activates an old membership. Called only after the user
    // explicitly accepted an invitation (InviteService). Locks the group's members so the member limit
    // holds even when many people join at the same moment.
    @Transactional
    fun join(groupId: Long, userId: Long): GroupMember {
        val members = memberRepository.lockAllForGroup(groupId)
        val existing = members.firstOrNull { it.userId == userId }
        if (existing?.active == true) throw ConflictException("You are already a member of this group")
        if (members.count { it.active } >= MAX_GROUP_MEMBERS) throw ConflictException("This group is full")
        checkGroupLimit(userId)

        val now = clock.instant()
        val member = existing?.apply {
            role = GroupRole.MEMBER
            status = MemberStatus.ACTIVE
            joinedAt = now
            leftAt = null
        } ?: GroupMember(groupId, userId, GroupRole.MEMBER, now)
        return memberRepository.saveAndFlush(member)
    }

    @Transactional
    fun leave(groupId: Long, userId: Long) {
        val me = access.requireMember(groupId, userId)
        val others = memberRepository.lockAllForGroup(groupId).filter { it.active && it.id != me.id }
        if (others.isEmpty()) {
            // Last member out: nobody can use the group anymore.
            groupRepository.deleteById(groupId)
            return
        }
        if (me.role == GroupRole.OWNER) throw ConflictException("Transfer ownership to another member before leaving")
        exitChecks.forEach { it.checkCanLeave(me) }
        deactivate(me, MemberStatus.LEFT)
    }

    @Transactional
    fun removeMember(groupId: Long, userId: Long, memberId: Long) {
        val me = access.requireManager(groupId, userId)
        val target = findActiveMember(groupId, memberId)
        if (target.id == me.id) throw BadRequestException("Use leave to exit the group yourself")
        // Admins may remove ordinary members only; the owner may remove anyone but themselves.
        if (target.role == GroupRole.OWNER || (me.role == GroupRole.ADMIN && target.role == GroupRole.ADMIN)) {
            throw ForbiddenException("You can't remove this member")
        }
        deactivate(target, MemberStatus.REMOVED)
    }

    @Transactional
    fun changeRole(groupId: Long, userId: Long, memberId: Long, role: GroupRole) {
        access.requireOwner(groupId, userId)
        if (role == GroupRole.OWNER) throw BadRequestException("Use transfer ownership to make someone the owner")
        val target = findActiveMember(groupId, memberId)
        if (target.role == GroupRole.OWNER) throw BadRequestException("The owner's role can't be changed")
        target.role = role
    }

    @Transactional
    fun transferOwnership(groupId: Long, userId: Long, memberId: Long) {
        val me = access.requireOwner(groupId, userId)
        val target = findActiveMember(groupId, memberId)
        if (target.id == me.id) return
        // Order matters: the database allows only one active OWNER per group, so demote first.
        me.role = GroupRole.ADMIN
        memberRepository.saveAndFlush(me)
        target.role = GroupRole.OWNER
        memberRepository.saveAndFlush(target)
    }

    // Used when an account is deleted: hand over ownership automatically, or close the group
    // if nobody else is left. The membership row stays (anonymized) for old records.
    @Transactional
    fun removeDeletedUser(userId: Long) {
        for (membership in memberRepository.findByUserIdAndStatus(userId, MemberStatus.ACTIVE)) {
            val others = memberRepository.lockAllForGroup(membership.groupId)
                .filter { it.active && it.id != membership.id }
                .sortedWith(compareBy({ it.role != GroupRole.ADMIN }, { it.joinedAt }))
            if (others.isEmpty()) {
                groupRepository.deleteById(membership.groupId)
                continue
            }
            val wasOwner = membership.role == GroupRole.OWNER
            membership.role = GroupRole.MEMBER
            deactivate(membership, MemberStatus.LEFT)
            if (wasOwner) {
                others.first().role = GroupRole.OWNER
                memberRepository.saveAndFlush(others.first())
            }
        }
    }

    // The single place where a membership ends (leave, removal, account deletion). Other modules
    // react to the event, e.g. tasks assigned to this person become free for anyone to take.
    private fun deactivate(member: GroupMember, status: MemberStatus) {
        member.status = status
        member.leftAt = clock.instant()
        memberRepository.saveAndFlush(member)
        events.publishEvent(MemberDeactivatedEvent(member.groupId, checkNotNull(member.id)))
    }

    private fun findActiveMember(groupId: Long, memberId: Long): GroupMember {
        val member = memberRepository.findById(memberId).orElse(null)
        if (member == null || member.groupId != groupId || !member.active) throw NotFoundException("Member not found")
        return member
    }

    private fun checkGroupLimit(userId: Long) {
        if (memberRepository.countByUserIdAndStatus(userId, MemberStatus.ACTIVE) >= MAX_GROUPS_PER_USER) {
            throw ConflictException("You can be in at most $MAX_GROUPS_PER_USER groups")
        }
    }

    companion object {
        const val DELETED_USER_NAME = "Deleted user"
    }
}
