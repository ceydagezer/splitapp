package com.splitapp.group

import com.splitapp.common.AppProperties
import com.splitapp.common.ConflictException
import com.splitapp.common.FailureLimiter
import com.splitapp.common.ForbiddenException
import com.splitapp.common.NotFoundException
import com.splitapp.user.UserRepository
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration

// Stops brute-forcing invite codes: 20 unknown codes per user per 15 minutes, then 429.
@Component
class InviteCodeLimiter(clock: Clock) : FailureLimiter(clock, maxFailures = 20, window = Duration.ofMinutes(15))

@Service
class InviteService(
    private val inviteRepository: GroupInviteRepository,
    private val groupRepository: GroupRepository,
    private val memberRepository: GroupMemberRepository,
    private val userRepository: UserRepository,
    private val groupService: GroupService,
    private val access: GroupAccess,
    private val limiter: InviteCodeLimiter,
    private val appProperties: AppProperties,
    private val clock: Clock,
) {
    private val random = SecureRandom()

    // --- shareable codes (link and QR code contain the same code) ---

    @Transactional
    fun createLink(groupId: Long, userId: Long, request: CreateInviteRequest): InviteResponse {
        requireCanInvite(groupId, userId)
        val now = clock.instant()
        val invite = inviteRepository.save(
            GroupInvite(
                groupId = groupId,
                code = newCode(),
                createdBy = userId,
                inviteeUserId = null,
                expiresAt = now.plus(Duration.ofHours(request.expiresInHours.toLong())),
                maxUses = request.maxUses,
                createdAt = now,
            ),
        )
        return invite.toResponse()
    }

    @Transactional(readOnly = true)
    fun listLinks(groupId: Long, userId: Long): List<InviteResponse> {
        access.requireManager(groupId, userId)
        return inviteRepository.findUsableLinks(groupId, clock.instant()).map { it.toResponse() }
    }

    @Transactional
    fun revoke(groupId: Long, userId: Long, inviteId: Long) {
        access.requireManager(groupId, userId)
        val invite = inviteRepository.findById(inviteId).orElse(null)
        if (invite == null || invite.groupId != groupId) throw NotFoundException("Invite not found")
        if (invite.revokedAt == null) invite.revokedAt = clock.instant()
    }

    // Shows the group before joining. Nothing changes until the user calls accept.
    @Transactional(readOnly = true)
    fun preview(code: String, userId: Long): InvitePreview {
        val invite = findUsable(code, userId)
        val group = groupRepository.findById(invite.groupId).orElseThrow { invalidInvite() }
        return InvitePreview(
            groupName = group.name,
            groupType = group.type,
            memberCount = memberRepository.countByGroupIdAndStatus(invite.groupId, MemberStatus.ACTIVE),
            invitedBy = invite.createdBy?.let { id -> userRepository.findById(id).orElse(null)?.name },
            alreadyMember = isActiveMember(invite.groupId, userId),
        )
    }

    @Transactional
    fun accept(code: String, userId: Long): GroupDetail {
        val invite = findUsable(code, userId)
        return use(invite, userId)
    }

    // --- direct invitations to one user (by their public username) ---

    @Transactional
    fun inviteUser(groupId: Long, userId: Long, request: DirectInviteRequest): PendingInvitation {
        requireCanInvite(groupId, userId)
        val invitee = userRepository.findByUsername(request.username) ?: throw NotFoundException("User not found")
        val inviteeId = checkNotNull(invitee.id)
        if (isActiveMember(groupId, inviteeId)) throw ConflictException("This user is already a member")

        val now = clock.instant()
        val existing = inviteRepository.findPendingForUser(inviteeId, now).firstOrNull { it.groupId == groupId }
        val invite = existing ?: inviteRepository.save(
            GroupInvite(
                groupId = groupId,
                code = newCode(),
                createdBy = userId,
                inviteeUserId = inviteeId,
                expiresAt = now.plus(Duration.ofHours(DEFAULT_INVITE_HOURS.toLong())),
                maxUses = 1,
                createdAt = now,
            ),
        )
        return invite.toPending()
    }

    @Transactional(readOnly = true)
    fun pendingFor(userId: Long): List<PendingInvitation> =
        inviteRepository.findPendingForUser(userId, clock.instant()).map { it.toPending() }

    @Transactional
    fun acceptDirect(inviteId: Long, userId: Long): GroupDetail {
        val invite = findDirect(inviteId, userId)
        return use(invite, userId)
    }

    @Transactional
    fun declineDirect(inviteId: Long, userId: Long) {
        findDirect(inviteId, userId).revokedAt = clock.instant()
    }

    // --- helpers ---

    private fun use(invite: GroupInvite, userId: Long): GroupDetail {
        groupService.join(invite.groupId, userId)
        invite.useCount += 1
        return groupService.detail(invite.groupId, userId)
    }

    // Codes are compared case-insensitively and without spaces or dashes, so "abcd-efgh 23" works when typed.
    // Unknown, expired, used-up and revoked codes look the same from outside, and count as a failed guess.
    private fun findUsable(rawCode: String, userId: Long): GroupInvite {
        val key = "invite:$userId"
        limiter.checkAllowed(key)
        val code = rawCode.uppercase().filter { it.isLetterOrDigit() }
        val invite = inviteRepository.findByCode(code)
        // Direct invitations are only for their invitee; for anyone else they don't exist.
        if (invite == null || !invite.usableAt(clock.instant()) || (invite.inviteeUserId != null && invite.inviteeUserId != userId)) {
            limiter.recordFailure(key)
            throw invalidInvite()
        }
        return invite
    }

    private fun findDirect(inviteId: Long, userId: Long): GroupInvite {
        val invite = inviteRepository.findById(inviteId).orElse(null)
        if (invite == null || invite.inviteeUserId != userId || !invite.usableAt(clock.instant())) throw invalidInvite()
        return invite
    }

    private fun requireCanInvite(groupId: Long, userId: Long) {
        val member = access.requireMember(groupId, userId)
        val group = groupRepository.findById(groupId).orElseThrow { NotFoundException("Group not found") }
        if (!member.canManage && !group.membersCanInvite) throw ForbiddenException("Only admins can invite people to this group")
    }

    private fun isActiveMember(groupId: Long, userId: Long): Boolean =
        memberRepository.findByGroupIdAndUserId(groupId, userId)?.active == true

    private fun newCode(): String {
        repeat(5) {
            val code = (1..CODE_LENGTH).map { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] }.joinToString("")
            if (!inviteRepository.existsByCode(code)) return code
        }
        error("Could not generate a unique invite code")
    }

    private fun invalidInvite() = NotFoundException("This invitation is invalid or has expired")

    private fun GroupInvite.toResponse() = InviteResponse(
        id = checkNotNull(id),
        code = code,
        link = "${appProperties.publicBaseUrl.trimEnd('/')}/join/$code",
        expiresAt = expiresAt,
        maxUses = maxUses,
        useCount = useCount,
    )

    private fun GroupInvite.toPending(): PendingInvitation {
        val group = groupRepository.findById(groupId).orElseThrow()
        return PendingInvitation(
            id = checkNotNull(id),
            groupName = group.name,
            groupType = group.type,
            invitedBy = createdBy?.let { userRepository.findById(it).orElse(null)?.name },
            expiresAt = expiresAt,
        )
    }

    private companion object {
        // No 0/O, 1/I/L: codes are read aloud and typed from QR fallbacks. 31 symbols ^ 10 ≈ 8 * 10^14 codes.
        const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        const val CODE_LENGTH = 10
    }
}
