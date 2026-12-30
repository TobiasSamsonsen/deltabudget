package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class RecurringTest {
    private val today = LocalDate.of(2026, 12, 10)
    private var id = 0L

    private fun tx(shop: String, amount: Long, date: LocalDate, status: Status = Status.COUNTED) =
        Tx(++id, date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), amount, false, shop, "bank", "Bank", "", "$id", status)

    private fun on(shop: String, amount: Long, vararg dates: String) = dates.map { tx(shop, amount, LocalDate.parse("2026-$it")) }

    private fun suggested(txs: List<Tx>, settings: Settings = Settings()) =
        Ledger(txs).let { suggestRecurring(settings, it, Categorizer(settings, it), today) }.map { Triple(it.name, it.every, it.varies) }

    private fun due(txs: List<Tx>, vararg r: Recurring, on: LocalDate = today) =
        Settings(recurring = r.toList()).let { s -> Ledger(txs).let { due(s, it, Categorizer(s, it), on) } }

    @Test fun findsWhatIsRegular() {
        assertEquals(listOf(Triple("Spotify", Period.MONTH, false)), suggested(on("Spotify", 12900, "11-08", "12-08")))
        assertEquals(emptyList<Any>(), suggested(on("Ukjent Sted", 12900, "11-08", "12-08")))
        assertEquals(listOf(Triple("Ukjent Sted", Period.MONTH, false)), suggested(on("Ukjent Sted", 12900, "10-07", "11-08", "12-08")))
        assertEquals(listOf(Triple("Ukjent Sted", Period.WEEK, false)), suggested(on("Ukjent Sted", 12900, "11-12", "11-19", "11-26", "12-03")))
        // The price can go up, and a bill can differ every time
        assertEquals(1, suggested(on("Spotify", 11900, "10-08", "11-08") + on("Spotify", 12900, "12-08")).size)
        val power = on("Tibber", 50000, "10-03") + on("Tibber", 90000, "11-03") + on("Tibber", 140000, "12-03")
        assertEquals(listOf(Triple("Tibber", Period.MONTH, true)), suggested(power))
    }

    @Test fun leavesTheRestAlone() {
        assertEquals(emptyList<Any>(), suggested(on("Kiwi", 25000, "11-01", "11-04", "11-12", "11-30", "12-02")))
        // Every day for months, where some amounts are bound to come a month apart
        val daily = listOf(210, 480, 390, 120, 350, 260, 640, 90, 40, 180, 60, 240, 150, 320, 130, 860, 410, 280, 520, 190, 330, 740, 460)
        val shopping = (0L..90L).map { tx("Kiwi", daily[(it * it % 23).toInt()] * 100L, today.minusDays(it)) }
        assertEquals(emptyList<Any>(), suggested(shopping))
        // Ended, or answered already
        assertEquals(emptyList<Any>(), suggested(on("Spotify", 12900, "08-08", "09-08", "10-08")))
        val spotify = on("Spotify", 12900, "11-08", "12-08")
        assertEquals(emptyList<Any>(), suggested(spotify, Settings(notRecurring = setOf("spotify"))))
        assertEquals(emptyList<Any>(), suggested(spotify, Settings(recurring = listOf(Recurring(1, "spotify", "Spotify", 12900, Period.MONTH, 0)))))
        // A subscription among other things from the same shop
        val mixed = on("Apple.com/bill", 3900, "10-05", "11-05", "12-05") + on("Apple.com/bill", 129900, "11-20")
        assertEquals(1, suggested(mixed).size)
    }

    private fun recurring(amount: Long, day: String, every: Period = Period.MONTH, varies: Boolean = false) =
        Recurring(day.hashCode().toLong(), "spotify", "Spotify", amount, every, LocalDate.parse(day).toEpochDay(), varies)

    @Test fun knowsWhenTheNextOneComes() {
        val r = recurring(12900, "2026-10-31")
        // The 31st comes back after a shorter month, and paying a little early or late changes nothing
        assertEquals(LocalDate.of(2026, 12, 31), due(on("Spotify", 12900, "10-31", "11-30"), r).single().next)
        assertEquals(LocalDate.of(2026, 12, 31), due(on("Spotify", 12900, "11-27"), r).single().next)
        assertEquals(LocalDate.of(2026, 12, 31), due(on("Spotify", 12900, "12-02"), r).single().next)
        // A new price is the one to expect
        assertEquals(13900L, due(on("Spotify", 12900, "10-31") + on("Spotify", 13900, "11-30"), r).single().amount)
        assertEquals(12900L, due(on("Spotify", 12900, "10-31") + on("Spotify", 99900, "11-30"), r).single().amount)
    }

    @Test fun lateAndEnded() {
        val r = recurring(12900, "2026-11-08")
        val txs = on("Spotify", 12900, "11-08")
        assertEquals(listOf(true, false), due(txs, r).single().let { listOf(it.isLate, it.isLost) })
        val lost = due(txs, r, on = LocalDate.of(2026, 12, 26)).single()
        assertTrue(lost.isLost)
        assertEquals(0L, lost.before(LocalDate.of(2027, 1, 1)))
    }

    @Test fun whatIsLeftOfTheMonth() {
        val weekly = recurring(10000, "2026-12-08", Period.WEEK)
        val december = YearMonth.of(2026, 12)
        val all = due(on("Spotify", 10000, "12-08"), weekly)
        assertEquals(30000L, all.stillToCome(Settings(), december))
        assertEquals(43333L, all.single().perYear / 12)
        val rent = due(listOf(tx("Spotify", 10000, LocalDate.of(2026, 12, 8), Status.EXCLUDED)), weekly)
        assertFalse(rent.single().counts)
        assertEquals(0L, rent.stillToCome(Settings(), december))
    }

    @Test fun somethingElseInBetweenDoesNotSkipOne() {
        val r = recurring(12900, "2026-11-01")
        assertEquals(LocalDate.of(2026, 12, 1), due(on("Spotify", 12900, "11-01") + on("Spotify", 11000, "11-17"), r).single().next)
        // Twice within some days is not a month ahead
        assertEquals(LocalDate.of(2026, 12, 1), due(on("Spotify", 12900, "11-01", "11-03"), r).single().next)
        val bill = recurring(50000, "2026-11-01", varies = true)
        assertEquals(LocalDate.of(2026, 12, 1), due(on("Spotify", 50000, "11-01") + on("Spotify", 9900, "11-20"), bill).single().next)
    }

    private fun Due.times() = payments.reversed().map { p -> days[p.id]?.toString()?.substring(5) }

    @Test fun anInvoiceCanBePaidWhenItComes() {
        val r = recurring(700_000, "2026-11-01")
        // On the 1st by itself, but the one for December was paid with the invoice
        val early = due(on("Spotify", 700_000, "11-01", "11-16"), r).single()
        assertEquals(listOf("11-01", "12-01"), early.times())
        assertEquals(LocalDate.of(2027, 1, 1), early.next)
        assertEquals(listOf(false, false), listOf(early.isLate, early.isLost))
        // If one comes in December after all, that is the one for December
        val both = due(on("Spotify", 700_000, "11-01", "11-16", "12-01"), r).single()
        assertEquals(listOf("11-01", "11-01", "12-01"), both.times())
        assertEquals(LocalDate.of(2027, 1, 1), both.next)
        // Three weeks late, together with the next
        assertEquals(listOf("10-01", "11-01", "12-01"), due(on("Spotify", 700_000, "10-01", "11-30", "12-01"), recurring(700_000, "2026-10-01")).single().times())
        // The price may have gone up a little
        assertEquals(listOf("11-01", "12-01"), due(on("Spotify", 700_000, "11-01") + on("Spotify", 720_000, "11-16"), r).single().times())
    }

    @Test fun paidEarlyItCountsInTheMonthItIsFor() {
        val r = recurring(700_000, "2026-11-01")
        val s = Settings(budgets = mapOf("2026-11" to 1_000_000L), startDay = LocalDate.of(2026, 11, 1).toEpochDay(), recurring = listOf(r), carryOver = false)
        val ledger = Ledger(on("Spotify", 700_000, "11-01", "11-16"))
        val end = LocalDate.of(2026, 12, 31).startMillis()
        // Nothing but the bills was paid, so all of the rest is left in both
        for (m in 11..12) assertEquals(listOf(700_000L, 700_000L), snapshot(s, ledger, end, YearMonth.of(2026, m)).let { listOf(it.setAside, it.covered) })
        assertEquals(300_000L, snapshot(s, ledger, end, YearMonth.of(2026, 11)).delta)
    }

    @Test fun findsWhatIsNearlyRegular() {
        fun rent(vararg dates: String) = dates.map { tx("Husleie Fjellby", 700_000, LocalDate.parse(it)) }
        fun found(txs: List<Tx>, on: String) = Ledger(txs).let { suggestRecurring(Settings(), it, Categorizer(Settings(), it), LocalDate.parse(on)) }.map { it.every to LocalDate.ofEpochDay(it.day).toString() }
        assertEquals(emptyList<Any>(), found(rent("2026-11-01", "2026-11-16"), "2026-11-20"))
        assertEquals(listOf(Period.MONTH to "2027-01-01"), found(rent("2026-11-01", "2026-11-16", "2027-01-01"), "2027-01-02"))
        assertEquals(listOf(Period.MONTH to "2027-01-01"), found(rent("2026-11-01", "2026-12-01", "2027-01-01", "2027-01-16"), "2027-01-20"))
        // One that is missing, or as many off as on
        assertEquals(emptyList<Any>(), found(rent("2026-09-01", "2026-09-16", "2027-01-01"), "2027-01-02"))
        assertEquals(emptyList<Any>(), found(rent("2026-11-01", "2026-11-12", "2026-12-14", "2027-01-27"), "2027-01-28"))
        // The same coffee now and then
        assertEquals(emptyList<Any>(), found(listOf("10-07", "10-21", "10-28", "11-11", "11-18", "12-02").map { tx("Kaffe", 3000, LocalDate.parse("2026-$it")) }, "2026-12-03"))
    }

    @Test fun thePriceCanChangeManyTimes() {
        val prices = listOf(10000L, 12000L, 14500L, 17500L)
        val txs = prices.mapIndexed { i, p -> tx("Spotify", p, LocalDate.of(2026, 9 + i, 5)) }
        // Known from the first payment or the last, it is the same
        for ((amount, day) in listOf(10000L to "2026-09-05", 17500L to "2026-12-05")) {
            val d = due(txs, recurring(amount, day)).single()
            assertEquals(listOf(4L, 17500L, 3000L), listOf(d.payments.size.toLong(), d.amount, d.change))
        }
    }

    @Test fun addedBeforeItHasCome() {
        val r = recurring(12900, "2026-12-15")
        val d = due(emptyList(), r).single()
        assertEquals(listOf<Any?>(LocalDate.of(2026, 12, 15), 12900L, null, false), listOf(d.next, d.amount, d.last, d.isLate))
        // It comes a day early, and is then not expected again the day after
        assertEquals(LocalDate.of(2027, 1, 15), due(on("Spotify", 12900, "12-14"), r, on = LocalDate.of(2026, 12, 14)).single().next)
        val excluded = Settings(recurring = listOf(r), rules = listOf(Rule("spotify")))
        val none = Ledger(emptyList())
        assertFalse(due(excluded, none, Categorizer(excluded, none), today).single().counts)
    }

    @Test fun theUserCanMoveTheNextOne() {
        val txs = on("Spotify", 12900, "12-08")
        val moved = recurring(12900, "2026-12-15").copy(settled = txs[0].time)
        assertEquals(LocalDate.of(2026, 12, 15), due(txs, moved).single().next)
        assertEquals(LocalDate.of(2027, 1, 15), due(txs + on("Spotify", 12900, "12-14"), moved).single().next)
    }

    @Test fun changingItGoesFromTheLatestPayment() {
        val txs = on("Spotify", 10000, "10-08") + on("Spotify", 12000, "11-08") + on("Spotify", 14500, "12-08")
        val r = recurring(10000, "2026-10-08")
        val yearly = due(txs, r.moved(Period.YEAR, null, txs.last())).single()
        assertEquals(LocalDate.of(2027, 12, 8), yearly.next)
        // The price has gone far from what it was, and must still be recognised
        val moved = due(txs, r.moved(Period.MONTH, LocalDate.of(2026, 12, 28).toEpochDay(), txs.last())).single()
        assertEquals(LocalDate.of(2026, 12, 28), moved.next)
        assertEquals(listOf(3L, 14500L), listOf(moved.payments.size.toLong(), moved.amount))
        assertEquals(r, r.moved(Period.MONTH, null, txs.last()))
    }

    @Test fun whatTheMonthHasRoomFor() {
        val r = recurring(12900, "2026-11-20")
        val s = Settings(budgets = mapOf("2026-12" to 310_000L), startDay = LocalDate.of(2026, 12, 1).toEpochDay(), recurring = listOf(r))
        val ledger = Ledger(on("Spotify", 12900, "11-20") + on("Kiwi", 10000, "12-02"))
        val all = due(s, ledger, Categorizer(s, ledger), today)
        val december = YearMonth.of(2026, 12)
        assertEquals(310_000L - 10000 - 12900, all.leftAfter(s, ledger, december))
        assertEquals(listOf(0L, 12900L), listOf(all.paid(s, december), all.paid(s, YearMonth.of(2026, 11))))
    }

    @Test fun twoFromOneShop() {
        val a = recurring(10000, "2026-11-15")
        val b = recurring(11500, "2026-11-20")
        val all = due(on("Spotify", 10000, "11-15") + on("Spotify", 11500, "11-20"), a, b)
        assertEquals(listOf(10000L to 15, 11500L to 20), all.map { it.amount to it.next.dayOfMonth })
    }
}
