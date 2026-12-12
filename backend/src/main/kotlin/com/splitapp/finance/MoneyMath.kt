package com.splitapp.finance

import java.util.PriorityQueue

// Pure money math: no Spring, no database, so it can be unit tested on its own.
// All amounts are Long minor units (kuruş for TRY).

object SplitCalculator {

    // Splits `total` in proportion to `weights`; the parts always add up to exactly `total`.
    //
    // Largest remainder method: everyone first gets their share rounded down, then the few kuruş
    // left over go one by one to the parts that lost the most in rounding (ties: earlier in the list).
    //   100 split 1:1:1   -> 33.33 each -> 33, 33, 33 + 1 left over -> 34, 33, 33
    //   1000 split 50%/25%/25% -> 500, 250, 250 (nothing to round)
    //
    // `rotate` moves the tie-break start: with rotate = 1 the second person is first in line for a
    // leftover kuruş, then the third... Recurring bills pass their occurrence number, so the same
    // person doesn't pay the extra kuruş every single month.
    fun allocate(total: Long, weights: List<Long>, rotate: Int = 0): List<Long> {
        require(total >= 0) { "total must not be negative" }
        require(weights.isNotEmpty() && weights.all { it >= 0 }) { "weights must be non-negative" }
        val weightSum = weights.sum()
        require(weightSum > 0) { "at least one weight must be positive" }

        val parts = LongArray(weights.size)
        val remainders = LongArray(weights.size)
        weights.forEachIndexed { i, weight ->
            // multiplyExact throws instead of silently wrapping around on overflow.
            val product = Math.multiplyExact(total, weight)
            parts[i] = product / weightSum
            remainders[i] = product % weightSum
        }
        // Always fewer than weights.size, because each part lost less than 1 kuruş.
        val leftover = (total - parts.sum()).toInt()
        weights.indices
            .sortedWith(compareByDescending<Int> { remainders[it] }.thenBy { (it - rotate).mod(weights.size) })
            .take(leftover)
            .forEach { parts[it]++ }
        return parts.toList()
    }
}

data class Transfer(val fromMemberId: Long, val toMemberId: Long, val amount: Long)

object DebtSimplifier {

    // Turns everyone's net balance into a short list of payments that settles the whole group.
    // net > 0: the group owes this member money. net < 0: this member owes the group. The sum is 0.
    //
    // Who paid for whom doesn't matter, only the net: if A owes B 50 and B owes C 50, then A can pay
    // C directly (1 payment instead of 2). Greedy rule: the person who owes the most pays the person
    // who is owed the most, as much as possible; repeat. Every step settles at least one person,
    // so n people with a balance need at most n - 1 payments.
    //
    // The true minimum is an NP-hard problem (it needs searching subsets whose debts cancel out);
    // greedy is what most apps use, is fast, and is usually optimal for household-sized groups.
    fun simplify(nets: Map<Long, Long>): List<Transfer> {
        require(nets.values.sum() == 0L) { "balances must add up to zero" }

        // Biggest amount first; the member id breaks ties so the result is always the same.
        val order = compareByDescending<Pair<Long, Long>> { it.second }.thenBy { it.first }
        val debtors = PriorityQueue(order).apply { nets.filterValues { it < 0 }.forEach { (id, net) -> add(id to -net) } }
        val creditors = PriorityQueue(order).apply { nets.filterValues { it > 0 }.forEach { (id, net) -> add(id to net) } }

        val transfers = mutableListOf<Transfer>()
        while (debtors.isNotEmpty() && creditors.isNotEmpty()) {
            val (debtor, owes) = debtors.poll()
            val (creditor, owed) = creditors.poll()
            val amount = minOf(owes, owed)
            transfers += Transfer(debtor, creditor, amount)
            if (owes > amount) debtors.add(debtor to owes - amount)
            if (owed > amount) creditors.add(creditor to owed - amount)
        }
        return transfers
    }
}
