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

    @Test fun wholeKronerAreClear() {
        assertEquals(1L, clear(31300, purchase(1, 31284, at(11, 19)), purchase(2, 8000, at(11, 19))))
        // To the øre is better still
        assertEquals(2L, clear(31300, purchase(1, 31284, at(11, 19)), purchase(2, 31300, at(11, 18))))
        assertNull(clear(31300, purchase(1, 31284, at(11, 19)), purchase(2, 31290, at(11, 18))))
        assertNull(clear(31300, purchase(1, 31284, at(11, 1))))
    }

    @Test fun unclearMatchesAsk() {
        // Two that fit equally well
        val two = arrayOf(purchase(1, 20000, at(11, 19)), purchase(2, 20000, at(11, 18)))
        assertNull(clear(10000, *two))
        assertEquals(listOf(1L, 2L), candidates(10000, *two))
        // A round sum that happens to be a quarter
        assertNull(clear(10000, purchase(1, 40000, at(11, 19))))
        assertEquals(listOf(1L), candidates(10000, purchase(1, 40000, at(11, 19))))
        // Half in whole kroner, or a round sum close to all of it
        assertNull(clear(6200, purchase(1, 12456, at(11, 19))))
        assertEquals(listOf(1L), candidates(6200, purchase(1, 12456, at(11, 19))))
        assertNull(clear(15000, purchase(1, 14960, at(11, 19))))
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

    @Test fun notEveryoneOwesTheSame() {
        val pizza = purchase(1, 60000, at(11, 19))
        val other = purchase(2, 7777, at(11, 20, 9))
        val ola = vipps(3, 20500, at(11, 19, 15), 1)
        // Suggested, but not taken for granted, whether or not it is marked as shared
        for (p in listOf(pizza, pizza.copy(shares = 3))) for (amount in listOf(15000L, 18000L, 19300L, 22000L)) {
            assertNull(clear(amount, p, other, ola))
            assertEquals(listOf(1L), candidates(amount, p, other, ola))
            val asked = received(vipps(99, amount, now), Ledger(listOf(p, other, ola)), false)
            assertTrue(asked.askLink && asked.status == Status.EXCLUDED)
            val l = Ledger(listOf(p, other, ola)).let { Ledger(it.txs + it.paying(asked, p).copy(askLink = false, status = Status.COUNTED)) }
            assertEquals(60000L - 20500 - amount, l.cost(p))
        }
        // The same as the first one paid, or what is left of an equal share, is clear
        assertEquals(1L, clear(20500, pizza, other, ola))
        assertEquals(1L, clear(19500, pizza.copy(shares = 3), other, ola))
        // Not when nobody else has paid, all have, or it was a refund
        assertEquals(emptyList<Long>(), candidates(18000, pizza, other))
        assertEquals(emptyList<Long>(), candidates(18000, pizza.copy(shares = 3), other, ola, vipps(4, 20000, at(11, 19, 16), 1)))
        assertEquals(emptyList<Long>(), candidates(18000, pizza, other, ola.copy(text = "Refusjon fra Shop1")))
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
        // Without its purchase it is not known what it is for, which is no gain
        val gone = Ledger(listOf(dinner.copy(status = Status.IGNORED), back))
        assertEquals(listOf(2L), unexplainedGifts(settings, gone, 0).map { it.id })
        assertEquals(0L, snapshot(settings, Ledger(listOf(dinner.copy(status = Status.IGNORED), back)), now).spent)
    }

    @Test fun moreThanItCostIsNoGain() {
        val s = Settings(budgets = mapOf("2026-11" to 3_000_000L), startDay = LocalDate.of(2026, 11, 1).toEpochDay())
        val dinner = purchase(1, 30000, at(11, 5))
        val l = Ledger(listOf(dinner, vipps(2, 20000, at(11, 6), 1), vipps(3, 50000, at(11, 7), 1)))
        assertEquals(0L, snapshot(s, l, now).spent)
        assertEquals(0L, l.cost(dinner))
        assertEquals(listOf(20000L to 0L, 10000L to 40000L), l.txs.drop(1).map { l.share(it, dinner) to l.leftOver(it) })
        assertEquals(0L, deltas(s, l, now, YearMonth.of(2026, 11)).sumOf { it.spent })
    }

    @Test fun oneCanPayBackSeveral() {
        val s = Settings(budgets = mapOf("2026-10" to 3_000_000L), startDay = LocalDate.of(2026, 10, 1).toEpochDay(), carryOver = false)
        val (a, b, c) = listOf(purchase(1, 20000, at(10, 31)), purchase(2, 15000, at(11, 5)), purchase(3, 9000, at(11, 6)))
        val back = vipps(4, 35000, at(11, 7), 1)
        fun of(vararg txs: Tx) = Ledger(txs.toList())
        // Too much for the first, so the second is added to it
        assertEquals(15000L, of(a, b, c, back).leftOver(back))
        val both = of(a, b, c, back).paying(back, b)
        assertEquals(listOf(1L, 2L), both.purchases)
        val l = of(a, b, c, both)
        assertEquals(listOf(0L, 0L, 9000L), listOf(a, b, c).map(l::cost))
        assertEquals(0L, l.leftOver(both))
        // Each in its own month
        assertEquals(listOf(0L, 9000L), listOf(10, 11).map { snapshot(s, l, now, YearMonth.of(2026, it)).spent })
        // Nothing is left over from one, so another is instead of it
        val small = vipps(5, 9000, at(11, 7), 1)
        assertEquals(listOf(3L), of(a, b, c, small).paying(small, c).purchases)
        // One that does not count gives nothing to spend, and one that is gone leaves its part over
        val apart = of(a.copy(status = Status.EXCLUDED), b, c, both)
        assertEquals(9000L, apart.counted.sumOf(apart::net))
        assertEquals(20000L, of(a.copy(status = Status.IGNORED), b, c, both).leftOver(both))
        assertTrue(of(a.copy(status = Status.IGNORED), b.copy(status = Status.IGNORED), both).isStranded(both))
    }

    @Test fun oneForSeveralIsDividedLikeTheyAre() {
        val (a, b) = listOf(purchase(1, 40000, at(11, 1)), purchase(2, 30000, at(11, 2)))
        val half = vipps(3, 35000, at(11, 3)).payingBack(listOf(1, 2))
        fun costs(vararg txs: Tx) = Ledger(txs.toList()).let { l -> txs.filter { !it.incoming }.map(l::cost) }
        // Half of both
        assertEquals(listOf(20000L, 15000L), costs(a, b, half))
        // Half of one that is shared, and all of the other
        assertEquals(listOf(20000L, 0L), costs(a.copy(shares = 2), b, half.copy(amount = 50000)))
        // Those for only one of them come first
        assertEquals(listOf(0L, 5000L), costs(a, b, half.copy(id = 4, amount = 25000), vipps(5, 40000, at(11, 4), 1)))
        // Every øre is somewhere
        assertEquals(70000L - 33333, costs(a, b, half.copy(amount = 33333)).sum())
    }

    @Test fun findsWhatItIsForTogether() {
        val all = listOf(purchase(1, 20150, at(11, 15)), purchase(2, 14990, at(11, 16)), purchase(3, 8120, at(11, 17)))
        fun found(amount: Long, vararg more: Tx) = together(vipps(9, amount, at(11, 18)), Ledger(all + more))?.let { t -> t.purchases.map { it.id }.sorted() to t.isHalf }
        assertEquals(listOf(1L, 2L) to false, found(35140))
        assertEquals(listOf(1L, 2L, 3L) to false, found(43260))
        assertEquals(listOf(1L, 2L) to true, found(17570))
        assertNull(found(35100))
        // Not when it could be others as well, or they are from long ago
        assertNull(found(35140, purchase(4, 14990, at(11, 14))))
        assertNull(together(vipps(9, 35140, at(12, 18)), Ledger(all)))
    }

    @Test fun paybacksAreShownWithThePurchase() {
        val dinner = purchase(1, 40000, at(10, 31))
        val back = vipps(2, 20000, at(11, 2), 1)
        val bank = vipps(3, 20000, at(11, 2)).copy(source = BULDER, status = Status.DUPLICATE, duplicateOf = 2)
        val gift = vipps(4, 5000, at(11, 3))
        val l = Ledger(listOf(dinner, back, bank, gift, bank.copy(id = 5, duplicateOf = 4)))
        assertEquals(listOf(2L, 3L, 5L), l.txs.filter(l::isMerged).map { it.id })
        // On its own again when unlinked, or when the purchase is gone. The other report of it is still not
        assertEquals(listOf(3L), Ledger(listOf(dinner, back.copy(linkedTo = null), bank)).run { txs.filter(::isMerged).map { it.id } })
        assertEquals(listOf(3L), Ledger(listOf(dinner.copy(status = Status.IGNORED), back, bank)).run { txs.filter(::isMerged).map { it.id } })
    }

    @Test fun duplicatesAreShownWithTheOriginal() {
        val shop = purchase(1, 6280, at(11, 5), payee = "EXTRA BRYGGEN")
        val vipps = purchase(2, 6280, at(11, 5, 12, 1), Status.DUPLICATE, payee = "Extra Bryggen").copy(source = VIPPS, duplicateOf = 1)
        val l = Ledger(listOf(shop, vipps))
        assertEquals(listOf(1L), l.txs.filterNot(l::isMerged).map { it.id })
        assertEquals(listOf(vipps), l.reports(shop))
        // On its own when the user says it is another payment, or when there is no original
        val own = Ledger(listOf(shop, vipps.copy(status = Status.COUNTED)))
        assertEquals(0, own.txs.count(own::isMerged))
        assertEquals(emptyList<Tx>(), own.reports(shop))
        assertEquals(false, Ledger(listOf(vipps)).isMerged(vipps))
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
        // One chain, whatever the bank calls it. A tap on it searches for the name, so that must be in all of them
        val rema = listOf("Rema 1000 Torget", "REMA Havna", "Rema 1000 Bryggen", "BK 1234 Storgata", "Burger King Torget").mapIndexed { i, n -> purchase(i + 1L, 1000, now, payee = n) }
        assertEquals(setOf("Rema" to 3, "BK 1234 Storgata" to 1, "Burger King Torget" to 1), shopTotals(rema, Ledger(rema)).map { it.name to it.count }.toSet())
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

class SavingsTest {
    private var id = 0L
    private var balance = 1_000_000L
    private val txs = mutableListOf<Tx>()
    private val today = LocalDate.of(2026, 11, 20)

    private fun kr(ore: Long) = "%d,%02d kr".format(ore / 100, ore % 100)
    private fun buy(amount: Long, day: Int, payee: String = "Butikk$id", hour: Int = 12): Tx {
        balance -= amount
        return Tx(++id, at(11, day, hour), amount, false, payee, BULDER, "Bulder", "${kr(amount)} (${kr(balance)} igjen)\n$payee", "b$id", Status.COUNTED).also { txs += it }
    }
    private fun roundUp(tx: Tx, step: Long = 1000) { balance -= (step - tx.amount % step) % step }
    private fun gaps() = missedPayments(txs, emptySet(), 0).map { it.amount }
    private fun asked(s: Settings = Settings()) = paidFromSavings(s, Ledger(txs), 0, today).map { it.purchase.payee to it.moved }

    @Test fun roundingUpIsNotMissing() {
        // Right away, or together after a few days
        val all = listOf(12_340L, 8_990L, 30_000L, 4_560L, 23_170L, 9_920L, 15_550L).mapIndexed { i, a -> buy(a, i + 1).also { if (i !in 3..4) roundUp(it) } }
        roundUp(all[3])
        roundUp(all[4])
        buy(5_000, 9)
        assertEquals(emptyList<Long>(), gaps())
        // What is really missing is still found, and without the rounding
        roundUp(buy(6_780, 10))
        balance -= 41_200
        buy(5_000, 11)
        assertEquals(listOf(41_200L), gaps())
    }

    @Test fun aLargeAmountDoesNotHideTheNextRounding() {
        val all = listOf(12_340L, 8_990L, 24_560L).mapIndexed { i, a -> buy(a, i + 1).also(::roundUp) }
        assertEquals(3, all.size)
        // Only one of those from this day has been rounded up when the money comes
        roundUp(buy(33_330, 5))
        val late = buy(44_410, 5, hour = 13)
        balance += 300_000
        val sofa = buy(299_000, 5, "Sofabutikken", hour = 14)
        roundUp(late)
        buy(5_000, 6)
        roundUp(sofa)
        buy(5_000, 7)
        assertEquals(emptyList<Long>(), gaps())
        assertEquals(listOf("Sofabutikken" to 300_000L), asked())
    }

    @Test fun roundingUpToOtherSteps() {
        listOf(12_340L, 8_990L, 24_560L, 13_170L).forEachIndexed { i, a -> roundUp(buy(a, i + 1), 10_000) }
        buy(5_000, 9)
        assertEquals(emptyList<Long>(), gaps())
    }

    @Test fun aSmallAmountIsNotJustAnyRounding() {
        buy(12_340, 1)
        balance -= 550
        buy(5_000, 2)
        assertEquals(listOf(550L), gaps())
    }

    @Test fun moneyInIsSeenThroughTheRounding() {
        val shop = buy(12_340, 1)
        roundUp(shop)
        balance += 8_000
        val note = Note(BULDER, "Bulder", "in", at(11, 2), "80,00 kr (${kr(balance)} igjen)", "Ola")
        assertEquals(true, ingest(note, Settings(), txs)!!.tx.incoming)
        balance -= 16_000
        assertEquals(false, ingest(note.copy(title = "80,00 kr (${kr(balance)} igjen)"), Settings(), txs)!!.tx.incoming)
    }

    @Test fun asksAboutWhatSavingsPaid() {
        roundUp(buy(12_340, 1))
        roundUp(buy(23_450, 2))
        balance += 500_000
        val tablet = buy(489_000, 3, "Nettbrettbutikken")
        roundUp(buy(5_550, 4))
        buy(5_000, 5)
        assertEquals(listOf("Nettbrettbutikken" to 500_000L), asked())
        assertEquals(emptyList<Long>(), gaps())
        // Answered either way, it is not asked again, and not about another one instead
        buy(480_000, 5, "Noe annet")
        assertEquals(emptyList<Any>(), asked(Settings(notFromSavings = setOf(tablet.id))))
        txs.replaceAll { if (it.id == tablet.id) it.copy(status = Status.EXCLUDED) else it }
        assertEquals(emptyList<Any>(), asked())
    }

    @Test fun moneyMovedAfterwardsAndSeveral() {
        buy(5_000, 1)
        buy(120_000, 2, "Flyselskapet")
        balance += 120_000
        buy(5_000, 3)
        balance += 80_000
        buy(75_000, 4, "Verkstedet")
        assertEquals(listOf("Flyselskapet" to 120_000L, "Verkstedet" to 80_000L), asked())
    }

    @Test fun otherMoneyInIsNotSavings() {
        // Too little, far more, or too small to matter
        buy(5_000, 1)
        balance += 100_000
        buy(120_000, 2)
        balance += 300_000
        buy(110_000, 8)
        balance += 40_000
        buy(37_000, 14)
        assertEquals(emptyList<Any>(), asked())
        // Vipps explains it, and rent has its place in the budget
        txs += vipps(++id, 90_000, at(11, 15))
        balance += 90_000
        buy(90_000, 16)
        balance += 200_000
        buy(200_000, 18, "Utleier")
        assertEquals(listOf("Utleier" to 200_000L), asked())
        assertEquals(emptyList<Any>(), asked(Settings(recurring = listOf(Recurring(1, Shops.key("Utleier"), "Rent", 200_000, Period.MONTH, LocalDate.of(2026, 11, 18).toEpochDay())))))
    }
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
            payments = listOf(txs[0].copy(category = "home", parts = listOf(Part("alcohol", 5)), months = 6)),
        )
        assertEquals(sorted, Backup.decode(sorted.encode()))
    }

    @Test fun table() {
        val lines = csv(Ledger(txs)).removePrefix("\uFEFF").trim().split("\r\n")
        assertEquals(3, lines.size)
        assertEquals("2026-11-01;12:00;\"'=Kafé; \"\"Ny\"\"\";-400,50;yes;200,25;\"\";\"Bulder\";\"\";\"Eating out\";\"\";", lines[1])
        assertEquals("2026-11-02;12:00;\"Kari\";200,25;yes;;\"'=Kafé; \"\"Ny\"\"\";\"Vipps\";\"\";\"\";\"\";", lines[2])
    }
}
