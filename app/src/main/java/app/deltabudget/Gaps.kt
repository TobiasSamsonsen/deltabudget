package app.deltabudget

import java.time.LocalDate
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
internal const val SETTLING_MS = 3 * DAY_MS
private const val OUT_OF_ORDER_MS = 5 * 60_000L

/**
 * Small savings: the bank rounds a purchase up, and moves the difference to a savings account without a message.
 * It is not spending, so it is only recognised to know that nothing is missing.
 */
private object RoundUps {
    private val steps = listOf(1_000L, 5_000L, 10_000L)

    /** How often the balance must have shown it before it is expected, and for larger steps before it is believed at all. */
    private const val USUAL = 2
    private const val SURE = 3
    private const val DAYS = 7
    private const val MOST = 8

    fun of(tx: Tx, step: Long) = if (tx.incoming) 0 else (step - tx.amount % step) % step

    /** What the bank rounds up to, going by how often [missing] after or before a payment is just that. And if it usually does. */
    fun step(messages: List<Tx>, missing: List<Long>): Pair<Long, Boolean> {
        val found = steps.associateWith { step -> missing.indices.count { i -> missing[i] > 0 && (missing[i] == of(messages[i], step) || missing[i] == of(messages[i + 1], step)) } }
        val best = steps.maxBy { found.getValue(it) }.takeIf { found.getValue(it) >= SURE } ?: steps[0]
        return best to (found.getValue(best) >= USUAL)
    }

    /** Those of [waiting] that can have been moved by now. */
    fun recent(waiting: List<Tx>, now: Long) = waiting.filter { it.time > now - DAYS * DAY_MS }.takeLast(MOST)

    /** Every sum that some of [txs] can come to, with the fewest that do. */
    fun sums(txs: List<Tx>, step: Long): Map<Long, List<Tx>> {
        val sums = mutableMapOf(0L to emptyList<Tx>())
        for (tx in txs) for ((sum, some) in sums.toMap()) {
            val with = sum + of(tx, step)
            if (sums[with].let { it == null || it.size > some.size + 1 }) sums[with] = some + tx
        }
        return sums
    }

    /**
     * How much of [amount] was rounding: what makes the rest a round sum, as people move 7 700 kr and not 7 693,40, or
     * else [usual].
     */
    fun likely(amount: Long, sums: Map<Long, List<Tx>>, usual: Long) =
        sums.filterKeys { (amount - it) % 10_000 == 0L }.minByOrNull { it.value.size }?.key ?: usual

    /** Whether the balance has gone up by [amount] but for the rounding of the latest of [before]. */
    fun explain(amount: Long, up: Long, before: List<Tx>) = steps.any { amount - up in sums(before, it) }
}

/** Whether [up], what the balance has gone up by since the last of [before], is [amount] coming in. */
internal fun cameIn(amount: Long, up: Long, before: List<Tx>) = up > 0 && (up == amount || RoundUps.explain(amount, up, before))

/**
 * Every Bulder message says what is left on the account, so what happened in between can be worked out:
 * whatever the balance moved beyond the payment itself. Payments known from elsewhere, such as Vipps,
 * explain some of that; what remains is a payment there was no notification about.
 *
 * Assumes that all messages are about one account.
 */
fun missedPayments(txs: List<Tx>, dismissed: Set<Long>, since: Long): List<Gap> =
    unexplained(txs, since).map { it.gap }.filter { it.amount >= 100 && it.id !in dismissed && it.until >= since }

/** The amount of [gap] is negative when money came in. It can also be any of [possible], since rounding is not told of. */
private class Unexplained(val gap: Gap, val possible: Set<Long>)

/** Enough from before to know what is usual and what is waiting. All there is can be years. */
private const val LEAD_DAYS = 30

/** All that the messages do not account for, from [since] and a while before. */
private fun unexplained(all: List<Tx>, since: Long): List<Unexplained> {
    val txs = all.filter { it.time >= since - LEAD_DAYS * DAY_MS }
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

    val between = messages.zipWithNext { before, after -> before.second - after.second - after.first.net() }
    val (step, isUsual) = RoundUps.step(bank, between)
    val rounded = mutableListOf(bank[0])

    return messages.zipWithNext().mapIndexedNotNull { i, (before, after) ->
        val missing = between[i]
        val from = minOf(before.first.time, after.first.time)
        val until = maxOf(before.first.time, after.first.time)
        // It is not known if the balance in a message is from before or after its own payment was rounded up.
        rounded += after.first
        val waiting = RoundUps.recent(rounded.filter { RoundUps.of(it, step) > 0 }, until)
        val sums = RoundUps.sums(waiting, step)
        // Vipps can take days to reach the account, and people add payments by hand afterwards.
        val nearby = elsewhere.filter {
            it.time > from - SETTLING_MS && it.time <= if (it.source == MANUAL) until + SETTLING_MS else until
        }.sortedByDescending { it.time }.take(12)
        val explanation = subsetWithSum(nearby, missing, sums.keys)
        if (explanation != null) {
            elsewhere -= explanation.toSet()
            rounded -= sums.getValue(missing - explanation.sumOf(Tx::net)).toSet()
            return@mapIndexedNotNull null
        }
        // No exact explanation, so take off what surely belongs here. Cash added by hand does not.
        val certain = nearby.filter { it.time in from..until && (it.source != MANUAL || it.key.startsWith(GAP_KEY) || it.isPlanned) }
        elsewhere -= certain.toSet()
        val left = missing - certain.sumOf(Tx::net)
        val expected = waiting.filter { it.id != after.first.id }
        val small = if (isUsual) RoundUps.likely(left, sums, expected.sumOf { RoundUps.of(it, step) }) else 0
        // So little that it is most likely just rounding, though it is not known of what.
        val isSmall = isUsual && left in 1..sums.keys.max()
        if (!isSmall) rounded -= sums[small].orEmpty().toSet()
        Unexplained(Gap(after.first.id, if (isSmall) 0 else left - small, from, until), sums.keys.mapTo(mutableSetOf()) { left - it })
    }
}

/** A purchase that money was moved in for, such as from a savings account. */
data class FromSavings(val purchase: Tx, val moved: Long)

/** Smaller ones are not worth asking about: people also top up the account to buy food. */
private const val WORTH_ASKING = 50_000L

/**
 * Purchases that seem to be paid with savings: about as much came into the account around the same time, without being
 * anything the app knows of. What was set aside for is not among them, as it has its place in the budget already.
 */
fun paidFromSavings(settings: Settings, ledger: Ledger, since: Long, today: LocalDate): List<FromSavings> {
    class Moved(val amount: Long, val from: Long, val until: Long, val possible: Set<Long>)
    val moved = unexplained(ledger.txs, since).filter { it.gap.amount < 0 }.map { u -> Moved(-u.gap.amount, u.gap.from, u.gap.until, u.possible.mapTo(mutableSetOf()) { -it }) } +
        // The bank can also have told of it, without saying where it came from.
        ledger.txs.filter { it.source == BULDER && it.incoming && it.status == Status.EXCLUDED && it.linkedTo == null && !it.askLink && !it.viaVipps && Parser.balance(it.text) == null && !Parser.isRefund(it.text) }
            .map { Moved(it.amount, it.time, it.time, setOf(it.amount)) }
    if (moved.none { it.amount >= WORTH_ASKING && it.until >= since }) return emptyList()
    val bills = due(settings, ledger, Categorizer(settings, ledger), today).flatMap { it.payments }.map { it.id }.toSet()
    val left = ledger.txs.filter {
        Ledger.isPurchase(it) && it.amount >= WORTH_ASKING && it.time >= since && it.id !in bills && !it.isPlanned && ledger.received(it).isEmpty()
    }.toMutableList()
    return moved.sortedBy { it.until }.mapNotNull { m ->
        val near = left.filter { it.time in m.from - SETTLING_MS..m.until + SETTLING_MS }
        // Precisely as much, or a little more than was needed.
        val exact = near.filter { it.amount in m.possible }.minByOrNull { abs(it.amount - m.amount) }
        val about = near.filter { it.amount <= m.amount && m.amount - it.amount <= it.amount / 10 }.minByOrNull { m.amount - it.amount }
        (exact ?: about)?.let { left -= it; FromSavings(it, if (exact != null) it.amount else m.amount) }
        // One already answered still takes its money, so that it is not asked about for another.
    }.filter { it.purchase.status == Status.COUNTED && it.purchase.id !in settings.notFromSavings }
}

/** The smallest set of [txs] that adds up to [sum], but for one of [rounding]; the empty one if that is enough. */
private fun subsetWithSum(txs: List<Tx>, sum: Long, rounding: Set<Long>): List<Tx>? =
    (0 until (1 shl txs.size)).filter { bits -> sum - txs.indices.sumOf { if (bits shr it and 1 == 1) txs[it].net() else 0L } in rounding }
        .minByOrNull(Int::countOneBits)
        ?.let { bits -> txs.filterIndexed { i, _ -> bits shr i and 1 == 1 } }
