package com.splitapp.shopping

import com.splitapp.support.ApiFlowTest
import jakarta.persistence.EntityManager
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.transaction.annotation.Transactional

// The flat's shared shopping list, from adding milk to turning a receipt into an expense.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ShoppingFlowTest(
    @Autowired mockMvc: MockMvc,
    @Autowired private val entityManager: EntityManager,
) : ApiFlowTest(mockMvc) {

    private fun item(name: String, category: String = "OTHER", quantity: String? = null) =
        """{"name":"$name","category":"$category","quantity":${quantity?.let { "\"$it\"" } ?: "null"}}"""

    private fun equalSplit(vararg members: Long) =
        """{"type":"EQUAL","parts":[${members.joinToString(",") { """{"memberId":$it}""" }}]}"""

    private fun checkout(itemIds: List<Long>, amount: Long, split: String) =
        """{"itemIds":$itemIds,"amount":$amount,"split":$split}"""

    private val House.shopping get() = "/groups/$groupId/shopping"

    @Test
    fun `the list is sorted in market order and keeps nothing twice`() {
        val h = House()
        h.ceyda.add(h.shopping, item("Süt", "DAIRY", "2 L"))
        h.ali.add(h.shopping, item("Domates", "PRODUCE", "1 kg"))
        h.ayse.add(h.shopping, item("Deterjan", "CLEANING"))
        h.ali.add(h.shopping, item("Ekmek", "BAKERY"))

        h.ceyda.call("GET", h.shopping).andExpect {
            jsonPath("$[*].name") { value(contains("Domates", "Ekmek", "Süt", "Deterjan")) }
            jsonPath("$[2].quantity") { value("2 L") }
            jsonPath("$[2].addedBy.name") { value("Ceyda") }
        }
        // Case doesn't matter, Turkish letters included.
        h.ayse.call("POST", h.shopping, item("  SÜT ", "DAIRY")).andExpectError(409, "Süt is already on the list")
    }

    @Test
    fun `ticking off, and who may undo it`() {
        val h = House()
        val milk = h.ceyda.add(h.shopping, item("Süt", "DAIRY"))

        h.ali.call("POST", "${h.shopping}/$milk/bought").andExpect {
            jsonPath("$.status") { value("BOUGHT") }
            jsonPath("$.boughtBy.name") { value("Ali") }
        }
        h.ali.call("POST", "${h.shopping}/$milk/bought").andExpectError(409, "This item is already bought")
        h.ceyda.call("GET", h.shopping).andExpect { jsonPath("$.length()") { value(0) } }
        h.ceyda.call("GET", "${h.shopping}/bought").andExpect { jsonPath("$.items[0].name") { value("Süt") } }

        h.ayse.call("DELETE", "${h.shopping}/$milk/bought").andExpectError(403, "Only the person who added this or a group admin can change it")
        h.ali.call("DELETE", "${h.shopping}/$milk/bought").andExpect { jsonPath("$.status") { value("NEEDED") } }

        // Someone already put milk back on the list: undoing would make it appear twice.
        h.ali.call("POST", "${h.shopping}/$milk/bought").andExpect { status { isOk() } }
        h.ayse.add(h.shopping, item("süt"))
        h.ali.call("DELETE", "${h.shopping}/$milk/bought").andExpectError(409, "süt is already on the list")
    }

    @Test
    fun `checkout turns the items into one expense`() {
        val h = House()
        val milk = h.ceyda.add(h.shopping, item("Süt", "DAIRY"))
        val bread = h.ceyda.add(h.shopping, item("Ekmek", "BAKERY"))
        val eggs = h.ceyda.add(h.shopping, item("Yumurta", "DAIRY"))
        // Ali picked up the bread earlier; Ceyda enters the whole receipt now.
        h.ali.call("POST", "${h.shopping}/$bread/bought").andExpect { status { isOk() } }

        val ids = listOf(milk, bread, eggs)
        h.ceyda.call("POST", "${h.shopping}/checkout", checkout(ids, 24_590, equalSplit(h.c, h.a, h.y))).andExpect {
            status { isCreated() }
            jsonPath("$.expense.description") { value("Süt, Ekmek, Yumurta") }
            jsonPath("$.expense.category") { value("GROCERIES") }
            jsonPath("$.expense.paidBy[0].name") { value("Ceyda") }
            jsonPath("$.expense.split[*].amount") { value(contains(8197, 8197, 8196)) }
            jsonPath("$.items[*].status") { value(contains("BOUGHT", "BOUGHT", "BOUGHT")) }
            jsonPath("$.items[*].boughtBy.name") { value(contains("Ceyda", "Ali", "Ceyda")) }
        }
        h.ceyda.call("GET", h.shopping).andExpect { jsonPath("$.length()") { value(0) } }
        h.ali.call("GET", "/groups/${h.groupId}/balances").andExpect {
            jsonPath("$.members[?(@.memberId == ${h.a})].net") { value(contains(-8_197)) }
        }

        // The receipt can't be entered twice, and its items can't quietly go back on the list.
        h.ali.call("POST", "${h.shopping}/checkout", checkout(listOf(eggs), 1_000, equalSplit(h.a)))
            .andExpectError(409, "Some of these items are already part of an expense")
        h.ceyda.call("DELETE", "${h.shopping}/$milk/bought").andExpectError(409, "This item is part of an expense; delete the expense first")
    }

    @Test
    fun `a checkout that fails changes nothing`() {
        val h = House()
        val milk = h.ceyda.add(h.shopping, item("Süt"))
        val badSplit = """{"type":"PERCENTAGE","parts":[{"memberId":${h.c},"value":5000}]}"""

        h.ceyda.call("POST", "${h.shopping}/checkout", checkout(listOf(milk), 1_000, badSplit)).andExpectError(400, "Percentages must add up to 100")
        h.ceyda.call("POST", "${h.shopping}/checkout", checkout(listOf(milk, milk), 1_000, equalSplit(h.c)))
            .andExpectError(400, "An item can be listed only once")
        h.ceyda.call("POST", "${h.shopping}/checkout", checkout(listOf(milk, 999_999), 1_000, equalSplit(h.c)))
            .andExpectError(400, "Every item must be on this group's shopping list")
        h.ceyda.call("POST", "${h.shopping}/checkout", checkout(emptyList(), 1_000, equalSplit(h.c)))
            .andExpectError(400, "Choose the items you bought")

        h.ceyda.call("GET", h.shopping).andExpect { jsonPath("$[0].status") { value("NEEDED") } }
        h.ceyda.call("GET", "/groups/${h.groupId}/expenses").andExpect { jsonPath("$.items.length()") { value(0) } }
    }

    @Test
    fun `deleting the expense keeps the items as bought`() {
        val h = House()
        val milk = h.ceyda.add(h.shopping, item("Süt"))
        val expenseId = ((h.ceyda.call("POST", "${h.shopping}/checkout", checkout(listOf(milk), 1_000, equalSplit(h.c, h.a)))
            .body()["expense"] as Map<*, *>)["id"] as Number).toLong()

        h.ceyda.call("DELETE", "/groups/${h.groupId}/expenses/$expenseId").andExpect { status { isNoContent() } }
        // The database sets expense_id to NULL; make Hibernate forget its cached copy.
        entityManager.flush()
        entityManager.clear()
        h.ceyda.call("GET", "${h.shopping}/bought").andExpect {
            jsonPath("$.items[0].status") { value("BOUGHT") }
            jsonPath("$.items[0].expenseId") { value(nullValue()) }
        }
        h.ceyda.call("DELETE", "${h.shopping}/$milk/bought").andExpect { status { isOk() } }
    }

    @Test
    fun `permissions and validation`() {
        val h = House()
        val outsider = newUser()
        val milk = h.ceyda.add(h.shopping, item("Süt"))
        val bread = h.ceyda.add(h.shopping, item("Ekmek"))

        outsider.call("GET", h.shopping).andExpectError(404, "Group not found")
        outsider.call("POST", "${h.shopping}/$milk/bought").andExpectError(404, "Group not found")
        h.ceyda.call("POST", h.shopping, item("  ")).andExpectError(400, "Name must be 1-100 characters")
        h.ceyda.call("POST", h.shopping, item("Süt", category = "TOYS")).andExpectError(400, "Request body is invalid")
        h.ali.call("PUT", "${h.shopping}/$bread", item("SÜT")).andExpectError(409, "Süt is already on the list")

        // Anyone may change or remove what is still needed...
        h.ayse.call("PUT", "${h.shopping}/$bread", item("Tam buğday ekmeği", "BAKERY")).andExpect { status { isOk() } }
        h.ayse.call("DELETE", "${h.shopping}/$bread").andExpect { status { isNoContent() } }
        // ...but bought items belong to the buyer's history.
        h.ali.call("POST", "${h.shopping}/$milk/bought").andExpect { status { isOk() } }
        h.ayse.call("PUT", "${h.shopping}/$milk", item("Süt")).andExpectError(409, "Bought items can't be edited")
        h.ayse.call("DELETE", "${h.shopping}/$milk").andExpectError(403, "Only the person who added this or a group admin can change it")
        h.ceyda.call("DELETE", "${h.shopping}/$milk").andExpect { status { isNoContent() } } // the owner may
    }
}
