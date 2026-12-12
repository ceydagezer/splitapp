package com.splitapp.group

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface GroupRepository : JpaRepository<Group, Long>

data class GroupMemberCount(val groupId: Long, val count: Long)

interface GroupMemberRepository : JpaRepository<GroupMember, Long> {

    fun findByGroupIdAndUserId(groupId: Long, userId: Long): GroupMember?

    fun findByGroupIdAndStatusOrderByJoinedAt(groupId: Long, status: MemberStatus): List<GroupMember>

    fun findByGroupIdOrderByJoinedAt(groupId: Long): List<GroupMember>

    fun findByUserIdAndStatus(userId: Long, status: MemberStatus): List<GroupMember>

    fun countByGroupIdAndStatus(groupId: Long, status: MemberStatus): Long

    fun countByUserIdAndStatus(userId: Long, status: MemberStatus): Long

    // Active member counts of several groups in one query.
    @Query(
        "select new com.splitapp.group.GroupMemberCount(m.groupId, count(m)) from GroupMember m " +
            "where m.groupId in :groupIds and m.status = com.splitapp.group.MemberStatus.ACTIVE group by m.groupId",
    )
    fun countActiveByGroupIds(groupIds: Collection<Long>): List<GroupMemberCount>

    // Locks the group's membership rows, so two simultaneous changes (e.g. two admins removing the
    // last other admin, two joins hitting the member limit, or someone leaving while an expense with
    // them is being added) are applied one after the other.
    // Always in id order: if two transactions locked the same rows in different orders, each could end
    // up waiting for a row the other one holds (a deadlock).
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from GroupMember m where m.groupId = :groupId order by m.id")
    fun lockAllForGroup(groupId: Long): List<GroupMember>
}

interface GroupInviteRepository : JpaRepository<GroupInvite, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findByCode(code: String): GroupInvite?

    fun existsByCode(code: String): Boolean

    @Query(
        "select i from GroupInvite i where i.groupId = :groupId and i.inviteeUserId is null " +
            "and i.revokedAt is null and i.expiresAt > :now and i.useCount < i.maxUses order by i.createdAt desc",
    )
    fun findUsableLinks(groupId: Long, now: Instant): List<GroupInvite>

    @Query(
        "select i from GroupInvite i where i.inviteeUserId = :userId " +
            "and i.revokedAt is null and i.expiresAt > :now and i.useCount < i.maxUses order by i.createdAt desc",
    )
    fun findPendingForUser(userId: Long, now: Instant): List<GroupInvite>
}
