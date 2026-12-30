package app.deltabudget

import kotlinx.serialization.Serializable
import java.time.YearMonth

/** [limits] are in øre from the given month ("2026-12") onwards, so that old months keep theirs. 0 is none. */
@Serializable
data class Category(
    val id: String, val name: String, val emoji: String, val limits: Map<String, Long> = emptyMap(),
    /** Seldom used, so it is not among those to choose from until the user asks for more. */
    val hidden: Boolean = false,
    /** Whether what is paid in it counts; see [counts]. */
    val countPaid: Boolean = true,
    /** Whether what is received in it counts when it does not pay back a purchase. Null to go by the settings. */
    val countReceived: Boolean? = null,
    /** Whether the user has said that it is something they have to pay for. Null to go by [ESSENTIAL]. */
    val essential: Boolean? = null,
) {
    /** What is not is called extras, which could be cut to get back on budget; see [Habits]. */
    val isEssential get() = essential ?: (id in ESSENTIAL)

    fun limitFor(month: YearMonth): Long? =
        limits.filterKeys { it <= month.toString() }.maxByOrNull { it.key }?.value?.takeIf { it > 0 }

    fun withLimit(month: YearMonth, amount: Long?) = copy(limits = limits + (month.toString() to (amount ?: 0)))
}

/** [amount] øre of a payment that belong in another category than the rest of it. */
@Serializable
data class Part(val category: String, val amount: Long)

/** What the user has said about all payments to a shop. [shop] is a [Shops.key]. */
@Serializable
data class ShopRule(val shop: String, val category: String)

/** Those that come with the app and that most people cannot go without. */
private val ESSENTIAL = setOf("groceries", "transport", "home", "health", "education", "children", "pets")

val DEFAULT_CATEGORIES = listOf(
    Category("groceries", "Groceries", "🛒"),
    Category("eating", "Eating out", "🍽️"),
    Category("alcohol", "Alcohol", "🍷"),
    Category("transport", "Transport", "🚌"),
    Category("shopping", "Shopping", "🛍️"),
    Category("clothes", "Clothes", "👕"),
    Category("home", "Home & bills", "🏠"),
    Category("subscriptions", "Subscriptions", "🔁"),
    Category("health", "Health", "💊"),
    Category("fun", "Fun", "🎬"),
    Category("travel", "Travel", "✈️"),
    Category("gifts", "Gifts", "🎁"),
    Category("fitness", "Fitness", "🏋️"),
    Category("care", "Personal care", "💇"),
    // Not for everyone, so they start behind "More".
    Category("gambling", "Gambling", "🎰", hidden = true),
    Category("savings", "Savings", "🐷", hidden = true),
    Category("education", "Education", "🎓", hidden = true),
    Category("children", "Children", "🧸", hidden = true),
    Category("pets", "Pets", "🐾", hidden = true),
    Category("hobbies", "Hobbies", "🎨", hidden = true),
)

/**
 * Adds, once, the categories that have come with the app since these settings were made. Not those the user has removed.
 * If they have made one with the same name, that is used for the shops in it.
 */
fun Settings.withNewCategories(): Settings = withHiddenCategories().withHealthDivided()

/** What was a part of Health until after 1.7.1, and other names the user can have given it. */
private val FROM_HEALTH = mapOf(
    "fitness" to setOf("fitness", "gym", "workout", "training", "trening"),
    "care" to setOf("personal care", "beauty", "hairdresser", "frisør"),
)

/**
 * Takes [FROM_HEALTH] out of Health, once. The new ones count and are shown as it is, and what is in them stays with it if the
 * user has removed it or put it in another.
 */
private fun Settings.withHealthDivided(): Settings {
    if (hasHealthDivided) return this
    val health = categories.find { it.id == "health" }
    val new = DEFAULT_CATEGORIES.filter { d -> d.id in FROM_HEALTH && categories.none { it.id == d.id } && d.id !in movedCategories }
    val moved = new.mapNotNull { d ->
        val own = categories.find { it.id != "health" && it.name.trim().lowercase() in FROM_HEALTH.getValue(d.id) }?.id
        (own ?: "health".takeIf { health == null })?.let { d.id to it }
    }.toMap()
    val added = new.filter { it.id !in moved }.map { it.copy(hidden = health!!.hidden, countPaid = health.countPaid, countReceived = health.countReceived) }
    return copy(
        categories = categories + added, movedCategories = movedCategories + moved, hasHealthDivided = true,
        // Such as a gym from the setup, for the payments the app adds from now on.
        recurring = recurring.map { r -> if (r.category != "health") r else Shops.category(r.name)?.takeIf { it in FROM_HEALTH }?.let { r.copy(category = moved[it] ?: it) } ?: r },
    )
}

private fun Settings.withHiddenCategories(): Settings {
    if (hasNewCategories) return this
    val new = DEFAULT_CATEGORIES.filter { d -> d.hidden && categories.none { it.id == d.id } && d.id !in movedCategories }
    val own = new.mapNotNull { d -> categories.find { it.name.trim().equals(d.name, ignoreCase = true) }?.let { d.id to it.id } }.toMap()
    return copy(categories = categories + new.filter { it.id !in own }, movedCategories = movedCategories + own, hasNewCategories = true)
}

/** Removes [id]. What was in it goes to [into], or becomes uncategorised if that is null. */
fun Settings.withoutCategory(id: String, into: String?) =
    copy(categories = categories.filter { it.id != id }, movedCategories = movedCategories + (id to into.orEmpty()))

/** Those to choose from at first, and the one that is [chosen] already. All, if the user has hidden every one. */
fun Settings.shownCategories(chosen: String? = null) =
    if (categories.all { it.hidden }) categories else categories.filter { !it.hidden || it.id == chosen }

fun Settings.withCategory(category: Category) = copy(
    categories = if (categories.any { it.id == category.id }) categories.map { if (it.id == category.id) category else it } else categories + category,
)

fun Settings.withShopRule(shop: String, category: String?) = copy(
    shopRules = shopRules.filter { it.shop != shop } + listOfNotNull(category?.let { ShopRule(shop, it) }),
)

// For [Shops.fold]. Outside of it, as its tables are folded while it is made.
private val accents = Regex("['’´`\\p{Mn}]")
private val signs = Regex("[^\\p{L}\\p{Nd}]+")

/** Recognises shops by name. Banks shorten, capitalise and add to the names, so only whole words are compared. */
object Shops {
    /** Names that are also first names, or common words, count only when they are all there is. */
    private val alone = setOf("oda", "vita", "vy", "mix", "maxi", "fly", "tise", "max", "egon", "zara", "carlings", "olivia", "nikita",
        "follestad", "hoyer", "thune", "bjorklund", "thon", "munch", "only", "match")

    private val chains = table(
        "groceries" to """rema 1000, rema1000, rema, kiwi, meny, spar, eurospar, joker, bunnpris, coop, coop extra, coop prix, coop mega,
            coop marked, coop obs, extra, obs, prix, matkroken, naerbutikken, oda, oda com, oda no, holdbart, havaristen, gigaboks, iceland,
            iceland mat, helios, rotvoll, centra, ultra, mathallen, adams matkasse, godtlevert, hellofresh, hello fresh, kolonial no""",
        "eating" to """mcdonalds, mc donalds, burger king, max burgers, max burger, max, subway, kfc, dominos, dominos pizza, pizzabakeren, peppes, peppes pizza,
            egon, big bite, starbucks, espresso house, kaffebrenneriet, stockfleths, wayne s coffee, waynes coffee, baker hansen, godt brod,
            backstube, foodora, wolt, just eat, uber eats, bolt food, narvesen, 7 eleven, 7eleven, mix, deli de luca, los tacos,
            sabrura, alex sushi, jonas b, jonas b gundersen, olivia, tgi fridays, tgi friday, hard rock cafe, dolly dimples, sbarro, too good to go,
            toogoodtogo, dinner bar, illegal burger, munchies, cafe opera, la baguette, upper crust, yo sushi, nordrest, sodexo, eurest, iss facility, coca cola, ccep, ccep norway""",
        "alcohol" to "vinmonopolet, as vinmonopolet, polet, systembolaget, tax free, taxfree",
        "transport" to """ruter, vy, vy app, entur, atb, skyss, kolumbus, brakar, ostfold kollektivtrafikk, agder kollektivtrafikk, akt, farte, frram,
            innlandstrafikk, svipper, flytoget, go ahead, sj norge, circle k, circlek, esso, shell, yx, uno x, unox, uno x mobility, st1, best stasjon,
            tesla supercharger, mer norway, recharge, fortum charge, kople, elton mobil, ionity, bolt, bolt eu, uber, uber trip, oslo taxi, norgestaxi, taxi2,
            flybussen, flybussekspressen, vaernesekspressen, vaernesekspress, vy buss, vybuss, nettbuss, unibuss, voi, tier, ryde, easypark, apcoa, apcoa parking, aimo park, onepark, q park, time park, p service, fremtind service, autopass, fjellinjen, ferde,
            flytpass, skyttelpass, vegfinans, getaround, hyre, bilkollektivet, move about, hertz, avis bilutleie, sixt, statens vegvesen, mekonomen, vianor,
            dekk1, dekkmann, euromaster, biltema, thansen, naf, fjord1, norled, torghatten, boreal, nor way bussekspress, flixbus, bastø fosen""",
        "shopping" to """clas ohlson, elkjop, elkjop phonehouse, power, komplett, komplett no, netonnet, kjell company, kjell co, eplehuset, apple store,
            amazon, amazon mktp, amazon com, amazon de, ebay, temu, aliexpress, wish, finn no, finn, tise, normal, nille, europris, rusta, sostrene grene,
            flying tiger, flying tiger copenhagen, tiger, dollarstore, proshop, multicom, dustin, teknikmagasinet, cdon, coolshop, ark, ark bokhandel,
            norli, notabene, akademika, adlibris, outland, japan photo, fotovideo""",
        "clothes" to """h m, hm, h och m, hennes mauritz, zara, zalando, cubus, dressmann, bik bok, carlings, volt, lindex, kappahl, weekday, monki, cos,
            arket, other stories, gina tricot, vero moda, jack jones, only, uniqlo, boozt, asos, shein, about you, stormberg, xxl, xxl sport, sport 1, sport1,
            intersport, g sport, gmax, anton sport, skoringen, eurosko, dna, din sko, bianco, ecco, nike, adidas, helly hansen, bergans, norrona, varner,
            follestad, hoyer, ferner jacobsen, match, change lingerie, princess, vinted, ellos, nelly, nly man, junkyard, jd sports, foot locker, zizzi""",
        "home" to """ikea, jysk, kid, kid interior, bohus, skeidar, fagmobler, a mobler, mobelringen, kremmerhuset, home and cottage, tilbords, christiania glasmagasin,
            obs bygg, coop byggmix, coop obs bygg, byggmakker, byggmax, bygger n, byggern, maxbo, monter, montér, xl bygg, optimera, jula, jernia, felleskjopet, plantasjen,
            hageland, mester gronn, interflora, floriss, flugger, happy homes, fargerike, tibber, fjordkraft, fortum, hafslund, hafslund strom, elvia, bkk, lyse,
            tensio, lede, glitre, glitre nett, gudbrandsdal energi, motkraft, norgesenergi, telenor, telia, telia norge, ice, ice net, ice norge, talkmore, chilimobil,
            onecall, mycall, fjordkraft mobil, altibox, get, nextgentel, homenet, globalconnect, tryg, gjensidige, if skadeforsikring, fremtind, frende,
            storebrand, eika forsikring, codan, verisure, sector alarm, lanekassen, statens lanekasse, obos, usbl, skatteetaten, posten, postnord, helthjem""",
        "subscriptions" to """spotify, netflix, hbo, hbo max, hbomax, max com, disney plus, disneyplus, disney, viaplay, tv 2, tv 2 play, tv2 play, tv2, youtube,
            youtube premium, youtubepremium, youtube music, tidal, apple com bill, itunes, itunes com, google one, google storage, icloud, prime video, amazon prime,
            skyshowtime, discovery plus, storytel, bookbeat, fabel, ebok plus, audible, podimo, untold, strim, rikstv, allente, canal digital, aftenposten, vg, vg pluss, dagbladet, dagbladet pluss, dagens naeringsliv, dn no, e24, schibsted, bergens tidende,
            adresseavisen, stavanger aftenblad, morgenbladet, klassekampen, nettavisen, amedia, new york times, nytimes, openai, chatgpt, claude ai, anthropic, github,
            microsoft 365, microsoft, dropbox, adobe, notion, nordvpn, gigahost, domeneshop, proisp, one com, hetzner, digitalocean, cloudflare, patreon, twitch, playstation plus, playstation network, nintendo, xbox game pass, linkedin""",
        "health" to """apotek 1, apotek1, vitusapotek, vitus apotek, boots, boots apotek, ditt apotek, farmasiet, apotera, apotekhjem, vitusapotek no, volvat, aleris, dr dropin, drdropin, kry, eyr, hjemmelegene,
            helsenorge, helfo, convene, oris dental, colosseum tannlege, specsavers, brilleland, interoptik, synsam, krogh optikk, extra optical, alliance optikk, c optikk,
            life, kinsarvik""",
        "fitness" to """sats, elixia, sats elixia, evo, evo fitness, evofitness, fresh fitness, actic, family sports club, treningseuforia, 3t, spenst, skycatch, crossfit,
            gymgrossisten, proteinfabrikken, bodylab""",
        "care" to "kicks, vita, the body shop, body shop, rituals, lyko, blivakker, cutters, adam og eva, nikita, sayso, lush",
        "fun" to """odeon, odeon kino, nordisk film kino, nfkino, nfk, filmweb, kinosor, ticketmaster, billettservice, eventim, tikkio, ticketco, hoopla, ebillett, tusenfryd,
            dyreparken, hunderfossen, kongeparken, bowling 1, lucky bowl, leos lekeland, rush trampolinepark, hoppin, escape reality, steam, steamgames, steam games, steampowered,
            playstation, xbox, epic games, blizzard, riot games, skistar, trysil, hemsedal, skimore, oslo vinterpark, munch, munchmuseet, nasjonalmuseet, operaen, den norske opera,
            nationaltheatret, det norske teatret, teknisk museum, oslo spektrum, unity arena, rockefeller, brettspill no, gamezone, spaceworld""",
        "travel" to """sas, sas scandinavian, scandinavian airlines, norwegian, norwegian air, norwegian air shuttle, wideroe, ryanair, wizz air, klm, lufthansa, british airways,
            finnair, flyr, airbnb, booking com, booking, hotels com, expedia, agoda, momondo, finn reise, ving, tui, apollo, apollo reiser, star tour, restplass, scandic,
            thon hotels, thon hotel, thon, strawberry, nordic choice, radisson, radisson blu, clarion, comfort hotel, quality hotel, citybox, smarthotel, best western,
            color line, dfds, fjord line, stena line, hurtigruten, havila, dnt, den norske turistforening, interrail, gotogate, avinor""",
        "gifts" to "lekia, extra leker, ringo, sprell, br leker, amo toys, gavekort, supergavekort, gogift, kitchn, pandora, gullfunn, thune, david andersen, bjorklund, redd barna, unicef, rode kors, leger uten grenser, spleis",
        "gambling" to """norsk tipping, rikstoto, betsson, unibet, nordicbet, betsafe, bet365, leovegas, mr green, coolbet, comeon, pokerstars, maria casino, casumo, expekt, bwin,
            888casino, 888 casino, stake com""",
        "savings" to "nordnet, firi, coinbase, binance, bitpanda, kraken com, etoro, trading 212",
        "education" to "duolingo, coursera, udemy, skillshare, brilliant org, noroff",
        "children" to "babyshop, jollyroom, barnas hus, reima, polarn o pyret",
        "pets" to "musti, musti norge, vetzoo, zooplus, zoo 1, dyrekassen, anicura, evidensia, buddy dyrebutikk, agria",
        "hobbies" to "panduro, panduro hobby, warhammer, games workshop, stoff og stil, strikkemekka, 4sound, evenstad musikk",
    )

    private val words = table(
        "groceries" to "dagligvare, dagligvarer, matbutikk, supermarked, frukt, landhandel, kolonial, fiskebutikk, slakter, slakteri",
        "eating" to """restaurant, restauranten, ristorante, pizza, pizzeria, sushi, kebab, burger, cafe, kafe, kafeen, kaffe, kaffebar, coffee, espresso, bakeri, bakeriet,
            konditori, bistro, brasserie, gatekjokken, grill, kantine, kantina, tapas, thai, tacos, ramen, diner, bar, pub, gastropub, is og kaffe, spiseri""",
        "alcohol" to "bryggeri, vinbar, taxfree, liquor",
        "transport" to "taxi, parkering, parking, bensin, bomring, ferge, ferje, buss, bilverksted, bilvask, bilpleie, lading, dekk",
        "shopping" to "bokhandel, elektronikk, leker, bruktbutikk, fretex",
        "clothes" to "klaer, sko, sport, sportsbutikk, skredder, mote",
        "home" to "mobler, bygg, jernvare, hagesenter, blomster, interior, rorlegger, elektriker, forsikring, strom, bredband, borettslag, sameie, husleie, studentsamskipnaden, studentbolig, studentboliger, kommune",
        "health" to "apotek, apoteket, lege, legesenter, legekontor, legevakt, tannlege, tannlegene, tannhelse, optiker, optikk, fysioterapi, fysioterapeut, kiropraktor, psykolog, sykehus",
        "fitness" to "trening, treningssenter, gym, fitness",
        "care" to "frisor, barber, hudpleie, spa",
        "fun" to "kino, konsert, teater, museum, bowling, billett, billetter, svommehall, klatresenter, klatring, minigolf, festival, alpinsenter, samfundet, studentersamfundet",
        "travel" to "hotell, hotel, hostel, camping, airlines, airways, flyreiser, reisebyra, turisthytte",
        "gifts" to "gaver, gavebutikk, gullsmed, innsamling",
        "gambling" to "casino, kasino, tipping, betting, bingo, lotteri, poker, spillehall",
        "savings" to "sparing, sparekonto, bsu, aksjesparekonto",
        "education" to "semesteravgift, studieavgift, universitet, hogskole, folkehogskole, kjoreskole, trafikkskole, trafikkskolen",
        "children" to "barnehage, barnehagen, babyutstyr",
        "pets" to "dyrlege, dyrlegen, dyreklinikk, dyrebutikk, dyresykehus, hundesalong",
        "hobbies" to "hobby, garn, musikkutstyr, modellbygg",
    )

    /** For names written as one word, such as "Grillrestaurant" and "Torgapoteket". */
    private val endings = listOf(
        "apotek" to "health", "apoteket" to "health", "legesenter" to "health", "legekontor" to "health", "tannlege" to "health", "frisor" to "care",
        "tannlegesenter" to "health", "treningssenter" to "fitness", "restaurant" to "eating", "pizzeria" to "eating", "bakeri" to "eating",
        "bakeriet" to "eating", "kafe" to "eating", "kafeen" to "eating", "bistro" to "eating", "sushi" to "eating", "parkering" to "transport",
        "taxi" to "transport", "hotell" to "travel", "camping" to "travel", "kino" to "fun", "teater" to "fun", "teatret" to "fun", "museum" to "fun",
        "museet" to "fun", "bokhandel" to "shopping", "mobler" to "home", "forsikring" to "home", "blomster" to "home",
    )

    /** Other ways to write the same chain. It is known by the last of them, wherever its name is kept. */
    private val sameAs = listOf(
        "rema, rema1000, rema 1000", "extra, coop extra", "prix, coop prix", "obs, coop obs", "mc donalds, mcdonalds", "max burger, max burgers, max",
        "dominos pizza, dominos", "peppes pizza, peppes", "7eleven, 7 eleven", "just eat, justeat", "toogoodtogo, too good to go", "polet, as vinmonopolet, vinmonopolet",
        "circlek, circle k", "unox, uno x mobility, uno x", "elkjop phonehouse, elkjop", "hm, h och m, hennes mauritz, h m", "xxl sport, xxl", "sport1, sport 1",
        "apotek1, apotek 1", "vitus apotek, vitusapotek", "boots apotek, boots", "sats elixia, sats", "evofitness, evo fitness, evo", "hello fresh, hellofresh",
    ).flatMap { row -> row.split(", ").let { all -> all.map { it to all.last() } } }.toMap()

    private val vendor = Regex("^(?:vipps|i?zettle|sumup|klarna|paypal|nets|dintero|stripe|adyen|google|sq|sp|ls|worldline|surfboard|payex|swedbank pay)\\s*[*_:]+\\s*", RegexOption.IGNORE_CASE)
    private val nameless = setOf("", "vipps", "bank", "payment", "betaling", "varekjop", "kortkjop", "visa", "mastercard", "google wallet", "bulder", "overforing", "received", "inntekt")

    private fun table(vararg rows: Pair<String, String>): Map<String, String> =
        rows.flatMap { (category, names) -> names.split(',').map { fold(it) to category } }.toMap()

    /** [payee] without who took the payment for it: "Vipps*Kari Nordmann" is Kari Nordmann. */
    fun shown(payee: String): String = payee.trim().replace(vendor, "").replace(vendor, "").trim().ifEmpty { payee }

    /** Lower case without accents or punctuation, since "ELKJOP", "Elkjøp" and "Elkjøp*" are the same shop. */
    fun fold(name: String): String = java.text.Normalizer.normalize(name.lowercase(), java.text.Normalizer.Form.NFD)
        .replace("ø", "o").replace("æ", "ae").replace(accents, "").replace(signs, " ").trim()

    /** Burger King calls its restaurants "BK 1234 Storgata". Other names with BK in them are mostly sports clubs. */
    private val numbered = Regex("^bk (?=\\d{3,} )")

    private fun words(payee: String) = fold(payee.trim().replace(vendor, "").ifBlank { payee }).replace(numbered, "burger king ").split(' ')

    private const val LONGEST = 4

    /** The longest name from [table] in [words], and of those as long, the first. */
    private fun find(words: List<String>, table: Map<String, String>): String? {
        for (n in minOf(LONGEST, words.size) downTo 1) for (i in 0..words.size - n) {
            val name = words.subList(i, i + n).joinToString(" ")
            if (name in table && (name !in alone || words.all { w -> w == name || w.any(Char::isDigit) || w in company })) return name
        }
        return null
    }

    /** Also finds "Elkjoep" and "Vaaler", since not every system can write ø and å. */
    private fun findSpelled(words: List<String>, table: Map<String, String>): String? =
        find(words, table) ?: words.map { it.replace("oe", "o").replace("aa", "a") }.takeIf { it != words }?.let { find(it, table) }

    /** Words that can follow the name of a shop, but not of a person. */
    private val company = setOf(
        "as", "asa", "ab", "norge", "norway", "no", "com", "avd", "butikk", "nettbutikk", "app", "sentrum", "city", "storsenter", "senter", "storgata",
        "oslo", "bergen", "trondheim", "stavanger", "drammen", "fredrikstad", "sandnes", "tromso", "kristiansand", "alesund", "skien", "sandvika",
    )

    private fun plain(words: List<String>) = words.filter { w -> w.none(Char::isDigit) }.ifEmpty { words }.joinToString(" ")

    /** What tells the shop from others: the chain if it is known, or else its name without shop numbers. */
    fun key(payee: String): String = known(payee).key

    /** What a name says before the user has said anything. [chain] is as it is written in [chains]. */
    private class Known(val chain: String?, val plain: String, val key: String, val category: String?)

    /** The same names are asked for again and again, for every payment there is. */
    private val known = java.util.concurrent.ConcurrentHashMap<String, Known>()
    private const val KNOWN_KEPT = 5000

    private fun known(payee: String): Known = known[payee] ?: words(payee).let { w ->
        val chain = findSpelled(w, chains)
        val plain = plain(w)
        Known(
            chain, plain, chain?.let { sameAs[it] ?: it } ?: plain,
            chain?.let(chains::get) ?: findSpelled(w, words)?.let(words::get) ?: w.firstNotNullOfOrNull { word -> endings.firstOrNull { word.endsWith(it.first) }?.second },
        )
    }.also {
        if (known.size >= KNOWN_KEPT) known.clear()
        known[payee] = it
    }

    /** False for names that say nothing about what was bought, so that nothing is learned from them. */
    fun isShop(payee: String, appName: String) = key(payee) !in nameless && !payee.trim().equals(appName.trim(), ignoreCase = true)

    /** The category of a shop, going by what the user has said about it first. */
    fun category(payee: String, learned: Map<String, String> = emptyMap()): String? = known(payee).run {
        chain?.let { learned[key] ?: learned[it] } ?: learned[plain] ?: category
    }
}
