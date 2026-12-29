package app.deltabudget

import kotlin.math.abs
import kotlin.math.min

/**
 * The payments and how they relate. Money received that pays back a purchase follows that purchase: it
 * counts on the purchase's day, whenever it came, and does not count at all if the purchase does not.
 */
class Ledger(val txs: List<Tx>) {
    private val byId = txs.associateBy { it.id }
    private val received = txs.filter { it.status == Status.COUNTED && purchaseOf(it) != null }.groupBy { it.linkedTo }

    /** Everything that affects the budget. */
    val counted = txs.filter(::counts)

    fun purchaseOf(tx: Tx): Tx? = tx.linkedTo?.takeIf { tx.incoming }?.let(byId::get)?.takeIf(::isPurchase)

    fun counts(tx: Tx) = tx.status == Status.COUNTED && purchaseOf(tx)?.status != Status.EXCLUDED

    /** When the payment counts, which is not always when it was made. */
    fun time(tx: Tx) = purchaseOf(tx)?.time ?: tx.time

    fun received(purchase: Tx): List<Tx> = received[purchase.id].orEmpty()

    /**
     * Whether [tx] is shown as part of a purchase and not by itself: money that pays it back, and another
     * app's report of that money.
     */
    fun isMerged(tx: Tx): Boolean {
        // One that the app added itself, until the notification came.
        if (tx.isPlanned && tx.status == Status.DUPLICATE) return true
        val payback = if (tx.status == Status.DUPLICATE) byId[tx.duplicateOf] else tx
        return payback != null && payback.status == Status.COUNTED && purchaseOf(payback) != null
    }

    /** What the purchase cost after what others have paid back. */
    fun cost(purchase: Tx) = purchase.amount - received(purchase).sumOf { it.amount }

    /** What the others still owe for a shared purchase. A krone each is put down to rounding. */
    fun owed(purchase: Tx): Long {
        if (purchase.shares < 2 || !isPurchase(purchase)) return 0
        val others = purchase.shares - 1
        val owed = purchase.amount * others / purchase.shares - received(purchase).sumOf { it.amount }
        return if (owed <= 100 * others) 0 else owed
    }

    companion object {
        fun isPurchase(tx: Tx) = !tx.incoming && (tx.status == Status.COUNTED || tx.status == Status.EXCLUDED)
    }
}

private enum class Fit(val days: Int) {
    /** The purchase is marked as shared, or others have already paid the same share of it. */
    EXPECTED(60),

    /** Precisely all of it, or an equal share. */
    EXACT(14),

    /** Close to a share, or a round sum that could be one by chance. */
    POSSIBLE(7),
}

private fun fit(tx: Tx, purchase: Tx, ledger: Ledger): Fit? {
    val v = tx.amount
    val p = purchase.amount
    val rounding = min(100, v / 50)
    if (v > ledger.cost(purchase) + rounding) return null
    fun near(target: Long, tolerance: Long) = abs(v - target) <= tolerance

    if (ledger.received(purchase).any { it.amount == v }) return Fit.EXPECTED
    if (purchase.shares > 1) {
        if (near(p / purchase.shares, rounding) || near(ledger.owed(purchase), rounding)) return Fit.EXPECTED
    }
    val people = (1..4).firstOrNull { near(p / it, 1) || near(p * (it - 1) / it, 1) }
    return when {
        // A hundred kroner is a third of a lot of things.
        people != null -> if (people <= 2 || v % 100 != 0L) Fit.EXACT else Fit.POSSIBLE
        (1..4).any { near(p / it, rounding) } -> Fit.POSSIBLE
        else -> null
    }
}

/** The purchases [tx] may be paying back, best first, and the one it clearly belongs to if there is one. */
data class Match(val clear: Tx?, val candidates: List<Tx>)

fun match(tx: Tx, ledger: Ledger): Match {
    val fits = ledger.txs
        .filter { Ledger.isPurchase(it) && it.time <= tx.time && it.id != tx.id }
        .mapNotNull { p -> fit(tx, p, ledger)?.takeIf { tx.time - p.time <= it.days * DAY_MS }?.let { p to it } }
        .sortedWith(compareBy({ it.second }, { -it.first.time }))
    val best = fits.firstOrNull()?.second
    val clear = if (best == null || best == Fit.POSSIBLE) null else fits.filter { it.second == best }.singleOrNull()
    return Match(clear?.first, fits.map { it.first })
}

/** Links money received to its purchase, or marks that the user should be asked. */
fun linked(tx: Tx, ledger: Ledger): Tx {
    val m = match(tx, ledger)
    return tx.copy(linkedTo = m.clear?.id, askLink = m.clear == null && m.candidates.isNotEmpty())
}

/** Money that could be marked as paying back a purchase: likely ones first, then the newest. */
fun paybacksFor(purchase: Tx, ledger: Ledger): List<Tx> = ledger.txs
    .filter { it.incoming && (it.status == Status.COUNTED || it.status == Status.EXCLUDED) }
    .sortedWith(
        compareBy<Tx> { tx ->
            when {
                tx.linkedTo == purchase.id -> 0
                tx.linkedTo == null && match(tx, ledger).candidates.any { it.id == purchase.id } -> 1
                else -> 2
            }
        }.thenByDescending { it.time },
    )

/**
 * Whether a search finds the payment, by name, message or amount. Amounts can be typed in any usual way:
 * "124,56", "124.56" and "1 250" all work. The balance in Bulder's messages is left out.
 */
fun Tx.mentions(query: String): Boolean {
    val words = query.trim()
    val message = if (Parser.balance(text) == null) text else text.substringAfter('\n', "")
    if (payee.contains(words, true) || message.contains(words, true)) return true
    val number = words.lowercase().removeSuffix("kr").filterNot(Char::isWhitespace).replace('.', ',')
    return number.isNotEmpty() && "%d,%02d".format(amount / 100, amount % 100).startsWith(number)
}

/** Purchases added up per shop, the most expensive first. */
data class ShopTotal(val name: String, val count: Int, val total: Long)

fun shopTotals(purchases: List<Tx>, ledger: Ledger): List<ShopTotal> = purchases
    .filter { !it.incoming && ledger.counts(it) }
    .groupBy { it.payee.trim().lowercase() }
    .map { (_, list) -> ShopTotal(list.first().payee, list.size, list.sumOf(ledger::cost)) }
    .sortedByDescending { it.total }
