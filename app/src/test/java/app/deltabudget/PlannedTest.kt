package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** [p] done, as [Repo] does it. */
internal fun Ledger.with(p: Plan, id: () -> Long): Ledger {
    val changed = p.changed.associateBy { it.id }
    return Ledger((txs.filter { it !in p.removed }.map { changed[it.id] ?: it } + p.new.map { it.copy(id = id()) }).sortedByDescending { it.time })
}

/** Budgets are 100 kr for each day of December. */
class PlannedTest {
    private var id = 0L
    private val december = YearMonth.of(2026, 12)
    private val base = Settings(budgets = mapOf("2026-11" to 310_000L), startDay = day("2026-11-01").toEpochDay())
    private val rent = item("Rent", 155_000, "2026-12-10")

    private fun day(date: String) = LocalDate.parse(date)
    private fun at(date: LocalDate) = date.atTime(20, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun tx(shop: String, amount: Long, date: String) =
        Tx(++id, day(date).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), amount, false, shop, "bank", "Bank", "", "$id", Status.COUNTED)
    private fun item(name: String, amount: Long, date: String, every: Period = Period.MONTH, varies: Boolean = false) =
        Recurring(77, Shops.key(name), name, amount, every, day(date).toEpochDay(), varies, since = "2026-12", auto = true, category = "home")

    /** As the app does it, day by day, with [real] coming on their days. */
    private fun run(settings: Settings, from: String, to: String, real: List<Tx> = emptyList(), each: (LocalDate, Settings, Ledger) -> Unit = { _, _, _ -> }): Pair<Settings, Ledger> {
        var s = settings
        var l = Ledger(emptyList())
        generateSequence(day(from)) { it.plusDays(1) }.takeWhile { it <= day(to) }.forEach { today ->
            // Added at midnight, before any notification.
            for (coming in listOf(emptyList(), real.filter { it.time.toDate() == today })) {
                l = Ledger((l.txs + coming).sortedByDescending { it.time })
                val p = plan(s, l, today)
                s = p.settings
                l = l.with(p) { 1000 + ++id }
            }
            each(today, s, l)
        }
        return s to l
    }

    private fun Ledger.purchases() = txs.filter(Ledger::isPurchase).map { it.payee to it.time.toDate().toString() }.reversed()

    @Test fun itCountsWithoutANotification() {
        val deltas = mutableListOf<Long>()
        val (s, l) = run(base.copy(recurring = listOf(rent)), "2026-12-01", "2027-02-28") { today, s, l -> deltas += snapshot(s, l, at(today)).delta }
        assertEquals(listOf("Rent" to "2026-12-10", "Rent" to "2027-01-10", "Rent" to "2027-02-10"), l.purchases())
        assertTrue(l.txs.all { it.category == "home" && it.source == MANUAL })
        // It never stops by itself, and never makes the delta fall
        assertTrue(deltas.zipWithNext().all { (a, b) -> b > a })
        assertEquals(310_000L * 3 - 155_000 * 3, snapshot(s.copy(carryResets = setOf("2026-12")), l, at(day("2027-02-28"))).delta)
    }

    @Test fun aNotificationTakesItsPlace() {
        // The same amount a day later, under another name
        val (s, l) = run(base.copy(recurring = listOf(rent)), "2026-12-01", "2027-01-20", listOf(tx("Ola Utleier", 155_000, "2026-12-11"), tx("Ola Utleier", 156_000, "2027-01-10")))
        assertEquals(listOf("Ola Utleier" to "2026-12-11", "Ola Utleier" to "2027-01-10"), l.purchases())
        val r = s.recurring.single()
        assertEquals(listOf("Rent", Shops.key("Ola Utleier"), true, true), listOf(r.name, r.shop, r.guessed, r.auto))
        // Before the day it is due, so it is never added
        val early = run(base.copy(recurring = listOf(rent)), "2026-12-01", "2026-12-20", listOf(tx("Ola Utleier", 155_000, "2026-12-08"))).second
        assertEquals(listOf("Ola Utleier" to "2026-12-08"), early.purchases())
        assertEquals(1, early.txs.size)
    }

    @Test fun whatIsNotClearIsAsked() {
        val real = tx("Ola Utleier", 158_000, "2026-12-11")
        val (s, l) = run(base.copy(recurring = listOf(rent)), "2026-12-01", "2026-12-12", listOf(real))
        assertEquals(2, l.purchases().size)
        val (r, asked) = recognisable(s, l, Categorizer(s, l), day("2026-12-12")).single()
        val yes = s.linking(r, asked, l)
        val p = plan(yes, l, day("2026-12-12"))
        assertEquals(listOf("Rent" to Status.DUPLICATE), p.changed.filter { it.isPlanned }.map { it.payee to it.status })
        // Only what it cost more is taken from the rest
        val after = l.with(p) { 0 }
        assertEquals(snapshot(s, Ledger(l.txs.filter { it.isPlanned }), at(day("2026-12-12"))).result - 3_000, snapshot(p.settings, after, at(day("2026-12-12"))).result)
        // Shopping for about as much is not the electricity
        val power = item("Electricity", 120_000, "2026-12-10", varies = true)
        val shopped = Ledger(listOf(tx("Kiwi", 125_000, "2026-12-10"), tx("Tibber", 150_000, "2026-12-11")))
        val with = base.copy(recurring = listOf(power))
        assertEquals(listOf("Tibber"), recognisable(with, shopped, Categorizer(with, shopped), day("2026-12-12")).map { it.second.payee })
    }

    @Test fun earlierOrLater() {
        val s = base.copy(recurring = listOf(rent.copy(day = day("2026-12-30").toEpochDay())))
        // Every time on another day, also in the month before or after, and once without a notification
        val real = listOf("2026-12-24", "2027-02-04", "2027-03-24").map { tx("Ola Utleier", 155_000, it) }
        val deltas = mutableListOf<Long>()
        val (after, l) = run(s, "2026-12-01", "2027-03-29", real) { today, now, ledger -> deltas += snapshot(now, ledger, at(today)).delta }
        assertEquals(listOf("Ola Utleier" to "2026-12-24", "Ola Utleier" to "2027-02-04", "Rent" to "2027-02-28", "Ola Utleier" to "2027-03-24"), l.purchases())
        assertTrue(deltas.zipWithNext().all { (a, b) -> b > a })
        // Counted in the month they were for
        assertEquals(listOf(1, 2, 3, 4), (0L..3L).map { m -> snapshot(after, l, at(day("2027-03-29")), december.plusMonths(m)).covered / 155_000 }.runningReduce(Long::plus).map(Long::toInt))
    }

    @Test fun roomToBeEarlyOrLate() {
        for (p in Period.usual) {
            // No payment can be for two of them, and only few days are for none
            val first = day("2026-01-31")
            val r = Recurring(1, "a", "A", 100, p, first.toEpochDay())
            for (n in 0L..40L) assertTrue(p.after(first, n).plusDays(p.late.toLong()) < p.after(first, n + 1).minusDays(p.early.toLong()))
            for (off in -p.early..p.late) {
                val due = p.after(first, 3)
                assertEquals(due, r.dayFor(tx("a", 100, due.plusDays(off.toLong()).toString())))
                // And the next one is the one after it
                assertEquals(p.after(first, 4), r.next(tx("a", 100, due.plusDays(off.toLong()).toString())))
            }
        }
        // A yearly one can be a month off
        assertEquals(listOf(30, 45), Period.YEAR.run { listOf(early, late) })
    }

    @Test fun noticesWhenNotificationsStop() {
        val (s, l) = run(base.copy(recurring = listOf(rent)), "2026-12-01", "2027-03-20", listOf(tx("Ola Utleier", 155_000, "2026-12-10")))
        assertEquals(3, due(s, l, Categorizer(s, l), day("2027-03-20")).single().missed)
        // One that never had any is as expected
        val (t, k) = run(base.copy(recurring = listOf(rent)), "2026-12-01", "2027-03-20")
        assertEquals(0, due(t, k, Categorizer(t, k), day("2027-03-20")).single().missed)
    }

    @Test fun oneThatIsRemovedDoesNotComeBack() {
        val (s, l) = run(base.copy(recurring = listOf(rent)), "2026-12-01", "2026-12-10")
        val removed = Ledger(l.txs.map { it.copy(status = Status.IGNORED) })
        assertEquals(emptyList<Tx>(), plan(s, removed, day("2026-12-11")).new)
        assertEquals(listOf(day("2027-01-10")), plan(s, removed, day("2027-01-10")).new.map { it.plannedDay })
    }

    @Test fun aYearlyOneIsSavedUpFor() {
        // Each month to June gives a seventh, and none of them takes all of it
        val insurance = item("Insurance", 420_000, "2027-06-15", Period.YEAR)
        val days = mutableMapOf<LocalDate, Snapshot>()
        val s = base.copy(recurring = listOf(insurance))
        val (_, l) = run(s, "2026-12-01", "2027-08-31") { today, now, ledger -> days[today] = snapshot(now, ledger, at(today)) }
        val first = days.filterKeys { it.dayOfMonth == 1 }.mapKeys { it.key.monthValue }
        assertEquals(setOf(60_000L), listOf(12, 1, 2, 3, 4, 5, 6).map { first.getValue(it).setAside }.toSet())
        assertEquals(35_000L, first.getValue(7).setAside)
        assertTrue(days.toSortedMap().values.zipWithNext().all { (a, b) -> b.delta > a.delta })
        assertEquals(420_000L, days.getValue(day("2027-06-15")).covered)
        assertEquals(listOf("Insurance" to "2027-06-15"), l.purchases())
        assertEquals(180_000L, bills(s, Ledger(emptyList()), day("2027-02-03"), ZoneId.systemDefault()).saved(insurance))
        // In all it takes what it costs, and what is saved for the next
        val with = snapshot(s, l, at(day("2027-08-31"))).delta
        val without = snapshot(s.copy(setAside = false), l, at(day("2027-08-31"))).delta
        assertEquals(without - 70_000, with)
    }

    @Test fun anyPeriod() {
        fun days(every: Period, to: String) = run(base.copy(recurring = listOf(item("Gym", 1000, "2026-12-01", every))), "2026-12-01", to).second.purchases().map { it.second }
        assertEquals(listOf("2026-12-01", "2026-12-15", "2026-12-29", "2027-01-12"), days(Period(2, Span.WEEK), "2027-01-20"))
        assertEquals(listOf("2026-12-01", "2027-02-01", "2027-04-01"), days(Period(2, Span.MONTH), "2027-05-20"))
        assertEquals(listOf("2026-12-01", "2027-06-01"), days(Period.HALF_YEAR, "2027-07-01"))
        assertEquals(listOf("Every month", "Every 2 weeks", "Every 6 months"), listOf(Period.MONTH, Period(2, Span.WEEK), Period.HALF_YEAR).map { it.title })
        assertEquals(listOf(1200L, 2600L, 200L), listOf(Period.MONTH, Period(2, Span.WEEK), Period.HALF_YEAR).map { it.yearly(100) })
    }
}
