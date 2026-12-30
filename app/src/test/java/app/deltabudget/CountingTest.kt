package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class CountingTest {
    private val today = LocalDate.of(2026, 11, 20)
    private val base = Settings(budgets = mapOf("2026-08" to 3_000_000L), startDay = LocalDate.of(2026, 8, 1).toEpochDay())

    private fun at(month: Int, day: Int) = LocalDateTime.of(2026, month, day, 12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun Settings.with(id: String, paid: Boolean = true, received: Boolean? = null) =
        copy(categories = categories.map { if (it.id == id) it.copy(countPaid = paid, countReceived = received) else it })

    private fun buy(id: Long, payee: String, time: Long = at(11, 10), status: Status = Status.COUNTED, category: String? = null, vararg parts: Part) =
        Tx(id, time, 10_000, false, payee, BULDER, "Bulder", "", "$id", status, category = category, parts = parts.toList())

    private fun get(id: Long, category: String? = null, status: Status = Status.EXCLUDED, linkedTo: Long? = null) =
        Tx(id, at(11, 11), 5_000, true, "Kari", VIPPS, "Vipps", "", "$id", status, category = category, linkedTo = linkedTo, askLink = status == Status.EXCLUDED)

    /** What changes, when both the settings and the payments can. */
    private fun changes(old: Settings, new: Settings, before: List<Tx>, after: List<Tx> = before, also: Long? = null) =
        recounted(Categorizer(old, Ledger(before)), Categorizer(new, Ledger(after)), new.monthStart(today), also).associate { it.id to it.status }

    @Test fun whatIsPaidAndReceivedIsChosenApart() {
        val txs = listOf(buy(1, "KIWI"), get(2, "groceries"), buy(3, "Odeon"))
        assertEquals(mapOf(1L to Status.EXCLUDED), changes(base, base.with("groceries", paid = false), txs))
        assertEquals(mapOf(2L to Status.COUNTED), changes(base, base.with("groceries", received = true), txs))
        assertEquals(mapOf(1L to Status.EXCLUDED, 2L to Status.COUNTED), changes(base, base.with("groceries", false, true), txs))
        // It is answered, so it is not asked about
        val then = Ledger(txs).recounted(base, base.with("groceries", received = true), today)
        assertFalse(then.txs.first { it.id == 2L }.askLink)
        assertEquals(15_000L, then.counted.sumOf(then::net))
        // And back again
        val off = base.with("groceries", false, true)
        val now = Ledger(txs).recounted(base, off, today)
        assertEquals(mapOf(1L to Status.COUNTED, 2L to Status.EXCLUDED), changes(off, base, now.txs))
        // Off for what is received, also when the settings count all of it
        val gifts = base.copy(countGifts = true)
        assertEquals(mapOf(2L to Status.EXCLUDED), changes(gifts, gifts.with("groceries", received = false), listOf(get(2, "groceries", Status.COUNTED))))
    }

    @Test fun earlierMonthsAndOwnChoicesStay() {
        val off = base.with("groceries", paid = false)
        val txs = listOf(buy(1, "KIWI", at(10, 31)), buy(2, "KIWI"), buy(3, "Oda", status = Status.IGNORED), buy(4, "Oda", status = Status.DUPLICATE))
        assertEquals(mapOf(2L to Status.EXCLUDED), changes(base, off, txs))
        // Counted by the user even so, and nothing about its category changes
        assertEquals(emptyMap<Long, Status>(), changes(off, off, listOf(buy(2, "KIWI", status = Status.EXCLUDED)), listOf(buy(2, "KIWI")), also = 2))
        assertEquals(emptyMap<Long, Status>(), changes(off, off.withCategory(off.categories[0].copy(hidden = true)), listOf(buy(2, "KIWI"))))
        // An exclusion goes before the category
        val ruled = off.copy(rules = listOf(Rule("KIWI")))
        assertEquals(emptyMap<Long, Status>(), changes(ruled, base.copy(rules = ruled.rules), listOf(buy(2, "KIWI", status = Status.EXCLUDED))))
    }

    @Test fun followsThePaymentIntoAndOutOfACategory() {
        val off = base.with("fun", paid = false, received = true)
        fun moved(old: Tx, new: Tx) = changes(off, off, listOf(old), listOf(new), also = old.id)[old.id]
        val old = buy(1, "KIWI", at(9, 1))
        assertEquals(Status.EXCLUDED, moved(old, old.copy(category = "fun")))
        assertEquals(Status.COUNTED, moved(old.copy(category = "fun", status = Status.EXCLUDED), old.copy(status = Status.EXCLUDED)))
        assertEquals(Status.COUNTED, moved(get(2), get(2, "fun")))
        assertNull(moved(get(2), get(2, "home")))
        // New ones, those that were not clear, and those another app can name
        assertEquals(mapOf(1L to Status.EXCLUDED), changes(off, off, emptyList(), listOf(buy(1, "Odeon"), buy(2, "KIWI"))))
        assertEquals(mapOf(1L to Status.EXCLUDED), changes(off, off, listOf(buy(1, "Odeon", status = Status.REVIEW)), listOf(buy(1, "Odeon"))))
        val named = buy(2, "Odeon", status = Status.DUPLICATE).copy(source = VIPPS, duplicateOf = 1)
        assertEquals(mapOf(1L to Status.EXCLUDED), changes(off, off, listOf(buy(1, "Bulder")), listOf(buy(1, "Bulder"), named)))
        // All payments to a shop
        assertEquals(mapOf(1L to Status.EXCLUDED, 2L to Status.EXCLUDED), changes(off, off.withShopRule("nabolaget", "fun"), listOf(buy(1, "Nabolaget"), buy(2, "Nabolaget"))))
    }

    @Test fun splitAndPaidBack() {
        val off = base.with("fun", paid = false, received = false)
        // Some of it is to count, so all of it does
        assertEquals(emptyMap<Long, Status>(), changes(base, off, listOf(buy(1, "KIWI", parts = arrayOf(Part("fun", 4_000))))))
        assertEquals(mapOf(1L to Status.EXCLUDED), changes(base, off, listOf(buy(1, "Odeon", parts = arrayOf(Part("fun", 4_000))))))
        // What pays back a purchase follows the purchase
        val txs = listOf(buy(1, "KIWI"), get(2, "fun", Status.COUNTED, linkedTo = 1))
        assertEquals(emptyMap<Long, Status>(), changes(base, off, txs))
        val dinner = Ledger(listOf(buy(1, "Odeon"), get(2, null, Status.COUNTED, linkedTo = 1))).recounted(base, off, today)
        assertEquals(0L, dinner.counted.sumOf(dinner::net))
    }

    @Test fun recurringPaymentsAreNotSetAsideForNothing() {
        val rent = Recurring(1, "utleier", "Utleier", 800_000, Period.MONTH, LocalDate.of(2026, 12, 1).toEpochDay(), category = "home", auto = true)
        val s = base.copy(recurring = listOf(rent))
        val off = s.with("home", paid = false)
        fun due(s: Settings) = due(s, Ledger(emptyList()), Categorizer(s, Ledger(emptyList())), today).single()
        assertTrue(due(s).counts)
        assertFalse(due(off).counts)
        assertFalse(off.canInclude(due(off), YearMonth.of(2026, 11)))
        // Neither when the app adds it by itself
        fun added(s: Settings) = plan(s, Ledger(emptyList()), LocalDate.of(2026, 12, 1)).new.single().status
        assertEquals(listOf(Status.COUNTED, Status.EXCLUDED), listOf(added(s), added(off)))
    }

    @Test fun choicesAreKeptInBackups() {
        val b = Backup(Backup.FORMAT, base.with("fun", false, true), emptyList())
        assertEquals(b, Backup.decode(b.encode()))
    }
}
