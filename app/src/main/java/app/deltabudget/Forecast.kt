package app.deltabudget

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** How much less than usual the user could spend. */
enum class Cut(val title: String) {
    NONE("As you usually spend"),
    HALF("With half of the extras"),
    ESSENTIALS("With only essentials"),
    ALL("If you spend nothing"),
}

/**
 * What the user has spent in the last [days], apart from recurring payments and later parts of purchases that are spread.
 * The budget has room for those by itself. What is not essential is called extras.
 */
class Habits(val days: Int, categorizer: Categorizer, totals: Map<String?, Long>) {
    private val essentials = totals.filterKeys { it == null || categorizer[it]?.isEssential == true }

    /** Without a category it is not known what it was, so it is not taken for something that can be cut. */
    val hasUnknown = (totals[null] ?: 0) > 0

    /** What each category that is not essential comes to in a month, the most expensive first. */
    val extras: List<Pair<Category, Long>> = (totals - essentials.keys).mapNotNull { (id, total) -> categorizer[id]?.let { it to monthly(total) } }
        .filter { it.second >= KRONE }.sortedByDescending { it.second }

    private val essential = essentials.values.sum() / days
    private val extra = (totals - essentials.keys).values.sum() / days

    private fun monthly(total: Long) = total * 365 / 12 / days

    fun perDay(cut: Cut): Long = when (cut) {
        Cut.NONE -> essential + extra
        Cut.HALF -> essential + extra / 2
        Cut.ESSENTIALS -> essential
        Cut.ALL -> 0
    }
}

private const val HABIT_DAYS = 90L
private const val FEWEST_DAYS = 14

/** Goes by whole days, up to yesterday. Null until there are enough of them to say what is usual. */
fun habits(settings: Settings, ledger: Ledger, categorizer: Categorizer, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Habits? {
    val from = maxOf(LocalDate.ofEpochDay(settings.startDay), today.minusDays(HABIT_DAYS))
    val days = (today.toEpochDay() - from.toEpochDay()).toInt()
    if (days < FEWEST_DAYS) return null
    val window = from.startMillis(zone) until today.startMillis(zone)
    val recurring = due(settings, ledger, categorizer, today).filter { it.counts }.flatMap { it.payments }.map { it.id }.toSet()
    val totals = bills(settings, ledger, today, zone).portions
        .filter { it.time in window && !it.isLater && it.tx.id !in recurring && !categorizer.isIncome(it.tx) }
        .flatMap(categorizer::cost).groupBy({ it.category }, { it.amount })
        // Refunds for something from before can come to more than what was bought.
        .mapValues { (_, amounts) -> amounts.sum().coerceAtLeast(0) }
    return Habits(days, categorizer, totals)
}

/**
 * How it goes from [now] on after buying something for [amount], spread over [months]. The days ahead have the budget of
 * their month, without its recurring payments and its parts of purchases that are spread.
 */
class Forecast(private val settings: Settings, ledger: Ledger, private val now: Long, amount: Long = 0, months: Int = 1, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val bought = if (amount == 0L) ledger else Ledger(listOf(Tx(-1, now, amount, false, "", MANUAL, "", "", MANUAL, Status.COUNTED, months = months)) + ledger.txs)
    private val before = snapshot(settings, ledger, now, zone = zone)
    val after = snapshot(settings, bought, now, zone = zone)

    /** What is left to spend without buying it. */
    val leftNow get() = before.delta
    val left get() = after.delta

    private val today = now.toDate(zone)
    private val dues = due(settings, bought, Categorizer(settings, bought), today).filter { it.counts && !it.isLost }
    private val perMonth = dues.sumOf { it.perYear } / 12
    private val spread = bills(settings, bought, today, zone).portions.filter { it.isLater }.groupBy({ it.time.toDate(zone) }, { it.amount }).mapValues { it.value.sum() }

    /** What comes on its day because nothing is set aside for it. One that is late can still come. */
    private val onDay: Map<LocalDate, Long> = if (settings.setAside) emptyMap() else dues
        .flatMap { d -> d.days(today.plusDays(DAYS_AHEAD + 1L)).map { maxOf(it, today.plusDays(1)) to d.amount } }.groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }

    private val perDay = mutableMapOf<YearMonth, Long>()

    private fun given(day: LocalDate): Long {
        val month = settings.monthOf(day)
        val each = perDay.getOrPut(month) {
            if (month == after.month) after.perDay
            else (settings.budgetFor(month) - if (settings.setAside) perMonth + (spread[settings.firstDay(month)] ?: 0) else 0) / settings.daysIn(month)
        }
        return if (settings.setAside) each else each - (onDay[day] ?: 0) - (spread[day] ?: 0)
    }

    /** What is left now, when the rest of an ordinary day has been spent. */
    private fun tonight(spending: Long) = left - (spending - before.spentToday).coerceAtLeast(0)

    /** How many days it takes to be back on budget when [spending] so much a day. Null if it takes more than two years, or for ever. */
    fun daysBack(spending: Long): Int? {
        if (left >= 0) return 0
        var delta = tonight(spending)
        return (1..DAYS_AHEAD).firstOrNull {
            val day = today.plusDays(it.toLong())
            delta += given(day) - spending
            delta >= 0 || !settings.carryOver && day == settings.firstDay(settings.monthOf(day))
        }
    }

    /** What is left, or overspent, when the month ends. */
    fun atMonthEnd(spending: Long): Long {
        val end = settings.firstDay(after.month.plusMonths(1))
        // A whole day is given at midnight, or else the rest of today is still to come.
        val rest = if (settings.mode == Mode.DAILY) 0 else after.perDay * (today.plusDays(1).startMillis(zone) - now) / DAY_MS
        return generateSequence(today.plusDays(1)) { it.plusDays(1) }.takeWhile { it < end }.sumOf { given(it) - spending } + tonight(spending) + rest
    }

    companion object {
        const val DAYS_AHEAD = 730
    }
}
