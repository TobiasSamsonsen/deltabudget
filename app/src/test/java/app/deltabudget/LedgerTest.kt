package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

private fun at(month: Int, day: Int, hour: Int = 12, minute: Int = 0) =
    LocalDateTime.of(2026, month, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

private fun purchase(id: Long, amount: Long, time: Long, status: Status = Status.COUNTED, shares: Int = 1, payee: String = "Shop$id") =
    Tx(id, time, amount, false, payee, BULDER, "Bulder", "", "p$id", status, shares = shares)

private fun vipps(id: Long, amount: Long, time: Long, linkedTo: Long? = null) =
    Tx(id, time, amount, true, "Kari", VIPPS, "Vipps", "", "v$id", Status.COUNTED, linkedTo = linkedTo)

class LedgerTest {
    private val now = at(11, 20)

    private fun clear(amount: Long, vararg purchases: Tx) = match(vipps(99, amount, now), Ledger(purchases.toList())).clear?.id

    private fun candidates(amount: Long, vararg purchases: Tx) =
        match(vipps(99, amount, now), Ledger(purchases.toList())).candidates.map { it.id }

    @Test fun clearMatches() {
        val coop = purchase(1, 12456, at(11, 20, 9))
        val other = purchase(2, 34990, at(11, 19))
        assertEquals(1L, clear(12456, coop, other)) // all of it
        assertEquals(1L, clear(6228, coop, other)) // half
        assertEquals(1L, clear(4152, coop, other)) // a third
        assertEquals(1L, clear(8304, coop, other)) // two of three
        assertEquals(1L, clear(450_000, purchase(1, 900_000, at(11, 15), Status.EXCLUDED), other)) // half the rent
    }

    @Test fun unclearMatchesAsk() {
        // Two that fit equally well
        val two = arrayOf(purchase(1, 20000, at(11, 19)), purchase(2, 20000, at(11, 18)))
        assertNull(clear(10000, *two))
        assertEquals(listOf(1L, 2L), candidates(10000, *two))
        // A round sum that happens to be a quarter
        assertNull(clear(10000, purchase(1, 40000, at(11, 19))))
        assertEquals(listOf(1L), candidates(10000, purchase(1, 40000, at(11, 19))))
        // Rounded to a whole krone
        assertNull(clear(6200, purchase(1, 12456, at(11, 19))))
        assertEquals(listOf(1L), candidates(6200, purchase(1, 12456, at(11, 19))))
        val asked = linked(vipps(99, 10000, now), Ledger(two.toList()))
        assertTrue(asked.askLink)
        assertNull(asked.linkedTo)
    }

    @Test fun nonMatches() {
        assertEquals(emptyList<Long>(), candidates(7000, purchase(1, 12456, at(11, 19)))) // no share
        assertEquals(emptyList<Long>(), candidates(12456, purchase(1, 12456, at(11, 1)))) // too long ago
        assertEquals(emptyList<Long>(), candidates(12456, purchase(1, 12456, at(11, 21)))) // bought afterwards
        assertEquals(emptyList<Long>(), candidates(12456, purchase(1, 12456, at(11, 19), Status.DUPLICATE)))
        assertEquals(emptyList<Long>(), candidates(12456, purchase(1, 12456, at(11, 19)), vipps(2, 12456, at(11, 19, 13), 1))) // settled
    }

    @Test fun severalPeoplePayTheirShare() {
        val dinner = purchase(1, 40000, at(11, 1), shares = 4)
        val decoy = purchase(2, 10000, at(11, 19))
        assertEquals(1L, clear(10000, dinner, decoy))
        val one = Ledger(listOf(dinner, vipps(3, 10000, at(11, 2), 1)))
        assertEquals(20000L, one.owed(dinner))
        assertEquals(30000L, one.cost(dinner))
        // Unmarked, but someone else already paid the same
        val plain = dinner.copy(shares = 1)
        assertEquals(1L, clear(10000, plain, vipps(3, 10000, at(11, 2), 1), decoy.copy(amount = 7777)))
        val all = Ledger(listOf(dinner) + (3L..5L).map { vipps(it, 9950, at(11, 2), 1) })
        assertEquals(0L, all.owed(dinner))
    }

    @Test fun moneyBackFollowsThePurchase() {
        val settings = Settings(budgets = mapOf("2026-10" to 3_100_000L), startDay = LocalDate.of(2026, 10, 1).toEpochDay(), carryOver = false)
        val oct = YearMonth.of(2026, 10)
        val dinner = purchase(1, 40000, at(10, 31))
        val back = vipps(2, 20000, at(11, 2), 1)
        assertEquals(20000L, snapshot(settings, Ledger(listOf(dinner, back)), now, oct).spent)
        assertEquals(0L, snapshot(settings, Ledger(listOf(dinner, back)), now).spent)
        // Share of something excluded gives nothing to spend
        val rent = Ledger(listOf(dinner.copy(status = Status.EXCLUDED), back))
        assertEquals(0L, snapshot(settings, rent, now, oct).spent)
        assertEquals(0L, snapshot(settings, rent, now).spent)
        // Without its purchase it counts by itself
        assertEquals(-20000L, snapshot(settings, Ledger(listOf(dinner.copy(status = Status.IGNORED), back)), now).spent)
    }

    @Test fun paybacksAreShownWithThePurchase() {
        val dinner = purchase(1, 40000, at(10, 31))
        val back = vipps(2, 20000, at(11, 2), 1)
        val bank = vipps(3, 20000, at(11, 2)).copy(source = BULDER, status = Status.DUPLICATE, duplicateOf = 2)
        val gift = vipps(4, 5000, at(11, 3))
        val l = Ledger(listOf(dinner, back, bank, gift, bank.copy(id = 5, duplicateOf = 4)))
        assertEquals(listOf(2L, 3L), l.txs.filter(l::isMerged).map { it.id })
        // On its own again when unlinked, or when the purchase is gone
        assertEquals(0, Ledger(listOf(dinner, back.copy(linkedTo = null), bank)).run { txs.count(::isMerged) })
        assertEquals(0, Ledger(listOf(dinner.copy(status = Status.IGNORED), back, bank)).run { txs.count(::isMerged) })
    }

    @Test fun carriesOver() {
        val s = Settings(budgets = mapOf("2026-09" to 3_000_000L, "2026-10" to 3_100_000L, "2026-11" to 3_000_000L), startDay = LocalDate.of(2026, 9, 21).toEpochDay())
        val l = Ledger(listOf(purchase(1, 900_000, at(9, 25)), purchase(2, 3_500_000, at(10, 5)), purchase(3, 50_000, at(11, 1))))
        val nov = snapshot(s, l, at(11, 1))
        assertEquals(100_000L, snapshot(s, l, now, YearMonth.of(2026, 10)).carried)
        assertEquals(100_000L - 400_000L, nov.carried)
        assertEquals(50_000L, nov.result)
        assertEquals(-250_000L, nov.delta)
        assertEquals(0L, snapshot(s.copy(carryOver = false), l, at(11, 1)).carried)
        val reset = s.copy(carryResets = setOf("2026-11"))
        assertEquals(0L, snapshot(reset, l, at(11, 1)).carried)
        assertEquals(100_000L, snapshot(reset, l, now, YearMonth.of(2026, 10)).carried)
        assertEquals(0L, snapshot(s, l, now, YearMonth.of(2026, 9)).carried)
    }

    @Test fun monthsFromPayday() {
        val s = Settings(budgets = mapOf("2026-10" to 3_100_000L), monthStart = 25)
        assertEquals(YearMonth.of(2026, 10), s.monthOf(LocalDate.of(2026, 11, 24)))
        assertEquals(YearMonth.of(2026, 11), s.monthOf(LocalDate.of(2026, 11, 25)))
        assertEquals(31, s.daysIn(YearMonth.of(2026, 10)))
        val l = Ledger(listOf(purchase(1, 1000, at(10, 24)), purchase(2, 5000, at(11, 24)), purchase(3, 1000, at(11, 25))))
        val month = snapshot(s.copy(carryOver = false), l, at(11, 24))
        assertEquals(5000L, month.spent)
        assertEquals(3_100_000L, month.allowance)
        assertEquals(100_000L, snapshot(s.copy(carryOver = false), l, at(10, 25)).allowance)
    }

    @Test fun searching() {
        val tx = vipps(1, 12456, now).copy(text = "Du har fått penger\nKari vippset deg 124,56 kr")
        listOf("kari", " Kar", "124", "124,56", "124.56", "124,56 kr", "").forEach { assertTrue(it, tx.mentions(it)) }
        listOf("Ola", "56,1", "19").forEach { assertTrue(it, !tx.mentions(it)) }
        assertTrue(purchase(1, 125_000, now).mentions("1 250"))
        // The balance is not what was paid
        val bulder = purchase(2, 5000, now, payee = "KIWI").copy(text = "50,00 kr (4 321,50 kr igjen)\nKIWI")
        assertTrue(bulder.mentions("kiwi") && bulder.mentions("50") && !bulder.mentions("4 321"))
    }

    @Test fun likelyPaybacksComeFirst() {
        val dinner = purchase(1, 40000, at(11, 18))
        val txs = listOf(
            dinner, vipps(2, 7700, at(11, 20)), vipps(3, 20000, at(11, 19)), vipps(4, 5500, at(11, 18), 1),
            vipps(5, 999, at(11, 19)).copy(status = Status.EXCLUDED), vipps(6, 999, at(11, 19)).copy(status = Status.DUPLICATE),
        )
        assertEquals(listOf(4L, 3L, 2L, 5L), paybacksFor(dinner, Ledger(txs)).map { it.id })
    }

    @Test fun shops() {
        val txs = listOf(
            purchase(1, 10000, now, payee = "KIWI"), purchase(2, 5000, now, payee = "Kiwi "), purchase(3, 20000, now, payee = "Oda"),
            vipps(4, 12000, now, 3), purchase(5, 99999, now, Status.EXCLUDED),
        )
        assertEquals(listOf(ShopTotal("KIWI", 2, 15000), ShopTotal("Oda", 1, 8000)), shopTotals(txs, Ledger(txs)))
    }
}

class GapTest {
    private var id = 0L

    private fun bank(amount: Int, balance: Int, minute: Int, incoming: Boolean = false) =
        Tx(++id, minute * 60_000L, amount * 100L, incoming, "", BULDER, "", "$amount,00 kr ($balance,00 kr igjen)\nX", "b$id", Status.COUNTED)

    private fun other(source: String, amount: Int, minute: Int, incoming: Boolean = false, key: String = "") =
        Tx(++id, minute * 60_000L, amount * 100L, incoming, "", source, "", "", key, Status.COUNTED)

    private fun gaps(vararg txs: Tx) = missedPayments(txs.toList(), emptySet(), 0).map { it.amount / 100 }

    @Test fun findsMissedPayment() {
        assertEquals(listOf(412L), gaps(bank(100, 1000, 0), bank(50, 538, 60)))
        assertEquals(emptyList<Long>(), gaps(bank(100, 1000, 0), bank(50, 950, 60), bank(200, 1150, 90, incoming = true)))
        assertEquals(emptyList<Long>(), gaps(bank(100, 1000, 0)))
        assertEquals(emptyList<Long>(), gaps())
    }

    @Test fun knownPaymentsExplainGaps() {
        assertEquals(emptyList<Long>(), gaps(bank(100, 1000, 0), other(VIPPS, 412, 30), bank(50, 538, 60)))
        // Part of it known
        assertEquals(listOf(312L), gaps(bank(100, 1000, 0), other(VIPPS, 100, 30), bank(50, 538, 60)))
        // Vipps received that reaches the account only after the next purchase
        assertEquals(emptyList<Long>(), gaps(bank(100, 1000, 0), other(VIPPS, 80, 30, true), bank(50, 950, 60), bank(50, 980, 120)))
        // Vipps that Bulder also reported explains nothing more
        assertEquals(listOf(100L), gaps(bank(100, 1000, 0), other(VIPPS, 50, 59), bank(50, 850, 60)))
        // Cash is not from the account, unless it is exactly what is missing
        assertEquals(listOf(412L), gaps(bank(100, 1000, 0), other(MANUAL, 60, 30), bank(50, 538, 60)))
        assertEquals(emptyList<Long>(), gaps(bank(100, 1000, 0), bank(50, 538, 60), other(MANUAL, 412, 90)))
        // Added from the gap itself, with a smaller amount
        assertEquals(listOf(12L), gaps(bank(100, 1000, 0), other(MANUAL, 400, 59, key = "gap2"), bank(50, 538, 60)))
    }

    @Test fun incomeMessagesWithoutBalanceExplainGaps() {
        val income = other(BULDER, 5000, 30, true)
        assertEquals(emptyList<Long>(), gaps(bank(100, 1000, 0), income, bank(50, 5950, 60)))
        assertEquals(listOf(412L), gaps(bank(100, 1000, 0), income, bank(50, 5538, 60)))
    }

    @Test fun moneyInAndDismissedAreQuiet() {
        assertEquals(emptyList<Long>(), gaps(bank(100, 1000, 0), bank(50, 35950, 60)))
        val a = bank(100, 1000, 0)
        val b = bank(50, 538, 60)
        assertEquals(emptyList<Gap>(), missedPayments(listOf(a, b), setOf(b.id), 0))
        assertEquals(emptyList<Gap>(), missedPayments(listOf(a, b), emptySet(), 61 * 60_000L))
    }

    @Test fun messagesInTheWrongOrder() =
        assertEquals(emptyList<Long>(), gaps(bank(10, 1000, 0), bank(50, 850, 60), bank(100, 900, 61), bank(20, 830, 90)))
}

class BackupTest {
    private val txs = listOf(
        purchase(1, 40050, at(11, 1), shares = 2, payee = "=Kafé; \"Ny\""), vipps(2, 20025, at(11, 2), 1),
        purchase(3, 5, at(11, 3), Status.IGNORED),
    )

    @Test fun roundTrip() {
        val now = 100 * DAY_MS
        fun due(s: Settings, vararg days: Int) = s.backupDue(Ledger(days.map { Tx(it.toLong(), it * DAY_MS, 1, false, "", "", "", "", "", Status.COUNTED) }), now)
        assertEquals(listOf(false, false, true), listOf(due(Settings()), due(Settings(), 80), due(Settings(), 60)))
        // A month after the last one, if there is anything new, and not right after it was put away
        assertEquals(listOf(true, false, false), listOf(60, 80, 65).map { due(Settings(lastBackup = it * DAY_MS), 10, 63) })
        assertEquals(false, due(Settings(backupAskedAway = 95), 10))
        val b = Backup(Backup.FORMAT, Settings(budgets = mapOf("2026-11" to 5L), rules = listOf(Rule("a", 3)), recurring = listOf(Recurring(1, "a", "A", 5, Period.YEAR, 3)), notRecurring = setOf("b")), txs)
        assertEquals(b, Backup.decode(b.encode()))
        assertNull(Backup.decode("hello"))
        assertNull(Backup.decode("{}"))
        assertNull(Backup.decode(b.copy(format = Backup.FORMAT + 1).encode()))
        assertEquals(txs, Backup.decode(b.copy(format = 1).encode())?.payments)
        // From before there were categories
        val old = """{"format":2,"settings":{"startDay":3},"payments":[{"id":1,"time":2,"amount":3,"incoming":false,"payee":"KIWI",
            "source":"a","sourceName":"A","text":"","key":"k","status":"COUNTED"}]}"""
        assertEquals(DEFAULT_CATEGORIES, Backup.decode(old)?.settings?.categories)
        assertEquals(Tx(1, 2, 3, false, "KIWI", "a", "A", "", "k", Status.COUNTED), Backup.decode(old)?.payments?.single())
        val sorted = b.copy(
            settings = b.settings.withoutCategory("fun", null).withShopRule("kiwi", "gifts"),
            payments = listOf(txs[0].copy(category = "home", parts = listOf(Part("alcohol", 5)))),
        )
        assertEquals(sorted, Backup.decode(sorted.encode()))
    }

    @Test fun table() {
        val lines = csv(Ledger(txs)).removePrefix("\uFEFF").trim().split("\r\n")
        assertEquals(3, lines.size)
        assertEquals("2026-11-01;12:00;\"'=Kafé; \"\"Ny\"\"\";-400,50;yes;200,25;\"\";\"Bulder\";\"\";\"Eating out\";\"\"", lines[1])
        assertEquals("2026-11-02;12:00;\"Kari\";200,25;yes;;\"'=Kafé; \"\"Ny\"\"\";\"Vipps\";\"\";\"\";\"\"", lines[2])
    }
}
