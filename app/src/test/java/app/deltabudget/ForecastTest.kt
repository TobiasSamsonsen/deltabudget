package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Budgets are 100 kr for each day of the month. */
class ForecastTest {
    private val zone = ZoneId.systemDefault()
    private val base = Settings(budgets = mapOf("2026-11" to 300_000L, "2026-12" to 310_000L), startDay = day("2026-11-01").toEpochDay())
    private val rent = Recurring(1, Shops.key("Utleier"), "Utleier", 155_000, Period.MONTH, day("2026-11-10").toEpochDay(), since = "2026-11")
    private var id = 0L

    private fun day(date: String) = LocalDate.parse(date)
    private fun at(day: LocalDate, hour: Int = 20) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun at(date: String, hour: Int = 20) = at(day(date), hour)
    private fun buy(amount: Long, day: LocalDate, category: String? = "groceries", months: Int = 1, payee: String = "Butikk") =
        Tx(++id, at(day, 12), amount, false, payee, "bank", "Bank", "", "$id", Status.COUNTED, category = category, months = months)
    private fun buy(amount: Long, date: String, category: String? = "groceries", months: Int = 1) = buy(amount, day(date), category, months)
    private fun habits(l: Ledger, date: String, s: Settings = base) = habits(s, l, Categorizer(s, l), day(date))

    @Test fun essentialsAndExtras() {
        val l = Ledger(
            listOf(
                buy(60_000, "2026-11-05"), buy(30_000, "2026-11-06", "eating"), buy(12_000, "2026-11-07", "fun"), buy(6_000, "2026-11-20", null),
                // Neither today nor from before the first day, and what does not count is not spent
                buy(900_000, "2026-12-01"), buy(900_000, "2026-10-30"), buy(900_000, "2026-11-08").copy(status = Status.EXCLUDED),
            ),
        )
        val h = habits(l, "2026-12-01")!!
        assertEquals(30, h.days)
        assertEquals(listOf(3_600L, 2_900L, 2_200L, 0L), Cut.entries.map(h::perDay))
        assertEquals(listOf("eating" to 30_416L, "fun" to 12_166L), h.extras.map { it.first.id to it.second })
        assertTrue(h.hasUnknown)
        // The user decides what is essential
        val own = base.withCategory(base.categories.first { it.id == "eating" }.copy(essential = true)).withCategory(base.categories.first { it.id == "groceries" }.copy(essential = false))
        assertEquals(listOf("groceries", "fun"), habits(l, "2026-12-01", own)!!.extras.map { it.first.id })
        assertNull(habits(l, "2026-11-14"))
        assertEquals(14, habits(l, "2026-11-15")!!.days)
    }

    @Test fun whatTheBudgetHasRoomForIsNotUsual() {
        val s = base.copy(recurring = listOf(rent))
        val l = Ledger(listOf(buy(155_000, day("2026-11-10"), "home", payee = "Utleier"), buy(93_000, "2026-11-12", "home", months = 3), buy(30_000, "2026-11-13")))
        // Of the one that is spread, only the part that is taken from ordinary days
        assertEquals((31_000L + 30_000) / 30, habits(l, "2026-12-01", s)!!.perDay(Cut.NONE))
        assertEquals((31_000L + 30_000) / 40, habits(l, "2026-12-11", s)!!.perDay(Cut.NONE))
        // Refunds do not make up for what other things cost
        val back = Tx(99, at("2026-11-20"), 50_000, true, "Zalando", VIPPS, "Vipps", "Refusjon", "99", Status.COUNTED)
        assertEquals(1_000L, habits(Ledger(listOf(buy(30_000, "2026-11-13"), back)), "2026-12-01")!!.perDay(Cut.NONE))
    }

    @Test fun spendingNothingIsTheSameAsTheRecovery() {
        val l = Ledger(listOf(buy(350_000, "2026-11-10")))
        val now = at("2026-11-10")
        assertEquals("in 25 days", snapshot(base, l, now).recovery)
        // In December there is as much each day
        assertEquals(25, Forecast(base, l, now).daysBack(0))
        assertEquals(0, Forecast(base, Ledger(emptyList()), now).daysBack(5_000))
    }

    /** Lives through the days after [now], spending [each] day and paying what is due, and sees when it is right. */
    private fun check(s: Settings, l: Ledger, date: String, amount: Long, months: Int, spending: Long): Int? {
        val now = at(date)
        val today = day(date)
        val f = Forecast(s, l, now, amount, months)
        assertTrue(f.left < 0)
        val spent = snapshot(s, l, now).spentToday
        val txs = l.txs.toMutableList()
        txs += buy(amount, today, "home", months)
        if (spending > spent) txs += buy(spending - spent, today)
        val due = due(s, l, Categorizer(s, l), today).flatMap { d -> d.days(today.plusDays(80)).map { it to d.amount } }.toMap()
        val lived = (0..60).associateWith { k ->
            val d = today.plusDays(k.toLong())
            if (k > 0) {
                if (spending > 0) txs += buy(spending, d)
                due[d]?.let { txs += buy(it, d, "home", payee = "Utleier") }
            }
            snapshot(s, Ledger(txs.sortedByDescending { it.time }), at(d)).delta
        }
        val name = "$date $amount/$months at $spending, ${s.setAside} ${s.carryOver}"
        // Starting from zero, one is on budget again when the month has begun, before anything is spent
        val back = lived.entries.firstOrNull { (k, delta) -> k > 0 && (delta >= 0 || !s.carryOver && today.plusDays(k.toLong()).dayOfMonth == 1) }?.key
        assertEquals(name, back, f.daysBack(spending)?.takeIf { it <= 60 })
        assertEquals(name, lived.getValue(java.time.YearMonth.from(today).atEndOfMonth().dayOfMonth - today.dayOfMonth), f.atMonthEnd(spending))
        return back
    }

    @Test fun daysAreAsTheyTurnOut() {
        val early = listOf(buy(155_000, day("2026-11-10"), "home", payee = "Utleier"), buy(4_000, "2026-12-05"))
        val late = early + buy(155_000, day("2026-12-10"), "home", payee = "Utleier")
        val spread = buy(93_000, "2026-11-20", "home", months = 3)
        val s = base.copy(recurring = listOf(rent))
        for (setAside in listOf(true, false)) for (carryOver in listOf(true, false)) {
            val found = mutableListOf<Int?>()
            for ((date, txs) in listOf("2026-12-05" to early, "2026-12-22" to late)) for (behind in listOf(8_000L, 30_000L, 90_000L)) for (months in listOf(1, 3)) for (spending in listOf(0L, 2_000L, 7_000L, 12_000L)) {
                fun check(s: Settings, l: Ledger, spending: Long) = s.copy(setAside = setAside, carryOver = carryOver).let { now ->
                    found += check(now, l, date, (snapshot(now, l, at(date)).delta + behind) * months, months, spending)
                }
                check(base, Ledger(listOf(buy(4_000, "2026-12-05"))), spending)
                for (l in listOf(Ledger(txs), Ledger(txs + spread))) check(s, l, minOf(spending, 3_000))
            }
            // Most get there, and many of them in the month after
            assertTrue("$found", found.count { it != null } >= 60 && found.takeLast(found.size / 2).count { it != null && it > 9 } >= 5)
        }
    }

    @Test fun neverWhenMoreIsSpentThanGiven() {
        val f = Forecast(base, Ledger(listOf(buy(350_000, "2026-11-10"))), at("2026-11-10"))
        assertNull(f.daysBack(10_000))
        assertNull(f.daysBack(15_000))
        // More than two years is not told apart from that
        assertNull(f.daysBack(9_990))
    }

    @Test fun buyingChangesNothingElse() {
        val l = Ledger(listOf(buy(20_000, "2026-12-05")))
        val f = Forecast(base, l, at("2026-12-05"), 60_000, 6)
        assertEquals(snapshot(base, l, at("2026-12-05")).delta, f.leftNow)
        assertEquals(f.leftNow - 10_000, f.left)
        assertEquals(1, l.txs.size)
        // As much is spent as is given
        assertEquals(f.left, f.atMonthEnd(10_000))
    }

    @Test fun theRestOfTodayIsStillToCome() {
        val s = base.copy(mode = Mode.CONTINUOUS)
        val month = snapshot(s, Ledger(emptyList()), at("2027-01-01"), java.time.YearMonth.of(2026, 12)).delta
        assertEquals(month.toDouble(), Forecast(s, Ledger(emptyList()), at("2026-12-05", 6)).atMonthEnd(0).toDouble(), 10.0)
        // What has been spent today already is not spent again
        val f = Forecast(base, Ledger(listOf(buy(5_000, "2026-12-31"))), at("2026-12-31"))
        assertEquals(listOf(f.left, f.left, f.left - 3_000), listOf(0L, 5_000L, 8_000L).map(f::atMonthEnd))
    }

    @Test fun whatComesWithTheApp() {
        val essential = DEFAULT_CATEGORIES.filter { it.isEssential }.map { it.id }
        assertTrue("groceries" in essential && "home" in essential)
        assertFalse("eating" in essential || "subscriptions" in essential)
        val s = base.withCategory(DEFAULT_CATEGORIES[0].copy(essential = false))
        assertEquals(s, Backup.decode(Backup(Backup.FORMAT, s, emptyList()).encode())!!.settings.copy(billsFirst = s.billsFirst, hasNewCategories = s.hasNewCategories))
    }
}
