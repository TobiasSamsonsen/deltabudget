package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

class CategoriesTest {
    private fun check(vararg names: Pair<String, String?>) = names.forEach { (name, id) -> assertEquals(name, id, Shops.category(name)) }

    @Test fun norwegianShops() = check(
        "COOP EXTRA SENTRUM" to "groceries", "KIWI 505 STORGATA" to "groceries", "REMA 1000 Torshov" to "groceries", "Rema1000" to "groceries",
        "SPAR CITY" to "groceries", "Oda" to "groceries", "ODA.COM" to "groceries", "Bunnpris & Gourmet" to "groceries",
        "VINMONOPOLET AVD 114" to "alcohol", "AS Vinmonopolet" to "alcohol",
        "McDonald's Majorstuen" to "eating", "MCDONALDS 123" to "eating", "VIPPS*FOODORA" to "eating", "7-ELEVEN 7123" to "eating", "Uber Eats" to "eating",
        "Vy" to "transport", "VY APP" to "transport", "CIRCLE K ULLEVAL" to "transport", "Ruter AS" to "transport", "UBER *TRIP" to "transport", "UNO-X 4021" to "transport",
        "ELKJOP PHONEHOUSE" to "shopping", "Elkjøp Lørenskog" to "shopping", "Clas Ohlson" to "shopping",
        "H&M NO0123" to "clothes", "KLARNA*ZALANDO" to "clothes", "ZARA 3021 OSLO" to "clothes",
        "IKEA Furuset" to "home", "Tibber Norge AS" to "home",
        "GOOGLE *Spotify" to "subscriptions", "APPLE.COM/BILL" to "subscriptions", "NETFLIX.COM" to "subscriptions",
        "Apotek 1 Sentrum" to "health", "SATS Colosseum" to "health", "ODEON KINO STORO" to "fun", "Norwegian Air Shuttle" to "travel",
    )

    @Test fun namesAreWrittenInManyWays() = check(
        "BK 1234 Storgata" to "eating", "Nordby BK" to null, "BK" to null, "Vipps*elkjoep nettbutikk" to "shopping", "Vaernesekspressen" to "transport",
        "Studentsamskipnaden i Fjellby" to "home", "Samfundet i Fjellby" to "fun", "Vipps*gigahost AS" to "subscriptions", "Coca Cola Europacific" to "eating",
    )

    @Test fun oneNameForEachChain() {
        for (names in listOf("REMA 1000 Torget" to "Rema Havna", "COOP EXTRA SENTRUM" to "Extra Bryggen", "Elkjøp" to "Elkjoep nettbutikk", "BK 1234 Storgata" to "Burger King Torget")) {
            assertEquals(Shops.key(names.first), Shops.key(names.second))
        }
        // What was kept under an older name is still about the same shop
        listOf("REMA 1000 Torget", "Extra", "Polet", "BK 1234 Storgata", "Kafé Nord 12", "123", "H&M", "Max", "Ola Utleier", "Vipps*Kari").forEach { assertEquals(it, Shops.key(it), Shops.key(Shops.key(it))) }
        val old = Settings(shopRules = listOf(ShopRule("rema 1000", "fun"), ShopRule("rema", "gifts"), ShopRule("ukjent sted", "home")), notRecurring = setOf("extra")).repaired()
        assertEquals(listOf(ShopRule("rema 1000", "gifts"), ShopRule("ukjent sted", "home")), old.shopRules)
        assertEquals(setOf("coop extra"), old.notRecurring)
        assertEquals("gifts", Shops.category("Rema Havna", mapOf("rema 1000" to "gifts")))
        assertEquals(old, old.repaired())
    }

    @Test fun longerNamesWin() = check(
        "OBS BYGG HAUGENSTUA" to "home", "Coop Byggmix" to "home", "OBS HAUGENSTUA" to "groceries", "Extra Leker" to "gifts", "Uber" to "transport", "Bolt Food" to "eating",
    )

    @Test fun generalWords() = check(
        "Torgapoteket" to "health", "Tannlege Hansen" to "health", "Napoli Pizza" to "eating", "Grillrestaurant" to "eating", "Fjellhotell" to "travel",
        "Bergen Parkering" to "transport", "Frisør Anna" to "health",
    )

    @Test fun nearMissesStayUnknown() = check(
        "Sparebank 1" to null, "Oda Hansen" to null, "Olivia Berg" to null, "Kari Thune" to null, "Kari" to null, "Nabolaget" to null, "" to null, "Barbro" to null, "Skoglund" to null,
    )

    @Test fun keysJoinTheShopsOfAChain() {
        assertEquals("kiwi", Shops.key("KIWI 505 STORGATA"))
        assertEquals(Shops.key("Kafé Nord 12"), Shops.key("KAFE NORD"))
        assertEquals("123", Shops.key("123"))
        assertTrue(Shops.isShop("Nabolaget", "Bulder"))
        listOf("Vipps", "Payment", "", "Bank").forEach { assertFalse(it, Shops.isShop(it, "Bulder")) }
        assertFalse(Shops.isShop("Min Bank", "Min bank"))
    }

    @Test fun learnedShopsComeFirst() {
        assertEquals("fun", Shops.category("KIWI 505", mapOf("kiwi" to "fun")))
        assertEquals("fun", Shops.category("Napoli Pizza 2", mapOf("napoli pizza" to "fun")))
        assertNull(Shops.category("Nabolaget", mapOf("nabo" to "fun")))
        // Learned before the chain was known to the app
        assertEquals("fun", Shops.category("KIWI STORGATA", mapOf("kiwi storgata" to "fun")))
    }

    @Test fun namesAreShownWithoutWhoTookThePayment() {
        mapOf(
            "Vipps*Kari Nordmann" to "Kari Nordmann", "Vipps*vipps*Kari Nordmann" to "Kari Nordmann", "PayPal_*Ola Nordmann" to "Ola Nordmann",
            "KIWI 505" to "KIWI 505", "Vipps" to "Vipps", "Vipps*" to "Vipps*", "Google Play Apps" to "Google Play Apps",
        ).forEach { (payee, name) -> assertEquals(name, Shops.shown(payee)) }
    }

    @Test fun limitsApplyFromAMonth() {
        val nov = YearMonth.of(2026, 11)
        val c = DEFAULT_CATEGORIES[0].withLimit(nov, 80_000)
        assertNull(c.limitFor(nov.minusMonths(1)))
        assertEquals(80_000L, c.limitFor(nov.plusMonths(2)))
        assertNull(c.withLimit(nov.plusMonths(1), null).limitFor(nov.plusMonths(1)))
        assertEquals(80_000L, c.withLimit(nov.plusMonths(1), null).limitFor(nov))
    }

    @Test fun theTableOnlyUsesRealCategories() {
        val ids = DEFAULT_CATEGORIES.map { it.id }
        assertEquals(12, ids.distinct().size)
        listOf("kiwi", "kfc", "polet", "ruter", "ark", "volt", "ikea", "tidal", "boots", "odeon", "sas", "lekia").zip(ids).forEach { (shop, id) ->
            assertTrue("$shop $id", Shops.category(shop) in ids)
        }
    }
}
