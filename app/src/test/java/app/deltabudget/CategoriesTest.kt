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
