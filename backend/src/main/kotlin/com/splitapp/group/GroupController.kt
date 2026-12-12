package com.splitapp.group

import com.splitapp.common.ApiTags
import com.splitapp.security.userId
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// The group id comes from the URL, the user id from the verified token. The services check that
// this user is an active member of this group before doing anything (GroupAccess).
@Tag(name = ApiTags.GROUPS)
@RestController
@RequestMapping("/groups")
class GroupController(
    private val groupService: GroupService,
    private val inviteService: InviteService,
) {
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody request: CreateGroupRequest): GroupDetail =
        groupService.create(jwt.userId(), request)

    @GetMapping
    fun list(@AuthenticationPrincipal jwt: Jwt): List<GroupSummary> = groupService.listMine(jwt.userId())

    @GetMapping("/{groupId}")
    fun detail(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long): GroupDetail =
        groupService.detail(groupId, jwt.userId())

    @PatchMapping("/{groupId}")
    fun update(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @Valid @RequestBody request: UpdateGroupRequest): GroupDetail =
        groupService.update(groupId, jwt.userId(), request)

    @DeleteMapping("/{groupId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long) = groupService.delete(groupId, jwt.userId())

    @PostMapping("/{groupId}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun leave(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long) = groupService.leave(groupId, jwt.userId())

    @DeleteMapping("/{groupId}/members/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun removeMember(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable memberId: Long) =
        groupService.removeMember(groupId, jwt.userId(), memberId)

    @PatchMapping("/{groupId}/members/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun changeRole(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable groupId: Long,
        @PathVariable memberId: Long,
        @RequestBody request: ChangeRoleRequest,
    ) = groupService.changeRole(groupId, jwt.userId(), memberId, request.role)

    @PostMapping("/{groupId}/transfer-ownership")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun transferOwnership(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @RequestBody request: TransferOwnershipRequest) =
        groupService.transferOwnership(groupId, jwt.userId(), request.memberId)

    // --- invitations managed from inside the group ---

    @PostMapping("/{groupId}/invites")
    @ResponseStatus(HttpStatus.CREATED)
    fun createInvite(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @Valid @RequestBody request: CreateInviteRequest): InviteResponse =
        inviteService.createLink(groupId, jwt.userId(), request)

    @GetMapping("/{groupId}/invites")
    fun invites(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long): List<InviteResponse> =
        inviteService.listLinks(groupId, jwt.userId())

    @DeleteMapping("/{groupId}/invites/{inviteId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revokeInvite(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable inviteId: Long) =
        inviteService.revoke(groupId, jwt.userId(), inviteId)

    @PostMapping("/{groupId}/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    fun inviteUser(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @Valid @RequestBody request: DirectInviteRequest): PendingInvitation =
        inviteService.inviteUser(groupId, jwt.userId(), request)
}

// The invited person's side: look at an invitation, then accept or decline it.
@Tag(name = ApiTags.INVITATIONS)
@RestController
class InvitationController(private val inviteService: InviteService) {

    @GetMapping("/invites/{code}")
    fun preview(@AuthenticationPrincipal jwt: Jwt, @PathVariable code: String): InvitePreview =
        inviteService.preview(code, jwt.userId())

    @PostMapping("/invites/{code}/accept")
    fun accept(@AuthenticationPrincipal jwt: Jwt, @PathVariable code: String): GroupDetail =
        inviteService.accept(code, jwt.userId())

    @GetMapping("/me/invitations")
    fun pending(@AuthenticationPrincipal jwt: Jwt): List<PendingInvitation> = inviteService.pendingFor(jwt.userId())

    @PostMapping("/me/invitations/{inviteId}/accept")
    fun acceptDirect(@AuthenticationPrincipal jwt: Jwt, @PathVariable inviteId: Long): GroupDetail =
        inviteService.acceptDirect(inviteId, jwt.userId())

    @PostMapping("/me/invitations/{inviteId}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun declineDirect(@AuthenticationPrincipal jwt: Jwt, @PathVariable inviteId: Long) =
        inviteService.declineDirect(inviteId, jwt.userId())
}
