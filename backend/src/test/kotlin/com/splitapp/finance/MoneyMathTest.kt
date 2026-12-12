package com.splitapp.finance

import org.junit.jupiter.api.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Plain unit tests: no Spring, no database, they run in milliseconds.
class MoneyMathTest {

    // --- SplitCalculator ---

    @Test
    fun `equal split gives the leftover kurus to the first people`() {
        assertEquals(listOf(34L, 33L, 33L), SplitCalculator.allocate(100, listOf(1, 1, 1)))
        assertEquals(listOf(3334L, 3333L, 3333L), SplitCalculator.allocate(10_000, listOf(1, 1, 1)))
        assertEquals(listOf(1L, 1L, 0L), SplitCalculator.allocate(2, listOf(1, 1, 1)))
    }

    @Test
    fun `rotate moves the leftover kurus along the list`() {
        assertEquals(listOf(34L, 33L, 33L), SplitCalculator.allocate(100, listOf(1, 1, 1), rotate = 0))
        assertEquals(listOf(33L, 34L, 33L), SplitCalculator.allocate(100, listOf(1, 1, 1), rotate = 1))
        assertEquals(listOf(33L, 33L, 34L), SplitCalculator.allocate(100, listOf(1, 1, 1), rotate = 2))
        assertEquals(listOf(34L, 33L, 33L), SplitCalculator.allocate(100, listOf(1, 1, 1), rotate = 3))
        // Rotation only breaks ties: the biggest rounding loss still wins.
        assertEquals(listOf(33L, 67L), SplitCalculator.allocate(100, listOf(1, 2), rotate = 0))
    }

    @Test
    fun `leftover goes to whoever lost the most in rounding`() {
        // 100 by 1:2 -> 33.33 and 66.67: the second one is closer to rounding up, so it gets the kuruş.
        assertEquals(listOf(33L, 67L), SplitCalculator.allocate(100, listOf(1, 2)))
    }

    @Test
    fun `percentages in basis points`() {
        // 999.99 TL as 50% / 33.33% / 16.67%
        val parts = SplitCalculator.allocate(99_999, listOf(5000, 3333, 1667))
        assertEquals(99_999L, parts.sum())
        // Exact shares: 49999.5, 33329.67, 16669.83. The two biggest fractions round up.
        assertEquals(listOf(49_999L, 33_330L, 16_670L), parts)
    }

    @Test
    fun `a zero weight gets nothing`() {
        assertEquals(listOf(0L, 100L), SplitCalculator.allocate(100, listOf(0, 7)))
    }

    @Test
    fun `parts always add up to the total`() {
        val random = Random(42)
        repeat(2_000) {
            val total = random.nextLong(0, 10_000_000)
            val weights = List(random.nextInt(1, 50)) { random.nextLong(1, 1_000) }
            val parts = SplitCalculator.allocate(total, weights)
            assertEquals(total, parts.sum())
            // Nobody is more than 1 kuruş away from their exact share.
            parts.forEachIndexed { i, part ->
                val exact = total.toDouble() * weights[i] / weights.sum()
                assertTrue(kotlin.math.abs(part - exact) < 1.0)
            }
        }
    }

    // --- BillFrequency ---

    @Test
    fun `monthly bills started on the 31st return to the 31st`() {
        val start = java.time.LocalDate.parse("2027-01-31")
        val dates = (0..4).map { BillFrequency.MONTHLY.occurrence(start, it).toString() }
        assertEquals(listOf("2027-01-31", "2027-02-28", "2027-03-31", "2027-04-30", "2027-05-31"), dates)
    }

    @Test
    fun `yearly bills on February 29 fall on the 28th in other years`() {
        val start = java.time.LocalDate.parse("2028-02-29")
        val dates = (0..4).map { BillFrequency.YEARLY.occurrence(start, it).toString() }
        assertEquals(listOf("2028-02-29", "2029-02-28", "2030-02-28", "2031-02-28", "2032-02-29"), dates)
    }

    // --- DebtSimplifier ---

    @Test
    fun `a chain of debts becomes one payment`() {
        // A owes B 50, B owes C 50 -> B is even, A pays C directly.
        val transfers = DebtSimplifier.simplify(mapOf(1L to -50L, 2L to 0L, 3L to 50L))
        assertEquals(listOf(Transfer(1, 3, 50)), transfers)
    }

    @Test
    fun `the biggest debtor pays the biggest creditor first`() {
        val transfers = DebtSimplifier.simplify(mapOf(1L to -70L, 2L to -30L, 3L to 60L, 4L to 40L))
        // After 1 pays 3, member 1 still owes 10 and member 2 owes 30, so member 2 goes next.
        assertEquals(listOf(Transfer(1, 3, 60), Transfer(2, 4, 30), Transfer(1, 4, 10)), transfers)
    }

    @Test
    fun `nothing to pay when everyone is even`() {
        assertEquals(emptyList(), DebtSimplifier.simplify(mapOf(1L to 0L, 2L to 0L)))
        assertEquals(emptyList(), DebtSimplifier.simplify(emptyMap()))
    }

    @Test
    fun `suggested payments settle everyone in at most n - 1 steps`() {
        val random = Random(7)
        repeat(1_000) {
            val people = random.nextInt(2, 30)
            val nets = (1L..people - 1).associateWith { random.nextLong(-100_000, 100_000) }.toMutableMap()
            nets[people.toLong()] = -nets.values.sum()

            val transfers = DebtSimplifier.simplify(nets)

            val after = nets.toMutableMap()
            transfers.forEach {
                assertTrue(it.amount > 0)
                after[it.fromMemberId] = after.getValue(it.fromMemberId) + it.amount
                after[it.toMemberId] = after.getValue(it.toMemberId) - it.amount
            }
            assertTrue(after.values.all { it == 0L }, "everyone ends at zero")
            assertTrue(transfers.size <= nets.count { it.value != 0L } - 1 || transfers.isEmpty())
        }
    }
}
