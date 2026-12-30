package app.deltabudget

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs

/** Some of a payment, in one category. Null is uncategorised. */
data class Share(val category: String?, val amount: Long)

/**
 * Says which categories payments belong in. Only the user's own choices are stored; the rest is worked out
 * here, so that a correction also applies to everything before it.
 */
class Categorizer(val settings: Settings, val ledger: Ledger) {
    private val byId = settings.categories.associateBy { it.id }
    val learned = settings.shopRules.associate { it.shop to it.category }
    private val copies = ledger.txs.filter { it.duplicateOf != null && !it.isPlanned }.groupBy { it.duplicateOf }
    private val byName = HashMap<String, String?>()

    operator fun get(id: String?): Category? = byId[id]

    /** Follows a removed category to where the user moved what was in it. */
    fun current(id: String?): String? {
        var at = id
        repeat(settings.movedCategories.size + 1) {
            if (at in byId) return at
            at = settings.movedCategories[at] ?: return null
        }
        return null
    }

    /** The payment and other apps' reports of it. One may name the shop where another does not. */
    private fun reports(tx: Tx) = listOf(tx) + copies[tx.id].orEmpty()

    /** The name to learn from; null when there is none. */
    fun shop(tx: Tx): String? = reports(tx).firstOrNull { Shops.isShop(it.payee, it.sourceName) }?.let { Shops.key(it.payee) }

    /** Going by the shop only. */
    fun automatic(tx: Tx): String? = reports(tx).firstNotNullOfOrNull { r ->
        byName.getOrPut(r.payee) { current(Shops.category(r.payee, learned)) }
    }

    /** The category of the payment, or of what is left of it after its parts. */
    fun main(tx: Tx): String? = current(tx.category) ?: if (tx.incoming && !Parser.isRefund(tx.text)) null else automatic(tx)

    /** Whether it is money that came in and is not for anything in particular. */
    fun isIncome(tx: Tx) = tx.incoming && main(tx) == null && !Parser.isRefund(tx.text)

    /** The payment as it was made, divided. What is left after the parts comes first. */
    fun split(tx: Tx): List<Share> {
        val rest = tx.amount - tx.parts.sumOf { it.amount }
        val shares = listOf(Share(main(tx), rest)) + tx.parts.map { Share(current(it.category), it.amount) }
        return shares.groupBy { it.category }.map { (id, s) -> Share(id, s.sumOf { it.amount }) }.filter { it.amount != 0L }
    }

    /** What the payment cost, or [total] of it, divided. Paybacks come off every part alike. The shares always add up. */
    fun cost(tx: Tx, total: Long = ledger.net(tx)): List<Share> {
        val shares = split(tx)
        if (shares.size == 1) return listOf(shares[0].copy(amount = total))
        var before = 0L
        var given = 0L
        return shares.map { s ->
            before += s.amount
            val until = BigDecimal(total).multiply(BigDecimal(before)).divide(BigDecimal(tx.amount), 0, RoundingMode.HALF_UP).toLong()
            Share(s.category, until - given).also { given = until }
        }
    }

    /** The same for a part of it that counts in one month. The parts add up in each category as well. */
    fun cost(p: Portion): List<Share> =
        cost(p.tx, p.before + p.amount).zip(cost(p.tx, p.before)) { until, before -> until.copy(amount = until.amount - before.amount) }

    private val purchases by lazy { ledger.txs.filter(Ledger::isPurchase) }

    /** The categories that are shown, the likely ones for a shop that is not known first. */
    val likely: List<Category> by lazy {
        val own = purchases.filter { it.category != null || shop(it).let { s -> s != null && s in learned } }.groupingBy(::main).eachCount()
        val all = purchases.groupingBy(::main).eachCount()
        settings.shownCategories().sortedWith(compareBy({ -(own[it.id] ?: 0) }, { -(all[it.id] ?: 0) }))
    }

    /** What the user would most likely split out of [tx]: as before in this shop, or else in others. */
    fun splitOut(tx: Tx): Category? {
        val shop = shop(tx)
        fun usual(txs: List<Tx>) = txs.flatMap { it.parts }.mapNotNull { current(it.category) }.filter { it != main(tx) }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val split = purchases.filter { it.parts.isNotEmpty() }
        val id = usual(split.filter { shop != null && shop(it) == shop }) ?: usual(split) ?: current("alcohol")?.takeIf { it != main(tx) && this[it]?.hidden != true }
        return this[id] ?: settings.shownCategories().firstOrNull { it.id != main(tx) }
    }

    /** Purchases without a category, together per shop, the most expensive first. */
    fun unsorted(): List<Unsorted> = purchases
        .filter { it.status == Status.COUNTED }
        .mapNotNull { tx -> cost(tx).find { it.category == null && it.amount > 0 }?.let { tx to it.amount } }
        .groupBy { (tx, _) -> shop(tx) ?: "#${tx.id}" }
        .map { (_, list) -> Unsorted(name(list[0].first), list.map { it.first }, list.sumOf { it.second }, shop(list[0].first) != null) }
        .sortedByDescending { it.total }

    /** The name to show for the shop. */
    fun name(tx: Tx) = (reports(tx).firstOrNull { Shops.isShop(it.payee, it.sourceName) } ?: tx).name
}

/** [isShop] is false when the name says nothing, so that this is a single payment. */
data class Unsorted(val name: String, val txs: List<Tx>, val total: Long, val isShop: Boolean)

/** What [amount] of the payment did to a category. */
data class Entry(val tx: Tx, val amount: Long)

data class CategoryTotal(val id: String?, val total: Long, val entries: List<Entry>)

data class Breakdown(val categories: List<CategoryTotal>, val received: List<Tx>) {
    /** Never positive. */
    val receivedTotal get() = -received.sumOf { it.amount }

    /** The same as [Snapshot.spent]. */
    val total get() = categories.sumOf { it.total } + receivedTotal

    operator fun get(id: String?) = categories.find { it.id == id }
}

/** What the money that counts within [time] went to, the most expensive first. */
fun breakdown(bills: Bills, categorizer: Categorizer, time: LongRange): Breakdown {
    // Money that pays back a purchase is already taken off its cost.
    val (income, rest) = bills.portions.filter { it.time in time }
        .partition { categorizer.isIncome(it.tx) }
    val categories = rest.flatMap { p -> categorizer.cost(p).map { it.category to Entry(p.tx, it.amount) } }
        .groupBy({ it.first }, { it.second })
        .map { (id, entries) -> CategoryTotal(id, entries.sumOf { it.amount }, entries) }
        .sortedByDescending { it.total }
    return Breakdown(categories, income.map { it.tx })
}

/** What each category usually comes to. [months] is how many this is the average of. */
data class Usual(val months: Int, private val totals: Map<String?, Long>) {
    operator fun get(id: String?) = totals[id] ?: 0
}

private const val USUAL_MONTHS = 3L

/**
 * The average of the months before [month], up to as far into them as [now] is into this one.
 * Null when there is none that was recorded from its first day.
 */
fun usual(settings: Settings, ledger: Ledger, categorizer: Categorizer, now: Long, month: YearMonth, zone: ZoneId = ZoneId.systemDefault()): Usual? {
    val bills = bills(settings, ledger, now.toDate(zone), zone)
    val start = LocalDate.ofEpochDay(settings.startDay)
    val first = settings.monthOf(start).let { if (settings.firstDay(it) < start) it.plusMonths(1) else it }
    val months = (1..USUAL_MONTHS).map { month.minusMonths(it) }.filter { it >= first }
    if (months.isEmpty()) return null
    val elapsed = settings.window(month, zone).let { if (now in it) now - it.first else Long.MAX_VALUE }
    val all = months.flatMap { m ->
        val window = settings.window(m, zone)
        val until = if (elapsed < window.last - window.first) window.first + elapsed else window.last
        breakdown(bills, categorizer, window.first..until).categories
    }
    return Usual(months.size, all.groupBy { it.id }.mapValues { (_, t) -> t.sumOf { it.total } / months.size })
}

private const val NEAR_PERCENT = 90

/** Categories that have used up nearly all of their limit in [month] or more, with what they came to, the furthest over first. */
fun nearLimits(settings: Settings, spending: Breakdown, month: YearMonth): List<Pair<Category, Long>> = settings.categories
    .mapNotNull { c -> c.limitFor(month)?.let { limit -> Triple(c, spending[c.id]?.total ?: 0, limit) } }
    .filter { (_, total, limit) -> total * 100 >= limit * NEAR_PERCENT }
    .sortedByDescending { (_, total, limit) -> total - limit }
    .map { (c, total, _) -> c to total }

/** How much [amount] differs from [usual], or null if it is about the same. */
fun notable(amount: Long, usual: Long): Long? = (amount - usual).takeIf { abs(it) >= 5000 && abs(it) >= usual / 10 }

/** Reads one amount or several added together: "45+39,90". A plus with nothing after it yet is fine. */
fun parseSum(input: String): Long? {
    val terms = input.split('+').map(String::trim)
    val amounts = terms.dropLastWhile(String::isEmpty).map { parseMoney(it) ?: return null }
    return amounts.sum().takeIf { it > 0 }
}

/** Puts [amount] of the payment in [category]. Null if there is not that much left to divide. */
fun Tx.withPart(category: String, amount: Long): Tx? {
    val left = this.amount - parts.sumOf { it.amount }
    return when {
        incoming || amount <= 0 || amount > left -> null
        parts.isEmpty() && amount == left -> copy(category = category)
        else -> copy(parts = parts.filter { it.category != category } + Part(category, amount + parts.filter { it.category == category }.sumOf { it.amount }))
    }
}

/** Parts only make sense on a purchase that is at least as large, and only a purchase can be spread. */
fun Tx.withValidParts() = (if (incoming || parts.sumOf { it.amount } > amount) copy(parts = emptyList()) else this)
    .let { if (incoming) it.copy(months = 1) else it }
