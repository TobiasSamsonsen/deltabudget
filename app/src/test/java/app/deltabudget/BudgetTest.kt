package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class BudgetTest {
    private val zone = ZoneId.systemDefault()
    private val nov = YearMonth.of(2026, 11)
    private val base = Settings(budgets = mapOf("2026-11" to 3_000_000L), startDay = LocalDate.of(2026, 11, 1).toEpochDay())

    private fun at(d: Int, h: Int = 0, m: Int = 0, month: Int = 11) =
        LocalDateTime.of(2026, month, d, h, m).atZone(zone).toInstant().toEpochMilli()

    private fun tx(amount: Long, time: Long = at(2), incoming: Boolean = false, status: Status = Status.COUNTED) =
        Tx(1, time, amount, incoming, "", "bank", "", "", "", status)

    @Test fun dailyReleasesWholeDays() {
        assertEquals(100_000L, snapshot(base, Ledger(emptyList()), at(1)).allowance)
        assertEquals(100_000L, snapshot(base, Ledger(emptyList()), at(1, 23, 59)).allowance)
        assertEquals(200_000L, snapshot(base, Ledger(emptyList()), at(2)).allowance)
        assertEquals(3_000_000L, snapshot(base, Ledger(emptyList()), at(30, 23)).allowance)
    }

    @Test fun continuousReleasesEveryQuarter() {
        val s = base.copy(mode = Mode.CONTINUOUS)
        assertEquals(0L, snapshot(s, Ledger(emptyList()), at(1, 0, 14)).allowance)
        assertEquals(1_041L, snapshot(s, Ledger(emptyList()), at(1, 0, 15)).allowance)
        assertEquals(50_000L, snapshot(s, Ledger(emptyList()), at(1, 12)).allowance)
        assertEquals(3_000_000L, snapshot(s, Ledger(emptyList()), at(1, month = 12), nov).allowance)
    }

    @Test fun deltaCountsOnlyCountedPaymentsOfTheMonth() {
        val txs = listOf(
            tx(50_000), tx(20_000, incoming = true), tx(900_000, status = Status.EXCLUDED),
            tx(50_000, status = Status.DUPLICATE), tx(10_000, at(31, month = 10)), tx(10_000, at(1, month = 12)),
        )
        val s = snapshot(base, Ledger(txs), at(2, 12))
        assertEquals(30_000L, s.spent)
        assertEquals(170_000L, s.delta)
        assertEquals(30_000L, s.spentToday)
    }

    @Test fun firstMonthIsProrated() {
        val s = base.copy(startDay = LocalDate.of(2026, 11, 21).toEpochDay())
        val old = listOf(tx(500_000, at(5)))
        assertEquals(100_000L, snapshot(s, Ledger(old), at(21, 8)).delta)
        assertEquals(1_000_000L, snapshot(s, Ledger(old), at(1, month = 12), nov).allowance)
        assertEquals(0L, snapshot(s, Ledger(old), at(21), YearMonth.of(2026, 10)).allowance)
    }

    @Test fun budgetChangesKeepOldMonths() {
        val s = base.withBudget(YearMonth.of(2027, 1), 100L)
        assertEquals(3_000_000L, s.budgetFor(YearMonth.of(2026, 12)))
        assertEquals(100L, s.budgetFor(YearMonth.of(2027, 5)))
    }

    @Test fun recoveryAndBar() {
        val s = snapshot(base, Ledger(listOf(tx(350_000))), at(2))
        assertEquals("in 2 days", s.recovery)
        assertEquals(-0.5f, s.barFraction, 0.001f)
        assertEquals("in 36 h", s.copy(mode = Mode.CONTINUOUS).recovery)
        assertNull(snapshot(base, Ledger(emptyList()), at(2)).recovery)
    }

    @Test fun nextMonthCanStartFromZeroBeforeThat() {
        val s = base.copy(carryOver = false)
        fun of(s: Settings, day: Int) = snapshot(s, Ledger(listOf(tx(3_600_000, at(day)))), at(day)).recovery
        assertEquals("in 2 days", of(s, 29))
        assertEquals("tomorrow", of(s, 30))
        assertEquals("tomorrow", of(s.copy(mode = Mode.CONTINUOUS), 30))
        assertEquals("in 6 days", of(base, 30))
        // Not when it is made up for before the month ends
        assertEquals("in 2 days", snapshot(s, Ledger(listOf(tx(350_000))), at(2)).recovery)
    }

    @Test fun deltaPerDay() {
        val txs = listOf(tx(50_000, at(1, 12)), tx(300_000, at(3, 12)), tx(20_000, at(3, 13), incoming = true))
        fun of(s: Settings, now: Long) = deltas(s, Ledger(txs), now, nov).also {
            assertEquals(snapshot(s, Ledger(txs), now, nov).result, it.last().delta)
        }
        assertEquals(listOf(50_000L, 150_000L, -30_000L), of(base, at(3, 18)).map { it.delta })
        assertEquals(listOf(50_000L, 0L, 280_000L), of(base, at(3, 18)).map { it.spent })
        val continuous = base.copy(mode = Mode.CONTINUOUS)
        assertEquals(listOf(50_000L, 150_000L, -55_000L), of(continuous, at(3, 18)).map { it.delta })
        listOf(base, continuous).forEach { assertEquals(30, of(it, at(5, month = 12)).size) }
        // Starts when the app does, and has nothing before that
        val late = base.copy(startDay = LocalDate.of(2026, 11, 3).toEpochDay())
        assertEquals(listOf(LocalDate.of(2026, 11, 3)), of(late, at(3, 18)).map { it.day })
        assertEquals(emptyList<DayDelta>(), deltas(late, Ledger(txs), at(2), nov))
    }

    @Test fun roundTicks() {
        assertEquals(listOf(-100_000L, 0L, 100_000L, 200_000L), ticks(listOf(-30_000, 150_000)))
        assertEquals(listOf(-150_000L, -100_000L, -50_000L, 0L), ticks(listOf(-110_000, -240)))
        assertEquals(listOf(0L, 100L), ticks(emptyList()))
    }

    @Test fun formatting() {
        assertEquals("+1\u00A0235\u00A0kr", money(123_450, sign = true).also { assertNotNull(it) })
        assertEquals("\u2212249,50\u00A0kr", money(-24_950, ore = true))
        assertEquals("0\u00A0kr", money(-20))
        assertEquals(1_200_000L, parseMoney("12 000"))
        assertEquals(123_450L, parseMoney("1.234,50 kr"))
        assertNull(parseMoney("abc"))
        assertNull(parseMoney(""))
    }
}
