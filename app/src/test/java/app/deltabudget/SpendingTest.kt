package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class SpendingTest {
    @Test fun limitsThatAreNearlyUsedUp() {
        val month = java.time.YearMonth.of(2026, 12)
        val cs = listOf("a", "b", "c", "d").map { Category(it, it, "").let { c -> if (it == "d") c else c.withLimit(month, 1000) } }
        val spent = Breakdown(listOf("a" to 899L, "b" to 900L, "c" to 1500L, "d" to 9000L).map { (id, t) -> CategoryTotal(id, t, emptyList()) }, emptyList())
        assertEquals(listOf("c" to 1500L, "b" to 900L), nearLimits(Settings(categories = cs), spent, month).map { (c, t) -> c.id to t })
    }

    private val nov = YearMonth.of(2026, 11)
    private val base = Settings(budgets = mapOf("2026-08" to 3_000_000L), startDay = LocalDate.of(2026, 8, 1).toEpochDay(), carryOver = false)

    private fun at(month: Int, day: Int, hour: Int = 12) =
        LocalDateTime.of(2026, month, day, hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun buy(id: Long, payee: String, amount: Long, time: Long = at(11, 10), vararg parts: Part) =
        Tx(id, time, amount, false, payee, BULDER, "Bulder", "", "$id", Status.COUNTED, parts = parts.toList())

    private fun get(id: Long, amount: Long, linkedTo: Long? = null, text: String = "", payee: String = "Kari", time: Long = at(11, 11)) =
        Tx(id, time, amount, true, payee, VIPPS, "Vipps", text, "$id", Status.COUNTED, linkedTo = linkedTo)

    private fun totals(vararg txs: Tx, settings: Settings = base): Map<String?, Long> = down(settings, txs.toList()).categories.associate { it.id to it.total }

    private fun down(settings: Settings, txs: List<Tx>, month: YearMonth = nov): Breakdown {
        val ledger = Ledger(txs)
        val b = breakdown(bills(settings, ledger, at(11, 20).toDate(), ZoneId.systemDefault()), Categorizer(settings, ledger), settings.window(month))
        // Whatever the payments, the breakdown is of what the budget says was spent.
        assertEquals(snapshot(settings, ledger, at(11, 20), month).spent, b.total)
        return b
    }

    @Test fun ownChoiceThenLearnedThenBuiltIn() {
        val kiwi = buy(1, "KIWI 505", 100)
        assertEquals(mapOf<String?, Long>("groceries" to 100), totals(kiwi))
        val learned = base.withShopRule("kiwi", "fun")
        assertEquals(mapOf<String?, Long>("fun" to 100), totals(kiwi, settings = learned))
        assertEquals(mapOf<String?, Long>("gifts" to 100), totals(kiwi.copy(category = "gifts"), settings = learned))
        assertEquals(mapOf<String?, Long>(null to 100), totals(buy(1, "Nabolaget", 100)))
    }

    @Test fun anotherReportCanNameTheShop() {
        val vague = buy(1, "Bulder", 100)
        val copy = buy(2, "KIWI", 100).copy(source = WALLET, status = Status.DUPLICATE, duplicateOf = 1)
        assertEquals(mapOf<String?, Long>("groceries" to 100), totals(vague, copy))
        val ledger = Ledger(listOf(vague, copy))
        assertEquals("kiwi", Categorizer(base, ledger).shop(vague))
        assertNull(Categorizer(base, Ledger(listOf(vague))).shop(vague))
    }

    @Test fun splitsLeaveTheRest() {
        val tx = buy(1, "KIWI", 50_000)
        val split = tx.withPart("alcohol", 8_490)!!
        assertEquals(mapOf<String?, Long>("groceries" to 41_510, "alcohol" to 8_490), totals(split))
        assertEquals(listOf(Part("alcohol", 10_000)), split.withPart("alcohol", 1_510)!!.parts)
        assertNull(split.withPart("gifts", 41_511))
        assertEquals(mapOf<String?, Long>("gifts" to 41_510, "alcohol" to 8_490), totals(split.withPart("gifts", 41_510)!!))
        // All of it is not a split
        assertEquals(tx.copy(category = "gifts"), tx.withPart("gifts", 50_000))
        assertNull(tx.withPart("gifts", 0))
        assertEquals(emptyList<Part>(), split.copy(amount = 8_000).withValidParts().parts)
        assertEquals(emptyList<Part>(), split.copy(incoming = true).withValidParts().parts)
        assertEquals(split, split.withValidParts())
    }

    @Test fun paybacksComeOffEveryPart() {
        val dinner = buy(1, "Napoli Pizza", 40_000, parts = arrayOf(Part("alcohol", 10_000)))
        assertEquals(mapOf<String?, Long>("eating" to 15_000, "alcohol" to 5_000), totals(dinner, get(2, 20_000, 1)))
        // Three thirds that do not divide evenly still add up
        val odd = buy(1, "KIWI", 300, parts = arrayOf(Part("alcohol", 100), Part("gifts", 100)))
        assertEquals(200L, totals(odd, get(2, 100, 1)).values.sum())
        // In the month of the purchase, not of the payback
        assertEquals(20_000L, down(base, listOf(dinner.copy(time = at(10, 31)), get(2, 20_000, 1)), YearMonth.of(2026, 10)).total)
        assertEquals(0L, down(base, listOf(dinner.copy(time = at(10, 31)), get(2, 20_000, 1))).total)
    }

    @Test fun refundsAndOtherMoney() {
        val b = down(base, listOf(buy(1, "Zalando", 50_000), get(2, 20_000, text = "Refusjon", payee = "Zalando"), get(3, 5_000)))
        assertEquals(30_000L, b["clothes"]?.total)
        assertEquals(-5_000L, b.receivedTotal)
        assertEquals(listOf(3L), b.received.map { it.id })
        // Unless the user says what it was for
        assertEquals(25_000L, down(base, listOf(buy(1, "Zalando", 30_000), get(3, 5_000).copy(category = "clothes")))["clothes"]?.total)
    }

    @Test fun addsUpWithAnyMonth() {
        val txs = listOf(buy(1, "KIWI", 100, at(10, 24)), buy(2, "KIWI", 200, at(11, 24)), buy(3, "Oda", 400, at(11, 25)), buy(4, "X", 800).copy(status = Status.EXCLUDED))
        val payday = base.copy(monthStart = 25)
        assertEquals(200L, down(payday, txs, YearMonth.of(2026, 10)).total)
        assertEquals(400L, down(payday, txs).total)
        // Installed in the middle of the month
        assertEquals(400L, down(base.copy(startDay = LocalDate.of(2026, 11, 25).toEpochDay()), txs).total)
        assertEquals(0L, down(base.copy(startDay = LocalDate.of(2026, 11, 25).toEpochDay()), txs, YearMonth.of(2026, 10)).total)
    }

    @Test fun removedCategoriesMove() {
        val split = buy(1, "KIWI", 500, parts = arrayOf(Part("alcohol", 200)))
        val merged = base.withoutCategory("alcohol", "eating").withoutCategory("eating", "groceries")
        assertEquals(mapOf<String?, Long>("groceries" to 500), totals(split, settings = merged))
        assertEquals(mapOf<String?, Long>("groceries" to 100), totals(buy(1, "Vinmonopolet", 100), settings = merged))
        assertEquals(mapOf<String?, Long>(null to 200, "groceries" to 300), totals(split, settings = base.withoutCategory("alcohol", null)))
        assertEquals(DEFAULT_CATEGORIES.size - 2, merged.categories.size)
    }

    @Test fun usualIsUpToTheSameDay() {
        val txs = listOf(
            buy(1, "KIWI", 30_000, at(10, 5)), buy(2, "KIWI", 90_000, at(10, 25)), buy(3, "KIWI", 10_000, at(9, 5)), buy(4, "KIWI", 5_000, at(8, 30)),
        )
        val ledger = Ledger(txs)
        val c = Categorizer(base, ledger)
        val u = usual(base, ledger, c, at(11, 10), nov)!!
        assertEquals(3, u.months)
        assertEquals(40_000L / 3, u["groceries"])
        assertEquals(135_000L / 3, usual(base, ledger, c, at(12, 3), nov)!!["groceries"])
        assertEquals(0L, u["fun"])
        // The month of installation is not a whole one
        val late = base.copy(startDay = LocalDate.of(2026, 10, 2).toEpochDay())
        assertNull(usual(late, ledger, c, at(11, 10), nov))
        assertEquals(1, usual(late.copy(startDay = LocalDate.of(2026, 10, 1).toEpochDay()), ledger, c, at(11, 10), nov)?.months)
        assertNull(notable(104_000, 100_000))
        assertNull(notable(4_000, 0))
        assertEquals(-20_000L, notable(80_000, 100_000))
    }

    @Test fun sums() {
        mapOf("45+39,90" to 8_490L, "84,90" to 8_490L, " 45 + " to 4_500L, "1 000+1" to 100_100L).forEach { (s, v) -> assertEquals(s, v, parseSum(s)) }
        listOf("", "+", "45+x", "0", "+5", "45++3").forEach { assertNull(it, parseSum(it)) }
    }

    @Test fun unsortedShops() {
        val txs = listOf(
            buy(1, "Nabolaget 1", 100), buy(2, "NABOLAGET 2", 300), buy(3, "Payment", 250), buy(4, "Payment", 50), buy(5, "KIWI", 999),
            buy(6, "Ukjent", 500, parts = arrayOf(Part("gifts", 450))), buy(7, "Ferdig", 500, parts = arrayOf(Part("gifts", 500))),
        )
        val u = Categorizer(base, Ledger(txs)).unsorted()
        assertEquals(listOf(400L, 250L, 50L, 50L), u.map { it.total })
        assertEquals(listOf(true, false), u.take(2).map { it.isShop })
        assertEquals(2, u[0].txs.size)
    }

    @Test fun suggestsWhatWasSplitBefore() {
        val kiwi = buy(1, "KIWI", 500)
        fun next(vararg more: Tx, of: Tx = kiwi) = Categorizer(base, Ledger(listOf(of) + more)).splitOut(of)?.id
        assertEquals("alcohol", next())
        assertEquals("gifts", next(buy(2, "KIWI 7", 500, parts = arrayOf(Part("gifts", 5))), buy(3, "Oda", 500, parts = arrayOf(Part("fun", 5))), buy(4, "Oda", 500, parts = arrayOf(Part("fun", 5)))))
        assertEquals("groceries", next(of = buy(1, "Vinmonopolet", 500)))
        assertEquals("groceries", Categorizer(base, Ledger(listOf(kiwi))).likely.first().id)
    }

    @Test fun export() {
        val rows = csv(Ledger(listOf(buy(1, "KIWI", 500, parts = arrayOf(Part("alcohol", 200))).copy(months = 6), get(2, 100)))).trim().split("\r\n")
        assertEquals("\"Groceries\";\"Groceries 3,00 + Alcohol 2,00\";6", rows[1].split(';').takeLast(3).joinToString(";"))
        assertEquals("\"\";\"\";", rows[2].split(';').takeLast(3).joinToString(";"))
    }
}
