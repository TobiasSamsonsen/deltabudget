package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Purchases that count over several months. Budgets are 100 kr for each day of the month. */
class SpreadTest {
    private val zone = ZoneId.systemDefault()
    private val november = YearMonth.of(2026, 11)
    private val december = YearMonth.of(2026, 12)
    private val january = YearMonth.of(2027, 1)
    private val february = YearMonth.of(2027, 2)
    private val base = Settings(budgets = mapOf("2026-11" to 300_000L, "2026-12" to 310_000L, "2027-02" to 280_000L), startDay = day("2026-11-01").toEpochDay())

    private fun day(date: String) = LocalDate.parse(date)
    private fun at(date: String, hour: Int = 20) = day(date).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun washer(months: Int = 3, amount: Long = 93_000, date: String = "2026-11-10", id: Long = 1) =
        Tx(id, at(date, 12), amount, false, "Hvitevarer", "bank", "Bank", "", "$id", Status.COUNTED, category = "home", months = months)
    private fun back(amount: Long, date: String) = Tx(50, at(date), amount, true, "Kari", VIPPS, "Vipps", "", "50", Status.COUNTED, linkedTo = 1)

    private fun on(l: Ledger, date: String, s: Settings = base) = snapshot(s, l, at(date))
    private fun spent(l: Ledger, s: Settings = base) = listOf(november, december, january, february).map { snapshot(s, l, at("2027-02-28"), it).spent }

    @Test fun countsAsMuchEachMonth() {
        val l = Ledger(listOf(washer()))
        assertEquals(listOf(31_000L, 31_000L, 31_000L, 0L), spent(l))
        // The first part is taken when it was paid
        assertEquals(100_000L - 31_000, on(l, "2026-11-10").result)
        assertEquals(31_000L, on(l, "2026-11-10").spentToday)
        assertEquals(0L, on(l, "2026-11-10").setAside)
        // All that has been spent is the same in the end
        assertEquals(on(Ledger(listOf(washer(1))), "2027-01-31").delta, on(l, "2027-01-31").delta)
        // What does not divide evenly adds up as well
        assertEquals(100L, spent(Ledger(listOf(washer(amount = 100)))).sum())
    }

    @Test fun theDeltaDoesNotFallWhenAMonthStarts() {
        val l = Ledger(listOf(washer()))
        val first = on(l, "2026-12-01")
        assertEquals(listOf(9_000L, 9_000L, 0L, 31_000L, 31_000L, 31_000L), first.run { listOf(result, perDay, spentToday, setAside, spread, covered) })
        for (mode in Mode.entries) {
            val days = deltas(base.copy(mode = mode), l, at("2026-12-31"), december)
            assertTrue(days.zipWithNext().all { (a, b) -> b.delta > a.delta })
            assertEquals(snapshot(base.copy(mode = mode), l, at("2026-12-31"), december).result, days.last().delta)
            assertEquals(31_000L, days.first().covered)
        }
        // Without setting anything aside it is taken on the first day
        val off = base.copy(setAside = false)
        assertEquals(10_000L - 31_000, on(l, "2026-12-01", off).result)
        assertEquals(31_000L, on(l, "2026-12-01", off).spentToday)
        assertEquals(on(l, "2026-12-31").result, on(l, "2026-12-31", off).result)
    }

    @Test fun moreThanTheBudget() {
        val l = Ledger(listOf(washer(amount = 1_200_000)))
        assertEquals(listOf(310_000L, 310_000L, 0L), on(l, "2026-12-05").run { listOf(setAside, covered, perDay) })
        assertEquals(310_000L - 400_000, on(l, "2026-12-05").result)
    }

    @Test fun paybacksComeOffEveryMonth() {
        // Also when they come later
        val l = Ledger(listOf(washer().copy(shares = 2), back(46_500, "2027-01-20")))
        assertEquals(listOf(15_500L, 15_500L, 15_500L, 0L), spent(l))
        assertEquals(0L, spent(Ledger(listOf(washer(), back(93_000, "2026-12-20")))).sum())
    }

    @Test fun whatDoesNotCount() {
        assertEquals(0L, spent(Ledger(listOf(washer().copy(status = Status.EXCLUDED)))).sum())
        // From before the first day, so what comes later of it does not either
        assertEquals(0L, spent(Ledger(listOf(washer())), base.copy(startDay = day("2026-11-11").toEpochDay())).sum())
        assertEquals(1, washer().copy(incoming = true).withValidParts().months)
    }

    @Test fun monthsThatStartOnPayday() {
        val s = base.copy(monthStart = 15)
        val l = Ledger(listOf(washer(date = "2026-12-14")))
        assertEquals(listOf(31_000L, 31_000L, 31_000L, 0L), spent(l, s))
        assertEquals(listOf(day("2026-12-14"), day("2026-12-15"), day("2027-01-15")), bills(s, l, day("2027-02-20"), zone).portions.map { it.time.toDate(zone) })
    }

    @Test fun categoriesAddUp() {
        val tx = washer(amount = 100_001).copy(parts = listOf(Part("gifts", 33_334)))
        val l = Ledger(listOf(tx, back(7_777, "2026-11-12")))
        val c = Categorizer(base, l)
        val b = bills(base, l, day("2027-02-01"), zone)
        val months = listOf(november, december, january).map { breakdown(b, c, base.window(it)) }
        assertEquals(spent(l).take(3), months.map { it.total })
        for (share in c.cost(tx)) assertEquals(share.amount, months.sumOf { it[share.category]!!.total })
    }

    @Test fun besidesRecurringPayments() {
        val rent = Recurring(1, Shops.key("Utleier"), "Utleier", 155_000, Period.MONTH, day("2026-11-10").toEpochDay(), since = "2026-12")
        val s = base.copy(recurring = listOf(rent))
        fun paid(id: Long, date: String, months: Int = 1) = washer(months, 155_000, date, id).copy(payee = "Utleier")
        val both = Ledger(listOf(washer(), paid(2, "2026-11-10"), paid(3, "2026-12-10")))
        assertEquals(listOf(186_000L, 31_000L, 186_000L), on(both, "2026-12-10", s).run { listOf(setAside, spread, covered) })
        // A bill that is spread counts as the user has said, and not from what was set aside for all of it
        val bill = Ledger(listOf(paid(2, "2026-11-10"), paid(3, "2026-12-10", 5)))
        assertEquals(listOf(0L, 31_000L), on(bill, "2026-12-10", s).run { listOf(setAside, spent) })
        assertEquals(listOf(186_000L, 31_000L), on(bill, "2027-01-05", s).run { listOf(setAside, spread) })
    }
}
