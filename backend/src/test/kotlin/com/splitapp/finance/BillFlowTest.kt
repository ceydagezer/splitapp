package com.splitapp.finance

import com.splitapp.support.ApiFlowTest
import com.splitapp.support.MutableClock
import com.splitapp.support.MutableClockConfig
import jakarta.persistence.EntityManager
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

// Recurring bills with a clock the test can move forward. Users live in Europe/Istanbul (UTC+3).
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
@Transactional
class BillFlowTest(
    @Autowired mockMvc: MockMvc,
    @Autowired private val clock: MutableClock,
    @Autowired private val runner: RecurringBillRunner,
    @Autowired private val entityManager: EntityManager,
    @Autowired private val expenseRepository: ExpenseRepository,
) : ApiFlowTest(mockMvc) {

    // Noon in Istanbul on the last day of January: month-end dates are the tricky ones.
    @BeforeEach
    fun startOfStory() = setNow("2027-01-31T09:00:00Z")

    private fun setNow(instant: String) {
        clock.now = Instant.parse(instant)
    }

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
        val bills = "/groups/$groupId/bills"
        val expenses = "/groups/$groupId/expenses"
    }

    private fun bill(
        payer: Long,
        sharers: List<Long>,
        start: String = "2027-01-31",
        frequency: String = "MONTHLY",
        end: String? = null,
        amount: Long = 1_500_000,
        description: String = "Kira",
    ) = """{"description":"$description","amount":$amount,"category":"RENT","frequency":"$frequency",""" +
        """"startDate":"$start","endDate":${end?.let { "\"$it\"" } ?: "null"},"paidBy":[{"memberId":$payer}],""" +
        """"split":{"type":"EQUAL","parts":[${sharers.joinToString(",") { """{"memberId":$it}""" }}]}}"""

    private fun ApiFlowTest.Client.addBill(path: String, body: String): Long =
        (call("POST", path, body).andExpect { status { isCreated() } }.body()["id"] as Number).toLong()

    private fun ApiFlowTest.Client.expenseDates(path: String): List<String> =
        (call("GET", "$path?size=100").body()["items"] as List<*>).map { (it as Map<*, *>)["date"] as String }

    // --- the schedule ---

    @Test
    fun `a bill due today becomes an expense at once, then one per month, each exactly once`() {
        val h = House()
        h.ceyda.call("POST", h.bills, bill(h.c, listOf(h.c, h.a, h.y))).andExpect {
            status { isCreated() }
            jsonPath("$.nextDueOn") { value("2027-02-28") }
            jsonPath("$.split[*].amount") { value(contains(500_000, 500_000, 500_000)) }
        }
        h.ceyda.call("GET", h.expenses).andExpect {
            jsonPath("$.items.length()") { value(1) }
            jsonPath("$.items[0].date") { value("2027-01-31") }
            jsonPath("$.items[0].recurringBillId") { isNumber() }
        }
        assertEquals(0, runner.runDue(), "nothing more is due today")

        setNow("2027-02-28T09:00:00Z")
        assertEquals(1, runner.runDue())
        assertEquals(0, runner.runDue(), "running twice creates nothing new")

        // The server was "down" for two months: both missed occurrences are created, back on the 31st.
        setNow("2027-05-01T09:00:00Z")
        assertEquals(2, runner.runDue())
        assertEquals(listOf("2027-04-30", "2027-03-31", "2027-02-28", "2027-01-31"), h.ceyda.expenseDates(h.expenses))

        h.ceyda.call("GET", "/groups/${h.groupId}/balances").andExpect {
            jsonPath("$.members[?(@.memberId == ${h.c})].net") { value(contains(4_000_000)) }
        }
        h.ceyda.call("GET", h.bills).andExpect { jsonPath("$[0].nextDueOn") { value("2027-05-31") } }
    }

    @Test
    fun `the bill's time zone decides when a day starts`() {
        val h = House()
        h.ali.call("PATCH", "/me", """{"timeZone":"America/New_York"}""").andExpect { status { isOk() } }
        // 21:30 UTC on Feb 27 = 00:30 on Feb 28 in Istanbul, but still 16:30 on Feb 27 in New York.
        setNow("2027-02-27T21:30:00Z")

        h.ceyda.addBill(h.bills, bill(h.c, listOf(h.c, h.a), start = "2027-02-28", description = "Istanbul"))
        h.ali.addBill(h.bills, bill(h.a, listOf(h.c, h.a), start = "2027-02-28", description = "New York"))
        h.ceyda.call("GET", h.expenses).andExpect { jsonPath("$.items[*].description") { value(contains("Istanbul")) } }

        setNow("2027-02-28T05:00:00Z") // midnight in New York
        assertEquals(1, runner.runDue())
    }

    @Test
    fun `an end date stops the bill`() {
        val h = House()
        val id = h.ceyda.addBill(h.bills, bill(h.c, listOf(h.c, h.a), frequency = "WEEKLY", end = "2027-02-14"))

        setNow("2027-03-15T09:00:00Z")
        assertEquals(2, runner.runDue()) // Feb 7 and Feb 14
        assertEquals(listOf("2027-02-14", "2027-02-07", "2027-01-31"), h.ceyda.expenseDates(h.expenses))
        h.ceyda.call("GET", "${h.bills}/$id").andExpect { jsonPath("$.nextDueOn") { value(nullValue()) } }
        assertEquals(0, runner.runDue())
    }

    @Test
    fun `extending a bill that has ended continues from today, without billing the gap`() {
        val h = House()
        val id = h.ceyda.addBill(h.bills, bill(h.c, listOf(h.c, h.a), frequency = "WEEKLY", end = "2027-02-14"))
        setNow("2027-03-15T09:00:00Z")
        assertEquals(2, runner.runDue())
        h.ceyda.call("GET", "${h.bills}/$id").andExpect { jsonPath("$.nextDueOn") { value(nullValue()) } }

        h.ceyda.call("PUT", "${h.bills}/$id", bill(h.c, listOf(h.c, h.a), frequency = "WEEKLY", end = "2027-04-30"))
            .andExpect { jsonPath("$.nextDueOn") { value("2027-03-21") } } // not Feb 21, Feb 28, Mar 7, Mar 14
        assertEquals(0, runner.runDue())
        assertEquals(listOf("2027-02-14", "2027-02-07", "2027-01-31"), h.ceyda.expenseDates(h.expenses))
    }

    @Test
    fun `the leftover kurus goes to a different person each month`() {
        val h = House()
        // 1,000.00 TL / 3 = 333.33 + 1 kuruş left over every month.
        h.ceyda.addBill(h.bills, bill(h.c, listOf(h.c, h.a, h.y), amount = 100_000))
        setNow("2027-03-31T09:00:00Z")
        assertEquals(2, runner.runDue())

        val whoPaidExtra = (h.ceyda.call("GET", h.expenses).body()["items"] as List<*>).map { item ->
            ((item as Map<*, *>)["split"] as List<*>).map { it as Map<*, *> }.single { (it["amount"] as Number).toLong() == 33_334L }["name"]
        }
        assertEquals(listOf("Ayşe", "Ali", "Ceyda"), whoPaidExtra) // March, February, January
    }

    @Test
    fun `a group can have at most 100 recurring bills`() {
        val h = House()
        repeat(100) { h.ceyda.addBill(h.bills, bill(h.c, listOf(h.c), start = "2027-02-15")) }
        h.ali.call("POST", h.bills, bill(h.a, listOf(h.a), start = "2027-02-15"))
            .andExpectError(409, "A group can have at most 100 recurring bills")
    }

    @Test
    fun `months that fall into a pause are skipped, not billed later`() {
        val h = House()
        val id = h.ceyda.addBill(h.bills, bill(h.c, listOf(h.c, h.a)))
        h.ceyda.call("POST", "${h.bills}/$id/pause").andExpect { jsonPath("$.pausedReason") { value("BY_USER") } }

        setNow("2027-03-15T09:00:00Z")
        assertEquals(0, runner.runDue())
        h.ceyda.call("POST", "${h.bills}/$id/resume").andExpect {
            jsonPath("$.pausedReason") { value(nullValue()) }
            jsonPath("$.nextDueOn") { value("2027-03-31") } // February was skipped
        }
        assertEquals(listOf("2027-01-31"), h.ceyda.expenseDates(h.expenses))
    }

    @Test
    fun `a bill waits when someone on it leaves the group, until it is edited`() {
        val h = House()
        val id = h.ceyda.addBill(h.bills, bill(h.c, listOf(h.c, h.a, h.y), start = "2027-02-01"))
        h.ali.call("POST", "/groups/${h.groupId}/leave").andExpect { status { isNoContent() } }

        setNow("2027-02-01T09:00:00Z")
        assertEquals(0, runner.runDue())
        h.ceyda.call("GET", "${h.bills}/$id").andExpect { jsonPath("$.pausedReason") { value("MEMBER_LEFT") } }
        h.ceyda.call("POST", "${h.bills}/$id/resume")
            .andExpectError(409, "Someone on this bill is no longer in the group; edit the bill first")

        // Ali can't be on the bill any more; without him it starts again and today's rent is created.
        h.ceyda.call("PUT", "${h.bills}/$id", bill(h.c, listOf(h.c, h.a), start = "2027-02-01"))
            .andExpectError(400, "Everyone in the bill must be a member of this group")
        h.ceyda.call("PUT", "${h.bills}/$id", bill(h.c, listOf(h.c, h.y), start = "2027-02-01")).andExpect {
            status { isOk() }
            jsonPath("$.pausedReason") { value(nullValue()) }
            jsonPath("$.nextDueOn") { value("2027-03-01") }
        }
        h.ceyda.call("GET", h.expenses).andExpect {
            jsonPath("$.items[0].date") { value("2027-02-01") }
            jsonPath("$.items[0].split[*].name") { value(contains("Ceyda", "Ayşe")) }
        }
    }

    // --- rules ---

    @Test
    fun `permissions and validation`() {
        val h = House()
        val outsider = newUser()
        val id = h.ali.addBill(h.bills, bill(h.a, listOf(h.a, h.y), start = "2027-02-01"))

        outsider.call("GET", h.bills).andExpectError(404, "Group not found")
        h.ayse.call("PUT", "${h.bills}/$id", bill(h.a, listOf(h.a), start = "2027-02-01"))
            .andExpectError(403, "Only the person who added this or a group admin can change it")
        h.ayse.call("POST", "${h.bills}/$id/pause").andExpectError(403, "Only the person who added this or a group admin can change it")
        h.ceyda.call("POST", "${h.bills}/$id/pause").andExpect { status { isOk() } } // the owner may

        h.ali.call("PUT", "${h.bills}/$id", bill(h.a, listOf(h.a), start = "2027-02-01", frequency = "WEEKLY"))
            .andExpectError(400, "Frequency and start date can't be changed; create a new bill instead")
        h.ali.call("POST", h.bills, bill(h.a, listOf(h.a), start = "2027-03-01", end = "2027-02-01"))
            .andExpectError(400, "End date can't be before the start date")
        h.ali.call("POST", h.bills, bill(h.a, listOf(h.a), start = "2026-12-01"))
            .andExpectError(400, "Start date can't be more than 31 days in the past")
        h.ali.call("POST", h.bills, bill(h.a, listOf(h.a), start = "2028-03-01"))
            .andExpectError(400, "Start date can be at most 1 year ahead")
        h.ali.call("POST", h.bills, bill(h.a, listOf(h.a), frequency = "DAILY")).andExpectError(400, "Request body is invalid")
    }

    @Test
    fun `deleting a bill keeps the expenses it already created`() {
        val h = House()
        val id = h.ceyda.addBill(h.bills, bill(h.c, listOf(h.c, h.a)))
        h.ceyda.call("DELETE", "${h.bills}/$id").andExpect { status { isNoContent() } }

        // The database itself sets recurring_bill_id to NULL; make Hibernate forget its cached copies.
        entityManager.flush()
        entityManager.clear()
        h.ceyda.call("GET", h.expenses).andExpect {
            jsonPath("$.items.length()") { value(1) }
            jsonPath("$.items[0].recurringBillId") { value(nullValue()) }
        }
        h.ceyda.call("GET", h.bills).andExpect { jsonPath("$.length()") { value(0) } }
    }

    @Test
    fun `the database refuses a second expense for the same occurrence`() {
        val h = House()
        h.ceyda.addBill(h.bills, bill(h.c, listOf(h.c, h.a)))
        val first = expenseRepository.findAll().first { it.groupId == h.groupId }

        // What a second server would do if layers 1 and 2 (lock + re-check) somehow failed.
        val duplicate = Expense(
            first.groupId, first.description, first.amount, first.currency, first.category, first.splitType,
            LocalDate.parse("2027-01-31"), null, first.createdByMember, Instant.now(),
        ).apply {
            recurringBillId = first.recurringBillId
            billOccurrence = first.billOccurrence
        }
        assertFailsWith<DataIntegrityViolationException> { expenseRepository.saveAndFlush(duplicate) }
    }
}
