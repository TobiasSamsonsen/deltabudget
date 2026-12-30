package app.deltabudget

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * What counts at [time] of a payment. That is all of it, unless it is a purchase that is spread over several months: then
 * the first part counts when it was paid, and the others when each month after that starts. [before] is what the earlier
 * ones come to.
 */
data class Portion(val tx: Tx, val time: Long, val amount: Long, val before: Long = 0, val isLater: Boolean = false)

/** What a month sets aside for recurring payments, and for purchases from before it that are spread. The latter is [spread]. */
class SetAside(val total: Long, val spread: Long, private val covers: Map<Long, Long>) {
    /** How much was set aside for [tx], in this month or over several. The rest is ordinary spending. */
    fun covers(tx: Tx) = covers[tx.id] ?: 0
}

/**
 * The recurring payments that the budget makes room for ahead of time, so that the delta does not fall when they
 * come: what they were expected to cost is taken off the month from its first day, and the rest is what is given
 * out day by day. One that is paid less often than every month is saved up for, with as much each month.
 *
 * Also knows when everything counts, as some of it does so at another time than when it was paid.
 */
class Bills(private val settings: Settings, private val ledger: Ledger, today: LocalDate, private val zone: ZoneId) {
    /** [tx] is null until it is paid. [months] are those that it is saved up in. [of] is null for a part of a purchase that is spread. */
    private class Bill(val of: Recurring?, day: YearMonth, from: YearMonth, val amount: Long, val tx: Tx?) {
        val month = day
        val months = generateSequence(from) { it.plusMonths(1) }.takeWhile { it <= day }.toList()

        /** Always adds up to [amount]. */
        fun part(month: YearMonth): Long {
            val i = months.indexOf(month)
            return if (i < 0) 0 else amount * (i + 1) / months.size - amount * i / months.size
        }
    }

    private val now = settings.monthOf(today)
    private val moved = mutableMapOf<Long, Long>()
    private val start = LocalDate.ofEpochDay(settings.startDay).startMillis(zone)

    private val bills: List<Bill> =
        if (!settings.setAside) emptyList()
        else (if (settings.recurring.isEmpty()) emptyList() else due(settings, ledger, Categorizer(settings, ledger), today).flatMap { paid(it) + expected(it) }) +
            ledger.counted.filter(::isSpread).flatMap(::spread).filter { it.isLater }.map { p ->
                settings.monthOf(p.time.toDate(zone)).let { Bill(null, it, it, p.amount, p.tx) }
            }

    /** Everything that counts, and when. All that is spent in a month is found by going through these. */
    val portions: List<Portion> by lazy { ledger.counted.flatMap { if (isSpread(it)) spread(it) else listOf(Portion(it, time(it), ledger.net(it))) } }

    private val portionsOf = mutableMapOf<YearMonth, List<Portion>>()

    fun portions(month: YearMonth): List<Portion> = portionsOf.getOrPut(month) { settings.window(month, zone).let { window -> portions.filter { it.time in window } } }

    /** One from before the first day does not count, and neither does what would come later of it. */
    private fun isSpread(tx: Tx) = !tx.incoming && tx.months > 1 && tx.time >= start

    /** Always adds up to what [tx] cost. */
    private fun spread(tx: Tx): List<Portion> {
        val cost = ledger.cost(tx)
        val first = settings.monthOf(tx.time.toDate(zone))
        return (0 until tx.months).map { i ->
            val before = cost * i / tx.months
            val time = if (i == 0) tx.time else settings.firstDay(first.plusMonths(i.toLong())).startMillis(zone)
            Portion(tx, time, cost * (i + 1) / tx.months - before, before, isLater = i > 0)
        }
    }

    private val byMonth = bills.flatMap { b -> b.months.map { it to b } }.groupBy({ it.first }, { it.second })

    /** What [month] would set aside if its budget was large enough. */
    fun needed(month: YearMonth) = byMonth[month].orEmpty().sumOf { it.part(month) }

    /** If the budget is not enough for all, each gets its share of what there is. */
    private fun share(month: YearMonth, bill: Bill): Long {
        val needed = needed(month)
        val budget = settings.budgetFor(month)
        return if (needed > budget) scaled(bill.part(month), budget, needed) else bill.part(month)
    }

    private val known = mutableMapOf<YearMonth, SetAside>()

    fun of(month: YearMonth): SetAside = known.getOrPut(month) {
        SetAside(
            byMonth[month].orEmpty().sumOf { share(month, it) },
            byMonth[month].orEmpty().filter { it.of == null }.sumOf { share(month, it) },
            bills.filter { it.tx != null && it.month == month }.associate { b -> b.tx!!.id to b.months.sumOf { share(it, b) } },
        )
    }

    /** What has been set aside so far for the next payment of [r]. */
    fun saved(r: Recurring): Long =
        bills.filter { it.of?.id == r.id && it.tx == null }.minByOrNull { it.month }?.let { b -> b.months.filter { it <= now }.sumOf { share(it, b) } } ?: 0

    /** The month [r] is first set aside in. Months from before it was added are left as they were. */
    private fun first(r: Recurring) =
        maxOf(settings.monthOf(LocalDate.ofEpochDay(settings.startDay)), if (r.since.isEmpty()) YearMonth.of(1970, 1) else YearMonth.parse(r.since))

    private fun bill(due: Due, day: LocalDate, amount: Long, tx: Tx?): Bill {
        val month = settings.monthOf(day)
        val before = settings.monthOf(due.of.every.after(day, -1)).plusMonths(1)
        return Bill(due.of, month, maxOf(before, first(due.of)).coerceAtMost(month), amount, tx)
    }

    private fun paid(due: Due): List<Bill> {
        val taken = mutableSetOf<LocalDate>()
        return due.payments.indices.reversed().mapNotNull { i ->
            val tx = due.payments[i]
            // A second one for the same time, or one long after it, was not expected.
            val day = due.days[tx.id]?.takeIf(taken::add) ?: return@mapNotNull null
            // The user has said when it is to count.
            if (isSpread(tx)) return@mapNotNull null
            val month = settings.monthOf(day)
            val paid = settings.monthOf(tx.time.toDate(zone))
            if (tx.status != Status.COUNTED || month < first(due.of) || paid < first(due.of)) return@mapNotNull null
            val time = if (month == paid) tx.time else day.startMillis(zone)
            if (time !in settings.window(month, zone)) return@mapNotNull null
            if (time != tx.time) moved[tx.id] = time
            bill(due, day, due.of.expected(due.payments.drop(i + 1)), tx)
        }
    }

    private fun expected(due: Due): List<Bill> {
        if (!due.counts || due.isLost) return emptyList()
        val end = settings.firstDay(now.plusMonths(1))
        val days = due.days(end)
        // Also the one after, which may be saved up for already.
        val after = generateSequence(due.next, due.of::firstAfter).first { it >= end && it !in due.skipped }
        return (days + after)
            .filter { settings.monthOf(it) >= first(due.of) && it.startMillis(zone) in settings.window(settings.monthOf(it), zone) }
            .map { bill(due, it, due.amount, null) }
    }

    /** When [tx] counts, or starts to if it is spread. Rent for the 1st can be paid on the 31st, and belongs to the month it is for even so. */
    fun time(tx: Tx): Long = moved[(ledger.purchasesOf(tx).firstOrNull() ?: tx).id] ?: ledger.time(tx)
}

/** The last one worked out. Many months are asked for with the same settings and payments. */
private class Known(val settings: Settings, val ledger: Ledger, val today: LocalDate, val zone: ZoneId, val bills: Bills)

@Volatile private var known: Known? = null

fun bills(settings: Settings, ledger: Ledger, today: LocalDate, zone: ZoneId): Bills =
    known?.takeIf { it.settings === settings && it.ledger === ledger && it.today == today && it.zone == zone }?.bills
        ?: Bills(settings, ledger, today, zone).also { known = Known(settings, ledger, today, zone, it) }

/**
 * Takes [due], which has been kept out of the budget, into it from [month] on. The budget grows by as much, so that
 * what is left for the rest stays the same. The exclusions that kept it out are removed.
 */
fun Settings.including(due: Due, month: YearMonth): Settings =
    changing(month, due.amount).copy(
        rules = rules - keptOutBy(due).toSet(), recurring = recurring.map { if (it.id == due.of.id) due.inside().copy(raised = due.amount) else it },
    )

/** The same, with the payments so far no longer telling that it is outside the budget. */
internal fun Due.inside() = if (last?.status == Status.EXCLUDED) of.copy(outsideUntil = last!!.time) else of

/** The exclusions that apply to [due]. */
fun Settings.keptOutBy(due: Due): List<Rule> = rules.filter { it.matches(due.last ?: unseen(due.of)) }

/** Whether there is a budget to take [due] into. One in a category that does not count stays out for as long as that is so. */
fun Settings.canInclude(due: Due, month: YearMonth) = setAside && !due.counts && !due.isLost && budgetFor(month) > 0 &&
    Categorizer(this, Ledger(due.payments)).counts(due.last ?: unseen(due.of)) != false
