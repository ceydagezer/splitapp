package com.splitapp.group

import com.splitapp.user.AvatarDto
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.Instant

// --- requests ---

class CreateGroupRequest(
    name: String,
    val type: GroupType,
    @field:Pattern(regexp = "[A-Z]{3}", message = "Currency must be a 3-letter code like TRY")
    val currency: String = "TRY",
) {
    @NotBlank(message = "Group name must be 1-60 characters")
    @Size(max = 60, message = "Group name must be 1-60 characters")
    val name: String = name.trim()
}

class UpdateGroupRequest(
    name: String? = null,
    val type: GroupType? = null,
    val membersCanInvite: Boolean? = null,
) {
    @Size(min = 1, max = 60, message = "Group name must be 1-60 characters")
    val name: String? = name?.trim()
}

class CreateInviteRequest(
    @field:Min(1) @field:Max(MAX_INVITE_HOURS.toLong())
    val expiresInHours: Int = DEFAULT_INVITE_HOURS,
    @field:Min(1) @field:Max(MAX_GROUP_MEMBERS.toLong())
    val maxUses: Int = 10,
)

class DirectInviteRequest(username: String) {
    @NotBlank(message = "Username is required")
    val username: String = username.trim().lowercase()
}

class ChangeRoleRequest(val role: GroupRole)

class TransferOwnershipRequest(val memberId: Long)

// --- responses ---

data class GroupSummary(
    val id: Long,
    val name: String,
    val type: GroupType,
    val currency: String,
    val myRole: GroupRole,
    val memberCount: Long,
)

// What group members can see about each other. The email is included only if that user allows it.
data class MemberResponse(
    val memberId: Long,
    val userId: Long?,
    val name: String,
    val username: String?,
    val email: String?,
    val avatar: AvatarDto?,
    val role: GroupRole,
    val joinedAt: Instant,
)

data class GroupDetail(
    val id: Long,
    val name: String,
    val type: GroupType,
    val currency: String,
    val membersCanInvite: Boolean,
    val myRole: GroupRole,
    val myMemberId: Long,
    val members: List<MemberResponse>,
)

data class InviteResponse(
    val id: Long,
    val code: String,
    val link: String,
    val expiresAt: Instant,
    val maxUses: Int,
    val useCount: Int,
)

// Shown before joining, so the user knows what they are accepting. Deliberately minimal.
data class InvitePreview(
    val groupName: String,
    val groupType: GroupType,
    val memberCount: Long,
    val invitedBy: String?,
    val alreadyMember: Boolean,
)

data class PendingInvitation(
    val id: Long,
    val groupName: String,
    val groupType: GroupType,
    val invitedBy: String?,
    val expiresAt: Instant,
)

const val MAX_GROUP_MEMBERS = 50
const val MAX_GROUPS_PER_USER = 30
const val DEFAULT_INVITE_HOURS = 7 * 24
const val MAX_INVITE_HOURS = 30 * 24
