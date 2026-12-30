package app.deltabudget

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs

// What the user can do when the app has got a recurring payment wrong. It always goes before what the app thinks.

/** In [Settings.belongs]: not any of them. */
const val NONE = 0L

private fun Settings.with(r: Recurring) = copy(recurring = recurring.map { if (it.id == r.id) r else it })

/** [tx] is [r], whatever it is called and costs. Later ones to the same shop are recognised by themselves. */
fun Settings.linking(r: Recurring, tx: Tx, ledger: Ledger, guessed: Boolean = false): Settings {
    val categorizer = Categorizer(this, ledger)
    val shop = categorizer.shop(tx)
    val own = paymentsOf(this, ledger, categorizer)[r.id].orEmpty()
    val new = when {
        shop == null || r.isFrom(shop) -> r
        own.all { it.isPlanned } -> r.recognised(tx, shop).let { if (own.isEmpty()) it else it.copy(day = r.day, settled = r.settled, amount = r.amount) }
        // Every payment there would be this one.
        r.varies -> r
        else -> r.copy(shops = r.shops + shop)
    }
    return with(new.copy(guessed = guessed, notShops = new.notShops - setOfNotNull(shop))).copy(belongs = belongs + (tx.id to r.id))
}

/** [tx] is not [r]. If that is how the app knew the shop, it forgets it. */
fun Settings.unlinking(r: Recurring, tx: Tx, ledger: Ledger): Settings {
    val categorizer = Categorizer(this, ledger)
    val shop = categorizer.shop(tx)
    val name = Shops.key(r.name)
    val others = paymentsOf(this, ledger, categorizer)[r.id].orEmpty().any { it.id != tx.id && !it.isPlanned && categorizer.shop(it) == shop }
    val new = when {
        shop == null || others || shop == name || !r.isFrom(shop) -> r
        shop == r.shop -> r.copy(shop = r.shops.firstOrNull { it != shop } ?: name, shops = r.shops - shop, notShops = r.notShops + shop)
        else -> r.copy(shops = r.shops - shop, notShops = r.notShops + shop)
    }
    return with(new.copy(guessed = false)).copy(belongs = belongs + (tx.id to NONE))
}

/** The app asked whether [tx] was [r], and it was not. */
fun Settings.declining(r: Recurring, tx: Tx, shop: String): Settings =
    if (r.isFrom(shop)) copy(belongs = belongs + (tx.id to NONE)) else with(r.copy(notShops = r.notShops + shop))

/**
 * What the user has made of it in the form. [day] is null if the next one has not been chosen, and [price] if it has
 * not been changed. [last] is its latest payment.
 */
fun Recurring.changedTo(name: String, price: Long?, every: Period, day: Long?, varies: Boolean, auto: Boolean, last: Tx?): Recurring = copy(
    name = name.trim(), varies = varies, auto = auto,
    // Until a payment has come, the name is all there is to recognise it by.
    shop = if (last == null || last.isPlanned && shop == Shops.key(this.name)) Shops.key(name) else shop,
).moved(every, day, last).let { if (price != null) it.costing(price, last) else it }

/** The user has changed [r], or added it. What it has been paid with so far stays, however different it is from now on. */
fun Settings.editing(r: Recurring, ledger: Ledger, today: LocalDate): Settings {
    val own = paymentsOf(this, ledger, Categorizer(this, ledger))[r.id].orEmpty().filter { !it.isPlanned }
    return withRecurring(r, today).copy(belongs = belongs + own.associate { it.id to r.id })
}

/** [day] is not paid, such as a month without a fee. What was set aside for it is given back. */
fun Settings.skipping(r: Recurring, day: LocalDate) = with(r.copy(skipped = r.skipped + day.toEpochDay()))

fun Settings.unskipping(r: Recurring, day: LocalDate) = with(r.copy(skipped = r.skipped - day.toEpochDay()))

/** What [due] could have been paid with, the most likely first: about the right price, around the time. */
fun choices(due: Due, ledger: Ledger): List<Tx> {
    val own = due.payments.map { it.id }.toSet()
    fun difference(tx: Tx) = abs(tx.amount - due.amount)
    fun isLikely(tx: Tx) = difference(tx) * 2 <= due.amount && abs(tx.time.toDate().toEpochDay() - due.next.toEpochDay()) <= NEAR_DAYS
    return ledger.txs.filter { Ledger.isPurchase(it) && !it.isPlanned && it.id !in own }
        .sortedWith(compareBy<Tx> { !isLikely(it) }.thenBy { if (isLikely(it)) difference(it) else 0 }.thenByDescending { it.time })
}

/** The first month whose budget is still to cover [due]. */
private fun Settings.nextMonth(due: Due, today: LocalDate): YearMonth {
    val month = monthOf(today)
    val isPaid = due.payments.any { monthOf(due.days[it.id] ?: it.time.toDate()) >= month }
    // The month of the start does not have room for those from before it.
    val isBefore = startDay > firstDay(month).toEpochDay() && monthOf(due.next) != month
    return if (isPaid || isBefore) month.plusMonths(1) else month
}

/** The first month that counts, which may do so from a day within it. */
val Settings.firstMonth: YearMonth get() = monthOf(LocalDate.ofEpochDay(startDay))

/**
 * The budgets, to change from [month] on. A month from before the first one follows it, so what those have had is
 * written down. Otherwise they would change as well.
 */
internal fun Settings.keptBefore(month: YearMonth): Map<String, Long> {
    val last = month.minusMonths(1)
    return if (budgets.isEmpty() || month <= firstMonth || budgets.keys.any { it < "$month" }) budgets else budgets + ("$last" to budgetFor(last))
}

/** Corrects the budget of [month], and of all after it if [later]. No others change. */
fun Settings.correcting(month: YearMonth, amount: Long, later: Boolean): Settings {
    val kept = keptBefore(month)
    val next = month.plusMonths(1)
    return copy(budgets = (if (later) kept.filterKeys { it < "$month" } else kept + ("$next" to budgetFor(next))) + ("$month" to amount))
}

/** The months after [month] that would get another budget if it was to apply to them as well, with what they have. */
fun Settings.replacedAfter(month: YearMonth, amount: Long): List<Pair<YearMonth, Long>> =
    budgets.filter { (m, budget) -> m > "$month" && budget != amount }.map { (m, budget) -> YearMonth.parse(m) to budget }.sortedBy { it.first }

/** Lets [month] start from zero, or with what the ones before it left. */
fun Settings.carryingInto(month: YearMonth, carry: Boolean) = copy(carryResets = if (carry) carryResets - "$month" else carryResets + "$month")

/** The months from the first to that of [today] without a payment, whose whole budget counts as left. */
fun Settings.emptyMonths(ledger: Ledger, today: LocalDate): List<YearMonth> {
    val used = ledger.counted.map { monthOf(it.time.toDate()) }.toSet()
    return generateSequence(firstMonth) { it.plusMonths(1) }.takeWhile { it < monthOf(today) }.filter { it !in used }.toList()
}

/**
 * Before 1.6.4 bills were taken from only the part of the first month's budget that counts, so the setup made that
 * budget larger than it had to be. That is taken back, unless it was never done or the user has set another since: what
 * leaves about as much for the rest as the month after is what was meant.
 */
fun Settings.withBillsFirst(ledger: Ledger, today: LocalDate): Settings {
    // Not while the clock is wrong.
    if (billsFirst || today.toEpochDay() < startDay) return this
    val done = copy(billsFirst = true)
    val month = firstMonth
    val next = month.plusMonths(1)
    val counted = firstDay(next).toEpochDay() - startDay
    if (recurring.isEmpty() || counted >= daysIn(month)) return done
    val on = copy(setAside = true)
    val needed = Bills(on, ledger, today, ZoneId.systemDefault()).needed(month)
    val usual = budgetFor(next) - due(on, ledger, Categorizer(on, ledger), today).filter { it.counts && !it.isLost }.sumOf { it.perYear } / 12
    val budget = budgetFor(month)
    val rest = budget - scaled(needed, daysIn(month).toLong(), counted)
    return if (rest > 0 && abs(rest - usual) < abs(budget - needed - usual)) done.correcting(month, rest + needed, false) else done
}

/** Changes the budget by [amount] from [month] on. */
internal fun Settings.changing(month: YearMonth, amount: Long): Settings {
    val from = keptBefore(month) + ("$month" to budgetFor(month))
    return copy(budgets = from.mapValues { (m, budget) -> if (m >= "$month") maxOf(0, budget + amount) else budget })
}

/**
 * The budget of a usual month. That of [month] can be another, if the setup was done after some of the bills in it were
 * paid, and the usual one is then from the next.
 */
fun Settings.usualBudget(month: YearMonth): Long = budgets.filterKeys { it > "$month" }.maxByOrNull { it.key }?.value ?: budgetFor(month)

/** Makes [amount] the usual budget. If that of [month] is another, it changes by as much. */
fun Settings.withUsualBudget(month: YearMonth, amount: Long): Settings {
    val by = amount - usualBudget(month)
    val from = keptBefore(month) + ("$month" to budgetFor(month))
    return copy(budgets = from.mapValues { (m, budget) -> if (m < "$month") budget else (budget + by).takeIf { it > 0 } ?: amount })
}

/** Stops following [due]. With [lower] the budget no longer has room for it. */
fun Settings.removing(due: Due, today: LocalDate, lower: Boolean): Settings {
    val s = copy(recurring = recurring.filter { it.id != due.of.id }, notRecurring = if (due.isLost) notRecurring else notRecurring + due.of.shop)
    return if (lower && due.of.raised > 0) s.changing(nextMonth(due, today), -due.of.raised) else s
}

/** How much more [due] takes of a month than the budget was raised by for it. Zero if it was not, or varies anyway. */
val Due.outgrown: Long get() = if (of.raised == 0L || of.varies || !counts || isLost) 0 else perYear / 12 - of.raised

/** Changes the budget by what [due] has gone up or down, so that there is as much for the rest as before. */
fun Settings.adjusting(due: Due, today: LocalDate): Settings =
    changing(nextMonth(due, today), due.outgrown).with(due.of.copy(raised = due.of.raised + due.outgrown))

/** What can be stored or restored but not worked with is left out or put right, so that the app always opens. */
fun Settings.repaired(): Settings = copy(
    // What the shops are known by can have changed with the app.
    shopRules = shopRules.map { it.copy(shop = Shops.key(it.shop)) }.asReversed().distinctBy { it.shop }.asReversed(),
    notRecurring = notRecurring.mapTo(mutableSetOf(), Shops::key),
    budgets = budgets.filter { (month, budget) -> isMonth(month) && budget in 0..MAX_AMOUNT },
    carryResets = carryResets.filterTo(mutableSetOf(), ::isMonth),
    startDay = startDay.coerceIn(0, LAST_DAY),
    monthStart = monthStart.coerceIn(1, 28),
    recurring = recurring.filter { it.amount in 1..MAX_AMOUNT && it.id != NONE }.distinctBy { it.id }.map { r ->
        r.copy(
            shop = Shops.key(r.shop), shops = r.shops.mapTo(mutableSetOf(), Shops::key), notShops = r.notShops.mapTo(mutableSetOf(), Shops::key),
            every = r.every.copy(times = r.every.times.coerceIn(1, MAX_TIMES)),
            day = r.day.coerceIn(0, LAST_DAY),
            since = r.since.takeIf(::isMonth).orEmpty(),
            price = r.price?.takeIf { it in 1..MAX_AMOUNT },
            raised = r.raised.coerceIn(0, MAX_AMOUNT),
        )
    },
)

private fun isMonth(text: String) = runCatching { YearMonth.parse(text) }.isSuccess

const val MAX_TIMES = 52
private const val LAST_DAY = 60_000L
private const val NEAR_DAYS = 45
