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
    /** On money received: the other purchases it also pays back, after [linkedTo]. */
    val alsoFor: List<Long> = emptyList(),
    /** On money received: it is not clear what it is for, or if it is a gift, and the user has not said yet. */
    val askLink: Boolean = false,
    /** On a purchase: how many people share it, the user included. */
    val shares: Int = 1,
    /** The user's own choice for this payment only. Otherwise [Categorizer] goes by the shop. */
    val category: String? = null,
    /** On a purchase: what of it belongs in other categories. */
    val parts: List<Part> = emptyList(),
    /** On a purchase: how many months it counts in, with as much in each; see [Portion]. */
    val months: Int = 1,
)

/** What to call it wherever it is shown. */
val Tx.name: String get() = Shops.shown(payee)

/** On money received: every purchase it pays back. */
val Tx.purchases: List<Long> get() = listOfNotNull(linkedTo) + alsoFor

fun Tx.payingBack(purchases: List<Long>) = copy(linkedTo = purchases.firstOrNull(), alsoFor = purchases.drop(1))

/**
 * Excludes payments whose text contains [text], and, if [amount] is set, that are exactly that large. Unlike a
 * [NoteRule] it is about the payment, so it applies to all apps, however the notification was read.
 */
@Serializable
data class Rule(val text: String, val amount: Long? = null) {
    fun matches(tx: Tx): Boolean {
        if (text.isBlank() && amount == null) return false
        if (amount != null && amount != tx.amount) return false
        return text.isBlank() || "${tx.payee}\n${tx.text}".contains(text.trim(), ignoreCase = true)
    }
}

/** Adds [rule], in the place of the one it is [replacing], if any. */
fun List<Rule>.with(rule: Rule, replacing: Rule? = null): List<Rule> =
    (if (replacing in this) map { if (it == replacing) rule else it } else this + rule).distinct()

/**
 * What the user has said notifications from [source] containing [text] mean. With [amountAt], [text] can be
 * empty to fit everything from the app that has an amount there.
 */
@Serializable
data class NoteRule(
    val source: String,
    val text: String,
    /** Used when there are no words to tell by. */
    val incoming: Boolean,
    /** Used when [nameAt] is null. */
    val name: String,
    /** Null to read the amount from each notification, at [amountAt] or else wherever there is one. */
    val amount: Long? = null,
    /** False to record it without counting it. */
    val count: Boolean = true,
    /** Do not record these at all. */
    val ignore: Boolean = false,
    val amountAt: Spot? = null,
    val nameAt: Spot? = null,
    /** Words that tell which way the money went. With only one of them, its absence means the opposite. */
    val paidWord: String = "",
    val receivedWord: String = "",
    /** With [ignore]: any of these, anywhere in the notification, is enough. [text] is then not used. */
    val keywords: List<String> = emptyList(),
) {
    fun matches(note: Note) = note.pkg == source && when {
        keywords.isNotEmpty() -> keywords.any { it.isNotBlank() && note.text.contains(it.trim(), ignoreCase = true) }
        // Someone asking for money is no payment, unless the rule is about just that.
        text.isNotBlank() -> note.text.contains(text.trim(), ignoreCase = true) &&
            (ignore || Parser.isNotPayment(text) || !Parser.isRequest(note))
        // Nothing the user wrote says that these are payments, so requests and ads are left to the parser.
        else -> !ignore && amountAt != null && !Parser.isNotPayment(note.text)
    }

    /** Whether this rule is one to handle [note]. One for a whole app leaves what its words do not settle to the parser. */
    fun fits(note: Note) = matches(note) && (ignore || read(note)?.let { text.isNotBlank() || it.incoming != null } == true)

    /** Null when the words do not settle it. */
    fun direction(message: String): Boolean? {
        val paid = hasWord(message, paidWord)
        val received = hasWord(message, receivedWord)
        return when {
            paidWord.isBlank() && receivedWord.isBlank() -> incoming
            receivedWord.isBlank() -> !paid
            paidWord.isBlank() -> received
            paid == received -> null
            else -> received
        }
    }

    /** The payment in [note], or null if it has no amount where this rule expects one. */
    fun read(note: Note): Parsed? {
        val words = Words(note)
        val at = amountAt?.amount(words)
        val found = when {
            amount != null -> amount
            amountAt != null -> at?.let { words[it].amount }
            else -> Parser.amount(note.text)?.first
        }?.takeIf { it > 0 } ?: return null
        val direction = direction(note.text)
        val payee = if (nameAt == null) name else nameAt.name(words, at)?.take(60) ?: Parser.payee(note, direction)
        return Parsed(found, direction, payee)
    }
}

/**
 * Adds [rule], in place of one for the same text. Those that ignore by keyword come first, so that no other rule
 * gets ahead of them. Rules for a whole app come last, and there can be several, for the different forms its
 * messages have. An edited rule keeps the place of the one it is [replacing].
 */
fun List<NoteRule>.with(rule: NoteRule, replacing: NoteRule? = null): List<NoteRule> {
    val others = filterNot {
        it != replacing && it.source == rule.source && it.text.equals(rule.text, ignoreCase = true) &&
            it.keywords == rule.keywords && (rule.text.isNotBlank() || it.amountAt == rule.amountAt && it.nameAt == rule.nameAt)
    }
    val all = if (replacing in others) others.map { if (it == replacing) rule else it } else listOf(rule) + others
    return all.sortedBy { if (it.keywords.isNotEmpty()) 0 else if (it.text.isNotBlank()) 1 else 2 }
}

enum class Mode { DAILY, CONTINUOUS }

/** The ways to show how a month went, day by day. */
enum class MonthGraph(val title: String, val meaning: String) {
    LINE("Line", "How far ahead or behind you were"),
    SIMPLE("Simple line", "The same, without amounts at the side"),
    BARS("Bars", "One for each day"),
    SPENDING("Line and spending", "Also what each day cost"),
    TOTALS("Spent against budget", "Both added up through the month"),
    CALENDAR("Calendar", "A number for each day"),
}

@Serializable
data class Settings(
    /** Budget in øre from the given month ("2026-12") onwards, so that old months keep theirs. */
    val budgets: Map<String, Long> = emptyMap(),
    val mode: Mode = Mode.DAILY,
    /** First day that counts, as an epoch day. The month the app was installed in is prorated from it. */
    val startDay: Long = 0,
    val sources: Set<String> = DEFAULT_SOURCES,
    /** Whether money from people counts also when it does not pay back a purchase. What does always counts. */
    val countGifts: Boolean = false,
    val countOtherIncome: Boolean = false,
    val rules: List<Rule> = emptyList(),
    /** The first that matches applies. */
    val noteRules: List<NoteRule> = emptyList(),
    /** Names of each [Preset] whose notifications are not to be recorded. */
    val presetsOff: Set<String> = emptySet(),
    val showNotification: Boolean = true,
    /** Day of the month a budget month starts on, 1 to 28. */
    val monthStart: Int = 1,
    /** Whether what is left of a month, or missing, moves on to the next. */
    val carryOver: Boolean = true,
    /** Months that start from zero even so. */
    val carryResets: Set<String> = emptySet(),
    /** Gaps in the balance the user has said were not spending; see [missedPayments]. */
    val dismissedGaps: Set<Long> = emptySet(),
    /** Purchases the user has said were not paid with savings; see [paidFromSavings]. */
    val notFromSavings: Set<Long> = emptySet(),
    val categories: List<Category> = DEFAULT_CATEGORIES,
    val shopRules: List<ShopRule> = emptyList(),
    /** Removed categories and where what was in them went; empty for uncategorised. */
    val movedCategories: Map<String, String> = emptyMap(),
    /** Whether the notification also has the latest payment, to categorise it from there. */
    val showLatest: Boolean = true,
    /** The day, as an epoch day, the question about unknown shops was put away on. */
    val askedAway: Long = 0,
    val monthGraph: MonthGraph = MonthGraph.LINE,
    /** Whether [monthGraph] has the best and the worst day marked. */
    val markDays: Boolean = true,
    /** When everything was last saved to a file. Zero for never. */
    val lastBackup: Long = 0,
    /** The day, as an epoch day, the reminder to back up was put away on. */
    val backupAskedAway: Long = 0,
    val recurring: List<Recurring> = emptyList(),
    /** Whether the user has gone through setting up [recurring], or put it away. */
    val recurringAsked: Boolean = false,
    /** Whether the budget makes room for [recurring] ahead of time; see [Bills]. */
    val setAside: Boolean = true,
    /** Shops the user has said are not recurring, so that they are not suggested again. */
    val notRecurring: Set<String> = emptySet(),
    /** Payments the user has said which [recurring] they are, by id, or [NONE]. Also those that took the place of a planned one. */
    val belongs: Map<Long, Long> = emptyMap(),
    /** False from before 1.6.4, when the budget of the first month was made larger to have room for the bills; see [withBillsFirst]. */
    val billsFirst: Boolean = false,
    /** False until it has been seen to that [categories] has those that came after 1.7; see [withNewCategories]. */
    val hasNewCategories: Boolean = false,
    /** False from before Fitness and Personal care were taken out of Health; see [withNewCategories]. */
    val hasHealthDivided: Boolean = false,
) {
    fun budgetFor(month: YearMonth): Long =
        budgets.filterKeys { it <= month.toString() }.maxByOrNull { it.key }?.value
            ?: budgets.minByOrNull { it.key }?.value
            ?: 0

    // A budget month is named after the calendar month it starts in.
    fun monthOf(date: LocalDate): YearMonth =
        YearMonth.from(date).let { if (date.dayOfMonth < monthStart) it.minusMonths(1) else it }

    fun firstDay(month: YearMonth): LocalDate = month.atDay(monthStart)

    /** The time within a budget month that counts. The one the app was installed in starts on that day. */
    fun window(month: YearMonth, zone: ZoneId = ZoneId.systemDefault()): LongRange =
        maxOf(firstDay(month), minOf(LocalDate.ofEpochDay(startDay), firstDay(month.plusMonths(1)))).startMillis(zone) until
            firstDay(month.plusMonths(1)).startMillis(zone)

    fun daysIn(month: YearMonth): Int = (firstDay(month.plusMonths(1)).toEpochDay() - firstDay(month).toEpochDay()).toInt()

    fun withBudget(month: YearMonth, amount: Long) = copy(budgets = budgets + (month.toString() to amount))
}

fun Long.toDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(this).atZone(zone).toLocalDate()

fun LocalDate.startMillis(zone: ZoneId = ZoneId.systemDefault()) = atStartOfDay(zone).toInstant().toEpochMilli()
