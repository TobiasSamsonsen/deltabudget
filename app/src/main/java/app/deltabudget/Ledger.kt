package app.deltabudget

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.min

/**
 * The payments and how they relate. Money received that pays back purchases is taken off what they cost: it
 * counts on their day, whenever it came, and does not count at all if they do not.
 */
class Ledger(val txs: List<Tx>) {
    private val byId = txs.associateBy { it.id }
    private val paybacks = txs.filter { it.status == Status.COUNTED && purchasesOf(it).isNotEmpty() }
    private val received = paybacks.flatMap { tx -> tx.purchases.distinct().map { it to tx } }.groupBy({ it.first }, { it.second })

    /** What each payback gives to each of its purchases. */
    private val given: Map<Long, Map<Long, Long>> = buildMap {
        val left = mutableMapOf<Long, Long>()
        // Those for one purchase first, as the others can go to more than one.
        for (tx in paybacks.sortedWith(compareBy({ purchasesOf(it).size }, { it.time }, { it.id }))) {
            val all = purchasesOf(tx)
            val rest = all.map { left[it.id] ?: it.amount }
            // What is owed for those that are shared, then all of them.
            val owed = all.zip(rest) { p, r -> if (p.shares < 2) r else maxOf(0, r - p.amount / p.shares) }
            val first = divided(tx.amount, owed)
            val then = divided(tx.amount - first.sum(), rest.zip(first, Long::minus))
            put(tx.id, all.indices.associate { i -> all[i].id to first[i] + then[i] })
            all.forEachIndexed { i, p -> left[p.id] = rest[i] - first[i] - then[i] }
        }
    }

    private val reports = txs.filter { it.status == Status.DUPLICATE && !it.isPlanned }.groupBy { it.duplicateOf }

    /** What other apps have told about the same payment. */
    fun reports(tx: Tx): List<Tx> = reports[tx.id].orEmpty()

    /** Everything that affects the budget. Paybacks do it through what they pay back; see [cost]. */
    val counted = txs.filter { counts(it) && purchasesOf(it).isEmpty() }

    /** The purchases that [tx] pays back. */
    fun purchasesOf(tx: Tx): List<Tx> = if (tx.incoming) tx.purchases.distinct().mapNotNull(byId::get).filter(::isPurchase) else emptyList()

    /** Paid back a purchase that has been removed, or was none. Then it is not known what it is for. */
    fun isStranded(tx: Tx) = tx.incoming && tx.linkedTo != null && purchasesOf(tx).isEmpty()

    fun counts(tx: Tx) = tx.status == Status.COUNTED && !isStranded(tx) && purchasesOf(tx).let { all -> all.isEmpty() || all.any { it.status == Status.COUNTED } }

    /** What of [tx] pays back [purchase]. */
    fun share(tx: Tx, purchase: Tx): Long = given[tx.id]?.get(purchase.id) ?: 0

    /** What [tx] is more than its purchases cost. It is no gain, but most likely for something else as well. */
    fun leftOver(tx: Tx): Long = given[tx.id]?.let { tx.amount - it.values.sum() } ?: 0

    /** What [tx], one of [counted], does to what is spent. */
    fun net(tx: Tx) = if (tx.incoming) -tx.amount else cost(tx)

    /** When the payment counts, which is not always when it was made. */
    fun time(tx: Tx) = purchasesOf(tx).firstOrNull()?.time ?: tx.time

    fun received(purchase: Tx): List<Tx> = received[purchase.id].orEmpty()

    /**
     * Whether [tx] is shown as part of another payment and not by itself: money that pays back a purchase, and
     * another app's report of the same payment.
     */
    fun isMerged(tx: Tx): Boolean =
        // One that the app added itself is a duplicate from when the notification came.
        if (tx.status == Status.DUPLICATE) tx.isPlanned || tx.duplicateOf in byId
        else tx.status == Status.COUNTED && purchasesOf(tx).isNotEmpty()

    /** What the purchase cost after what others have paid back. */
    fun cost(purchase: Tx) = purchase.amount - received(purchase).sumOf { share(it, purchase) }

    /** What the others still owe for a shared purchase. A krone each is put down to rounding. */
    fun owed(purchase: Tx): Long {
        if (purchase.shares < 2 || !isPurchase(purchase)) return 0
        val others = purchase.shares - 1
        val owed = purchase.amount * others / purchase.shares - received(purchase).sumOf { share(it, purchase) }
        return if (owed <= 100 * others) 0 else owed
    }

    companion object {
        fun isPurchase(tx: Tx) = !tx.incoming && (tx.status == Status.COUNTED || tx.status == Status.EXCLUDED)
    }
}

/** [amount] divided like [parts], and no more than them. */
private fun divided(amount: Long, parts: List<Long>): List<Long> {
    val sum = parts.sum()
    val total = amount.coerceIn(0, sum)
    if (total == 0L) return parts.map { 0L }
    var before = 0L
    return parts.map { part -> (scaled(total, before + part, sum) - scaled(total, before, sum)).also { before += part } }
}

/** Less than this is only rounding. */
const val KRONE = 100L

/** [tx] when it is for [purchase]: as well, if there is money left over for it, or else instead. */
fun Ledger.paying(tx: Tx, purchase: Tx): Tx {
    val now = purchasesOf(tx).map { it.id }
    return tx.payingBack(if (purchase.id in now) now else if (now.size == 1 && tx.status == Status.COUNTED && leftOver(tx) < KRONE) listOf(purchase.id) else now + purchase.id)
}

private enum class Fit(val days: Int) {
    /** The purchase is marked as shared, or others have already paid the same share of it. */
    EXPECTED(60),

    /** Precisely all of it, or an equal share. */
    EXACT(14),

    /** All of it, but in whole kroner, as people often pay. */
    ROUNDED(14),

    /** Close to a share, or a round sum that could be one by chance. */
    POSSIBLE(7),

    /** Others have paid for it, or still owe for it, but not this much. People do not always have the same. */
    UNEQUAL(14),
}

private fun fit(tx: Tx, purchase: Tx, ledger: Ledger): Fit? {
    val v = tx.amount
    val p = purchase.amount
    val rounding = min(100, v / 50)
    if (v > ledger.cost(purchase) + rounding) return null
    fun near(target: Long, tolerance: Long) = abs(v - target) <= tolerance

    if (ledger.received(purchase).any { ledger.share(it, purchase) == v }) return Fit.EXPECTED
    if (purchase.shares > 1) {
        if (near(p / purchase.shares, rounding) || near(ledger.owed(purchase), rounding)) return Fit.EXPECTED
    }
    val people = (1..4).firstOrNull { near(p / it, 1) || near(p * (it - 1) / it, 1) }
    return when {
        // A hundred kroner is a third of a lot of things.
        people != null -> if (people <= 2 || v % 100 != 0L) Fit.EXACT else Fit.POSSIBLE
        // To the nearest krone or up. A round sum such as 150 kr could be for anything.
        v % 100 == 0L && v % 1000 != 0L && v - p in -50..99 -> Fit.ROUNDED
        (1..4).any { near(p / it, rounding) } -> Fit.POSSIBLE
        if (purchase.shares > 1) ledger.owed(purchase) > 0 else ledger.received(purchase).any { !Parser.isRefund(it.text) } -> Fit.UNEQUAL
        else -> null
    }
}

/** The purchases [tx] may be paying back, best first, and the one it clearly belongs to if there is one. */
data class Match(val clear: Tx?, val candidates: List<Tx>)

fun match(tx: Tx, ledger: Ledger): Match {
    if (Parser.isRefund(tx.text)) refunded(tx, ledger)?.let { return it }
    val fits = ledger.txs
        .filter { Ledger.isPurchase(it) && it.time <= tx.time && it.id != tx.id }
        .mapNotNull { p -> fit(tx, p, ledger)?.takeIf { tx.time - p.time <= it.days * DAY_MS }?.let { p to it } }
        .sortedWith(compareBy({ it.second }, { -it.first.time }))
    val best = fits.firstOrNull()?.second
    val clear = if (best == null || best >= Fit.POSSIBLE) null else fits.filter { it.second == best }.singleOrNull()
    return Match(clear?.first, fits.map { it.first })
}

private const val REFUND_DAYS = 120

/** The purchases in the same shop that [tx] can be a refund of. Null if there are none, or it does not say where from. */
private fun refunded(tx: Tx, ledger: Ledger): Match? {
    if (!Shops.isShop(tx.payee, tx.sourceName)) return null
    val shop = Shops.key(tx.payee)
    val all = ledger.txs.filter {
        Ledger.isPurchase(it) && it.id != tx.id && it.time <= tx.time && tx.time - it.time <= REFUND_DAYS * DAY_MS &&
            ledger.cost(it) >= tx.amount && Shops.key(it.payee) == shop
    }.sortedWith(compareBy({ ledger.cost(it) != tx.amount }, { -it.time })).ifEmpty { return null }
    // Which one matters little, unless only some of them count.
    val best = all.filter { ledger.cost(it) == tx.amount }.ifEmpty { all }
    return Match(best[0].takeIf { best.all { p -> p.status == best[0].status } }, all)
}

/** Two or three purchases that come to as much as someone has paid, or to twice as much when they are shared by two. */
data class Together(val purchases: List<Tx>, val isHalf: Boolean)

private const val TOGETHER_DAYS = 14
private const val TOGETHER_MOST = 60

/** The latest purchases that [tx] is likely to pay back together. Only when there is no doubt about which. */
fun together(tx: Tx, ledger: Ledger): Together? {
    if (Parser.isRefund(tx.text)) return null
    val all = ledger.txs.filter { !it.incoming && it.status == Status.COUNTED && it.time <= tx.time && tx.time - it.time <= TOGETHER_DAYS * DAY_MS && ledger.cost(it) > 0 }
        .sortedByDescending { it.time }.take(TOGETHER_MOST)
    val costs = all.map(ledger::cost)
    val pairs = all.indices.flatMap { a -> (a + 1 until all.size).map { listOf(a, it) } }
    val triples by lazy { pairs.flatMap { p -> (p[1] + 1 until all.size).map { p + it } } }
    for (half in listOf(false, true)) for (sets in listOf({ pairs }, { triples })) {
        val found = sets().filter { set -> set.sumOf { costs[it] }.let { if (half) abs(it - 2 * tx.amount) <= 1 else it == tx.amount } }
        if (found.isNotEmpty()) return found.singleOrNull()?.let { set -> Together(set.map { all[it] }.reversed(), half) }
    }
    return null
}

/** Links money received to its purchase, or marks that the user should be asked. */
fun linked(tx: Tx, ledger: Ledger): Tx {
    val m = match(tx, ledger)
    return tx.payingBack(listOfNotNull(m.clear?.id)).copy(askLink = m.clear == null && m.candidates.isNotEmpty())
}

/**
 * What to make of money received: it pays back a purchase if that is clear. If not, it is a gain only if [counts], as
 * what is left to spend is not to grow by surprise. The user is told, and can say what it was.
 */
fun received(tx: Tx, ledger: Ledger, counts: Boolean): Tx {
    val asked = linked(tx, ledger)
    return if (counts || asked.linkedTo != null) asked.copy(status = Status.COUNTED) else asked.copy(status = Status.EXCLUDED, askLink = true)
}

/** Money received that it is not known what is for, the newest first. */
fun unexplainedGifts(settings: Settings, ledger: Ledger, since: Long): List<Tx> = ledger.txs
    .filter { it.incoming && (it.askLink && it.linkedTo == null || ledger.isStranded(it)) && it.time >= settings.startDay.let(LocalDate::ofEpochDay).startMillis() }
    // One left out by a rule needs no answer.
    .filter { it.status == Status.COUNTED || it.status == Status.EXCLUDED && it.time >= since && settings.rules.none { r -> r.matches(it) } }
    .sortedByDescending { it.time }

/** Money that could be marked as paying back a purchase: likely ones first, then the newest. */
fun paybacksFor(purchase: Tx, ledger: Ledger): List<Tx> = ledger.txs
    .filter { it.incoming && (it.status == Status.COUNTED || it.status == Status.EXCLUDED) }
    .sortedWith(
        compareBy<Tx> { tx ->
            when {
                purchase.id in tx.purchases -> 0
                tx.linkedTo != null || match(tx, ledger).candidates.none { it.id == purchase.id } -> 3
                fit(tx, purchase, ledger) == Fit.UNEQUAL -> 2
                else -> 1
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

/** Purchases added up per shop, the most expensive first. Those of a chain are one, called what their names have in common. */
data class ShopTotal(val name: String, val count: Int, val total: Long)

/** [cost] is what counts of each where this is shown. */
fun shopTotals(purchases: List<Tx>, ledger: Ledger, cost: (Tx) -> Long = ledger::cost): List<ShopTotal> = purchases
    .filter { !it.incoming && ledger.counts(it) }
    .groupBy { tx -> if (Shops.isShop(tx.payee, tx.sourceName)) Shops.key(tx.payee) to Shops.fold(tx.payee).substringBefore(' ') else tx.payee.trim().lowercase() to "" }
    .map { (_, list) -> ShopTotal(inCommon(list.map { it.name }), list.size, list.sumOf(cost)) }
    .sortedByDescending { it.total }

/** The words that all of [names] start with. */
private fun inCommon(names: List<String>): String {
    val words = names.map { it.trim().split(' ') }
    val same = words[0].indices.takeWhile { i -> words.all { it.getOrNull(i).equals(words[0][i], ignoreCase = true) } }.size
    return if (same == 0) names[0] else words[0].take(same).joinToString(" ")
}
