package app.deltabudget

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Payments the app adds by itself on the day they are due, for bills there is no notification about. If one comes
 * after all, it is used instead, and the planned one becomes a duplicate of it.
 */
const val PLANNED = "planned:"

val Tx.isPlanned get() = key.startsWith(PLANNED)

private fun plannedKey(r: Recurring, day: LocalDate) = "$PLANNED${r.id}:${day.toEpochDay()}"

/** Which [Recurring] a planned payment is for. */
internal val Tx.plannedFor: Long? get() = if (isPlanned) key.split(':')[1].toLongOrNull() else null

/** The day it was planned for, also if the user has moved it. */
internal val Tx.plannedDay: LocalDate? get() = if (isPlanned) key.split(':').getOrNull(2)?.toLongOrNull()?.let(LocalDate::ofEpochDay) else null

/** The payment for [day], which the app or the user knows of without a notification. */
internal fun Settings.planned(due: Due, day: LocalDate, time: Long, by: String): Tx {
    val tx = Tx(
        0, time, due.amount, false, due.of.name, MANUAL, by, "", plannedKey(due.of, day), Status.COUNTED,
        category = due.of.category?.takeIf { id -> categories.any { it.id == id } },
    )
    return tx.copy(status = plannedStatus(tx))
}

private fun Settings.plannedStatus(tx: Tx) =
    if (rules.any { it.matches(tx) } || Categorizer(this, Ledger(emptyList())).counts(tx) == false) Status.EXCLUDED else Status.COUNTED

/** What to change to be up to date. [changed] are as they are to be. */
class Plan(val settings: Settings, val changed: List<Tx>, val removed: List<Tx>, val new: List<Tx>) {
    val isEmpty get() = changed.isEmpty() && removed.isEmpty() && new.isEmpty()
}

/**
 * Works out from scratch what the planned payments should be, so that whatever the user changes, removes or
 * regrets, they follow. Doing it a few times leaves nothing to change.
 */
fun plan(settings: Settings, ledger: Ledger, today: LocalDate): Plan {
    // Before the start the clock of the phone is wrong, as it can be when it has just been turned on.
    if (settings.recurring.isEmpty() || today.toEpochDay() < settings.startDay) return Plan(settings, emptyList(), emptyList(), emptyList())
    val rows = ledger.txs.associateBy { it.id }.toMutableMap()
    val changed = mutableMapOf<Long, Tx>()
    fun now() = Ledger(ledger.txs.mapNotNull { rows[it.id] })
    fun change(tx: Tx) {
        rows[tx.id] = tx
        changed[tx.id] = tx
    }

    // Those from when the clock was ahead have not happened.
    val tomorrow = today.plusDays(1).startMillis()
    val removed = ledger.txs.filter { it.isPlanned && it.time >= tomorrow }
    removed.forEach { rows -= it.id }

    // What took its place is gone, or was something else.
    val ids = settings.recurring.map { it.id }.toSet()
    rows.values.filter { it.isPlanned && it.status == Status.DUPLICATE && it.plannedFor in ids }.forEach { p ->
        val real = rows[p.duplicateOf]
        if (real == null || !Ledger.isPurchase(real) || settings.belongs[real.id] != p.plannedFor) {
            change(p.copy(status = settings.plannedStatus(p), duplicateOf = null))
        }
    }

    var s = settings
    val asked = now()
    val sure = recognisable(s, asked, Categorizer(s, asked), today).filter { (r, tx) -> r.isSurely(tx) }
    val known = if (sure.isEmpty()) emptySet() else asked.withPayments(s, today)
    for ((r, tx) in sure) {
        if (r.id !in known) s = s.linking(r, tx, asked, guessed = true)
    }

    val before = now()
    val answered = before.txs.mapNotNull { if (it.isPlanned) it.duplicateOf else null }.toMutableSet()
    val categorizer = Categorizer(s, before)
    for (d in due(s, before, categorizer, today)) {
        val waiting = d.payments.filter { it.isPlanned }.toMutableList()
        for (real in d.payments.filter { !it.isPlanned && it.id !in answered }.sortedBy { it.time }) {
            val paid = real.time.toDate()
            fun days(p: Tx) = ChronoUnit.DAYS.between(p.plannedDay, paid)
            // From before the user chose the next day, so it is not for that one.
            fun isLater(p: Tx) = real.time <= d.of.settled && p.plannedDay!!.toEpochDay() >= d.of.day
            // By the days as they were then, since the user can have moved it later.
            val p = waiting.find { it.plannedDay == d.days[real.id] }
                ?: waiting.filter { !isLater(it) && days(it) in -d.of.every.early..d.of.every.late }.minByOrNull { abs(days(it)) } ?: continue
            waiting -= p
            answered += real.id
            change(p.copy(status = Status.DUPLICATE, duplicateOf = real.id))
            // It keeps what the user has said about the planned one.
            val known = categorizer.main(real) != null
            val same = real.copy(category = real.category ?: p.category.takeIf { !known }, shares = if (real.shares == 1) p.shares else real.shares, months = if (real.months == 1) p.months else real.months)
            if (same != real) change(same)
            rows.values.filter { p.id in it.purchases }.forEach { tx -> change(tx.payingBack(tx.purchases.map { if (it == p.id) real.id else it })) }
            s = s.copy(belongs = s.belongs + (real.id to d.of.id))
        }
    }

    val after = now()
    val keys = after.txs.filter { it.isPlanned }.map { it.key }.toSet()
    val new = due(s, after, Categorizer(s, after), today).filter { it.of.auto }.flatMap { d ->
        d.days(today.plusDays(1)).filter { plannedKey(d.of, it) !in keys }.map { s.planned(d, it, it.startMillis(), "Added by the app") }
    }
    return Plan(s, changed.values.toList(), removed, new)
}

/** Those that have had a notification. */
private fun Ledger.withPayments(settings: Settings, today: LocalDate) =
    due(settings, this, Categorizer(settings, this), today).filter { d -> d.payments.any { !it.isPlanned } }.map { it.of.id }.toSet()

/** A payment can come some days before or after the day it is due, such as when that is in a weekend. */
private const val SURE_DAYS = 7

/** Precisely the amount on about the day, or a name with the same words. Otherwise the user is asked. */
private fun Recurring.isSurely(tx: Tx): Boolean {
    val day = dayFor(tx) ?: return false
    val name = Shops.key(tx.payee)
    return tx.amount == amount && abs(tx.time.toDate().toEpochDay() - day.toEpochDay()) <= SURE_DAYS ||
        shop.length > 3 && name.length > 3 && (shop in name || name in shop)
}
