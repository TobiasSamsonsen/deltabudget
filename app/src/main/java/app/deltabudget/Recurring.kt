package app.deltabudget

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

enum class Span(val title: String, val unit: ChronoUnit, val days: Double, val perYear: Int) {
    WEEK("week", ChronoUnit.WEEKS, 7.0, 52),
    MONTH("month", ChronoUnit.MONTHS, 30.4, 12),
    YEAR("year", ChronoUnit.YEARS, 365.0, 1),
}

/** How often something is paid: every [times] [span]s. */
@Serializable
data class Period(val times: Int, val span: Span) {
    val title get() = if (times == 1) "Every ${span.title}" else "Every $times ${span.title}s"

    val short get() = if (times == 1) "${span.title}ly" else "every $times ${span.title}s"

    /** About how long it is. */
    val days get() = (times * span.days).toInt()

    /** How many days it can be between two payments. */
    val range get() = when (span) {
        Span.WEEK -> days - 1..days + 1
        Span.MONTH -> days - 3 - times..days + 4 + times
        Span.YEAR -> days - 10..days + 11
    }

    /** How many days ahead of its time a payment can be. Together with [late] it is never a whole period. */
    val early get() = minOf(30, days / 3)

    /** How many days it can be late before it has probably stopped. */
    val late get() = minOf(45, days * 4 / 7)

    /** What [amount] each time comes to in a year. */
    fun yearly(amount: Long) = amount * span.perYear / times

    /** Counted from [first] and not from the one before, so that the 31st comes back after a shorter month. */
    fun after(first: LocalDate, count: Long): LocalDate = first.plus(count * times, span.unit)

    companion object {
        val WEEK = Period(1, Span.WEEK)
        val MONTH = Period(1, Span.MONTH)
        val QUARTER = Period(3, Span.MONTH)
        val HALF_YEAR = Period(6, Span.MONTH)
        val YEAR = Period(1, Span.YEAR)

        /** Those that are looked for among the payments. */
        val usual = listOf(WEEK, Period(2, Span.WEEK), MONTH, Period(2, Span.MONTH), QUARTER, HALF_YEAR, YEAR)
    }
}

/** A subscription, rent or another bill, as the user has confirmed or added it. */
@Serializable
data class Recurring(
    val id: Long,
    /** As in [Categorizer.shop]. */
    val shop: String,
    val name: String,
    /** What it cost on [day]. */
    val amount: Long,
    val every: Period,
    /** A day it is paid, as an epoch day. The others are counted from it. */
    val day: Long,
    /** The amount differs from time to time, so any payment to the shop is this one. */
    val varies: Boolean = false,
    /** When the user has chosen [day] as the next one: the time of the last payment before that. */
    val settled: Long = 0,
    /** The month ("2026-12") it was added in. Earlier ones are left as they were. */
    val since: String = "",
    /** The time of the last payment that was kept out of the budget, when the user has taken it into it since. */
    val outsideUntil: Long = 0,
    /** Whether the app adds the payment by itself on the day; see [Plan]. */
    val auto: Boolean = false,
    /** Whether the app itself took a payment for being this one. */
    val guessed: Boolean = false,
    /** For the payments the app adds. */
    val category: String? = null,
    /** Shown until there is a payment to go by. */
    val emoji: String = "",
    /** Shops the user has said it is not, when asked about a payment; see [recognisable]. */
    val notShops: Set<String> = emptySet(),
    /** Other names it has been paid under, such as after a change of landlord. */
    val shops: Set<String> = emptySet(),
    /** Days it is not paid after all, as epoch days. */
    val skipped: Set<Long> = emptySet(),
    /** What the user has said it costs from now on, for payments after [pricedAt]. */
    val price: Long? = null,
    val pricedAt: Long = 0,
    /** How much the budget was raised by each month to have room for it. */
    val raised: Long = 0,
) {
    fun isFrom(shop: String?) = shop == this.shop || shop in shops

    /**
     * The same, but coming [every] so often after [last], its latest payment, and the next time on [day] if the user
     * has chosen one. The price is moved along with the day it is known for.
     */
    fun moved(every: Period, day: Long?, last: Tx?): Recurring = when {
        day != null -> copy(every = every, day = day, amount = last?.amount ?: amount, settled = last?.time ?: 0).priced(last)
        every != this.every && last != null -> copy(every = every, day = (last.plannedDay ?: last.time.toDate()).toEpochDay(), amount = last.amount, settled = 0).priced(last)
        else -> copy(every = every)
    }

    /** Once it has been paid, [price] is known from that. */
    private fun priced(last: Tx?) = if (last != null && last.time > pricedAt) copy(price = null, pricedAt = 0) else this

    /** The same, costing [price] from now on. */
    fun costing(price: Long, last: Tx?) = if (last == null) copy(amount = price, price = null) else copy(price = price, pricedAt = last.time)

    /** What to expect after [payments] of it, the newest first. */
    fun expected(payments: List<Tx>): Long = if (price != null) payments.filter { it.time > pricedAt }.let { if (it.isEmpty()) price else average(it) } else average(payments)

    private fun average(payments: List<Tx>): Long = when {
        payments.isEmpty() -> amount
        varies -> payments.take(AVERAGED).let { l -> l.sumOf { it.amount } / l.size }
        else -> payments.first().amount
    }

    /** When it comes after [last], the latest payment of it. */
    fun next(last: Tx?): LocalDate {
        val first = LocalDate.ofEpochDay(day)
        if (last == null || last.time <= settled) return first
        return firstAfter(last.time.toDate().plusDays(every.early.toLong()))
    }

    /** The first time after [day]. Never before the first of all. */
    fun firstAfter(day: LocalDate): LocalDate {
        val first = LocalDate.ofEpochDay(this.day)
        val about = maxOf(0, every.span.unit.between(first, day) / every.times - 1)
        return generateSequence(about) { it + 1 }.map { every.after(first, it) }.first { it > day }
    }
}

/** Where a recurring payment stands today. */
data class Due(
    val of: Recurring,
    /** Newest first. */
    val payments: List<Tx>,
    val next: LocalDate,
    /** What it is expected to cost. */
    val amount: Long,
    /** Whether it is in the budget. Rent often is not. */
    val counts: Boolean,
    /** It should have come by now. */
    val isLate: Boolean,
    /** So late that it has probably stopped. It is left out of the sums. */
    val isLost: Boolean,
    /** The day each of [payments] was for, by its id. Not for one that is too far from any. */
    val days: Map<Long, LocalDate> = emptyMap(),
    /** Days that are not paid. */
    val skipped: Set<LocalDate> = emptySet(),
) {
    val last get() = payments.firstOrNull()

    val perYear get() = of.every.yearly(amount)

    /** How much the price went up the last time, or down if negative. Zero if it varies anyway. */
    val change get() = if (of.varies || payments.size < 2) 0 else payments[0].amount - payments[1].amount

    /** Until when it is waited for. */
    val until: LocalDate get() = next.plusDays(of.every.late.toLong())

    /** How many times in a row there has been no notification, for one that has had them. It may have been cancelled. */
    val missed get() = payments.takeWhile { it.isPlanned }.size.let { if (it < payments.size) it else 0 }

    /** How much of it is still to come before [end]. */
    fun before(end: LocalDate): Long = if (isLost) 0 else amount * days(end).size

    /** When it is expected before [end]. */
    fun days(end: LocalDate): List<LocalDate> {
        return generateSequence(next, of::firstAfter).takeWhile { it < end }.filter { it !in skipped }.toList()
    }
}

/** Adds [r], or changes the one with the same id. */
fun Settings.withRecurring(r: Recurring, today: LocalDate) = copy(
    recurring = if (recurring.any { it.id == r.id }) recurring.map { if (it.id == r.id) r else it } else recurring + r.copy(since = monthOf(today).toString()),
    notRecurring = notRecurring - r.shop,
    // One made from a payment has its id, and is that payment whatever was said before.
    belongs = if (belongs[r.id] == NONE && recurring.none { it.id == r.id }) belongs - r.id else belongs,
)

private const val AVERAGED = 3

/** All the recurring payments, the next one first and those that have stopped last. */
fun due(settings: Settings, ledger: Ledger, categorizer: Categorizer, today: LocalDate): List<Due> {
    val payments = paymentsOf(settings, ledger, categorizer)
    // One that the app added and the user removed is not to come back as late.
    val removed = ledger.txs.filter { it.isPlanned && it.status == Status.IGNORED }.groupBy({ it.plannedFor }, { it.plannedDay!! })
    // The day of the planned one that a payment took the place of.
    val replaced = ledger.txs.filter { it.isPlanned && it.status == Status.DUPLICATE }.associate { it.duplicateOf to it }
    return settings.recurring.map { r ->
        val own = payments[r.id].orEmpty().sortedByDescending { it.time }
        val last = own.firstOrNull()
        fun planned(tx: Tx) = tx.plannedDay ?: replaced[tx.id]?.takeIf { it.plannedFor == r.id }?.plannedDay
        // From before the user chose the next day. It can be chosen again for one that is there already.
        fun isSettled(tx: Tx) = planned(tx)?.let { it.toEpochDay() < r.day } ?: (tx.time <= r.settled)
        val skipped = r.skipped.map(LocalDate::ofEpochDay).toSet() + removed[r.id].orEmpty()
        val near = r.spread(own, own.mapNotNull { tx -> (planned(tx) ?: r.dayFor(tx))?.let { tx.id to it } }.toMap(), skipped) { planned(it) != null || isSettled(it) }
        val taken = own.filter { !it.isPlanned }.mapNotNull { near[it.id] }.toSet()
        // The user has said it is this one, so it is for some time even so.
        val days = near + own.filter { it.id !in near && settings.belongs[it.id] == r.id }.associate { it.id to r.closest(it, taken) }
        // The last to come can be a late one for a time before the one before it.
        val after = own.filterNot(::isSettled).maxOfOrNull { tx -> days[tx.id]?.let(r::firstAfter) ?: r.next(tx) }
        val next = generateSequence(after ?: r.next(null), r::firstAfter).first { it !in skipped }
        val counts = if (last != null && last.time > r.outsideUntil) last.status == Status.COUNTED
            else (last ?: unseen(r)).let { tx -> settings.rules.none { it.matches(tx) } && categorizer.counts(tx) != false }
        Due(r, own, next, r.expected(own), counts, today > next, today > next.plusDays(r.every.late.toLong()), days, skipped)
    }.sortedWith(compareBy({ it.isLost }, { it.next }))
}

/** What the exclusions are to look at when there has been no payment yet. */
internal fun unseen(r: Recurring) = Tx(0, 0, r.amount, false, r.name, MANUAL, "", "", "", Status.COUNTED, category = r.category)

/**
 * The payments that belong to each of [all], by its id. The price is followed from one payment to the next, both
 * ways from the day it is known for, so that it can change a little many times. Something else from the same shop
 * costs something else. What the user has said about a payment goes before all of that.
 */
internal fun paymentsOf(settings: Settings, ledger: Ledger, categorizer: Categorizer): Map<Long, List<Tx>> {
    val all = settings.recurring
    val shops = all.flatMap { it.shops + it.shop }.toSet()
    fun chosen(tx: Tx) = tx.plannedFor ?: settings.belongs[tx.id]?.takeIf { id -> id == NONE || all.any { it.id == id } }
    val txs = ledger.txs.filter(Ledger::isPurchase).map { it to categorizer.shop(it) }.filter { it.second in shops || chosen(it.first) != null }.sortedBy { it.first.time }
    val found = mutableMapOf<Long, MutableList<Tx>>()
    val owner = mutableMapOf<Long, Recurring>()
    fun follow(some: List<Recurring>, txs: List<Pair<Tx, String?>>, strict: Boolean, isSide: (Recurring, Long) -> Boolean) {
        // Apart for before and after the user has said that the price is another.
        val prices = mutableMapOf<Pair<Long, Boolean>, Long>()
        for ((tx, shop) in txs) {
            fun isNew(r: Recurring) = r.price != null && tx.time > r.pricedAt
            fun price(r: Recurring) = prices[r.id to isNew(r)] ?: if (isNew(r)) r.price!! else r.amount
            fun difference(r: Recurring) = abs(price(r) - tx.amount)
            val day = tx.time.toDate().toEpochDay()
            owner[tx.id]?.let {
                if (isSide(it, day)) prices[it.id to isNew(it)] = tx.amount
                continue
            }
            val chosen = chosen(tx)
            val r = if (chosen != null) some.find { it.id == chosen && isSide(it, day) } ?: continue
            else some.filter { it.isFrom(shop) && (!strict || isSide(it, day)) && (it.varies || difference(it) * 4 <= price(it)) }
                
                // The closest in price when a shop has several, also if that one is found in the other direction.
                .minByOrNull(::difference)?.takeIf { isSide(it, day) } ?: continue
            owner[tx.id] = r
            prices[r.id to isNew(r)] = tx.amount
            found.getOrPut(r.id) { mutableListOf() } += tx
        }
    }
    // Those that vary take what is left.
    val (varying, fixed) = all.partition { it.varies }
    for (some in listOf(fixed, varying)) for (strict in listOf(false, true)) {
        follow(some, txs, strict) { r, day -> day >= r.day }
        follow(some, txs.reversed(), strict) { r, day -> day < r.day }
    }
    return found
}

/** What those that count will still cost in [month]. */
fun List<Due>.stillToCome(settings: Settings, month: YearMonth): Long =
    filter { it.counts }.sumOf { it.before(settings.firstDay(month.plusMonths(1))) }

/** What those that count have cost in [month] so far. */
fun List<Due>.paid(settings: Settings, month: YearMonth): Long =
    sumOf { d -> d.payments.filter { it.status == Status.COUNTED && settings.monthOf(it.time.toDate()) == month }.sumOf { it.amount } }

/** What will be left when [month] ends if only these are paid from now on. */
fun List<Due>.leftAfter(settings: Settings, ledger: Ledger, month: YearMonth): Long =
    // The plain sum: what is set aside is taken off here instead.
    snapshot(settings.copy(setAside = false), ledger, settings.firstDay(month.plusMonths(1)).startMillis(), month).delta - stillToCome(settings, month)

/** Categories where a payment is likely to come again, so that less is needed to suggest it. */
internal val FIXED = setOf("subscriptions", "home")

/**
 * What looks recurring among the payments but which the user has not said anything about. Goes by how regular
 * they are in time: people shop for the same amount twice, but not on the same day of every month.
 */
fun suggestRecurring(settings: Settings, ledger: Ledger, categorizer: Categorizer, today: LocalDate): List<Recurring> {
    val known = paymentsOf(settings, ledger, categorizer).values.flatten().map { it.id }.toSet()
    return ledger.txs.filter { Ledger.isPurchase(it) && it.id !in known && !it.isPlanned }.groupBy(categorizer::shop).mapNotNull { (shop, all) ->
        if (shop == null || shop in settings.notRecurring) return@mapNotNull null
        val txs = all.sortedBy { it.time }
        val isFixed = txs.any { categorizer.main(it) in FIXED }
        // Among many payments to a shop, some are the same and a month apart by chance.
        val groups = samePrice(txs).filter { isFixed || it.size * 2 >= txs.size }
        fun found(group: List<Tx>, every: Period, day: LocalDate, varies: Boolean) = group.last().let { last ->
            Recurring(last.id, shop, categorizer.name(last), last.amount, every, day.toEpochDay(), varies).let { r -> r.copy(amount = r.expected(group.reversed())) }
        }
        groups.mapNotNull { group -> period(group, isFixed, false, today)?.let { found(group, it, group.last().time.toDate(), false) to group.size } }.maxByOrNull { it.second }?.first
            ?: groups.sortedByDescending { it.size }.firstNotNullOfOrNull { group -> aboutRegular(group, isFixed, today)?.let { (every, day) -> found(group, every, day, false) } }
            ?: period(txs, isFixed, true, today)?.let { found(txs, it, txs.last().time.toDate(), true) }
    }.sortedByDescending { it.amount }
}

/** Divides [txs] where the price jumps by more than a tenth. */
private fun samePrice(txs: List<Tx>): List<List<Tx>> {
    val groups = mutableListOf<MutableList<Tx>>()
    for (tx in txs.sortedBy { it.amount }) {
        val group = groups.lastOrNull()
        if (group != null && tx.amount * 10 <= group.last().amount * 11) group += tx else groups += mutableListOf(tx)
    }
    return groups.map { g -> g.sortedBy { it.time } }
}

/** How often [txs] come, if they are regular, enough to tell and still going on. */
private fun period(txs: List<Tx>, isFixed: Boolean, varies: Boolean, today: LocalDate): Period? {
    if (txs.size < 2) return null
    val days = txs.map { it.time.toDate().toEpochDay() }
    val every = Period.usual.firstOrNull { p -> days.zipWithNext().all { (a, b) -> b - a in p.range } } ?: return null
    val needed = when (every.span) {
        Span.WEEK -> 4
        Span.MONTH -> if (isFixed) 2 else 3
        Span.YEAR -> 2
    } + if (varies) 1 else 0
    return every.takeIf { txs.size >= needed && today.toEpochDay() - days.last() <= every.range.last + 7 }
}

/**
 * Regular but for one or two that were paid at another time, such as an invoice paid the day it came and not the day it
 * was due. They must cost the same, and be one for each time. Also gives the latest day that one was paid on time.
 */
private fun aboutRegular(txs: List<Tx>, isFixed: Boolean, today: LocalDate): Pair<Period, LocalDate>? {
    val needed = if (isFixed) 2 else 3
    if (txs.size <= needed || !isSame(txs.minOf { it.amount }, txs.maxOf { it.amount })) return null
    for (every in Period.usual.filter { it.span != Span.WEEK }) for (first in txs.reversed()) {
        val r = Recurring(first.id, "", "", first.amount, every, first.time.toDate().toEpochDay())
        val near = txs.mapNotNull { tx -> r.dayFor(tx)?.let { tx.id to it } }.toMap()
        val days = r.spread(txs, near, emptySet()) { false }
        val onTime = txs.filter { tx -> days[tx.id]?.let { abs(ChronoUnit.DAYS.between(it, tx.time.toDate())) <= ON_TIME_DAYS } == true }
        val times = days.values.sorted()
        val isWhole = days.size == txs.size && times.zipWithNext().all { (a, b) -> r.firstAfter(a) == b }
        if (isWhole && onTime.size >= needed && onTime.size * 2 > txs.size && today <= r.firstAfter(times.last()).plusDays(every.late.toLong())) {
            return every to days.getValue(onTime.last().id)
        }
    }
    return null
}

private const val ON_TIME_DAYS = 4L

/** About the same price, so that it is likely to be the same thing. */
private fun isSame(a: Long, b: Long) = abs(a - b) * 20 <= maxOf(a, b)

/**
 * [days] is the time each of [txs] is closest to. When two are for the same one and cost the same, one of them is for the
 * time before or after: an invoice paid when it came, or one that was forgotten. The one that was paid the closest to its
 * day keeps it. Another price is something else from the same shop. Those that are [fixed] are not moved.
 */
private fun Recurring.spread(txs: List<Tx>, days: Map<Long, LocalDate>, skipped: Set<LocalDate>, fixed: (Tx) -> Boolean): Map<Long, LocalDate> {
    if (varies || days.size < 2) return days
    val result = days.toMutableMap()
    val byId = txs.associateBy { it.id }
    fun off(tx: Tx, day: LocalDate) = ChronoUnit.DAYS.between(day, tx.time.toDate())
    val extra = days.entries.groupBy({ it.value }, { byId.getValue(it.key) }).flatMap { (day, all) ->
        val owner = all.minWith(compareBy({ !fixed(it) }, { abs(off(it, day)) }, { it.time }))
        all.filter { it.id != owner.id && !fixed(it) && !it.isPlanned && isSame(it.amount, owner.amount) }
    }
    val start = days.values.min()
    for (tx in extra.sortedBy { it.time }) {
        val day = days.getValue(tx.id)
        val taken = result.values.toSet()
        // Not much more than the month since, and never so early that it is more likely to be bought twice.
        val before = generateSequence(start, ::firstAfter).takeWhile { it < day }.lastOrNull()?.takeIf { it !in taken && it !in skipped && off(tx, it) <= every.days * 4 / 3 }
        val after = firstAfter(day).takeIf { it !in taken && it !in skipped && off(tx, it) >= -every.days * 2 / 3 }
        listOfNotNull(before, after).minByOrNull { abs(off(tx, it)) }?.let { result[tx.id] = it }
    }
    return result
}

/** The time [tx] is most likely for, however far it is. Rather very late than very early, unless that one is [taken]. */
private fun Recurring.closest(tx: Tx, taken: Set<LocalDate>): LocalDate {
    val paid = tx.time.toDate()
    val first = LocalDate.ofEpochDay(day)
    val about = every.span.unit.between(first, paid) / every.times
    val near = (about - 2..about + 2).map { every.after(first, it) }
    return near.last { it <= paid }.takeIf { it >= first && it !in taken } ?: near.minWith(compareBy({ it in taken }, { abs(ChronoUnit.DAYS.between(it, paid)) }))
}

/** The day [tx] was for. Null if that is too far from any. */
internal fun Recurring.dayFor(tx: Tx): LocalDate? {
    tx.plannedDay?.let { return it }
    val paid = tx.time.toDate()
    // From before the user chose another day, so there is nothing to compare it with.
    if (tx.time <= settled) return paid
    val first = LocalDate.ofEpochDay(day)
    val about = every.span.unit.between(first, paid) / every.times
    return (about - 2..about + 2).map { every.after(first, it) }
        .firstOrNull { ChronoUnit.DAYS.between(it, paid) in -every.early..every.late }
}
