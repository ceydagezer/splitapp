package com.splitapp.finance

import com.splitapp.support.ApiFlowTest
import jakarta.persistence.EntityManager
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.data.domain.Pageable
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Three housemates share expenses through the real API. Amounts are in kuruş: 10000 = 100.00 TL.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class FinanceFlowTest(
    @Autowired mockMvc: MockMvc,
    @Autowired private val entityManager: EntityManager,
    @Autowired private val expenseRepository: ExpenseRepository,
    @Autowired private val settlementRepository: SettlementRepository,
) : ApiFlowTest(mockMvc) {

    private inner class House {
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
    }

    private fun expense(
        amount: Long,
        paidBy: String,
        parts: String,
        type: String = "EQUAL",
        description: String = "Market",
        date: String = "2026-12-10",
    ) = """{"description":"$description","amount":$amount,"category":"GROCERIES","date":"$date",""" +
        """"paidBy":$paidBy,"split":{"type":"$type","parts":$parts}}"""

    private fun paidBy(memberId: Long) = """[{"memberId":$memberId}]"""

    private fun members(vararg ids: Long) = ids.joinToString(",", "[", "]") { """{"memberId":$it}""" }

    private fun values(vararg parts: Pair<Long, Long>) =
        parts.joinToString(",", "[", "]") { """{"memberId":${it.first},"value":${it.second}}""" }

    private fun ApiFlowTest.Client.add(path: String, body: String): Long =
        (call("POST", path, body).andExpect { status { isCreated() } }.body()["id"] as Number).toLong()

    private fun ApiFlowTest.Client.nets(groupId: Long): Map<Long, Long> =
        (call("GET", "/groups/$groupId/balances").andExpect { status { isOk() } }.body()["members"] as List<*>)
            .map { it as Map<*, *> }
            .associate { (it["memberId"] as Number).toLong() to (it["net"] as Number).toLong() }

    private fun payment(from: Long, to: Long, amount: Long) =
        """{"fromMemberId":$from,"toMemberId":$to,"amount":$amount,"date":"2026-12-11"}"""

    // --- splitting ---

    @Test
    fun `an equal split gives the leftover kurus to one person and balances follow`() {
        val h = House()
        h.ceyda.call("POST", h.expenses, expense(10_000, paidBy(h.c), members(h.c, h.a, h.y))).andExpect {
            status { isCreated() }
            jsonPath("$.currency") { value("TRY") }
            jsonPath("$.paidBy[0].name") { value("Ceyda") }
            jsonPath("$.paidBy[0].amount") { value(10_000) }
            jsonPath("$.split[0].amount") { value(3334) }
            jsonPath("$.split[1].amount") { value(3333) }
            jsonPath("$.split[2].name") { value("Ayşe") }
            jsonPath("$.split[2].amount") { value(3333) }
            jsonPath("$.myNet") { value(6666) }
        }

        assertEquals(mapOf(h.c to 6666L, h.a to -3333L, h.y to -3333L), h.ali.nets(h.groupId))
        h.ali.call("GET", "/groups/${h.groupId}/balances").andExpect {
            jsonPath("$.suggestedPayments.length()") { value(2) }
            jsonPath("$.suggestedPayments[0].from.name") { value("Ali") }
            jsonPath("$.suggestedPayments[0].to.name") { value("Ceyda") }
            jsonPath("$.suggestedPayments[0].amount") { value(3333) }
        }
    }

    @Test
    fun `exact, percentage and share splits`() {
        val h = House()
        h.ceyda.call("POST", h.expenses, expense(1_000, paidBy(h.a), values(h.c to 200, h.a to 300, h.y to 500), "EXACT")).andExpect {
            jsonPath("$.split[*].amount") { value(contains(300, 200, 500)) }
            jsonPath("$.myNet") { value(-200) }
        }
        h.ceyda.call("POST", h.expenses, expense(10_000, paidBy(h.c), values(h.c to 5000, h.a to 2500, h.y to 2500), "PERCENTAGE")).andExpect {
            jsonPath("$.split[*].amount") { value(contains(5000, 2500, 2500)) }
            jsonPath("$.split[*].value") { value(contains(5000, 2500, 2500)) }
        }
        h.ceyda.call("POST", h.expenses, expense(1_000, paidBy(h.y), values(h.c to 2, h.a to 1, h.y to 1), "SHARES")).andExpect {
            jsonPath("$.split[*].amount") { value(contains(250, 500, 250)) }
        }
    }

    @Test
    fun `several people can pay for one expense`() {
        val h = House()
        val payers = """[{"memberId":${h.c},"amount":600},{"memberId":${h.a},"amount":400}]"""
        h.ceyda.add(h.expenses, expense(1_000, payers, members(h.c, h.a, h.y)))

        // Shares 334 / 333 / 333.
        assertEquals(mapOf(h.c to 266L, h.a to 67L, h.y to -333L), h.ceyda.nets(h.groupId))
    }

    @Test
    fun `money rules are enforced`() {
        val h = House()
        fun rejected(body: String, message: String) = h.ceyda.call("POST", h.expenses, body).andExpectError(400, message)

        rejected(expense(1_000, paidBy(h.c), values(h.c to 500, h.a to 400), "EXACT"), "Split amounts must add up to the total")
        rejected(expense(1_000, paidBy(h.c), values(h.c to 5000, h.a to 4000), "PERCENTAGE"), "Percentages must add up to 100")
        rejected(expense(1_000, paidBy(h.c), values(h.c to 0, h.a to 1), "SHARES"), "Shares must be whole numbers from 1 to 1000")
        rejected(expense(1_000, members(h.c, h.a), members(h.c)), "Paid amounts must add up to the total")
        rejected(
            expense(1_000, """[{"memberId":${h.c},"amount":600},{"memberId":${h.a},"amount":300}]""", members(h.c)),
            "Paid amounts must add up to the total",
        )
        rejected(expense(1_000, paidBy(h.c), members(h.a, h.a)), "A person can be listed only once among payers and once in the split")
        rejected(expense(0, paidBy(h.c), members(h.c)), "Amount must be between 0.01 and 1,000,000,000")
        rejected(expense(1_000, paidBy(h.c), members(h.c), description = "   "), "Description must be 1-100 characters")
        rejected(expense(1_000, paidBy(h.c), "[]"), "Choose who shares this expense")
        rejected(expense(1_000, paidBy(h.c), members(h.c), type = "HALF"), "Request body is invalid")
        // Two huge values overflow a Long and wrap around; their "sum" plus 1002 would equal 1000.
        rejected(
            expense(1_000, paidBy(h.c), values(h.c to Long.MAX_VALUE, h.a to Long.MAX_VALUE, h.y to 1_002), "EXACT"),
            "Split amounts must add up to the total",
        )
        h.ceyda.call("GET", h.expenses).andExpect { jsonPath("$.items.length()") { value(0) } }
    }

    // --- payments and simplification ---

    @Test
    fun `payments settle debts and the person in the middle is skipped`() {
        val h = House()
        // Ceyda pays 30 TL for Ali; Ali pays 30 TL for Ayşe. Ali is even, Ayşe owes Ceyda.
        h.ceyda.add(h.expenses, expense(3_000, paidBy(h.c), values(h.a to 3_000), "EXACT"))
        h.ali.add(h.expenses, expense(3_000, paidBy(h.a), values(h.y to 3_000), "EXACT"))

        h.ayse.call("GET", "/groups/${h.groupId}/balances").andExpect {
            jsonPath("$.suggestedPayments.length()") { value(1) }
            jsonPath("$.suggestedPayments[0].from.memberId") { value(h.y) }
            jsonPath("$.suggestedPayments[0].to.memberId") { value(h.c) }
            jsonPath("$.suggestedPayments[0].amount") { value(3_000) }
        }

        h.ayse.call("POST", h.settlements, payment(h.y, h.c, 3_000)).andExpect {
            status { isCreated() }
            jsonPath("$.from.name") { value("Ayşe") }
            jsonPath("$.to.name") { value("Ceyda") }
        }
        assertEquals(mapOf(h.c to 0L, h.a to 0L, h.y to 0L), h.ceyda.nets(h.groupId))
        h.ceyda.call("GET", "/groups/${h.groupId}/balances").andExpect {
            jsonPath("$.suggestedPayments.length()") { value(0) }
        }
        h.ceyda.call("GET", h.settlements).andExpect { jsonPath("$.items[0].amount") { value(3_000) } }
    }

    @Test
    fun `only the payer, the receiver or an admin can record a payment`() {
        val h = House()
        h.ayse.call("POST", h.settlements, payment(h.a, h.c, 500))
            .andExpectError(403, "Only the payer, the receiver or a group admin can record a payment")
        h.ali.call("POST", h.settlements, payment(h.a, h.a, 500)).andExpectError(400, "A payment needs two different people")

        val id = h.ceyda.add(h.settlements, payment(h.a, h.y, 500))
        h.ali.call("DELETE", "${h.settlements}/$id").andExpectError(403, "Only the person who added this or a group admin can change it")
        h.ceyda.call("DELETE", "${h.settlements}/$id").andExpect { status { isNoContent() } }
        assertEquals(0L, h.ceyda.nets(h.groupId).getValue(h.a))
    }

    // --- editing and permissions ---

    @Test
    fun `only the author or an admin can change an expense, and edits replace the split`() {
        val h = House()
        val id = h.ali.add(h.expenses, expense(900, paidBy(h.a), members(h.c, h.a, h.y)))

        val edited = expense(900, paidBy(h.a), values(h.y to 900), "EXACT", description = "Ayşe's taxi")
        h.ayse.call("PUT", "${h.expenses}/$id", edited).andExpectError(403, "Only the person who added this or a group admin can change it")
        h.ayse.call("DELETE", "${h.expenses}/$id").andExpectError(403, "Only the person who added this or a group admin can change it")

        h.ceyda.call("PUT", "${h.expenses}/$id", edited).andExpect {
            status { isOk() }
            jsonPath("$.description") { value("Ayşe's taxi") }
            jsonPath("$.split.length()") { value(1) }
            jsonPath("$.createdBy.name") { value("Ali") }
        }
        assertEquals(mapOf(h.c to 0L, h.a to 900L, h.y to -900L), h.ceyda.nets(h.groupId))

        h.ali.call("DELETE", "${h.expenses}/$id").andExpect { status { isNoContent() } }
        h.ali.call("GET", "${h.expenses}/$id").andExpectError(404, "Expense not found")
        assertEquals(mapOf(h.c to 0L, h.a to 0L, h.y to 0L), h.ceyda.nets(h.groupId))
    }

    @Test
    fun `outsiders see nothing and other groups' ids don't work`() {
        val h = House()
        val outsider = newUser()
        val otherGroup = outsider.createGroup()
        val outsiderMember = outsider.memberIdOf(otherGroup, outsider.id)
        val expenseId = h.ceyda.add(h.expenses, expense(1_000, paidBy(h.c), members(h.c, h.a)))

        outsider.call("GET", h.expenses).andExpectError(404, "Group not found")
        outsider.call("GET", "/groups/${h.groupId}/balances").andExpectError(404, "Group not found")
        outsider.call("POST", h.expenses, expense(1_000, paidBy(h.c), members(h.c))).andExpectError(404, "Group not found")

        h.ceyda.call("POST", h.expenses, expense(1_000, paidBy(h.c), members(h.c, outsiderMember)))
            .andExpectError(400, "Everyone in the expense must be a member of this group")
        h.ceyda.call("POST", h.settlements, payment(outsiderMember, h.c, 100))
            .andExpectError(400, "Both people must be members of this group")
        // An expense of this house, asked for through another group's URL.
        outsider.call("GET", "/groups/$otherGroup/expenses/$expenseId").andExpectError(404, "Expense not found")
    }

    // --- leaving, removal, account deletion ---

    @Test
    fun `nobody leaves with an open balance, and former members stay in old records`() {
        val h = House()
        val expenseId = h.ceyda.add(h.expenses, expense(2_000, paidBy(h.c), members(h.c, h.a)))

        h.ali.call("POST", "/groups/${h.groupId}/leave").andExpectError(409, "Settle up before leaving: your balance in this group is not zero")
        h.ali.add(h.settlements, payment(h.a, h.c, 1_000))
        h.ali.call("POST", "/groups/${h.groupId}/leave").andExpect { status { isNoContent() } }

        h.ceyda.call("GET", "${h.expenses}/$expenseId").andExpect { jsonPath("$.split[1].name") { value("Ali") } }
        // Ali can't be put on new expenses any more...
        h.ceyda.call("POST", h.expenses, expense(500, paidBy(h.c), members(h.c, h.a)))
            .andExpectError(400, "Everyone in the expense must be a member of this group")
        // ...but the old expense can still be edited with Ali on it.
        h.ceyda.call("PUT", "${h.expenses}/$expenseId", expense(2_000, paidBy(h.c), members(h.c, h.a), description = "Rent"))
            .andExpect { status { isOk() } }
    }

    @Test
    fun `a removed member's debt stays visible and can still be settled`() {
        val h = House()
        h.ceyda.add(h.expenses, expense(1_000, paidBy(h.c), values(h.y to 1_000), "EXACT"))
        h.ceyda.call("DELETE", "/groups/${h.groupId}/members/${h.y}").andExpect { status { isNoContent() } }

        h.ceyda.call("GET", "/groups/${h.groupId}/balances").andExpect {
            jsonPath("$.members[?(@.memberId == ${h.y})].active") { value(contains(false)) }
            jsonPath("$.members[?(@.memberId == ${h.y})].net") { value(contains(-1_000)) }
        }
        // Ayşe paid Ceyda back in cash; the owner records it.
        h.ceyda.add(h.settlements, payment(h.y, h.c, 1_000))
        h.ceyda.call("GET", "/groups/${h.groupId}/balances").andExpect {
            jsonPath("$.members.length()") { value(2) }
        }
    }

    @Test
    fun `a deleted account shows as Deleted user and its balance remains`() {
        val h = House()
        h.ceyda.add(h.expenses, expense(1_000, paidBy(h.c), values(h.a to 1_000), "EXACT"))

        h.ali.call("DELETE", "/me", """{"confirm":"DELETE","password":"password123"}""").andExpect { status { isNoContent() } }

        h.ceyda.call("GET", "/groups/${h.groupId}/balances").andExpect {
            jsonPath("$.members[?(@.memberId == ${h.a})].name") { value(contains("Deleted user")) }
            jsonPath("$.suggestedPayments[0].from.name") { value("Deleted user") }
            jsonPath("$.suggestedPayments[0].amount") { value(1_000) }
        }
    }

    @Test
    fun `nobody can move their debt onto someone who left`() {
        val h = House()
        h.ceyda.add(h.expenses, expense(1_000, paidBy(h.c), values(h.a to 1_000), "EXACT")) // Ali owes Ceyda
        h.ayse.call("POST", "/groups/${h.groupId}/leave").andExpect { status { isNoContent() } }

        // "I paid Ayşe" would wipe Ali's debt and hand it to someone who can't see it any more.
        h.ali.call("POST", h.settlements, payment(h.a, h.y, 1_000))
            .andExpectError(403, "Only a group admin can record a payment with someone who has left the group")
        h.ali.call("POST", "/groups/${h.groupId}/leave")
            .andExpectError(409, "Settle up before leaving: your balance in this group is not zero")
        // An admin can still record real payments with former members.
        h.ceyda.call("POST", h.settlements, payment(h.y, h.c, 100)).andExpect { status { isCreated() } }
    }

    // --- limits ---

    @Test
    fun `dates must be sensible`() {
        val h = House()
        val message = "Date must be within the last 5 years and at most 1 year ahead"
        h.ceyda.call("POST", h.expenses, expense(1_000, paidBy(h.c), members(h.c), date = "2099-01-01")).andExpectError(400, message)
        h.ceyda.call("POST", h.expenses, expense(1_000, paidBy(h.c), members(h.c), date = "2020-01-01")).andExpectError(400, message)
        h.ceyda.call("POST", h.settlements, """{"fromMemberId":${h.a},"toMemberId":${h.c},"amount":100,"date":"1900-01-01"}""")
            .andExpectError(400, message)

        val id = h.ceyda.add(h.expenses, expense(1_000, paidBy(h.c), members(h.c)))
        h.ceyda.call("PUT", "${h.expenses}/$id", expense(1_000, paidBy(h.c), members(h.c), date = "2099-01-01")).andExpectError(400, message)
    }

    @Test
    fun `each person can add at most 200 expenses an hour`() {
        val h = House()
        repeat(200) { h.ceyda.add(h.expenses, expense(100, paidBy(h.c), members(h.c))) }

        h.ceyda.call("POST", h.expenses, expense(100, paidBy(h.c), members(h.c)))
            .andExpectError(429, "Too many attempts, please try again later")
        // The limit is per person, not per group.
        h.ali.call("POST", h.expenses, expense(100, paidBy(h.a), members(h.a))).andExpect { status { isCreated() } }
    }

    // --- listing ---

    @Test
    fun `expenses are listed newest first, page by page`() {
        val h = House()
        listOf("2026-12-01" to "Old", "2026-12-09" to "New", "2026-12-05" to "Middle").forEach { (date, name) ->
            h.ceyda.add(h.expenses, expense(100, paidBy(h.c), members(h.c), description = name, date = date))
        }

        h.ali.call("GET", "${h.expenses}?size=2").andExpect {
            jsonPath("$.items[*].description") { value(contains("New", "Middle")) }
            jsonPath("$.hasMore") { value(true) }
        }
        h.ali.call("GET", "${h.expenses}?size=2&page=1").andExpect {
            jsonPath("$.items[*].description") { value(contains("Old")) }
            jsonPath("$.hasMore") { value(false) }
            jsonPath("$.items[0].myNet") { value(0) }
        }
    }

    @Test
    fun `deleting a group deletes its money records too`() {
        val h = House()
        h.ceyda.add(h.expenses, expense(1_000, paidBy(h.c), members(h.c, h.a, h.y)))
        h.ali.add(h.settlements, payment(h.a, h.c, 333))

        h.ceyda.call("DELETE", "/groups/${h.groupId}").andExpect { status { isNoContent() } }

        // The whole test is one transaction, so Hibernate may still hold the DELETE in memory.
        // Send it to the database and forget cached objects, then look at what is really stored.
        entityManager.flush()
        entityManager.clear()
        assertTrue(expenseRepository.findByGroupIdOrderBySpentOnDescIdDesc(h.groupId, Pageable.unpaged()).isEmpty)
        assertTrue(settlementRepository.findByGroupIdOrderByPaidOnDescIdDesc(h.groupId, Pageable.unpaged()).isEmpty)
    }
}
