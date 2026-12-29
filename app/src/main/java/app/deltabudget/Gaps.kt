package app.deltabudget

import kotlin.math.abs

/** Money that left the account between two of the bank's messages without a message of its own. */
data class Gap(
    /** The payment whose message showed it. */
    val id: Long,
    val amount: Long,
    val from: Long,
    val until: Long,
)

const val GAP_KEY = "gap"
private const val SETTLING_MS = 3 * DAY_MS
private const val OUT_OF_ORDER_MS = 5 * 60_000L

/**
 * Every Bulder message says what is left on the account, so what happened in between can be worked out:
 * whatever the balance moved beyond the payment itself. Payments known from elsewhere, such as Vipps,
 * explain some of that; what remains is a payment there was no notification about.
 *
 * Assumes that all messages are about one account.
 */
fun missedPayments(txs: List<Tx>, dismissed: Set<Long>, since: Long): List<Gap> {
    val messages = txs.mapNotNull { tx -> Parser.balance(tx.text)?.let { tx to it } }
        .groupBy { it.first.source }
        .maxByOrNull { it.value.size }?.value.orEmpty()
        .sortedWith(compareBy({ it.first.time }, { it.first.id }))
        .toMutableList()
    if (messages.isEmpty()) return emptyList()

    // Two payments in quick succession may be notified in the wrong order; the balances tell the right one.
    for (i in 0 until messages.size - 1) {
        val (a, b) = messages[i] to messages[i + 1]
        val swapped = a.first.time + OUT_OF_ORDER_MS >= b.first.time && b.second - a.first.net() == a.second
        if (swapped) {
            messages[i] = b
            messages[i + 1] = a
        }
    }

    val bank = messages.map { it.first }
    val withBalance = bank.map { it.id }.toSet()
    val elsewhere = txs.filter { tx ->
        // Also the bank's own messages that leave out the balance, such as those about income.
        tx.id !in withBalance && tx.status != Status.REVIEW && tx.status != Status.IGNORED &&
            tx.status != Status.DUPLICATE &&
            bank.none { it.amount == tx.amount && it.incoming == tx.incoming && abs(it.time - tx.time) <= DUPLICATE_WINDOW_MS }
    }.toMutableList()

    return messages.zipWithNext().mapNotNull { (before, after) ->
        val missing = before.second - after.second - after.first.net()
        val from = minOf(before.first.time, after.first.time)
        val until = maxOf(before.first.time, after.first.time)
        // Vipps can take days to reach the account, and people add payments by hand afterwards.
        val nearby = elsewhere.filter {
            it.time > from - SETTLING_MS && it.time <= if (it.source == MANUAL) until + SETTLING_MS else until
        }.sortedByDescending { it.time }.take(12)
        val explanation = subsetWithSum(nearby, missing)
        if (explanation != null) {
            elsewhere -= explanation.toSet()
            return@mapNotNull null
        }
        // No exact explanation, so take off what surely belongs here. Cash added by hand does not.
        val certain = nearby.filter { it.time in from..until && (it.source != MANUAL || it.key.startsWith(GAP_KEY) || it.isPlanned) }
        elsewhere -= certain.toSet()
        val left = missing - certain.sumOf(Tx::net)
        Gap(after.first.id, left, from, until)
            .takeIf { left >= 100 && it.id !in dismissed && until >= since }
    }
}

/** The smallest set of [txs] that adds up to [sum]; the empty one if that is zero. */
private fun subsetWithSum(txs: List<Tx>, sum: Long): List<Tx>? =
    (0 until (1 shl txs.size)).filter { bits -> txs.indices.sumOf { if (bits shr it and 1 == 1) txs[it].net() else 0L } == sum }
        .minByOrNull(Int::countOneBits)
        ?.let { bits -> txs.filterIndexed { i, _ -> bits shr i and 1 == 1 } }
