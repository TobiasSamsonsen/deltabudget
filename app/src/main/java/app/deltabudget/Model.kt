package app.deltabudget

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

const val BULDER = "no.bulder.bank"
const val VIPPS = "no.dnb.vipps"
const val WALLET = "com.google.android.apps.walletnfcrel"
const val MANUAL = "manual"

/** Listened to unless changed in Settings. */
val DEFAULT_SOURCES = setOf(BULDER, VIPPS)

enum class Status {
    COUNTED,

    /** Real, but kept out of the budget by a rule, the income setting or the user. */
    EXCLUDED,

    /** Another app already reported the same payment. */
    DUPLICATE,

    /** Mentions money, but the app is not sure what happened. The user decides. */
    REVIEW,

    /** Removed by the user. Kept so that the same notification is not recorded again. */
    IGNORED,
}

/**
 * One payment. [amount] is in øre and never negative; [incoming] gives the direction.
 * How payments relate to each other is worked out by [Ledger].
 */
@Serializable
data class Tx(
    val id: Long = 0,
    val time: Long,
    val amount: Long,
    val incoming: Boolean,
    val payee: String,
    val source: String,
    val sourceName: String,
    val text: String,
    val key: String,
    val status: Status,
    val duplicateOf: Long? = null,
    /** On money received: the purchase it pays back. */
    val linkedTo: Long? = null,
    /** On money received: it could be for several purchases, and the user has not chosen yet. */
    val askLink: Boolean = false,
    /** On a purchase: how many people share it, the user included. */
    val shares: Int = 1,
)

/** Excludes payments whose text contains [text], and, if [amount] is set, that are exactly that large. */
@Serializable
data class Rule(val text: String, val amount: Long? = null) {
    fun matches(tx: Tx): Boolean {
        if (text.isBlank() && amount == null) return false
        if (amount != null && amount != tx.amount) return false
        return text.isBlank() || "${tx.payee}\n${tx.text}".contains(text.trim(), ignoreCase = true)
    }
}

/** What the user has said notifications from [source] containing [text] mean. */
@Serializable
data class NoteRule(
    val source: String,
    val text: String,
    val incoming: Boolean,
    val name: String,
    /** Null to read the amount from each notification. */
    val amount: Long? = null,
    /** False to record it without counting it. */
    val count: Boolean = true,
    /** Do not record these at all. */
    val ignore: Boolean = false,
) {
    fun matches(note: Note) = note.pkg == source && matches(note.text)

    fun matches(message: String) = text.isNotBlank() && message.contains(text.trim(), ignoreCase = true)
}

enum class Mode { DAILY, CONTINUOUS }

@Serializable
data class Settings(
    /** Budget in øre from the given month ("2026-12") onwards, so that old months keep theirs. */
    val budgets: Map<String, Long> = emptyMap(),
    val mode: Mode = Mode.DAILY,
    /** First day that counts, as an epoch day. The month the app was installed in is prorated from it. */
    val startDay: Long = 0,
    val sources: Set<String> = DEFAULT_SOURCES,
    val countVipps: Boolean = true,
    val countOtherIncome: Boolean = false,
    val rules: List<Rule> = emptyList(),
    /** The first that matches applies. */
    val noteRules: List<NoteRule> = emptyList(),
    val showNotification: Boolean = true,
    /** Day of the month a budget month starts on, 1 to 28. */
    val monthStart: Int = 1,
    /** Whether what is left of a month, or missing, moves on to the next. */
    val carryOver: Boolean = true,
    /** Months that start from zero even so. */
    val carryResets: Set<String> = emptySet(),
    /** Gaps in the balance the user has said were not spending; see [missedPayments]. */
    val dismissedGaps: Set<Long> = emptySet(),
) {
    fun budgetFor(month: YearMonth): Long =
        budgets.filterKeys { it <= month.toString() }.maxByOrNull { it.key }?.value
            ?: budgets.minByOrNull { it.key }?.value
            ?: 0

    // A budget month is named after the calendar month it starts in.
    fun monthOf(date: LocalDate): YearMonth =
        YearMonth.from(date).let { if (date.dayOfMonth < monthStart) it.minusMonths(1) else it }

    fun firstDay(month: YearMonth): LocalDate = month.atDay(monthStart)

    fun daysIn(month: YearMonth): Int = (firstDay(month.plusMonths(1)).toEpochDay() - firstDay(month).toEpochDay()).toInt()

    fun withBudget(month: YearMonth, amount: Long) = copy(budgets = budgets + (month.toString() to amount))
}

fun Long.toDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(this).atZone(zone).toLocalDate()

fun LocalDate.startMillis(zone: ZoneId = ZoneId.systemDefault()) = atStartOfDay(zone).toInstant().toEpochMilli()
