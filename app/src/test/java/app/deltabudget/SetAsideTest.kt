package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Budgets are 100 kr for each day of the month. */
class SetAsideTest {
    private var id = 0L
    private val december = YearMonth.of(2026, 12)
    private val january = YearMonth.of(2027, 1)
    private val base = Settings(budgets = mapOf("2026-11" to 300_000L, "2026-12" to 310_000L), startDay = day("2026-11-01").toEpochDay())

    private fun day(date: String) = LocalDate.parse(date)
    private fun at(date: String, hour: Int = 20) = day(date).atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun tx(shop: String, amount: Long, date: String, status: Status = Status.COUNTED) =
        Tx(++id, at(date, 12), amount, false, shop, "bank", "Bank", "", "$id", status)

    private fun rent(amount: Long = 155_000, date: String = "2026-11-10", since: String = "2026-12", every: Period = Period.MONTH, varies: Boolean = false) =
        Recurring(1, Shops.key("Utleier"), "Utleier", amount, every, day(date).toEpochDay(), varies, since = since)

    private fun with(vararg r: Recurring) = base.copy(recurring = r.toList())
    private fun result(s: Settings, l: Ledger, date: String, month: YearMonth = s.monthOf(day(date))) = snapshot(s, l, at(date), month).result

    @Test fun theDeltaDoesNotFallWhenItComes() {
        val s = with(rent())
        val before = Ledger(listOf(tx("Utleier", 155_000, "2026-11-10")))
        val after = Ledger(before.txs + tx("Utleier", 155_000, "2026-12-10"))
        // Half of the budget is set aside, so each day gives half
        assertEquals(listOf(5_000L, 45_000L), listOf("2026-12-01", "2026-12-09").map { result(s, before, it) })
        assertEquals(50_000L, result(s, before, "2026-12-10"))
        assertEquals(50_000L, result(s, after, "2026-12-10"))
        val now = snapshot(s, after, at("2026-12-10"), december)
        assertEquals(listOf(5_000L, 155_000L, 155_000L, 155_000L, 0L), now.run { listOf(perDay, setAside, covered, spent, spentToday) })
        // It ends where it would have without
        for (d in listOf("2026-12-31", "2027-01-05")) assertEquals(155_000L, result(s, after, d, december))
        assertEquals(155_000L, result(s.copy(setAside = false), after, "2026-12-31"))
        assertEquals(100_000L - 155_000, result(s.copy(setAside = false), after, "2026-12-10"))
    }

    @Test fun theGraphNeverFallsForIt() {
        val s = with(rent())
        val l = Ledger(listOf(tx("Utleier", 155_000, "2026-11-10"), tx("Utleier", 155_000, "2026-12-10"), tx("Kiwi", 12_000, "2026-12-15")))
        for (mode in Mode.entries) {
            val days = deltas(s.copy(mode = mode), l, at("2026-12-20"), december)
            assertEquals(snapshot(s.copy(mode = mode), l, at("2026-12-20"), december).result, days.last().delta)
            assertEquals(listOf(15), days.zipWithNext().filter { (a, b) -> b.delta < a.delta }.map { it.second.day.dayOfMonth })
            assertEquals(155_000L, days[9].covered)
        }
    }

    @Test fun onlyTheDifferenceCounts() {
        val old = tx("Utleier", 155_000, "2026-11-10")
        fun paid(amount: Long) = result(with(rent()), Ledger(listOf(old, tx("Utleier", amount, "2026-12-10"))), "2026-12-10")
        assertEquals(45_000L, paid(160_000))
        assertEquals(55_000L, paid(150_000))
        // One that varies is expected to cost what it usually does
        val power = listOf(tx("Utleier", 40_000, "2026-10-10"), tx("Utleier", 60_000, "2026-11-10"))
        val s = with(rent(60_000, varies = true))
        assertEquals(50_000L, snapshot(s, Ledger(power), at("2026-12-05"), december).setAside)
        val change = listOf(power, power + tx("Utleier", 70_000, "2026-12-10")).map { result(s, Ledger(it), "2026-12-10") }
        assertEquals(-20_000L, change[1] - change[0])
    }

    @Test fun paidJustOutsideItsMonth() {
        val first = tx("Utleier", 155_000, "2026-12-01")
        val s = with(rent(date = "2026-12-01"))
        val early = Ledger(listOf(first, tx("Utleier", 155_000, "2026-12-30")))
        // For January, so December is not hit by two
        assertEquals(result(s, Ledger(listOf(first)), "2026-12-31"), result(s, early, "2026-12-31"))
        assertEquals(155_000L, snapshot(s, early, at("2027-01-03"), january).covered)
        assertEquals(15_000L, result(s, early, "2027-01-03"))
        // For December, but paid in January
        val r = with(rent(date = "2026-11-30"))
        val november = tx("Utleier", 155_000, "2026-11-30")
        val waiting = Ledger(listOf(november))
        val late = Ledger(listOf(november, tx("Utleier", 155_000, "2027-01-02")))
        for (l in listOf(waiting, late)) assertEquals(155_000L, result(r, l, "2027-01-02", december))
        assertEquals(snapshot(r, waiting, at("2027-01-02")).delta, snapshot(r, late, at("2027-01-02")).delta)
    }

    @Test fun whatIsBackInTheBudget() {
        val one = Ledger(listOf(tx("Utleier", 155_000, "2026-11-10")))
        // Two and a half weeks late, it has probably stopped
        assertEquals(155_000L, snapshot(with(rent()), one, at("2026-12-27"), december).setAside)
        assertEquals(0L, snapshot(with(rent()), one, at("2026-12-28"), december).setAside)
        // Excluded, it takes nothing from the budget
        val excluded = Ledger(listOf(tx("Utleier", 155_000, "2026-11-10", Status.EXCLUDED)))
        assertEquals(0L, snapshot(with(rent()), excluded, at("2026-12-05"), december).setAside)
        // A second one was not expected
        val two = Ledger(one.txs + tx("Utleier", 155_000, "2026-12-10") + tx("Utleier", 155_000, "2026-12-12"))
        assertEquals(60_000L - 155_000, result(with(rent()), two, "2026-12-12"))
    }

    @Test fun earlierMonthsAreLeftAlone() {
        val l = Ledger(listOf(tx("Utleier", 155_000, "2026-11-10"), tx("Utleier", 155_000, "2026-12-10")))
        val now = at("2026-12-20")
        val november = YearMonth.of(2026, 11)
        assertEquals(deltas(base, l, now, november), deltas(with(rent()), l, now, november))
        assertEquals("2026-12", base.withRecurring(rent(since = ""), day("2026-12-20")).recurring.single().since)
        val s = with(rent())
        assertEquals("2026-12", s.withRecurring(rent(), day("2027-02-01")).recurring.single().since)
    }

    @Test fun moreThanThereIs() {
        val s = with(rent(620_000))
        val before = Ledger(listOf(tx("Utleier", 620_000, "2026-11-10")))
        val days = deltas(s, before, at("2026-12-09"), december)
        // It gives nothing, but does not fall by itself either
        assertEquals(setOf(0L), days.map { it.delta }.toSet())
        val after = Ledger(before.txs + tx("Utleier", 620_000, "2026-12-10"))
        assertEquals(-310_000L, result(s, after, "2026-12-10"))
        assertEquals(-310_000L, result(s, after, "2026-12-31"))
        assertEquals(-1f, snapshot(s, after, at("2026-12-10"), december).barFraction)
    }

    @Test fun severalInAMonth() {
        val s = with(rent(10_000, "2026-12-01", every = Period.WEEK))
        val l = Ledger(listOf(tx("Utleier", 10_000, "2026-12-01"), tx("Utleier", 10_000, "2026-12-08")))
        val now = snapshot(s, l, at("2026-12-09"), december)
        assertEquals(listOf(50_000L, 20_000L), listOf(now.setAside, now.covered))
    }

    @Test fun includingWhatWasExcluded() {
        val l = listOf("2026-11-10", "2026-12-10").map { tx("Utleier", 155_000, it, Status.EXCLUDED) } + tx("Kiwi", 9_000, "2026-12-12")
        val s = with(rent()).copy(rules = listOf(Rule("utleier"), Rule("Netflix")))
        val today = day("2026-12-15")
        val d = Ledger(l).let { due(s, it, Categorizer(s, it), today).single() }
        assertTrue(s.canInclude(d, december))
        val now = s.including(d, december)
        assertEquals(listOf(Rule("Netflix")), now.rules)
        assertEquals(listOf(300_000L, 465_000L), listOf(YearMonth.of(2026, 11), december).map(now::budgetFor))
        val counted = Ledger(l.map { if (it.time > at("2026-12-01")) it.copy(status = Status.COUNTED) else it })
        // Nothing changes for the rest, neither now nor each day
        for (date in listOf("2026-12-15", "2026-12-31", "2027-01-05")) {
            val (a, b) = snapshot(s, Ledger(l), at(date)) to snapshot(now, counted, at(date))
            assertEquals(a.delta to a.perDay, b.delta to b.perDay)
        }
        assertFalse(now.canInclude(due(now, counted, Categorizer(now, counted), today).single(), december))
    }

    @Test fun whatIsLeftIsTheSameEitherWay() {
        val s = with(rent())
        val l = Ledger(listOf(tx("Utleier", 155_000, "2026-11-10")))
        val all = due(s, l, Categorizer(s, l), day("2026-12-05"))
        assertEquals(all.leftAfter(s.copy(setAside = false), l, december), all.leftAfter(s, l, december))
    }
}
