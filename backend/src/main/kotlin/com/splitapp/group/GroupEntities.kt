package com.splitapp.group

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

enum class GroupType { HOUSEMATES, ROOMMATES, FAMILY, COWORKERS, COUPLE, TRAVEL, CUSTOM }

// OWNER: everything, including deleting the group and changing roles (exactly one per group).
// ADMIN: manage invites, edit the group, remove ordinary members.
// MEMBER: use the group.
enum class GroupRole { OWNER, ADMIN, MEMBER }

enum class MemberStatus { ACTIVE, LEFT, REMOVED }

@Entity
@Table(name = "groups")
class Group(
    @Column(nullable = false, length = 60)
    var name: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var type: GroupType,

    @Column(nullable = false, length = 3)
    var currency: String,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "members_can_invite", nullable = false)
    var membersCanInvite: Boolean = true

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant = Instant.now()
}

// We store ids (groupId, userId) instead of JPA relationships (@ManyToOne). Queries stay explicit and
// predictable, and no lazy-loading surprises happen when objects leave the transaction.
@Entity
@Table(name = "group_members")
class GroupMember(
    @Column(name = "group_id", nullable = false)
    var groupId: Long,

    @Column(name = "user_id")
    var userId: Long?,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    var role: GroupRole,

    @Column(name = "joined_at", nullable = false)
    var joinedAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    var status: MemberStatus = MemberStatus.ACTIVE

    @Column(name = "left_at")
    var leftAt: Instant? = null

    val active: Boolean get() = status == MemberStatus.ACTIVE
    val canManage: Boolean get() = role == GroupRole.OWNER || role == GroupRole.ADMIN
}

@Entity
@Table(name = "group_invites")
class GroupInvite(
    @Column(name = "group_id", nullable = false)
    var groupId: Long,

    @Column(nullable = false, unique = true, length = 16)
    var code: String,

    @Column(name = "created_by")
    var createdBy: Long?,

    @Column(name = "invitee_user_id")
    var inviteeUserId: Long?,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: Instant,

    @Column(name = "max_uses", nullable = false)
    var maxUses: Int,

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "use_count", nullable = false)
    var useCount: Int = 0

    @Column(name = "revoked_at")
    var revokedAt: Instant? = null

    fun usableAt(now: Instant): Boolean = revokedAt == null && expiresAt.isAfter(now) && useCount < maxUses
}
