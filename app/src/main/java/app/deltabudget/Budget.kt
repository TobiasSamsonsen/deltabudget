package app.deltabudget

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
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
    /** Budget released so far. */
    val allowance: Long,
    /** Payments minus the money that came back. */
    val spent: Long,
    val spentToday: Long,
    val perDay: Long,
    val mode: Mode,
    /** What the months before left behind; negative when they were overspent. */
    val carried: Long = 0,
) {
    /** The month on its own. */
    val result get() = allowance - spent

    val delta get() = result + carried

    /** -1..1, the position of the delta bar. */
    val barFraction: Float
        get() = if (perDay == 0L) 0f else (delta.toFloat() / (perDay * BAR_DAYS)).coerceIn(-1f, 1f)

    /** How long until the delta is back at zero without spending anything; null when it already is. */
    val recovery: String?
        get() {
            if (delta >= 0 || perDay == 0L) return null
            val days = -delta.toDouble() / perDay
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
    if (!settings.carryOver) return own
    val first = settings.monthOf(LocalDate.ofEpochDay(settings.startDay))
    val reset = settings.carryResets.filter { it <= month.toString() }.maxOrNull()?.let(YearMonth::parse)
    val from = if (reset != null && reset > first) reset else first
    val carried = generateSequence(month.minusMonths(1)) { it.minusMonths(1) }.takeWhile { it >= from }
        .sumOf { monthAlone(settings, ledger, now, it, zone).result }
    return own.copy(carried = carried)
}

private fun monthAlone(settings: Settings, ledger: Ledger, now: Long, month: YearMonth, zone: ZoneId): Snapshot {
    val budget = settings.budgetFor(month)
    val days = settings.daysIn(month)
    val monthStart = settings.firstDay(month)
    val monthEnd = settings.firstDay(month.plusMonths(1))
    val first = maxOf(monthStart, LocalDate.ofEpochDay(settings.startDay)).coerceAtMost(monthEnd)
    val from = first.startMillis(zone)
    val end = monthEnd.startMillis(zone)

    val allowance = when {
        now < from -> 0
        now >= end -> budget * (monthEnd.toEpochDay() - first.toEpochDay()) / days
        settings.mode == Mode.DAILY -> budget * (now.toDate(zone).toEpochDay() - first.toEpochDay() + 1) / days
        else -> {
            val elapsed = (now - from) / TICK_MS * TICK_MS
            (budget.toDouble() * elapsed / (end - monthStart.startMillis(zone))).toLong()
        }
    }

    val window = settings.window(month, zone)
    val counted = ledger.counted.filter { ledger.time(it) in window }
    val today = now.toDate(zone)
    return Snapshot(
        month = month,
        monthBudget = budget,
        allowance = allowance,
        spent = counted.sumOf(Tx::net),
        spentToday = counted.filter { ledger.time(it).toDate(zone) == today }.sumOf(Tx::net),
        perDay = budget / days,
        mode = settings.mode,
    )
}

fun Tx.net() = if (incoming) -amount else amount

/** 123450 -> "1 235 kr". Whole kroner unless [ore] is asked for and there are any. */
fun money(amount: Long, sign: Boolean = false, ore: Boolean = false): String {
    val symbols = DecimalFormatSymbols().apply { groupingSeparator = '\u00A0'; decimalSeparator = ',' }
    val showOre = ore && amount % 100 != 0L
    val digits = DecimalFormat(if (showOre) "#,##0.00" else "#,##0", symbols)
        .apply { roundingMode = RoundingMode.HALF_UP }
        .format(BigDecimal.valueOf(abs(amount), 2))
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
    return toOre(s)
}

internal fun toOre(number: String): Long {
    val decimals = Regex("""[.,](\d{1,2})$""").find(number)
    val whole = number.substring(0, decimals?.range?.first ?: number.length).filter(Char::isDigit)
    return whole.toLong() * 100 + (decimals?.groupValues?.get(1)?.padEnd(2, '0')?.toLong() ?: 0)
}
