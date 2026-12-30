package app.deltabudget

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil

const val TICK_MS = 15 * 60_000L
internal const val DAY_MS = 24 * 3_600_000L

/** The bar is full when this many days' worth of budget ahead or behind. */
const val BAR_DAYS = 3

/** Where a month stands. All amounts in øre. */
data class Snapshot(
    val month: YearMonth,
    val monthBudget: Long,
    /** Budget released so far, for everything but what is [setAside]. */
    val allowance: Long,
    /** Payments minus the money that came back. */
    val spent: Long,
    /** Without what was set aside for it, as it does not move the delta. */
    val spentToday: Long,
    val perDay: Long,
    val mode: Mode,
    /** What the months before left behind; negative when they were overspent. */
    val carried: Long = 0,
    /** Kept for recurring payments, paid or not, and for purchases that are spread; see [Bills]. */
    val setAside: Long = 0,
    /** What of [setAside] is for purchases that are spread. */
    val spread: Long = 0,
    /** What of [spent] was paid from what is [setAside]. */
    val covered: Long = 0,
    /** Days until the next month, when that starts from zero. */
    val startsOver: Int? = null,
) {
    /** The month on its own. */
    val result get() = allowance + covered - spent

    val delta get() = result + carried

    /** -1..1, the position of the delta bar. */
    val barFraction: Float
        get() = if (perDay == 0L) (if (setAside > 0) delta.compareTo(0).toFloat() else 0f) else (delta.toFloat() / (perDay * BAR_DAYS)).coerceIn(-1f, 1f)

    /** How long until the delta is back at zero without spending anything; null when it already is. */
    val recovery: String?
        get() {
            if (delta >= 0 || perDay == 0L) return null
            val days = -delta.toDouble() / perDay
            if (startsOver != null && startsOver < days) return if (startsOver == 1) "tomorrow" else "in $startsOver days"
            if (mode == Mode.DAILY) return ceil(days).toInt().let { if (it == 1) "tomorrow" else "in $it days" }
            val hours = ceil(days * 24).toInt()
            return if (hours < 48) "in $hours h" else "in ${ceil(days).toInt()} days"
        }
}

fun snapshot(
    settings: Settings,
    ledger: Ledger,
    now: Long,
    month: YearMonth = settings.monthOf(now.toDate()),
    zone: ZoneId = ZoneId.systemDefault(),
): Snapshot {
    val own = monthAlone(settings, ledger, now, month, zone)
    if (!settings.carryOver) return own.copy(startsOver = (settings.firstDay(month.plusMonths(1)).toEpochDay() - now.toDate(zone).toEpochDay()).toInt().takeIf { it > 0 })
    val first = settings.monthOf(LocalDate.ofEpochDay(settings.startDay))
    val reset = settings.carryResets.filter { it <= month.toString() }.maxOrNull()?.let(YearMonth::parse)
    val from = if (reset != null && reset > first) reset else first
    val carried = generateSequence(month.minusMonths(1)) { it.minusMonths(1) }.takeWhile { it >= from }
        .sumOf { monthAlone(settings, ledger, now, it, zone).result }
    return own.copy(carried = carried)
}

/** The budget [month] has released by [now], if nothing is set aside. */
private fun released(settings: Settings, now: Long, month: YearMonth, zone: ZoneId): Long {
    val budget = settings.budgetFor(month)
    val days = settings.daysIn(month)
    val monthStart = settings.firstDay(month)
    val monthEnd = settings.firstDay(month.plusMonths(1))
    val first = maxOf(monthStart, LocalDate.ofEpochDay(settings.startDay)).coerceAtMost(monthEnd)
    val from = first.startMillis(zone)
    val end = monthEnd.startMillis(zone)

    return when {
        now < from -> 0
        now >= end -> budget * (monthEnd.toEpochDay() - first.toEpochDay()) / days
        settings.mode == Mode.DAILY -> budget * (now.toDate(zone).toEpochDay() - first.toEpochDay() + 1) / days
        else -> {
            val elapsed = (now - from) / TICK_MS * TICK_MS
            (budget.toDouble() * elapsed / (end - monthStart.startMillis(zone))).toLong()
        }
    }
}

/** [a] · [b] / [c], also when the product is too large for a Long. */
internal fun scaled(a: Long, b: Long, c: Long, rounding: Long = 0): Long =
    if (abs(a) < Int.MAX_VALUE && abs(b) < Int.MAX_VALUE) (a * b + rounding) / c
    else ((a.toBigInteger() * b.toBigInteger() + rounding.toBigInteger()) / c.toBigInteger()).toLong()

/**
 * What is left of [amount], a part of [budget], when what is [aside] is taken evenly off all of it. [amount] is rounded
 * down already. In a month that only partly counts, bills are paid in full even so, so they are taken from the whole budget.
 */
private fun without(aside: Long, amount: Long, budget: Long) = if (budget == 0L) amount else scaled(amount, budget - aside, budget, budget / 2)

private fun monthAlone(settings: Settings, ledger: Ledger, now: Long, month: YearMonth, zone: ZoneId): Snapshot {
    val budget = settings.budgetFor(month)
    val bills = bills(settings, ledger, now.toDate(zone), zone)
    val aside = bills.of(month)
    val counted = bills.portions(month)
    val today = now.toDate(zone).let { it.startMillis(zone) until it.plusDays(1).startMillis(zone) }
    return Snapshot(
        month = month,
        monthBudget = budget,
        allowance = without(aside.total, released(settings, now, month, zone), budget),
        spent = counted.sumOf { it.amount },
        spentToday = counted.filter { it.time in today }.sumOf { it.amount - aside.covers(it.tx) },
        perDay = (budget - aside.total) / settings.daysIn(month),
        mode = settings.mode,
        setAside = aside.total,
        spread = aside.spread,
        covered = counted.sumOf { aside.covers(it.tx) },
    )
}

/** Where a month stood when [day] ended, or stands now if it has not. */
data class DayDelta(
    val day: LocalDate,
    val delta: Long,
    /** Without [covered]. */
    val spent: Long,
    /** Paid from what was set aside. */
    val covered: Long = 0,
)

/** How [month] has gone, day by day, without what was carried over. The last one is its [Snapshot.result]. */
fun deltas(settings: Settings, ledger: Ledger, now: Long, month: YearMonth, zone: ZoneId = ZoneId.systemDefault()): List<DayDelta> {
    val window = settings.window(month, zone)
    if (window.isEmpty() || now < window.first) return emptyList()
    val bills = bills(settings, ledger, now.toDate(zone), zone)
    val budget = settings.budgetFor(month)
    val aside = bills.of(month)
    val days = bills.portions(month).groupBy { it.time.toDate(zone) }
    val covered = days.mapValues { (_, all) -> all.sumOf { aside.covers(it.tx) } }
    val perDay = days.mapValues { (day, all) -> all.sumOf { it.amount } - covered.getValue(day) }
    val last = minOf(now, window.last).toDate(zone)
    // A payment can have a time ahead of now if the clock was changed. It counts already, so it belongs to the last day.
    val later = perDay.filterKeys { it > last }.values.sum()
    var total = 0L
    return generateSequence(window.first.toDate(zone)) { it.plusDays(1) }.takeWhile { it <= last }.map { day ->
        val spent = (perDay[day] ?: 0) + if (day == last) later else 0
        total += spent
        val end = day.plusDays(1).startMillis(zone)
        // At midnight itself, a whole new day has been added in one go.
        val at = minOf(now, if (settings.mode == Mode.DAILY) end - 1 else end)
        DayDelta(day, without(aside.total, released(settings, at, month, zone), budget) - total, spent, covered[day] ?: 0)
    }.toList()
}

/** Round amounts from below the lowest of [values] to above the highest, always with zero. */
fun ticks(values: List<Long>): List<Long> {
    val low = minOf(0, values.minOrNull() ?: 0)
    val high = maxOf(0, values.maxOrNull() ?: 0)
    var size = 100L
    while (size * 10 * 3 < high - low) size *= 10
    val step = listOf(1, 2, 5, 10).map { it * size }.first { it * 3 >= high - low }
    val from = Math.floorDiv(low, step)
    val to = maxOf(-Math.floorDiv(-high, step), from + 1)
    return (from..to).map { it * step }
}

/** What the payment did to the account. What it does to the budget is [Ledger.net]. */
fun Tx.net() = if (incoming) -amount else amount

/** 123450 -> "1 235 kr". Whole kroner unless [ore] is asked for and there are any. */
fun money(amount: Long, sign: Boolean = false, ore: Boolean = false): String {
    // Written out by hand, as there are many of these on a page, and one in each frame while an amount counts.
    val showOre = ore && amount % 100 != 0L
    val whole = (if (showOre) abs(amount) / 100 else (abs(amount) + 50) / 100).toString()
    val digits = buildString {
        whole.forEachIndexed { i, digit ->
            if (i > 0 && (whole.length - i) % 3 == 0) append('\u00A0')
            append(digit)
        }
        if (showOre) append(',').append((abs(amount) % 100).toString().padStart(2, '0'))
    }
    val prefix = when {
        digits == "0" -> ""
        amount < 0 -> "\u2212"
        sign -> "+"
        else -> ""
    }
    return "$prefix$digits\u00A0kr"
}

/** Reads what a person types into an amount field: "12 000", "249,50", "1.234,50". Null if not an amount. */
fun parseMoney(input: String): Long? {
    val s = input.lowercase().removeSuffix("kr").filterNot { it.isWhitespace() || it == '\u00A0' || it == '\u202F' }
    if (!Regex("""\d{1,9}([.,]\d{3})*([.,]\d{1,2})?""").matches(s)) return null
    if (s.count(Char::isDigit) > 13) return null
    return toOre(s).takeIf { it in 0..MAX_AMOUNT }
}

/** A thousand million kroner. More than that is not an amount. */
internal const val MAX_AMOUNT = 100_000_000_000L

internal fun toOre(number: String): Long {
    val decimals = Regex("""[.,](\d{1,2})$""").find(number)
    val whole = number.substring(0, decimals?.range?.first ?: number.length).filter(Char::isDigit)
    // Too long to be an amount, such as a number in a message.
    if (whole.length > 13) return 0
    return whole.toLong() * 100 + (decimals?.groupValues?.get(1)?.padEnd(2, '0')?.toLong() ?: 0)
}
