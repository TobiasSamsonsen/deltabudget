package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Only the tests named "real" use wordings seen in the apps; the others are plausible examples. */
class ParserTest {
    private fun parse(title: String, body: String, pkg: String = "bank", app: String = "Bank") =
        Parser.parse(Note(pkg, app, "k", 0, title, body))

    private fun check(p: Parsed?, amount: Long, incoming: Boolean?, payee: String? = null) {
        assertEquals(amount, p?.amount)
        assertEquals(incoming, p?.incoming)
        if (payee != null) assertEquals(payee, p?.payee)
    }

    @Test fun amounts() {
        mapOf(
            "249 kr" to 24900L, "249,50 kr" to 24950L, "kr 1 234,50" to 123450L, "1\u00A0234,50 kr" to 123450L,
            "kr 1.234,50" to 123450L, "NOK 1,234.50" to 123450L, "NOK 249.00" to 24900L, "249,-" to 24900L,
            "kr249" to 24900L, "12 500 kroner" to 1250000L, "kort *1234 249 kr" to 24900L, "12500kr" to 1250000L,
            "Kortkjøp 12.12 kr 249,00" to 24900L, "249,00 kr 12.12" to 24900L, "Kr. 99,90" to 9990L,
            "Saldo 5 000 kr etter kjøp på 249 kr" to 24900L, "EUR 12,50 (146,20 kr)" to 14620L,
        ).forEach { (text, ore) -> assertEquals(text, ore, Parser.amount(text)?.first) }
        listOf("Kode 123456", "€12.50", "Krav 12", "3 krukker", "Møte 14.30").forEach { assertNull(it, Parser.amount(it)) }
    }

    @Test fun realBulderPurchase() {
        val p = parse("249,90 kr (4 321,50 kr igjen)", "COOP EXTRA SENTRUM", BULDER, "Bulder")
        check(p, 24990, false, "COOP EXTRA SENTRUM")
        assertEquals(432150L, p?.balance)
        check(parse("1\u00A0249,90 kr (87,35 kr igjen)", "TILBUDSTORGET", BULDER, "Bulder"), 124990, false, "TILBUDSTORGET")
    }

    @Test fun realBulderIncome() = check(
        parse("\uD83C\uDF89 Inntekt har landet på konto!", "Du har fått utbetalt 12345 kr", BULDER, "Bulder"), 1234500, true, "Inntekt",
    )

    @Test fun realBulderReleased() {
        check(parse("+40,00 kr", "AUTOMATEN har avsluttet reservasjon", BULDER, "Bulder"), 4000, true, "AUTOMATEN")
        check(parse("Bank", "Reservasjonen er opphevet: 40 kr fra Hotellet"), 4000, true, "Hotellet")
        check(parse("Bank", "Grand Hotel released the reservation of NOK 40"), 4000, true, "Grand Hotel")
    }

    @Test fun realVippsReceived() =
        check(parse("Du har fått penger", "Kari vippset deg 124,56 kr \uD83D\uDCB0", VIPPS, "Vipps"), 12456, true, "Kari")

    @Test fun vipps() {
        check(parse("Vipps", "Kari Nordmann sendte deg 125 kr", VIPPS, "Vipps"), 12500, true, "Kari Nordmann")
        check(parse("Kari Nordmann", "har sendt deg 125 kr for pizza", VIPPS, "Vipps"), 12500, true)
        check(parse("Du har mottatt 80,50 kr", "Fra Ola Nordmann", VIPPS, "Vipps"), 8050, true, "Ola Nordmann")
        check(parse("Vipps", "You received NOK 80.50 from Ola Nordmann.", VIPPS, "Vipps"), 8050, true, "Ola Nordmann")
        check(parse("Vipps", "Du betalte 249 kr til Oda", VIPPS, "Vipps"), 24900, false, "Oda")
        check(parse("Vipps", "Kari Nordmann ber om 125 kr", VIPPS, "Vipps"), 12500, null)
    }

    @Test fun bank() {
        check(parse("Varekjøp", "Du brukte 349,90 kr hos Kiwi Majorstuen. Saldo: 5 210,00 kr"), 34990, false, "Kiwi Majorstuen")
        check(parse("Kiwi Majorstuen", "-249,00 kr"), 24900, false, "Kiwi Majorstuen")
        check(parse("Bank", "12 500 kr trukket fra konto"), 1250000, false, "Bank")
        check(parse("Lønn", "35 000 kr er satt inn på konto"), 3500000, true)
        check(parse("Refusjon", "199 kr fra Zalando"), 19900, true, "Zalando")
        check(parse("Godkjenn betaling", "249 kr til Komplett"), 24900, null)
        check(parse("Ny eFaktura", "Fjordkraft 899 kr forfaller 20.12"), 89900, null)
        check(parse("Kiwi", "249 kr"), 24900, null)
        assertNull(parse("Ny melding", "Du har en ny melding i banken"))
    }

    @Test fun wallet() = check(parse("REMA 1000", "NOK 249.00 with Visa ••1234", WALLET, "Google Wallet"), 24900, false, "REMA 1000")
}
