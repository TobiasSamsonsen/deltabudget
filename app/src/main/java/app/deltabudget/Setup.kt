package app.deltabudget

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/** What the user has answered when setting up recurring payments. Nothing is changed until it is [applied]. */
@Serializable
data class Setup(
    val items: List<Recurring>,
    /** Shops that were suggested, but do not repeat. */
    val declined: Set<String> = emptySet(),
    /** Whether the budget is to grow by [items], since it was meant for everything else. */
    val makeRoom: Boolean,
    /** A new budget for a month, which is to cover all recurring payments, also those from before. */
    val budget: Long? = null,
)

/**
 * What a [Setup] leads to. [counted] are payments that were excluded, but are now part of the budget. [covered] is what
 * a new budget has to cover each month.
 */
class Applied(val settings: Settings, val ledger: Ledger, val counted: List<Tx>, val removedRules: List<Rule>, val covered: Long = 0)

fun Setup.applied(settings: Settings, ledger: Ledger, today: LocalDate): Applied {
    val month = settings.monthOf(today)
    var new = if (budget == null) settings else settings.copy(
        // In the place of any that has been made for later months.
        budgets = (if (settings.budgets.isEmpty() && month > settings.firstMonth) mapOf("${month.minusMonths(1)}" to budget) else settings.keptBefore(month).filterKeys { it < "$month" }) +
            ("$month" to budget),
        recurring = settings.recurring.map { it.copy(raised = 0) },
    )
    for (r in items) new = new.withRecurring(r, today)
    new = new.copy(notRecurring = new.notRecurring + (declined - items.map { it.shop }.toSet()), recurringAsked = true)

    val ids = items.map { it.id }.toSet()
    val dues = due(new, ledger, Categorizer(new, ledger), today).filter { it.of.id in ids }
    val rules = dues.flatMap(new::keptOutBy).distinct()
    val inside = dues.associate { it.of.id to it.inside() }
    new = new.copy(rules = new.rules - rules.toSet(), recurring = new.recurring.map { inside[it.id] ?: it })
    val counted = dues.flatMap { it.payments }.filter { it.status == Status.EXCLUDED && settings.monthOf(it.time.toDate()) >= month }
    val changed = counted.map { it.id }.toSet()
    val after = if (changed.isEmpty()) ledger else Ledger(ledger.txs.map { if (it.id in changed) it.copy(status = Status.COUNTED) else it })
    var covered = 0L
    if (budget != null) {
        val all = due(new, after, Categorizer(new, after), today).filter { it.of.id in ids || it.counts && !it.isLost }
        covered = all.sumOf { it.perYear } / 12
        // Starts from what is left for the rest, as not all of them have to fall in this month.
        if (budget > covered) new = new.withBudget(month, budget - covered).withRoomFor(all, settings.copy(recurring = emptyList()), after, today)
    } else if (makeRoom) new = new.withRoomFor(dues, settings, after, today)
    return Applied(new, after, counted, rules, covered)
}

/** What [items] come to in a month, on average. */
fun monthly(items: List<Recurring>): Long = items.sumOf { it.every.yearly(it.amount) } / 12

/**
 * Raises the budget by what [dues] take, so that the rest of it is as before. This month that is what falls in it,
 * which is not all if some have come already without being recorded, or the app was installed halfway.
 */
private fun Settings.withRoomFor(dues: List<Due>, before: Settings, ledger: Ledger, today: LocalDate): Settings {
    val month = monthOf(today)
    val next = month.plusMonths(1)
    val zone = java.time.ZoneId.systemDefault()
    // As if it was always on, so that the budget is right if it is turned on later.
    fun aside(s: Settings) = Bills(s.copy(setAside = true), ledger, today, zone).needed(month)
    val now = aside(this) - aside(copy(recurring = before.recurring))
    val counted = firstDay(next).toEpochDay() - maxOf(firstDay(month).toEpochDay(), startDay)
    val each = dues.associate { it.of.id to it.perYear / 12 }
    val later = dues.sumOf { it.perYear } / 12
    val from = budgetFor(next)
    return copy(budgets = keptBefore(month)).withBudget(month, budgetFor(month) + if (counted > 0) (now * daysIn(month) + counted - 1) / counted else 0).let { s ->
        s.copy(
            budgets = s.budgets + s.budgets.filterKeys { it > "$month" }.mapValues { it.value + later } + if ("$next" in budgets) emptyMap() else mapOf("$next" to from + later),
            recurring = s.recurring.map { r -> each[r.id]?.let { r.copy(raised = it) } ?: r },
        )
    }
}

private const val CANDIDATE_DAYS = 100L
private const val OFTEN = 5
private const val LARGE = 1_000_00L

/**
 * Payments that could be a bill, one for each shop, to choose from. Shops that are used all the time are not, and
 * those already in [taken] are left out. With [home] only large ones, the largest first.
 */
fun candidates(settings: Settings, ledger: Ledger, categorizer: Categorizer, today: LocalDate, taken: Set<String>, home: Boolean): List<Tx> {
    val from = today.minusDays(CANDIDATE_DAYS).startMillis()
    val used = taken + settings.recurring.map { it.shop }
    return ledger.txs.filter { Ledger.isPurchase(it) && it.time >= from && !it.isPlanned }.groupBy(categorizer::shop)
        .filter { (shop, txs) -> shop != null && shop !in used && (txs.size < OFTEN || categorizer.main(txs[0]) in FIXED) }
        .map { (_, txs) -> txs.maxBy { it.time } }
        .filter { !home || it.amount >= LARGE }
        .sortedWith(if (home) compareByDescending { it.amount } else compareBy<Tx> { categorizer.main(it) !in FIXED }.thenByDescending { it.time })
}

/**
 * Payments that may be a recurring one, but not surely enough to say so without asking the user. One added by hand
 * can be called "Rent" by the user and by the landlord's name in the notification. And the price can have changed a lot.
 */
fun recognisable(settings: Settings, ledger: Ledger, categorizer: Categorizer, today: LocalDate): List<Pair<Recurring, Tx>> {
    val all = due(settings, ledger, categorizer, today)
    val taken = all.flatMap { it.payments }.map { it.id }.toMutableSet()
    // Older ones are no longer worth asking about.
    val from = today.minusDays(CANDIDATE_DAYS).startMillis()
    val recent = ledger.txs.filter { it.time >= from && Ledger.isPurchase(it) && !it.isPlanned && it.id !in taken && it.id !in settings.belongs }
    return all.mapNotNull { d ->
        val r = d.of
        val latest = d.payments.filter { !it.isPlanned }.mapNotNull { d.days[it.id] }.maxOrNull()
        recent.filter { tx ->
            if (tx.id in taken || tx.time <= r.settled) return@filter false
            val shop = categorizer.shop(tx) ?: return@filter false
            val day = r.dayFor(tx) ?: return@filter false
            if (shop in r.notShops || day.toEpochDay() < r.day || latest != null && day <= latest) return@filter false
            val difference = abs(tx.amount - d.amount)
            val isBill = categorizer.main(tx).let { it == null || it in FIXED }
            when {
                // Not before it should have come, as it can still do so at the usual price.
                r.isFrom(shop) -> today > day && tx.amount in d.amount / 2..d.amount * 2
                latest != null -> today > day && isBill && !r.varies && difference * 100 <= d.amount
                // Within a twentieth. One that varies can be half as much again, but is not from just any shop.
                r.varies -> isBill && difference * 2 <= d.amount
                else -> difference * 20 <= d.amount
            }
        }.minByOrNull { abs(it.amount - d.amount) }?.let { taken += it.id; r to it }
    }
}

/** This one, known from now on by the name of [shop], which [tx] was the first payment to. */
fun Recurring.recognised(tx: Tx, shop: String): Recurring {
    // Keeps what was expected, so that the difference counts, unless it is something else entirely.
    val price = if (varies || abs(tx.amount - amount) * 4 <= amount) amount else tx.amount
    return copy(shop = shop, amount = price, day = if (dayFor(tx) != null) day else tx.time.toDate().toEpochDay(), settled = 0, guessed = false)
}
