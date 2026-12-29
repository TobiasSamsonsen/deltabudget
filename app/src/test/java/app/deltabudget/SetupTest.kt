package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Budgets are 100 kr for each day of December. */
class SetupTest {
    private var id = 0L
    private val today = LocalDate.of(2026, 12, 12)
    private val december = YearMonth.of(2026, 12)
    private val base = Settings(budgets = mapOf("2026-11" to 310_000L), startDay = LocalDate.of(2026, 11, 1).toEpochDay())
    private val none = Ledger(emptyList())

    private fun at(date: LocalDate) = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun tx(shop: String, amount: Long, date: String, status: Status = Status.COUNTED) =
        Tx(++id, at(LocalDate.parse(date)), amount, false, shop, "bank", "Bank", "", "$id", status)
    private fun item(name: String, amount: Long, date: String, every: Period = Period.MONTH, varies: Boolean = false) =
        Recurring(++id + 1000, Shops.key(name), name, amount, every, LocalDate.parse(date).toEpochDay(), varies)
    private fun Applied.on(date: LocalDate): Snapshot = snapshot(settings, ledger, at(date))

    @Test fun roomIsMadeForThem() {
        val s = Setup(listOf(item("Rent", 900_000, "2026-12-20"), item("Phone", 40_000, "2026-12-15")), makeRoom = true).applied(base, none, today)
        assertEquals(listOf(310_000L, 1_250_000L, 1_250_000L), listOf(11, 12, 13).map { s.settings.budgetFor(YearMonth.of(2026, 11).plusMonths(it - 11L)) })
        // The rest is as it was, now and later
        assertEquals(snapshot(base, none, at(today)).run { listOf(delta, perDay) }, s.on(today).run { listOf(delta, perDay) })
        assertEquals(940_000L, s.on(today).setAside)
        assertTrue(s.settings.recurringAsked)
    }

    @Test fun theyArePartOfIt() {
        val s = Setup(listOf(item("Phone", 31_000, "2026-12-15")), makeRoom = false).applied(base, none, today)
        assertEquals(base.budgets, s.settings.budgets)
        assertEquals(9_000L, s.on(today).perDay)
    }

    @Test fun onlyWhatFallsInThisMonth() {
        // The rent for December is paid already, but was not recorded
        val rent = Setup(listOf(item("Rent", 900_000, "2027-01-01")), makeRoom = true)
        val s = rent.applied(base, none, today)
        assertEquals(listOf(310_000L, 1_210_000L), listOf(december, december.plusMonths(1)).map(s.settings::budgetFor))
        assertEquals(10_000L, s.on(today).perDay)
        assertEquals(10_000L, s.on(LocalDate.of(2027, 1, 5)).perDay)
        // Installed today
        val new = Settings(startDay = today.toEpochDay())
        val first = rent.copy(budget = 1_210_000).applied(new, none, today)
        assertEquals(listOf(10_000L, 10_000L), listOf(today, LocalDate.of(2027, 1, 5)).map { first.on(it).perDay })
        val soon = Setup(listOf(item("Rent", 900_000, "2026-12-20")), makeRoom = true, budget = 1_210_000).applied(new, none, today)
        assertEquals(10_000L.toDouble(), soon.on(today).perDay.toDouble(), 1.0)
        assertEquals(10_000L, soon.on(LocalDate.of(2027, 1, 1)).perDay)
        // A yearly one is spread over the budgets of the year, but over fewer months the first time
        val yearly = Setup(listOf(item("Insurance", 120_000, "2027-06-01", Period.YEAR)), makeRoom = true).applied(base, none, today)
        assertEquals(listOf(310_000L + 120_000 / 7, 320_000L), listOf(december, december.plusMonths(1)).map(yearly.settings::budgetFor))
    }

    @Test fun rentThatWasExcluded() {
        val old = tx("Utleier", 900_000, "2026-11-01", Status.EXCLUDED)
        val paid = tx("Utleier", 900_000, "2026-12-01", Status.EXCLUDED)
        val ledger = Ledger(listOf(old, paid))
        val before = base.copy(rules = listOf(Rule("utleier"), Rule("netflix")))
        val r = Recurring(paid.id, "utleier", "Utleier", 900_000, Period.MONTH, LocalDate.of(2026, 12, 1).toEpochDay())
        val s = Setup(listOf(r), makeRoom = true).applied(before, ledger, today)
        assertEquals(listOf(Rule("utleier")) to listOf(paid), s.removedRules to s.counted)
        assertEquals(listOf(Rule("netflix")), s.settings.rules)
        assertEquals(snapshot(before, ledger, at(today)).run { listOf(delta, perDay) }, s.on(today).run { listOf(delta, perDay) })
    }

    @Test fun rentThatWasExcludedAndHasNotComeYet() {
        val old = tx("Utleier", 900_000, "2026-11-15", Status.EXCLUDED)
        val before = base.copy(rules = listOf(Rule("utleier")))
        val r = Recurring(old.id, "utleier", "Utleier", 900_000, Period.MONTH, LocalDate.of(2026, 11, 15).toEpochDay())
        val setup = Setup(listOf(r), makeRoom = true).applied(before, Ledger(listOf(old)), today)
        val with = before.copy(recurring = listOf(r))
        val d = due(with, setup.ledger, Categorizer(with, setup.ledger), today).single()
        for (s in listOf(setup.settings, with.including(d, december))) {
            assertEquals(900_000L, snapshot(s, setup.ledger, at(today)).setAside)
            // It comes, counts, and moves nothing
            val paid = Ledger(listOf(old, tx("Utleier", 900_000, "2026-12-15")))
            val day = LocalDate.of(2026, 12, 15)
            assertEquals(snapshot(s, setup.ledger, at(day)).delta, snapshot(s, paid, at(day)).delta)
            // If that one is excluded by hand, it is outside again
            val out = Ledger(paid.txs.map { it.copy(status = Status.EXCLUDED) })
            assertEquals(0L, snapshot(s, out, at(day)).setAside)
        }
    }

    @Test fun addingMoreLater() {
        val first = Setup(listOf(item("Rent", 900_000, "2026-12-20")), makeRoom = true).applied(base, none, today)
        val more = Setup(listOf(item("Phone", 40_000, "2026-12-15")), setOf("kiwi"), makeRoom = true).applied(first.settings, first.ledger, today)
        assertEquals(1_250_000L, more.settings.budgetFor(december))
        assertEquals(1_250_000L, more.settings.budgetFor(december.plusMonths(5)))
        assertEquals(10_000L, more.on(today).perDay)
        assertEquals(setOf("kiwi"), more.settings.notRecurring)
    }

    @Test fun aNewBudget() {
        val january = december.plusMonths(1)
        fun budgets(s: Settings) = listOf(december.minusMonths(1), december, january, january.plusMonths(5)).map(s::budgetFor)
        // The rent for December is paid already, so January has a budget of its own
        val first = Setup(listOf(item("Rent", 900_000, "2027-01-01")), makeRoom = true).applied(base, none, today)
        assertEquals(listOf(310_000L, 310_000L, 1_210_000L, 1_210_000L), budgets(first.settings))
        // It covers rent from before as well, which leaves 200 kr a day whatever the budget was. Earlier months are left alone
        for (from in listOf(first.settings, first.settings.withUsualBudget(december, 2_000_000))) {
            val s = Setup(listOf(item("Phone", 40_000, "2026-12-15")), makeRoom = false, budget = 1_560_000).applied(from, first.ledger, today)
            assertEquals(listOf(310_000L, 660_000L, 1_560_000L, 1_560_000L), budgets(s.settings))
            assertEquals(20_000L, s.on(today).perDay)
            assertEquals(20_000L, snapshot(s.settings, Ledger(listOf(tx("Phone", 40_000, "2026-12-15"))), at(LocalDate.of(2027, 1, 5))).perDay)
            assertEquals(listOf(900_000L, 40_000L), s.settings.recurring.map { it.raised })
            assertEquals(940_000L, s.covered)
            // One that does not cover them is not made larger
            val low = Setup(listOf(item("Phone", 40_000, "2026-12-15")), makeRoom = false, budget = 500_000).applied(from, first.ledger, today)
            assertEquals(listOf(310_000L, 500_000L, 500_000L, 500_000L), budgets(low.settings))
        }
    }

    @Test fun changingTheUsualBudget() {
        val january = december.plusMonths(1)
        fun budgets(s: Settings) = listOf(december.minusMonths(1), december, january, january.plusMonths(5)).map(s::budgetFor)
        assertEquals(listOf(310_000L, 500_000L, 500_000L, 500_000L), budgets(base.withUsualBudget(december, 500_000)))
        assertEquals(500_000L, Settings().withUsualBudget(december, 500_000).budgetFor(january))
        val s = Setup(listOf(item("Rent", 900_000, "2027-01-01")), makeRoom = true).applied(base, none, today).settings
        assertEquals(1_210_000L, s.usualBudget(december))
        // It lasts, and there is as much more for the rest in both
        assertEquals(listOf(310_000L, 400_000L, 1_300_000L, 1_300_000L), budgets(s.withUsualBudget(december, 1_300_000)))
        assertEquals(s, s.withUsualBudget(december, 1_210_000))
        assertTrue(s.withUsualBudget(december, 100_000).budgetFor(december) > 0)
        // Including one that was outside the budget lasts as well
        val out = s.copy(recurring = s.recurring + item("Barnehage", 300_000, "2026-12-20"), rules = listOf(Rule("barnehage")))
        val d = due(out, none, Categorizer(out, none), today).single { it.of.name == "Barnehage" }
        assertEquals(listOf(310_000L, 610_000L, 1_510_000L, 1_510_000L), budgets(out.including(d, december)))
    }

    @Test fun correctingAnEarlierMonth() {
        val r = kotlin.random.Random(5)
        val months = (0L..12).map { YearMonth.of(2026, 1).plusMonths(it) }
        repeat(500) {
            val s = Settings(
                budgets = months.shuffled(r).take(r.nextInt(1, 5)).associate { "$it" to r.nextLong(1, 1_000_000) },
                startDay = LocalDate.of(2026, 1, 5).toEpochDay(), monthStart = r.nextInt(1, 29).let { if (it > 5) 1 else it },
            )
            val month = months.random(r)
            val amount = r.nextLong(1, 1_000_000)
            val old = months.associateWith(s::budgetFor)
            assertEquals(old + (month to amount), s.correcting(month, amount, false).let { months.associateWith(it::budgetFor) })
            assertEquals(old.mapValues { (m, b) -> if (m >= month) amount else b }, s.correcting(month, amount, true).let { months.associateWith(it::budgetFor) })
            // Neither does any other change reach back
            for (new in listOf(s.withUsualBudget(month, amount), s.changing(month, amount), Setup(listOf(item("Rent", 1_000, "2026-12-20")), makeRoom = true).applied(s, none, today).settings)) {
                val from = if (new.recurring.isEmpty()) month else december
                assertEquals(old.filterKeys { it < from }, months.filter { it < from }.associateWith(new::budgetFor))
            }
        }
        assertEquals(listOf(december to 5L), base.copy(budgets = mapOf("2026-10" to 1L, "2026-12" to 5L, "2027-01" to 7L)).replacedAfter(december.minusMonths(1), 7L))
    }

    /** Rent and more, in a month from the 15th that is only counted from the 28th. */
    private val late = Settings(
        budgets = mapOf("2026-12" to 1_161_600L), startDay = LocalDate.of(2026, 12, 28).toEpochDay(), monthStart = 15,
        recurring = listOf(item("Rent", 638_500, "2027-01-01"), item("Music", 7_500, "2027-01-09"), item("Cloud", 25_900, "2027-04-24", Period.YEAR), item("Tools", 274_800, "2027-11-25", Period.YEAR)),
    )

    @Test fun billsInAMonthThatPartlyCounts() {
        val day = LocalDate.of(2026, 12, 29)
        val paid = Ledger(listOf(tx("Vipps", 16_640, "2026-12-29")))
        val s = snapshot(late, paid, at(day))
        // As much a day as in the months after, and not nothing
        assertEquals(15_700.0, s.perDay.toDouble(), 100.0)
        assertEquals(2 * s.perDay - 16_640.0, s.delta.toDouble(), 2.0)
        assertEquals(s.delta, deltas(late, paid, at(day), december).last().delta)
        // When all is paid, the rest is for the days that count
        val end = at(LocalDate.of(2027, 1, 14))
        val all = Ledger(listOf(tx("Rent", 638_500, "2027-01-01"), tx("Music", 7_500, "2027-01-09")))
        assertEquals(18.0 * s.perDay, snapshot(late, all, end).result.toDouble(), 40.0)
    }

    @Test fun aFirstMonthThatWasRaised() {
        val day = LocalDate.of(2026, 12, 29)
        fun on(s: Settings) = snapshot(s, none, at(day))
        // One that was not is left alone
        assertEquals(late.copy(billsFirst = true), late.withBillsFirst(none, day))
        // One that was, by the setup before 1.6.4 or by hand, gets what it was meant to
        val raised = late.copy(budgets = mapOf("2026-12" to 1_651_400L, "2027-01" to 1_161_600L))
        val new = raised.withBillsFirst(none, day)
        assertEquals(on(late).perDay.toDouble(), on(new).perDay.toDouble(), 150.0)
        assertEquals(1_161_600L, new.budgetFor(december.plusMonths(1)))
        assertEquals(new, new.withBillsFirst(none, day))
        // Rent that is not paid again in the first month, and one from its first day
        val r = kotlin.random.Random(3)
        repeat(300) {
            val start = LocalDate.of(2026, 12, r.nextInt(1, 32))
            val now = LocalDate.of(2026, 12, 31)
            val items = List(r.nextInt(1, 4)) { item("Bill$it", r.nextLong(10_000, 900_000), "${LocalDate.of(2026, 12, 31).plusDays(r.nextLong(0, 31))}") }
            val rest = r.nextLong(200_000, 2_000_000)
            val done = Setup(items, makeRoom = true).applied(Settings(budgets = mapOf("2026-12" to rest), startDay = start.toEpochDay()), none, now).settings
            assertEquals(rest / 31, on(done).perDay)
            assertEquals(done.copy(billsFirst = true), done.copy(billsFirst = true).withBillsFirst(none, now))
            val needed = done.budgetFor(december) - rest
            val counted = 32L - start.dayOfMonth
            val old = done.copy(budgets = done.budgets + ("2026-12" to rest + (needed * 31 + counted - 1) / counted))
            assertEquals(rest.toDouble(), old.withBillsFirst(none, now).budgetFor(december).toDouble() - needed, 1.0)
        }
    }

    @Test fun whatCannotBeAMonth() {
        val bad = base.copy(budgets = base.budgets + mapOf("x" to 5L, "2026-12" to -5L), carryResets = setOf("", "2026-12"), monthStart = 40, startDay = -3)
        assertEquals(base.copy(carryResets = setOf("2026-12"), monthStart = 28, startDay = 0), bad.repaired())
        assertEquals(base, base.repaired())
    }

    @Test fun whatACorrectionDoesToNow() {
        val s = base.copy(budgets = mapOf("2026-11" to 300_000L, "2026-12" to 310_000L))
        val before = snapshot(s, none, at(today)).delta
        assertEquals(before + 30_000, snapshot(s.correcting(december.minusMonths(1), 330_000, false), none, at(today)).delta)
        val zero = s.carryingInto(december, false)
        assertEquals(before - 300_000, snapshot(zero, none, at(today)).delta)
        assertEquals(s, zero.carryingInto(december, true))
        // From the first of October instead, with nothing in it
        val early = s.copy(startDay = LocalDate.of(2026, 10, 1).toEpochDay())
        assertEquals(before + 300_000, snapshot(early, none, at(today)).delta)
        assertEquals(listOf(december.minusMonths(2)), early.emptyMonths(Ledger(listOf(tx("Kiwi", 1, "2026-11-04"))), today))
    }

    @Test fun whatToChooseFrom() {
        val txs = (1..9).map { tx("Kiwi", 200_000, "2026-12-0$it") } + tx("Utleier", 900_000, "2026-12-01") + tx("Spotify", 12_900, "2026-11-20") +
            tx("Elkjøp", 700_000, "2026-11-25") + tx("Gammel", 900_000, "2026-06-01")
        val ledger = Ledger(txs)
        fun names(home: Boolean, taken: Set<String> = emptySet()) = candidates(base, ledger, Categorizer(base, ledger), today, taken, home).map { it.payee }
        assertEquals(listOf("Utleier", "Elkjøp"), names(true))
        assertEquals("Spotify", names(false).first())
        assertEquals(listOf("Elkjøp"), names(true, setOf("utleier")))
    }

    @Test fun asksWhetherAPaymentIsTheOne() {
        val rent = item("Rent", 900_000, "2026-12-10")
        fun ask(r: Recurring, vararg txs: Tx) = Ledger(txs.toList()).let { l ->
            val s = base.copy(recurring = listOf(r))
            recognisable(s, l, Categorizer(s, l), today).map { it.second.payee }
        }
        val paid = tx("Ola Utleier", 905_000, "2026-12-11")
        assertEquals(listOf("Ola Utleier"), ask(rent, paid, tx("Elkjøp", 880_000, "2026-12-11")))
        assertEquals(emptyList<String>(), ask(rent, tx("Elkjøp", 700_000, "2026-12-11"), tx("Ola Utleier", 900_000, "2026-11-01")))
        assertEquals(emptyList<String>(), ask(rent.copy(notShops = setOf(Shops.key("Ola Utleier"))), paid))
        // Once it is, it is known by that name, and still called Rent
        val known = rent.recognised(paid, Shops.key("Ola Utleier"))
        assertEquals(emptyList<String>(), ask(known, paid))
        val s = base.copy(recurring = listOf(known))
        val d = Ledger(listOf(paid)).let { due(s, it, Categorizer(s, it), today) }.single()
        assertEquals(listOf<Any?>("Rent", paid, LocalDate.of(2027, 1, 10), 905_000L), listOf(d.of.name, d.last, d.next, d.amount))
    }
}
