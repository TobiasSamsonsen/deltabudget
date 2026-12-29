package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
        assertEquals(Status.EXCLUDED, post("bank", "125 kr satt inn på konto", 0))
        assertEquals(Status.COUNTED, post(VIPPS, "Kari sendte deg 125 kr", 1))
        assertEquals(Status.COUNTED, post(VIPPS, "Ola sendte deg 90 kr", 20))
        assertEquals(Status.DUPLICATE, post("bank", "90 kr satt inn på konto", 21))
    }

    @Test fun otherIncomeIsOptional() {
        assertEquals(Status.EXCLUDED, post("bank", "Lønn 35 000 kr satt inn", 0))
        settings = Settings(countOtherIncome = true, countVipps = false)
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
        assertEquals(Status.COUNTED, post(VIPPS, "Kari vippset deg 124,56 kr", 60, title = "Du har fått penger"))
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
