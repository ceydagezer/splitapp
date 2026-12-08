package com.splitapp.group

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.json.JsonCompareMode
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Multi-user integration tests for groups: several real accounts talk to the API like separate phones.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class GroupFlowTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val inviteRepository: GroupInviteRepository,
    @Autowired private val groupRepository: GroupRepository,
) {
    private val json = JsonMapper.builder().build()

    private inner class Client(val token: String, val id: Long, val username: String, val email: String) {
        fun call(method: String, path: String, body: String? = null): ResultActionsDsl {
            val setup: MockHttpServletRequestDsl.() -> Unit = {
                header("Authorization", "Bearer $token")
                if (body != null) {
                    contentType = MediaType.APPLICATION_JSON
                    content = body
                }
            }
            return when (method) {
                "GET" -> mockMvc.get(path, dsl = setup)
                "POST" -> mockMvc.post(path, dsl = setup)
                "PATCH" -> mockMvc.patch(path, dsl = setup)
                "PUT" -> mockMvc.put(path, dsl = setup)
                "DELETE" -> mockMvc.delete(path, dsl = setup)
                else -> error(method)
            }
        }
    }

    private fun ResultActionsDsl.body(): Map<*, *> = json.readValue(andReturn().response.contentAsString, Map::class.java)

    private fun ResultActionsDsl.andExpectError(status: Int, message: String) = andExpect {
        status { isEqualTo(status) }
        content { json("""{"error":"$message"}""", JsonCompareMode.STRICT) }
    }

    private fun newUser(name: String = "User"): Client {
        val email = "u-${UUID.randomUUID()}@example.com"
        val body = mockMvc.post("/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"$name","email":"$email","password":"password123","acceptTerms":true}"""
        }.andExpect { status { isCreated() } }.body()
        val token = body["accessToken"] as String
        val id = ((body["user"] as Map<*, *>)["id"] as Number).toLong()
        val username = "u" + UUID.randomUUID().toString().replace("-", "").take(12)
        val client = Client(token, id, username, email)
        client.call("PATCH", "/me", """{"username":"$username"}""").andExpect { status { isOk() } }
        return client
    }

    private fun Client.createGroup(name: String = "Our flat", type: String = "HOUSEMATES"): Long =
        (call("POST", "/groups", """{"name":"$name","type":"$type"}""").andExpect { status { isCreated() } }.body()["id"] as Number).toLong()

    private fun Client.createInvite(groupId: Long, maxUses: Int = 10): String =
        call("POST", "/groups/$groupId/invites", """{"maxUses":$maxUses}""").andExpect { status { isCreated() } }.body()["code"] as String

    private fun Client.memberIdOf(groupId: Long, userId: Long): Long {
        val members = call("GET", "/groups/$groupId").body()["members"] as List<*>
        return ((members.map { it as Map<*, *> }.first { (it["userId"] as Number?)?.toLong() == userId })["memberId"] as Number).toLong()
    }

    private fun Client.join(owner: Client, groupId: Long) {
        call("POST", "/invites/${owner.createInvite(groupId)}/accept").andExpect { status { isOk() } }
    }

    // --- creating and isolation ---

    @Test
    fun `creator becomes the owner and sees the group in their list`() {
        val ceyda = newUser("Ceyda")
        val groupId = ceyda.createGroup("Kadıköy evi")

        ceyda.call("GET", "/groups/$groupId").andExpect {
            status { isOk() }
            jsonPath("$.myRole") { value("OWNER") }
            jsonPath("$.members.length()") { value(1) }
            jsonPath("$.members[0].name") { value("Ceyda") }
        }
        ceyda.call("GET", "/groups").andExpect {
            jsonPath("$[0].name") { value("Kadıköy evi") }
            jsonPath("$[0].memberCount") { value(1) }
        }
    }

    @Test
    fun `invalid group data is rejected`() {
        val ceyda = newUser()
        ceyda.call("POST", "/groups", """{"name":"  ","type":"HOUSEMATES"}""").andExpectError(400, "Group name must be 1-60 characters")
        ceyda.call("POST", "/groups", """{"name":"x","type":"SPACESHIP"}""").andExpectError(400, "Request body is invalid")
    }

    @Test
    fun `outsiders can't see or touch a group, and get 404 rather than 403`() {
        val owner = newUser()
        val outsider = newUser()
        val groupId = owner.createGroup()

        outsider.call("GET", "/groups/$groupId").andExpectError(404, "Group not found")
        outsider.call("PATCH", "/groups/$groupId", """{"name":"hacked"}""").andExpectError(404, "Group not found")
        outsider.call("POST", "/groups/$groupId/invites", "{}").andExpectError(404, "Group not found")
        outsider.call("DELETE", "/groups/$groupId").andExpectError(404, "Group not found")
        outsider.call("GET", "/groups").andExpect { jsonPath("$.length()") { value(0) } }
    }

    @Test
    fun `a member id from another group can't be used through my group`() {
        val alice = newUser()
        val bob = newUser()
        val aliceGroup = alice.createGroup()
        val bobGroup = bob.createGroup()
        val bobsMemberId = bob.memberIdOf(bobGroup, bob.id)

        alice.call("DELETE", "/groups/$aliceGroup/members/$bobsMemberId").andExpectError(404, "Member not found")
    }

    // --- invitations ---

    @Test
    fun `joining needs an explicit accept, the preview alone adds nobody`() {
        val owner = newUser("Owner")
        val guest = newUser("Guest")
        val groupId = owner.createGroup("Trip")
        val code = owner.createInvite(groupId)

        guest.call("GET", "/invites/$code").andExpect {
            status { isOk() }
            jsonPath("$.groupName") { value("Trip") }
            jsonPath("$.invitedBy") { value("Owner") }
            jsonPath("$.alreadyMember") { value(false) }
        }
        guest.call("GET", "/groups/$groupId").andExpect { status { isNotFound() } }

        guest.call("POST", "/invites/$code/accept").andExpect {
            status { isOk() }
            jsonPath("$.myRole") { value("MEMBER") }
            jsonPath("$.members.length()") { value(2) }
        }
        guest.call("POST", "/invites/$code/accept").andExpectError(409, "You are already a member of this group")
    }

    @Test
    fun `codes can be typed in lowercase with dashes and spaces`() {
        val owner = newUser()
        val guest = newUser()
        val groupId = owner.createGroup()
        val code = owner.createInvite(groupId)
        val typed = code.lowercase().chunked(4).joinToString("- ")

        guest.call("POST", "/invites/$typed/accept").andExpect { status { isOk() } }
    }

    @Test
    fun `used-up and revoked invites stop working`() {
        val owner = newUser()
        val groupId = owner.createGroup()
        val single = owner.createInvite(groupId, maxUses = 1)
        newUser().call("POST", "/invites/$single/accept").andExpect { status { isOk() } }
        newUser().call("POST", "/invites/$single/accept").andExpectError(404, "This invitation is invalid or has expired")

        val code = owner.createInvite(groupId)
        val inviteId = inviteRepository.findAll().first { it.code == code }.id
        owner.call("DELETE", "/groups/$groupId/invites/$inviteId").andExpect { status { isNoContent() } }
        newUser().call("GET", "/invites/$code").andExpectError(404, "This invitation is invalid or has expired")
    }

    @Test
    fun `guessing invite codes is rate limited`() {
        val guesser = newUser()
        repeat(20) { guesser.call("GET", "/invites/WRONGCODE$it").andExpect { status { isNotFound() } } }
        guesser.call("GET", "/invites/ANYTHING").andExpectError(429, "Too many attempts, please try again later")
    }

    @Test
    fun `only managers can invite when the group says so`() {
        val owner = newUser()
        val member = newUser()
        val groupId = owner.createGroup()
        member.join(owner, groupId)

        member.call("POST", "/groups/$groupId/invites", "{}").andExpect { status { isCreated() } }
        owner.call("PATCH", "/groups/$groupId", """{"membersCanInvite":false}""").andExpect { status { isOk() } }
        member.call("POST", "/groups/$groupId/invites", "{}").andExpectError(403, "Only admins can invite people to this group")
        member.call("PATCH", "/groups/$groupId", """{"name":"mine now"}""").andExpectError(403, "Only the group owner or an admin can do this")
    }

    @Test
    fun `direct invitations wait for the invitee and are private to them`() {
        val owner = newUser("Owner")
        val invitee = newUser("Invitee")
        val stranger = newUser()
        val groupId = owner.createGroup("Family")

        val inviteId = (owner.call("POST", "/groups/$groupId/invitations", """{"username":"${invitee.username.uppercase()}"}""")
            .andExpect { status { isCreated() } }.body()["id"] as Number).toLong()

        invitee.call("GET", "/groups/$groupId").andExpect { status { isNotFound() } }
        invitee.call("GET", "/me/invitations").andExpect {
            jsonPath("$[0].groupName") { value("Family") }
            jsonPath("$[0].invitedBy") { value("Owner") }
        }
        stranger.call("POST", "/me/invitations/$inviteId/accept").andExpectError(404, "This invitation is invalid or has expired")
        val code = inviteRepository.findById(inviteId).orElseThrow().code
        stranger.call("POST", "/invites/$code/accept").andExpectError(404, "This invitation is invalid or has expired")

        invitee.call("POST", "/me/invitations/$inviteId/accept").andExpect { status { isOk() } }
        invitee.call("GET", "/groups/$groupId").andExpect { status { isOk() } }
    }

    @Test
    fun `declined direct invitations disappear`() {
        val owner = newUser()
        val invitee = newUser()
        val groupId = owner.createGroup()
        val inviteId = (owner.call("POST", "/groups/$groupId/invitations", """{"username":"${invitee.username}"}""").body()["id"] as Number).toLong()

        invitee.call("POST", "/me/invitations/$inviteId/decline").andExpect { status { isNoContent() } }
        invitee.call("GET", "/me/invitations").andExpect { jsonPath("$.length()") { value(0) } }
        invitee.call("POST", "/me/invitations/$inviteId/accept").andExpect { status { isNotFound() } }
    }

    // --- roles, removing, leaving ---

    @Test
    fun `roles decide who may remove whom`() {
        val owner = newUser()
        val admin = newUser()
        val member = newUser()
        val other = newUser()
        val groupId = owner.createGroup()
        listOf(admin, member, other).forEach { it.join(owner, groupId) }
        val adminId = owner.memberIdOf(groupId, admin.id)
        val memberId = owner.memberIdOf(groupId, member.id)
        val ownerId = owner.memberIdOf(groupId, owner.id)
        val otherId = owner.memberIdOf(groupId, other.id)

        owner.call("PATCH", "/groups/$groupId/members/$adminId", """{"role":"ADMIN"}""").andExpect { status { isNoContent() } }
        member.call("DELETE", "/groups/$groupId/members/$otherId").andExpectError(403, "Only the group owner or an admin can do this")
        admin.call("DELETE", "/groups/$groupId/members/$ownerId").andExpectError(403, "You can't remove this member")
        admin.call("PATCH", "/groups/$groupId/members/$memberId", """{"role":"ADMIN"}""").andExpectError(403, "Only the group owner can do this")

        admin.call("DELETE", "/groups/$groupId/members/$memberId").andExpect { status { isNoContent() } }
        member.call("GET", "/groups/$groupId").andExpectError(404, "Group not found")
    }

    @Test
    fun `the owner must hand over the group before leaving`() {
        val owner = newUser()
        val member = newUser()
        val groupId = owner.createGroup()
        member.join(owner, groupId)

        owner.call("POST", "/groups/$groupId/leave").andExpectError(409, "Transfer ownership to another member before leaving")

        val memberId = owner.memberIdOf(groupId, member.id)
        owner.call("POST", "/groups/$groupId/transfer-ownership", """{"memberId":$memberId}""").andExpect { status { isNoContent() } }
        member.call("GET", "/groups/$groupId").andExpect { jsonPath("$.myRole") { value("OWNER") } }
        owner.call("POST", "/groups/$groupId/leave").andExpect { status { isNoContent() } }
        owner.call("GET", "/groups/$groupId").andExpect { status { isNotFound() } }
    }

    @Test
    fun `a member who left can come back with a new invite`() {
        val owner = newUser()
        val member = newUser()
        val groupId = owner.createGroup()
        member.join(owner, groupId)
        member.call("POST", "/groups/$groupId/leave").andExpect { status { isNoContent() } }

        member.join(owner, groupId)
        member.call("GET", "/groups/$groupId").andExpect { jsonPath("$.myRole") { value("MEMBER") } }
    }

    @Test
    fun `only the owner can delete the group`() {
        val owner = newUser()
        val admin = newUser()
        val groupId = owner.createGroup()
        admin.join(owner, groupId)
        owner.call("PATCH", "/groups/$groupId/members/${owner.memberIdOf(groupId, admin.id)}", """{"role":"ADMIN"}""")

        admin.call("DELETE", "/groups/$groupId").andExpectError(403, "Only the group owner can do this")
        owner.call("DELETE", "/groups/$groupId").andExpect { status { isNoContent() } }
        admin.call("GET", "/groups/$groupId").andExpect { status { isNotFound() } }
    }

    // --- privacy and account deletion ---

    @Test
    fun `emails are visible to group members only when the user allows it`() {
        val owner = newUser()
        val member = newUser()
        val groupId = owner.createGroup()
        member.join(owner, groupId)

        fun emailOf(userId: Long) = (owner.call("GET", "/groups/$groupId").body()["members"] as List<*>)
            .map { it as Map<*, *> }.first { (it["userId"] as Number).toLong() == userId }["email"]

        assertNull(emailOf(member.id))
        member.call(
            "PUT", "/me/preferences",
            """{"notifyExpenses":true,"notifyPayments":true,"notifyTasks":true,"notifyShopping":true,"notifyInvites":true,"showEmailToGroups":true}""",
        ).andExpect { status { isOk() } }
        assertEquals(member.email, emailOf(member.id))
    }

    @Test
    fun `deleting an account hands groups over or closes them`() {
        val leaving = newUser()
        val admin = newUser()
        val shared = leaving.createGroup("Shared")
        val solo = leaving.createGroup("Solo")
        admin.join(leaving, shared)
        leaving.call("PATCH", "/groups/$shared/members/${leaving.memberIdOf(shared, admin.id)}", """{"role":"ADMIN"}""")

        leaving.call("DELETE", "/me", """{"confirm":"DELETE","password":"password123"}""").andExpect { status { isNoContent() } }

        // The shared group lives on with the admin as the new owner.
        val detail = admin.call("GET", "/groups/$shared").andExpect { status { isOk() } }.body()
        assertEquals("OWNER", detail["myRole"])
        assertEquals(1, (detail["members"] as List<*>).size)
        // The group nobody else was in is gone.
        assertFalse(groupRepository.existsById(solo))
        assertTrue(groupRepository.existsById(shared))
    }
}
