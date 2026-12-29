package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rules made by pointing at the values in one notification, used on others. */
class SpotsTest {
    private fun note(title: String, body: String, pkg: String = "bank") = Note(pkg, "Bank", "k", 0, title, body)

    private fun teach(example: Note, amount: String, name: String, paid: String = "", received: String = "", text: String = ""): NoteRule {
        val words = Words(example)
        val at = words.indices.first { words[it].text == amount }
        return NoteRule(
            example.pkg, text, false, name, amountAt = Spot.ofAmount(words, at)!!,
            nameAt = Spot.ofName(words, words.find(name)!!, at)!!, paidWord = paid, receivedWord = received,
        ).also { check(it, example, toOre(amount), name) }
    }

    private fun check(rule: NoteRule, note: Note, amount: Long, name: String, incoming: Boolean? = rule.direction(note.text)) {
        assertTrue(rule.matches(note))
        assertEquals(Parsed(amount, incoming, name), rule.read(note))
    }

    @Test fun titleAndBody() {
        val rule = teach(note("249,90 kr (4 321,50 kr igjen)", "COOP EXTRA SENTRUM"), "249,90", "COOP EXTRA SENTRUM")
        check(rule, note("1\u00A0249,90 kr (87,35 kr igjen)", "KIWI"), 124990, "KIWI")
    }

    @Test fun insideASentence() {
        val rule = teach(note("Varekjøp", "Du brukte 349,90 kr hos Kiwi Majorstuen. Saldo: 5 210,00 kr"), "349,90", "Kiwi Majorstuen")
        check(rule, note("Varekjøp", "Du brukte 20 kr hos REMA 1000. Saldo: 5 190,00 kr"), 2000, "REMA 1000")
        // Only the balance is left to read, and that is not a payment
        assertNull(rule.read(note("Konto", "Saldo: 5 190,00 kr")))
    }

    @Test fun nameWithANumberNextToTheAmount() {
        val rule = teach(note("", "Kiwi 249 kr"), "249", "Kiwi")
        check(rule, note("", "REMA 1000 59 kr"), 5900, "REMA 1000")
    }

    @Test fun withoutACurrency() {
        val rule = teach(note("Kiwi", "Card payment: 12.50"), "12.50", "Kiwi")
        assertNull(Parser.parse(note("Kiwi", "Card payment: 99.00")))
        check(rule, note("Oda", "Card payment: 99.00"), 9900, "Oda")
        assertNull(rule.read(note("Oda", "Card payment")))
    }

    @Test fun repeatedWordsNeedMoreContext() {
        val rule = teach(note("", "Til konto: 50 kr til Oda til jul"), "50", "Oda")
        check(rule, note("", "Til konto: 75 kr til Kari Nordmann til jul"), 7500, "Kari Nordmann")
    }

    @Test fun wordsTellTheDirection() {
        val example = note("Kari", "You paid 50 kr")
        val both = teach(example, "50", "Kari", paid = "paid", received = "received")
        assertEquals(false, both.direction("You paid 50 kr"))
        assertEquals(true, both.direction("You RECEIVED 50 kr"))
        assertNull(both.direction("50 kr"))
        assertNull(both.direction("paid and received 50 kr"))
        assertNull(both.direction("50 kr unpaid"))
        val one = teach(example, "50", "Kari", paid = "paid")
        assertEquals(true, one.direction("50 kr from Ola"))
        assertTrue(hasWord("-50 kr", "-"))
    }

    @Test fun aWholeAppLeavesRequestsAndAdsAlone() {
        val rule = teach(note("Kari", "You paid 50 kr"), "50", "Kari")
        check(rule, note("Ola", "You paid 70 kr"), 7000, "Ola")
        assertEquals(false, rule.matches(note("Ola", "Request for 70 kr")))
        assertEquals(false, rule.matches(note("Ola", "You paid 70 kr", "other")))
        assertEquals(false, NoteRule("bank", "", false, "", ignore = true).matches(note("Ola", "Hi")))
        assertEquals(false, NoteRule("bank", "", false, "Rent", 5000).matches(note("Ola", "Hi")))
    }

    @Test fun ingestTriesTheNextRuleAndAsksWhenUnsure() {
        val first = teach(note("Kari", "You paid 50 kr"), "50", "Kari", "paid", "received")
        val second = teach(note("70", "Shop: Oda"), "70", "Oda")
        val settings = Settings(noteRules = emptyList<NoteRule>().with(second).with(first))
        assertEquals(2, settings.noteRules.size)
        fun ingested(title: String, body: String) = ingest(note(title, body), settings, emptyList())?.tx
        assertEquals("Meny", ingested("90", "Shop: Meny")?.payee)
        assertEquals(Status.REVIEW, ingested("Ola", "Maybe 90 kr")?.status)
        assertEquals(Status.COUNTED, ingested("Ola", "You received 90 kr")?.status)
    }

    @Test fun aWholeAppRuleOnlyTakesWhatItUnderstands() {
        val rule = teach(note("Kiwi", "You paid 52.50"), "52.50", "Kiwi", "paid", "received")
        assertNull(rule.read(note("Levering", "Pakken kommer 12.12 kl 14:30")))
        // It has an amount, but none of the words, so the app's own reading of the name is better
        val purchase = note("Kortkjøp", "Oda 1 249,00")
        assertEquals(false, rule.fits(purchase))
        assertEquals(true, rule.copy(text = "Oda").fits(purchase))
        assertEquals("Oda", ingest(purchase, Settings(noteRules = listOf(rule)), emptyList())?.tx?.payee)
    }

    @Test fun specificRulesGoFirst() {
        val app = NoteRule("bank", "", false, "a", amountAt = Spot(true, listOf("^"), listOf("kr")))
        val rent = NoteRule("bank", "rent", false, "Rent")
        assertEquals(listOf(rent, app), listOf(rent).with(app))
        assertEquals(listOf(rent.copy(name = "b"), app), listOf(rent, app).with(rent.copy(text = "RENT").copy(text = "rent", name = "b")))
    }

    @Test fun tappingWords() {
        val words = Words(note("Kiwi", "til COOP EXTRA SENTRUM"))
        assertEquals(2..2, words.tap(null, 2))
        assertEquals(2..4, words.tap(2..2, 4))
        assertEquals(2..3, words.tap(2..4, 4))
        assertEquals(3..4, words.tap(2..4, 2))
        assertNull(words.tap(2..2, 2))
        assertEquals(0..0, words.tap(2..4, 0))
        assertEquals(emptyList<Word>(), Words(note("", "")).toList())
    }

    @Test fun tappingKeywords() {
        val words = Words(note("Du har en ny forespørsel", "Kari ber om 50 kr"))
        assertEquals(listOf("forespørsel"), words.tapKeyword(emptyList(), 4))
        assertEquals(listOf("ny forespørsel"), words.tapKeyword(listOf("forespørsel"), 3))
        assertEquals(listOf("ny"), words.tapKeyword(listOf("ny forespørsel"), 4))
        // The title and the text are apart, and what is not in this one stays
        assertEquals(listOf("faktura", "forespørsel", "Kari"), words.tapKeyword(listOf("forespørsel", "faktura"), 5))
        assertEquals(emptyList<String>(), words.tapKeyword(listOf("Forespørsel"), 4))
    }

    @Test fun phrases() {
        val words = Words(note("Varekjøp", "Du brukte 349,90 kr hos Kiwi. Saldo: 5 210 kr"))
        assertEquals("Du brukte", words.suggestedPhrase(words.find("Kiwi")!!.toSet()))
        assertEquals("", Words(note("Kiwi", "249 kr")).suggestedPhrase(setOf(0, 1)))
    }

    @Test fun presets() {
        val purchase = note("249,90 kr (4 321,50 kr igjen)", "COOP", BULDER)
        val income = note("\uD83C\uDF89 Inntekt har landet på konto!", "Du har fått utbetalt 12345 kr", BULDER)
        val vipps = note("Du har fått penger", "Kari vippset deg 124,56 kr", VIPPS)
        val wallet = note("REMA 1000", "NOK 249.00 with Visa ••1234", WALLET)
        assertEquals(Preset.entries.toList(), listOf(purchase, income, vipps, wallet).map(Preset::of))
        assertNull(Preset.of(note("Kari", "ber om 125 kr", VIPPS)))

        assertEquals(false, Settings().isOn(Preset.WALLET_PURCHASE))
        assertTrue(WALLET in Settings().with(Preset.WALLET_PURCHASE, true).sources)
        val off = Settings().with(Preset.BULDER_PURCHASE, false)
        assertNull(ingest(purchase, off, emptyList()))
        assertEquals(1234500L, ingest(income, off, emptyList())?.tx?.amount)
        // The user's own rule applies even so
        val own = off.copy(noteRules = listOf(teach(purchase, "249,90", "COOP")))
        assertEquals(24990L, ingest(purchase, own, emptyList())?.tx?.amount)
    }
}
