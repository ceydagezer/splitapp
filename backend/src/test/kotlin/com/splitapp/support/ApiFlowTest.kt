package com.splitapp.support

import org.springframework.http.MediaType
import org.springframework.test.json.JsonCompareMode
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

// Shared helpers for multi-user integration tests: several real accounts talk to the API like
// separate phones. Subclasses add @SpringBootTest, @AutoConfigureMockMvc, @ActiveProfiles("test")
// and @Transactional (every test is rolled back, so tests never see each other's data).
abstract class ApiFlowTest(protected val mockMvc: MockMvc) {

    private val json = JsonMapper.builder().build()

    inner class Client(val token: String, val id: Long, val username: String, val email: String) {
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

    protected fun ResultActionsDsl.body(): Map<*, *> = json.readValue(andReturn().response.contentAsString, Map::class.java)

    protected fun ResultActionsDsl.andExpectError(status: Int, message: String) = andExpect {
        status { isEqualTo(status) }
        content { json("""{"error":"$message"}""", JsonCompareMode.STRICT) }
    }

    protected fun newUser(name: String = "User"): Client {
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

    protected fun Client.createGroup(name: String = "Our flat", type: String = "HOUSEMATES"): Long =
        (call("POST", "/groups", """{"name":"$name","type":"$type"}""").andExpect { status { isCreated() } }.body()["id"] as Number).toLong()

    protected fun Client.createInvite(groupId: Long, maxUses: Int = 10): String =
        call("POST", "/groups/$groupId/invites", """{"maxUses":$maxUses}""").andExpect { status { isCreated() } }.body()["code"] as String

    protected fun Client.memberIdOf(groupId: Long, userId: Long): Long {
        val members = call("GET", "/groups/$groupId").body()["members"] as List<*>
        return ((members.map { it as Map<*, *> }.first { (it["userId"] as Number?)?.toLong() == userId })["memberId"] as Number).toLong()
    }

    protected fun Client.join(owner: Client, groupId: Long) {
        call("POST", "/invites/${owner.createInvite(groupId)}/accept").andExpect { status { isOk() } }
    }

    // Creates a POST and returns the new record's id.
    protected fun Client.add(path: String, body: String): Long =
        (call("POST", path, body).andExpect { status { isCreated() } }.body()["id"] as Number).toLong()

    // The usual cast: Ceyda (owner), Ali and Ayşe share a flat. c, a, y are their member ids.
    protected inner class House {
        val ceyda = newUser("Ceyda")
        val ali = newUser("Ali")
        val ayse = newUser("Ayşe")
        val groupId = ceyda.createGroup("Kadıköy evi").also { id ->
            ali.join(ceyda, id)
            ayse.join(ceyda, id)
        }
        val c = ceyda.memberIdOf(groupId, ceyda.id)
        val a = ceyda.memberIdOf(groupId, ali.id)
        val y = ceyda.memberIdOf(groupId, ayse.id)
        val expenses = "/groups/$groupId/expenses"
        val settlements = "/groups/$groupId/settlements"
        val bills = "/groups/$groupId/bills"
        val tasks = "/groups/$groupId/tasks"
        val chores = "/groups/$groupId/chores"
    }
}
