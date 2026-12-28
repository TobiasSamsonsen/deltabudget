package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wordings are plausible examples, not ones seen in the apps. */
class SuggestTest {
    private fun note(title: String, body: String, time: Long = 0) = Note("bank", "Bank", "k$time", time, title, body)

    private fun check(title: String, body: String, amount: Long?, name: String?, incoming: Boolean?, recent: List<Note> = emptyList()) {
        val s = suggest(note(title, body), recent)
        assertEquals("$title | $body", listOf(amount, name ?: s.name, incoming), listOf(s.amount, s.name, s.incoming))
    }

    @Test fun manyForms() {
        check("Kiwi", "Card payment: 12.50", 1250, "Kiwi", false)
        check("Card payment", "99.00 at Oda", 9900, "Oda", false)
        check("Kortkjøp", "Oda 1 249,00", 124900, "Oda", false)
        check("Betaling", "Beløp: 349,90. Sted: REMA 1000", 34990, "REMA 1000", false)
        check("Kjøp", "249 kr hos kiwi majorstuen", 24900, "kiwi majorstuen", false)
        check("", "You received 125.00 from Kari Nordmann", 12500, "Kari Nordmann", true)
        check("Innskudd", "+500,00 Ola Nordmann", 50000, "Ola Nordmann", true)
        check("Kortkjøp 12.12 kl 14:30", "Kort *1234 brukt hos Meny: 87,50", 8750, "Meny", false)
        check("Meny", "-87,50. Saldo 1 200,00", 8750, "Meny", false)
        check("", "Kiwi 249 kr", 24900, "Kiwi", null)
    }

    @Test fun otherNumbersAreNotAmounts() {
        listOf(
            "Kode 123456", "Møte kl 14.30", "Du har 3 nye meldinger", "20 % på alt", "Pakken kommer 12.12", "Paid €12.50",
            "Saldo: 5 000,00", "Kortet *1234 er sperret", "Levering 12:30", "Ordre 98765432",
        ).forEach { assertNull(it, suggest(note("Bank", it)).amount) }
    }

    @Test fun comparesWithOthersFromTheApp() {
        // A title that is always there is not the name
        val others = listOf("Kiwi 50,00", "Meny 70,00", "Rema 90,00").mapIndexed { i, s -> note("Transaksjon", s, i + 1L) }
        check("Transaksjon", "Oda 99,00", 9900, "Oda", null, others)
        val s = suggest(note("Kari", "You paid 50.00"), listOf(note("Ola", "You received 70.00", 1)))
        assertEquals(listOf("paid", "received", true), listOf(s.paidWord, s.receivedWord, s.bothWays))
        assertFalse(suggest(note("Kari", "You paid 50.00")).bothWays)
    }

    @Test fun aClearGuessGoesToTheUserFilledIn() {
        val r = ingest(note("Kiwi", "Card payment: 12.50"), Settings(), emptyList())!!.tx
        assertEquals(listOf(Status.REVIEW, 1250L, "Kiwi", false), listOf(r.status, r.amount, r.payee, r.incoming))
        assertEquals(true, ingest(note("", "You received 125.00 from Kari"), Settings(), emptyList())?.tx?.incoming)
        assertEquals("Kiwi", ingest(note("", "Kiwi 249 kr"), Settings(), emptyList())?.tx?.payee)
        // Neither says that money has moved
        assertNull(ingest(note("Butikken", "Nå bare 99,50"), Settings(), emptyList()))
        assertNull(ingest(note("Butikken", "Tilbud: betalt 99,50"), Settings(), emptyList()))
    }

    /** What the editor makes of a draft that is saved as it is. */
    private fun rule(note: Note, d: Draft): NoteRule {
        val words = Words(note)
        return NoteRule(
            note.pkg, d.text ?: "", d.incoming!!, d.name, d.amount.takeIf { d.amountAt == null }, d.count,
            amountAt = d.amountAt?.let { Spot.ofAmount(words, it) }, nameAt = d.nameAt?.let { Spot.ofName(words, it, d.amountAt) },
            paidWord = if (d.byWord) d.paidWord else "", receivedWord = if (d.byWord) d.receivedWord else "",
        )
    }

    @Test fun acceptedSuggestionReadsTheNextOnes() {
        val paid = note("Kari", "You paid 50.00")
        val received = note("Ola", "You received 70.00", 1)
        val d = draft(paid, null, null, listOf(received))
        assertTrue(d.always && d.byWord)
        val settings = Settings(noteRules = listOf(rule(paid, d)), countOtherIncome = true)
        val tx = ingest(received, settings, emptyList())!!.tx
        assertEquals(listOf(Status.COUNTED, 7000L, "Ola", true), listOf(tx.status, tx.amount, tx.payee, tx.incoming))
    }

    @Test fun editingStartsFromTheRule() {
        val n = note("Kari", "You paid 50.00")
        val fixed = NoteRule("bank", "paid", false, "Kari", 5000, count = false)
        val d = draft(n, null, fixed, emptyList())
        // The values are in the text, but the rule says they are always the same
        assertEquals(listOf(null, null, false, "paid", false), listOf(d.amountAt, d.nameAt, d.count, d.text, d.always))
        val read = rule(n, draft(n, null, null, emptyList())).copy(text = "You", paidWord = "paid", receivedWord = "got")
        assertEquals(read, rule(n, draft(n, null, read, emptyList())))
        assertTrue(draft(n, null, NoteRule("bank", "paid", false, "", ignore = true), emptyList()).ignore)
    }

    @Test fun whatTheUserDecidedComesFirst() {
        val n = note("Kari", "You paid 50.00")
        val tx = Tx(1, 0, 4000, true, "Lunch", "bank", "Bank", n.text, n.key, Status.EXCLUDED)
        val d = draft(n, tx, null, emptyList())
        assertEquals(listOf(4000L, null, "Lunch", null, true, false), listOf(d.amount, d.amountAt, d.name, d.nameAt, d.incoming, d.count))
    }

    @Test fun anEditedRuleKeepsItsPlace() {
        val (a, b, c) = listOf("a", "b", "c").map { NoteRule("bank", it, false, it) }
        assertEquals(listOf(a, b.copy(text = "d"), c), listOf(a, b, c).with(b.copy(text = "d"), b))
        assertEquals(listOf(a.copy(name = "x"), c), listOf(a, b, c).with(a.copy(name = "x"), b))
    }
}
