package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.random.Random

class IngestTest {
    private val txs = mutableListOf<Tx>()
    private var settings = Settings()

    private fun post(pkg: String, body: String, minute: Int, key: String = "$pkg$minute", title: String = ""): Status? {
        val r = ingest(Note(pkg, pkg, key, minute * 60_000L, title, body), settings, txs) ?: return null
        r.exclude?.let { id -> txs.replaceAll { if (it.id == id) it.copy(status = Status.EXCLUDED) else it } }
        txs += r.tx.copy(id = txs.size + 1L)
        return r.tx.status
    }

    @Test fun samePaymentFromSeveralAppsCountsOnce() {
        assertEquals(Status.COUNTED, post(WALLET, "NOK 50.00 with Visa", 0, title = "Kiwi"))
        assertEquals(Status.DUPLICATE, post("bank", "Du brukte 50 kr hos Kiwi", 1))
        assertEquals(Status.COUNTED, post("bank", "Du brukte 50 kr hos Kiwi", 30))
    }

    @Test fun twoEqualPurchasesCountTwice() {
        assertEquals(Status.COUNTED, post("bank", "Du brukte 50 kr hos Kiwi", 0))
        assertEquals(Status.COUNTED, post("bank", "Du brukte 50 kr hos Kiwi", 2))
        assertEquals(Status.DUPLICATE, post(WALLET, "NOK 50.00", 2, title = "Kiwi"))
        assertEquals(Status.DUPLICATE, post(WALLET, "NOK 50.00", 3, title = "Kiwi"))
        assertEquals(Status.COUNTED, post(WALLET, "NOK 50.00", 4, title = "Kiwi"))
    }

    @Test fun repostsAreIgnored() {
        assertEquals(Status.COUNTED, post("bank", "Du brukte 50 kr", 0, "a"))
        assertNull(post("bank", "Du brukte 50 kr", 0, "a"))
        assertEquals(Status.COUNTED, post("bank", "Du brukte 50 kr", 5, "a"))
    }

    @Test fun vippsShareCountsWhicheverAppIsFirst() {
        post("bank", "Du brukte 125 kr hos Kiwi", -60)
        post("bank", "Du brukte 90 kr hos Oda", -50)
        assertEquals(Status.EXCLUDED, post("bank", "125 kr satt inn på konto", 0))
        assertEquals(Status.COUNTED, post(VIPPS, "Kari sendte deg 125 kr", 1))
        assertEquals(1L, txs.last().linkedTo)
        assertEquals(Status.COUNTED, post(VIPPS, "Ola sendte deg 90 kr", 20))
        assertEquals(Status.DUPLICATE, post("bank", "90 kr satt inn på konto", 21))
    }

    @Test fun giftsDoNotCount() {
        assertEquals(Status.COUNTED, post("bank", "Du brukte 300 kr hos Kiwi", 0))
        // Nothing costs as much, so it is told of and left out, also when the bank reports it too
        assertEquals(Status.EXCLUDED, post(VIPPS, "Kari sendte deg 2 000 kr", 10))
        assertEquals(Status.DUPLICATE, post("bank", "2 000 kr satt inn på konto", 11))
        // Could be for the purchase, but is not sure to be
        assertEquals(Status.EXCLUDED, post(VIPPS, "Ola sendte deg 100 kr", 20))
        fun asked(s: Settings = settings, since: Long = 0) = unexplainedGifts(s, Ledger(txs), since).map { it.amount }
        assertEquals(listOf(10_000L, 200_000L), asked())
        assertEquals(30_000L, Ledger(txs).counted.sumOf(Tx::net))
        // Not those from long ago, or that a rule leaves out
        assertEquals(listOf(10_000L), asked(since = 15 * 60_000L))
        assertEquals(listOf(200_000L), asked(Settings(rules = listOf(Rule("Ola")))))
        // Marked as paid back, it counts
        val back = txs.first { it.amount == 10_000L }.copy(linkedTo = 1, askLink = false, status = Status.COUNTED)
        assertEquals(20_000L, Ledger(txs.map { if (it.id == back.id) back else it }).let { l -> l.counted.sumOf(l::net) })
        settings = Settings(countGifts = true)
        assertEquals(Status.COUNTED, post(VIPPS, "Kari sendte deg 2 000 kr", 100))
        assertEquals(false, txs.last().askLink)
    }

    @Test fun refundsFollowWhatTheyRefund() {
        fun refund(shop: String, kr: String, minute: Int) = post("bank", "$kr kr refundert fra $shop", minute)
        assertEquals(Status.COUNTED, post("bank", "Du brukte 500 kr hos Zalando", 0))
        assertEquals(Status.COUNTED, post("bank", "Du brukte 300 kr hos Oda", 5))
        // Part of it
        assertEquals(Status.COUNTED, refund("Zalando", "200", 1000))
        assertEquals(1L, txs.last().linkedTo)
        // No more than is left of it, and nothing for what the app does not know of, such as tax
        assertEquals(Status.EXCLUDED, refund("Zalando", "400", 2000))
        assertEquals(Status.EXCLUDED, post("bank", "Skatteetaten: 9 000 kr tilbakebetalt", 3000))
        assertEquals(60_000L, Ledger(txs).counted.sumOf(Ledger(txs)::net))
        // Paid with savings, so the refund gives nothing to spend either
        txs.replaceAll { if (it.id == 2L) it.copy(status = Status.EXCLUDED) else it }
        refund("Oda", "300", 4000)
        assertEquals(2L, txs.last().linkedTo)
        assertEquals(30_000L, Ledger(txs).counted.sumOf(Ledger(txs)::net))
        // When some count and some do not, the user is asked
        assertEquals(Status.COUNTED, post("bank", "Du brukte 900 kr hos Oda", 5000))
        assertEquals(Status.COUNTED, post("bank", "Du brukte 800 kr hos Oda", 5100))
        txs.replaceAll { if (it.amount == 80_000L) it.copy(status = Status.EXCLUDED) else it }
        assertEquals(Status.EXCLUDED, refund("Oda", "100", 6000))
        assertEquals(true, txs.last().askLink)
    }

    /** Real wording. A shop can reserve and let go several times before it takes the money. */
    @Test fun releasedReservationsCancelThePurchase() {
        fun buy(kr: Int, left: Int, second: Long, shop: String = "AUTOMATEN", key: String = "b") = at("$kr,00 kr ($left,00 kr igjen)", shop, second, key)
        fun release(kr: Int, second: Long, shop: String = "AUTOMATEN", key: String = "b") = at("+$kr,00 kr", "$shop har avsluttet reservasjon", second, key)
        // All within a minute, in the same place, and so with the same text
        assertEquals(Status.COUNTED, buy(40, 960, 0))
        assertEquals(Status.COUNTED, release(40, 5))
        assertEquals("AUTOMATEN", txs.last().payee)
        assertNull(release(40, 5))
        assertNull(release(40, 9))
        assertEquals(Status.COUNTED, buy(40, 960, 15))
        assertEquals(Status.COUNTED, release(40, 20))
        assertEquals(Status.COUNTED, buy(40, 960, 30))
        assertEquals(listOf(1L, 3L), txs.mapNotNull { it.linkedTo })
        fun spent() = Ledger(txs).let { l -> l.counted.sumOf(l::net) }
        assertEquals(4_000L, spent())
        // A pump reserves more than it takes. The balance has then gone up by as much as it cost, which is no income
        assertEquals(Status.COUNTED, buy(600, 360, 1000, "PUMPEN"))
        assertEquals(Status.COUNTED, release(600, 1100, "PUMPEN"))
        assertEquals(Status.COUNTED, buy(300, 660, 1110, "PUMPEN"))
        assertEquals(false, txs.last().incoming)
        assertEquals(34_000L, spent())
        assertEquals(emptyList<Gap>(), missedPayments(txs, emptySet(), 0))
        // Two alike, and either of them can be the one
        assertEquals(Status.COUNTED, buy(25, 600, 2000, "KIOSKEN"))
        assertEquals(Status.COUNTED, buy(25, 575, 2100, "KIOSKEN"))
        assertEquals(Status.COUNTED, release(25, 2200, "KIOSKEN"))
        assertEquals(36_500L, spent())
        // One that was never told of gives nothing to spend
        assertEquals(Status.EXCLUDED, release(75, 5000, "HOTELLET"))
        assertEquals(36_500L, spent())
    }

    private fun at(title: String, body: String, second: Long, key: String): Status? {
        val r = ingest(Note(BULDER, "Bulder", key, second * 1000, title, body), settings, txs) ?: return null
        txs += r.tx.copy(id = txs.size + 1L)
        return r.tx.status
    }

    @Test fun aNewBillIsNotAPayment() {
        // Real
        assertNull(post(BULDER, "4 321,00 kr", 0, title = "Ny eFaktura fra Utleier"))
        assertNull(post("bank", "Fjordkraft 899 kr forfaller 20.12", 1, title = "Ny eFaktura"))
        assertEquals(Status.COUNTED, post(BULDER, "NY FAKTURA AS", 2, title = "50,00 kr (100,00 kr igjen)"))
        // Said to be paid, so it is up to the user
        assertEquals(Status.REVIEW, post("bank", "899 kr er betalt", 3, title = "Ny eFaktura fra Fjordkraft"))
    }

    @Test fun moneyFromPeopleIsTheSameFromTheBank() {
        assertEquals(Status.COUNTED, post("bank", "Du brukte 125 kr hos Kiwi", 0))
        assertEquals(Status.COUNTED, post("bank", "125 kr mottatt fra Kari", 20))
        assertEquals(1L, txs.last().linkedTo)
        assertEquals(Status.EXCLUDED, post("bank", "2 000 kr mottatt fra Ola", 40))
        assertEquals(true, txs.last().askLink)
        // On Vipps as well, it is the same money
        assertEquals(Status.DUPLICATE, post(VIPPS, "Ola sendte deg 2 000 kr", 41))
        // Salary, and what has no name, is left out without asking
        assertEquals(Status.EXCLUDED, post("bank", "Lønn 35 000 kr mottatt fra Firma", 60))
        assertEquals(Status.EXCLUDED, post("bank", "700 kr satt inn på konto", 80))
        assertEquals(1, unexplainedGifts(settings, Ledger(txs), 0).size)
    }

    @Test fun vippsCanReachTheAccountDaysLater() {
        val day = 24 * 60
        settings = Settings(countOtherIncome = true)
        assertEquals(Status.EXCLUDED, post(VIPPS, "Kari Nordmann sendte deg 500 kr", 0))
        assertEquals(Status.COUNTED, post("bank", "500 kr mottatt fra Ola", day))
        assertEquals(Status.DUPLICATE, post("bank", "500 kr mottatt fra Kari", 2 * day))
        assertEquals(Status.EXCLUDED, post(VIPPS, "Kari Nordmann sendte deg 600 kr", 10 * day))
        assertEquals(Status.DUPLICATE, post("bank", "600 kr satt inn på konto", 11 * day))
        assertEquals(Status.COUNTED, post("bank", "600 kr satt inn på konto", 11 * day + 5))
    }

    /** Whatever happens, money that comes in is only what it pays back, and all pages say the same. */
    @Test fun moneyInIsNeverAGain() {
        val start = LocalDate.of(2026, 11, 1)
        val s = Settings(
            budgets = mapOf("2026-11" to 2_000_000L), startDay = start.toEpochDay(), carryOver = false,
            recurring = listOf(Recurring(1, Shops.key("Utleier"), "Rent", 700_000, Period.MONTH, start.toEpochDay(), category = "home")),
        )
        repeat(System.getenv("SEEDS")?.toInt() ?: 60) { seed ->
            val random = Random(seed)
            val known = mutableListOf<Tx>()
            repeat(60) { n ->
                val time = start.startMillis() + random.nextLong(75) * DAY_MS + n * 60_000L
                val kr = listOf(50, 100, 125, 200, 250, 500, 7000).random(random)
                val who = listOf("Kari", "Ola", "Oda", "Zalando", "Utleier").random(random)
                val (app, text) = listOf(
                    "bank" to "Du brukte $kr kr hos $who", "bank" to "Du brukte $kr kr hos $who", "bank" to "$kr kr mottatt fra $who", "bank" to "$kr kr satt inn på konto",
                    VIPPS to "$who sendte deg $kr kr", VIPPS to "$who sendte deg $kr kr", "bank" to "$kr kr refundert fra $who",
                ).random(random)
                ingest(Note(app, app, "$n", time, "", text), s, known)?.let { known += it.tx.copy(id = n + 1L) }
                // The user changes things
                if (known.isNotEmpty() && random.nextInt(3) == 0) {
                    val i = random.nextInt(known.size)
                    known[i] = known[i].let { t ->
                        when (random.nextInt(4)) {
                            0 -> if (t.incoming) t else t.copy(status = Status.EXCLUDED)
                            1 -> t.copy(status = Status.IGNORED)
                            2 -> if (t.incoming || t.status != Status.COUNTED) t else received(t.copy(incoming = true), Ledger(known), s.countsByItself(t.copy(incoming = true)))
                            else -> known.filter { it.id != t.id && Ledger.isPurchase(it) }.randomOrNull(random)
                                ?.takeIf { t.incoming && t.status != Status.DUPLICATE }?.let { Ledger(known).paying(t, it).copy(askLink = false, status = Status.COUNTED) } ?: t
                        }
                    }
                }
            }
            val l = Ledger(known.map { if (Ledger.isPurchase(it) && random.nextInt(4) == 0) it.copy(months = 3) else it })
            val now = LocalDate.of(2027, 1, 31).startMillis()
            val bills = bills(s, l, now.toDate(), ZoneId.systemDefault())
            for (month in listOf(YearMonth.of(2026, 11), YearMonth.of(2026, 12), YearMonth.of(2027, 1))) {
                val spent = snapshot(s, l, now, month).spent
                assertTrue("Seed $seed: money in is a gain in $month", spent >= 0)
                val pages = breakdown(bills, Categorizer(s, l), s.window(month))
                assertEquals("Seed $seed: what it went to", spent, pages.total)
                assertEquals("Seed $seed: day by day", spent, deltas(s, l, now, month).sumOf { it.spent + it.covered })
                assertTrue("Seed $seed: no money received by itself", pages.received.isEmpty())
                val spread = bills.portions(month).filter { it.tx.months > 1 }
                val list = l.txs.filter { bills.time(it) in s.window(month) && !l.isMerged(it) && l.counts(it) }
                assertEquals("Seed $seed: the list", spent, list.sumOf { t -> spread.find { it.tx.id == t.id }?.amount ?: l.net(t) } + spread.filter { it.isLater }.sumOf { it.amount })
            }
            // All that is left out has a reason that is shown, or no name
            val asked = unexplainedGifts(s, l, 0).map { it.id }.toSet()
            for (t in l.txs) if (t.incoming && t.status == Status.COUNTED && !l.counts(t)) assertTrue("Seed $seed: $t", t.id in asked || l.purchasesOf(t).let { p -> p.isNotEmpty() && p.all { it.status == Status.EXCLUDED } })
        }
    }

    @Test fun readingAGiftDoesNotStopPaybacks() {
        assertEquals(Status.EXCLUDED, post(VIPPS, "Kari sendte deg 2 000 kr", 0))
        val note = Note(VIPPS, "Vipps", "k", 0, "", "Kari sendte deg 2 000 kr")
        assertEquals(true, draft(note, txs[0].copy(askLink = false), null, emptyList()).count)
        val rule = NoteRule(VIPPS, "sendte deg", true, "Kari")
        settings = Settings(noteRules = listOf(rule))
        assertEquals(Status.COUNTED, post("bank", "Du brukte 125 kr hos Kiwi", 10))
        assertEquals(Status.COUNTED, post(VIPPS, "Kari sendte deg 125 kr", 20))
        assertEquals(Status.EXCLUDED, post(VIPPS, "Kari sendte deg 700 kr", 40))
        settings = Settings(noteRules = listOf(rule.copy(count = false)))
        assertEquals(Status.EXCLUDED, post(VIPPS, "Kari sendte deg 125 kr", 60))
        assertEquals(false, txs.last().askLink)
    }

    @Test fun otherIncomeIsOptional() {
        assertEquals(Status.EXCLUDED, post("bank", "Lønn 35 000 kr satt inn", 0))
        settings = Settings(countOtherIncome = true)
        assertEquals(Status.COUNTED, post("bank", "Lønn 35 000 kr satt inn", 60))
        assertEquals(Status.EXCLUDED, post(VIPPS, "Kari sendte deg 125 kr", 60))
    }

    @Test fun rulesExclude() {
        settings = Settings(rules = listOf(Rule("husleie"), Rule("", 1_250_000)))
        assertEquals(Status.EXCLUDED, post("bank", "Du betalte 9 000 kr. Husleie", 0))
        assertEquals(Status.EXCLUDED, post("bank", "12 500 kr trukket fra konto", 1))
        assertEquals(Status.COUNTED, post("bank", "12 501 kr trukket fra konto", 2))
    }

    @Test fun anEditedExclusionKeepsItsPlace() {
        val (a, b, c) = listOf(Rule("a"), Rule("b"), Rule("c", 100))
        assertEquals(listOf(a, b, c), listOf(a, b).with(c))
        assertEquals(listOf(a, b), listOf(a, b).with(a))
        assertEquals(listOf(c, b), listOf(a, b).with(c, a))
        assertEquals(listOf(b), listOf(a, b).with(b, a))
    }

    @Test fun ruleOnSecondReportExcludesTheFirst() {
        settings = Settings(rules = listOf(Rule("Utleier")))
        assertEquals(Status.COUNTED, post("bank", "9 000 kr trukket fra konto", 0))
        assertEquals(Status.DUPLICATE, post(VIPPS, "Du betalte 9 000 kr til Utleier", 1))
        assertEquals(Status.EXCLUDED, txs[0].status)
    }

    @Test fun bulderBalanceTellsTheDirection() {
        assertEquals(Status.COUNTED, post(BULDER, "KIWI", 0, title = "100,00 kr (1 000,00 kr igjen)"))
        assertEquals(Status.EXCLUDED, post(VIPPS, "Kari vippset deg 124,56 kr", 60, title = "Du har fått penger"))
        assertEquals(Status.DUPLICATE, post(BULDER, "Kari", 61, title = "124,56 kr (1 124,56 kr igjen)"))
        assertEquals(true, txs.last().incoming)
        assertEquals(Status.COUNTED, post(BULDER, "KIWI", 90, title = "124,56 kr (1 000,00 kr igjen)"))
        assertEquals(false, txs.last().incoming)
    }

    @Test fun userRulesDecideWhatNotificationsMean() {
        assertNull(post(BULDER, "Den er på konto", 0, title = "Lønn"))
        settings = Settings(noteRules = listOf(NoteRule(BULDER, "lønn", true, "Jobb", 800_000)))
        assertEquals(Status.COUNTED, post(BULDER, "Den er på konto", 60, title = "Lønn for januar"))
        assertEquals(Tx(txs.size.toLong(), 60 * 60_000L, 800_000, true, "Jobb", BULDER, BULDER, "Lønn for januar\nDen er på konto", "${BULDER}60", Status.COUNTED), txs.last())
        // Another app's messages are not affected
        assertNull(post(VIPPS, "Lønn", 61))

        // The amount is read when the rule has none, whatever the app would have made of the text
        settings = Settings(noteRules = listOf(NoteRule(BULDER, "Inntekt har landet", true, "Lånekassen", count = false)))
        assertEquals(Status.EXCLUDED, post(BULDER, "Du har fått utbetalt 12345 kr", 120, title = "Inntekt har landet på konto!"))
        assertEquals(1_234_500L, txs.last().amount)
        settings = Settings(noteRules = listOf(NoteRule(BULDER, "gebyr", false, "Gebyr")))
        assertEquals(Status.COUNTED, post(BULDER, "Gebyr 35 kr", 180))
        assertNull(post(BULDER, "Gebyr kommer", 181))

        settings = Settings(noteRules = listOf(NoteRule(VIPPS, "ber om", false, "", ignore = true)))
        assertNull(post(VIPPS, "Kari ber om 50 kr", 200))
        // Exclusions still apply on top
        settings = Settings(rules = listOf(Rule("Jobb")), noteRules = listOf(NoteRule(BULDER, "lønn", true, "Jobb", 800_000)))
        assertEquals(Status.EXCLUDED, post(BULDER, "Lønn", 300))
    }

    @Test fun askingForMoneyIsNotAPayment() {
        // Real
        assertNull(post(VIPPS, "Kari ber om 124,56 kr", 0, title = "Du har en ny forespørsel"))
        assertNull(post("bank", "Kari requested NOK 50", 1))
        // Nor for a rule about something else in the text
        settings = Settings(noteRules = listOf(NoteRule(VIPPS, "Kari", false, "Kari")))
        assertNull(post(VIPPS, "Kari ber om 124,56 kr", 2, title = "Du har en ny forespørsel"))
        assertEquals(Status.COUNTED, post(VIPPS, "Du betalte 124,56 kr til Kari", 3))
        settings = Settings(noteRules = listOf(NoteRule(VIPPS, "ber om", false, "Kari")))
        assertEquals(Status.COUNTED, post(VIPPS, "Kari ber om 80 kr", 30))
        // An answered one is
        settings = Settings()
        assertEquals(Status.REVIEW, post(VIPPS, "Kari betalte forespørselen din på 70 kr", 60))
        assertEquals(Status.COUNTED, post(BULDER, "A Request For Coffee", 90, title = "50,00 kr (100,00 kr igjen)"))
    }

    @Test fun keywordsIgnore() {
        val ignoring = NoteRule(VIPPS, "", false, "", ignore = true, keywords = listOf("regning", "Trekk"))
        val rules = listOf(ignoring).with(NoteRule(VIPPS, "betalte", false, "Oda"))
        assertEquals(ignoring, rules.first())
        settings = Settings(noteRules = rules)
        // Anywhere in the text, in any case, and as part of a word
        assertNull(post(VIPPS, "Du betalte 50 kr", 0, title = "Strømregningen din"))
        assertNull(post(VIPPS, "Du betalte 50 kr. TREKK", 1))
        assertEquals(Status.COUNTED, post(VIPPS, "Du betalte 50 kr", 2))
        assertEquals(Status.COUNTED, post("bank", "Regning: du betalte 70 kr", 3))
        // Other keywords are another rule
        assertEquals(3, rules.with(ignoring.copy(keywords = listOf("lån"))).size)
        assertEquals(2, rules.with(ignoring.copy(keywords = listOf("lån")), ignoring).size)
    }

    @Test fun unclearGoesToReview() = assertEquals(Status.REVIEW, post("bank", "Kiwi 249 kr", 0))
}
