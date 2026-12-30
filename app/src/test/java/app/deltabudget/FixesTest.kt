package app.deltabudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** What the user can put right. Budgets are 100 kr for each day of December. */
class FixesTest {
    private var id = 0L
    private val base = Settings(budgets = mapOf("2026-11" to 310_000L), startDay = day("2026-11-01").toEpochDay())
    private val rent = Recurring(77, "rent", "Rent", 155_000, Period.MONTH, day("2026-12-10").toEpochDay(), since = "2026-12", auto = true, category = "home")
    private val shop = Shops.key("Ola Utleier")

    private fun day(date: String) = LocalDate.parse(date)
    private fun at(date: String) = day(date).atTime(20, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun tx(shop: String, amount: Long, date: String) =
        Tx(++id, day(date).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), amount, false, shop, "bank", "Bank", "", "$id", Status.COUNTED)

    /** The app with its data, on [today]. */
    private inner class App(var s: Settings, txs: List<Tx>, var today: String) {
        var l = Ledger(txs.sortedByDescending { it.time })
        init { refresh() }
        fun refresh() {
            repeat(3) {
                val p = plan(s, l, day(today))
                s = p.settings
                l = l.with(p) { 1000 + ++id }
            }
            plan(s, l, day(today)).let {
                assertTrue("Again changes nothing on $today: ${it.changed} ${it.removed} ${it.new} ${s.recurring - it.settings.recurring.toSet()} ${it.settings.recurring - s.recurring.toSet()} ${it.settings.belongs - s.belongs.keys}", it.isEmpty && it.settings == s)
            }
        }
        fun on(date: String) = apply { today = date; refresh() }
        fun change(f: Settings.() -> Settings) = apply { s = s.f(); refresh() }
        fun add(tx: Tx) = apply { l = Ledger((l.txs + tx).sortedByDescending { it.time }); refresh() }
        fun edit(f: (Tx) -> Tx) = apply { l = Ledger(l.txs.map(f)); refresh() }
        fun due(id: Long = 77) = due(s, l, Categorizer(s, l), day(today)).single { it.of.id == id }
        val r get() = s.recurring.single { it.id == 77L }
        val shown get() = l.txs.filter(Ledger::isPurchase).filterNot(l::isMerged).map { it.payee to it.time.toDate().toString() }.reversed()
        val now get() = snapshot(s, l, at(today))
        val asked get() = recognisable(s, l, Categorizer(s, l), day(today)).map { it.first.name to it.second.payee }
    }

    @Test fun aWrongGuessIsForgotten() {
        val tv = tx("Elkjøp", 155_000, "2026-12-09")
        val app = App(base.copy(recurring = listOf(rent)), listOf(tv), "2026-12-12")
        assertEquals(listOf("Elkjøp" to "2026-12-09"), app.shown)
        assertTrue(app.r.guessed)
        app.change { unlinking(app.r, tv, app.l) }
        assertEquals(listOf("Elkjøp" to "2026-12-09", "Rent" to "2026-12-10"), app.shown)
        assertEquals(listOf("rent", setOf("elkjop"), false, true), app.r.run { listOf(shop, notShops, guessed, auto) })
        // Also after more of the same, and the right one is still found
        app.add(tx("Elkjøp", 155_000, "2026-12-13")).on("2027-01-08").add(tx("Ola Utleier", 155_000, "2027-01-08")).on("2027-01-12")
        assertEquals(listOf("Elkjøp", "Rent", "Elkjøp", "Ola Utleier"), app.shown.map { it.first })
    }

    @Test fun anyPaymentCanBeIt() {
        // Far from the day, another price, and already counted by itself
        val app = App(base.copy(recurring = listOf(rent)), emptyList(), "2026-12-30")
        val paid = tx("Kari", 210_000, "2026-12-29")
        val before = app.now.result
        app.add(paid)
        assertEquals(before - 210_000, app.now.result)
        app.change { linking(app.r, paid, app.l) }
        assertEquals(listOf("Kari" to "2026-12-29"), app.shown)
        assertEquals(before - 55_000, app.now.result)
        assertEquals(day("2027-01-10"), app.due().next)
        // And the next one from there is known
        app.on("2027-01-11").add(tx("Kari", 210_000, "2027-01-11"))
        assertEquals(listOf("Kari" to "2026-12-29", "Kari" to "2027-01-11"), app.shown)
    }

    @Test fun anotherLandlord() {
        val app = App(base.copy(recurring = listOf(rent.copy(shop = shop))), listOf(tx("Ola Utleier", 155_000, "2026-12-10")), "2027-01-10")
        val new = tx("Per Hansen", 158_000, "2027-01-12")
        app.on("2027-01-12").add(new).change { linking(app.r, new, app.l) }
        assertEquals(listOf("Per Hansen", "Ola Utleier"), app.due().payments.map { it.payee })
        app.on("2027-02-12").add(tx("Per Hansen", 158_000, "2027-02-12"))
        assertEquals(listOf("Per Hansen", "Per Hansen", "Ola Utleier"), app.due().payments.map { it.payee })
        assertEquals(3, app.shown.size)
    }

    @Test fun aLargeRiseIsAsked() {
        val app = App(base.copy(recurring = listOf(rent.copy(shop = shop))), listOf(tx("Ola Utleier", 155_000, "2026-12-10")), "2027-01-10")
        val more = tx("Ola Utleier", 230_000, "2027-01-11")
        app.on("2027-01-11").add(more)
        assertEquals(listOf("Rent" to "Ola Utleier"), app.asked)
        val asked = app.s to app.l
        app.change { linking(app.r, more, app.l) }
        assertEquals(listOf("2026-12-10", "2027-01-11"), app.shown.map { it.second })
        assertEquals(230_000L, app.due().amount)
        assertEquals(emptyList<Any>(), app.asked)
        // Or it was a deposit, and is not asked about again
        app.s = asked.first; app.l = asked.second
        app.change { declining(app.r, more, shop) }
        assertEquals(emptyList<Any>(), app.asked)
        assertEquals(3, app.shown.size)
        assertEquals(155_000L, app.due().amount)
    }

    @Test fun aPriceSetByHand() {
        val paid = listOf(tx("Ola Utleier", 155_000, "2026-12-10"))
        val app = App(base.copy(recurring = listOf(rent.copy(shop = shop))), paid, "2026-12-20")
        app.change { editing(app.r.costing(250_000, app.due().last), app.l, day(app.today)) }
        assertEquals(250_000L, app.due().amount)
        assertEquals(listOf(155_000L), app.due().payments.map { it.amount })
        // The new price is recognised, and followed from there
        app.on("2027-01-10").add(tx("Ola Utleier", 252_000, "2027-01-10"))
        assertEquals(listOf(252_000L, 155_000L), app.due().payments.map { it.amount })
        assertEquals(252_000L, app.due().amount)
        // Also when the day is changed after that
        app.change { editing(app.r.moved(Period.MONTH, day("2027-02-20").toEpochDay(), app.due().last), app.l, day(app.today)) }
        assertEquals(listOf(252_000L, 155_000L), app.due().payments.map { it.amount })
        assertEquals(listOf(day("2027-02-20"), 252_000L), listOf(app.due().next, app.due().amount))
    }

    @Test fun theForm() {
        val app = App(base.copy(recurring = listOf(rent)), listOf(tx("Ola Utleier", 155_000, "2026-12-10")), "2026-12-12")
        fun change(name: String = app.r.name, price: Long? = null, every: Period = app.r.every, next: String? = null, varies: Boolean = false, auto: Boolean = true) =
            app.change { editing(app.r.changedTo(name, price, every, next?.let { day(it).toEpochDay() }, varies, auto, app.due().last), app.l, day(app.today)) }
        fun now() = app.due().let { listOf(it.of.name, it.amount, it.next.toString(), it.payments.size) }
        // Saved as it was
        val before = app.r
        change()
        assertEquals(before, app.r)
        change(name = " House ", price = 160_050)
        assertEquals(listOf<Any>("House", 160_050L, "2027-01-10", 1), now())
        change(next = "2027-01-03")
        assertEquals(listOf<Any>("House", 160_050L, "2027-01-03", 1), now())
        change(every = Period.WEEK)
        assertEquals(listOf<Any>("House", 160_050L, "2026-12-17", 1), now())
        // It is still known by the name in the notification
        assertEquals(shop, app.r.shop)
        // One that has not come yet is known by what it is called
        val new = rent.changedTo("Hybel", 99_000, Period.YEAR, null, true, false, null)
        assertEquals(listOf<Any>("hybel", 99_000L, Period.YEAR, true, false), new.run { listOf(shop, amount, every, varies, auto) })
    }

    @Test fun skippingOnce() {
        val app = App(base.copy(recurring = listOf(rent)), emptyList(), "2026-12-05")
        val with = app.now
        app.change { skipping(app.r, app.due().next) }
        assertEquals(0L, app.now.setAside)
        assertEquals(day("2027-01-10"), app.due().next)
        app.change { unskipping(app.r, day("2026-12-10")) }
        assertEquals(with, app.now)
        app.change { skipping(app.r, app.due().next) }.on("2027-01-15")
        assertEquals(listOf("Rent" to "2027-01-10"), app.shown)
        // Removing one by hand is the same
        app.edit { if (it.isPlanned) it.copy(status = Status.IGNORED) else it }
        assertEquals(emptyList<Any>(), app.shown)
        assertEquals(listOf<Any>(day("2027-02-10"), false, 0L), app.due().let { listOf(it.next, it.isLate, app.now.setAside) })
    }

    @Test fun anotherDayDoesNotCountTwice() {
        val app = App(base.copy(recurring = listOf(rent)), emptyList(), "2026-12-01")
        app.on("2026-12-10").add(tx("Ola Utleier", 155_000, "2026-12-10")).on("2027-01-10").add(tx("Ola Utleier", 155_000, "2027-01-11")).on("2027-01-12")
        val before = app.shown
        for ((every, next) in listOf(Period.MONTH to "2027-01-25", Period(2, Span.WEEK) to "2027-01-20", Period.YEAR to "2027-02-01", Period.MONTH to "2027-02-01")) {
            app.change { editing(app.r.moved(every, day(next).toEpochDay(), app.due().last), app.l, day(app.today)) }
            assertEquals(before, app.shown)
            assertEquals(day(next), app.due().next)
        }
    }

    @Test fun whatTookItsPlaceIsRemoved() {
        val real = tx("Ola Utleier", 155_000, "2026-12-11")
        val app = App(base.copy(recurring = listOf(rent)), emptyList(), "2026-12-10").on("2026-12-11")
        // What the user has done with the planned one is kept
        val back = tx("Kari", 77_500, "2026-12-11").copy(incoming = true, linkedTo = app.l.txs[0].id)
        app.add(back).edit { if (it.isPlanned) it.copy(shares = 2) else it }
        val result = app.now.result
        app.add(real)
        assertEquals(result, app.now.result)
        assertEquals(listOf<Any?>("home", 2), app.l.txs.first { it.id == real.id }.run { listOf(category, shares) })
        app.edit { if (it.id == real.id) it.copy(status = Status.IGNORED) else it }
        assertEquals(listOf("Rent" to "2026-12-10"), app.shown)
    }

    @Test fun aWrongClock() {
        val app = App(base.copy(recurring = listOf(rent)), emptyList(), "2026-12-12")
        val right = app.shown to app.now
        app.on("2031-01-01").on("2026-12-12")
        assertEquals(right, app.shown to app.now)
        // One far back takes nothing away
        app.on("2020-01-01")
        assertEquals(right.first, app.shown)
    }

    @Test fun theBudgetFollows() {
        val item = rent.copy(id = 77)
        val done = Setup(listOf(item), makeRoom = true).applied(base.copy(budgets = base.budgets + ("2027-03" to 400_000L)), Ledger(emptyList()), day("2026-12-05"))
        val app = App(done.settings, emptyList(), "2026-12-05")
        assertEquals(155_000L, app.r.raised)
        fun budgets() = listOf(12, 1, 2, 3, 4).map { app.s.budgetFor(YearMonth.of(if (it == 12) 2026 else 2027, it)) / 1000 }
        assertEquals(listOf(465L, 465, 465, 555, 555), budgets())
        val start = app.s
        app.change { removing(app.due(), day(app.today), true) }
        assertEquals(listOf(310L, 310, 310, 400, 400), budgets())
        assertEquals(310_000L, app.s.budgetFor(YearMonth.of(2026, 11)))
        // Once paid, this month still has to cover it
        app.s = start
        app.on("2026-12-20").change { removing(app.due(), day(app.today), true) }
        assertEquals(listOf(465L, 310, 310, 400, 400), budgets())
        // The rent goes up, and what is for the rest stays the same
        app.s = start
        app.on("2027-01-10").add(tx("Ola Utleier", 165_000, "2027-01-10")).change { linking(app.r, app.l.txs.first { it.amount == 165_000L }, app.l) }
        assertEquals(10_000L, app.due().outgrown)
        app.change { adjusting(app.due(), day(app.today)) }
        assertEquals(listOf(465L, 465, 475, 565, 565), budgets())
        assertEquals(0L, app.due().outgrown)
    }

    @Test fun twoFromTheSameShop() {
        // Known from different days, so that the payments in between are after one and before the other
        val storage = Recurring(1, "apple", "Storage", 3_900, Period.MONTH, day("2026-10-05").toEpochDay())
        val music = Recurring(2, "apple", "Music", 4_500, Period.MONTH, day("2026-12-20").toEpochDay())
        val txs = (10..12).flatMap { listOf(tx("Apple", 3_900, "2026-$it-05"), tx("Apple", 4_500, "2026-$it-20")) }
        for (all in listOf(listOf(storage, music), listOf(music, storage))) {
            val app = App(base.copy(recurring = all), txs, "2026-12-28")
            assertEquals(listOf(listOf(3_900L), listOf(4_500L)), listOf(1L, 2L).map { id -> app.due(id).payments.map { it.amount }.distinct() })
            assertEquals(listOf(3, 3), listOf(1L, 2L).map { app.due(it).payments.size })
        }
    }

    @Test fun brokenDataIsPutRight() {
        val bad = base.copy(
            recurring = listOf(
                rent.copy(every = Period(0, Span.MONTH), since = "soon", day = Long.MAX_VALUE, price = -5), rent, rent.copy(id = 3, amount = 0),
                rent.copy(id = 4, every = Period(-3, Span.WEEK), day = -9_999_999), rent.copy(id = 5, amount = Long.MAX_VALUE),
            ),
        )
        val s = Backup.decode(Backup(Backup.FORMAT, bad, emptyList()).encode())!!.settings
        assertEquals(listOf(77L, 4L), s.recurring.map { it.id })
        val l = Ledger(emptyList())
        due(s, l, Categorizer(s, l), day("2026-12-12"))
        snapshot(s, l, at("2026-12-12"))
        assertNull(parseMoney("999999999.999.999.999.999"))
        assertEquals(12_345_600L, parseMoney("123 456"))
        // Too large to multiply
        val rich = base.copy(budgets = mapOf("2026-11" to 90_000_000_000L), recurring = listOf(rent.copy(amount = 99_000_000_000)))
        assertEquals(90_000_000_000L, snapshot(rich, l, at("2026-12-05")).setAside)
    }

    /** Anything can happen in any order. The same each time, so that what fails can be found again. */
    @Test fun anythingCanHappen() {
        val wrong = java.util.stream.IntStream.range(0, System.getenv("SEEDS")?.toInt() ?: 40).parallel().mapToObj { seed ->
            runCatching { FixesTest().chaos(kotlin.random.Random(seed)) }.exceptionOrNull()?.let { "Seed $seed: ${it.message ?: it}" }.orEmpty()
        }.toList().filter { it.isNotEmpty() }
        // One of each kind
        assertEquals("${wrong.size} failed", "", wrong.distinctBy { it.substringAfter(": ").take(20) }.joinToString("\n"))
    }

    private fun chaos(random: kotlin.random.Random) {
        id = 0
        val names = listOf("Rent", "Spotify", "Tibber", "Gym", "Insurance")
        val periods = Period.usual + Period(3, Span.WEEK) + Period(5, Span.MONTH)
        val from = day("2026-01-31").plusDays(random.nextLong(60))
        fun item(n: Int, today: LocalDate) = Recurring(
            100L + n, Shops.key(names[n]), names[n], random.nextLong(5_000, 300_000), periods.random(random), today.plusDays(random.nextLong(0, 40)).toEpochDay(),
            varies = random.nextInt(4) == 0, auto = random.nextInt(3) > 0,
        )
        var s = Settings(budgets = mapOf("2026-01" to random.nextLong(0, 900_000)), startDay = from.toEpochDay(), monthStart = random.nextInt(1, 29), carryOver = random.nextBoolean())
        val app = App((0..random.nextInt(4)).fold(s) { a, n -> a.withRecurring(item(n, from), from) }, emptyList(), "$from")
        repeat(130) { n ->
            val today = from.plusDays(n.toLong())
            app.on("$today")
            // Bills come early, late, at another price and under other names, or not at all
            for (d in app.s.recurring.map { app.due(it.id) }) if (random.nextInt(12) == 0 && today > d.next.minusDays(d.of.every.early.toLong()) || today == d.next && random.nextInt(3) == 0) {
                app.add(tx(listOf(d.of.name, "Ola Utleier", "Vipps").random(random), (d.amount * random.nextDouble(0.7, 1.4)).toLong().coerceAtLeast(1).let { if (random.nextBoolean()) d.amount else it }, "$today"))
            }
            if (random.nextInt(3) == 0) app.add(tx(listOf("Kiwi", "Spotify", "Elkjøp").random(random), random.nextLong(100, 200_000), "$today"))
            if (random.nextInt(6) == 0) {
                val all = app.s.recurring
                val r = all.randomOrNull(random)
                val real = app.l.txs.filter { Ledger.isPurchase(it) && !it.isPlanned }.randomOrNull(random)
                val any = app.l.txs.randomOrNull(random)
                if (r != null) when (random.nextInt(11)) {
                    0 -> if (real != null) app.change { linking(r, real, app.l) }.also { assertTrue(app.due(r.id).payments.any { it.id == real.id }) }
                    1 -> app.due(r.id).payments.filter { !it.isPlanned }.randomOrNull(random)?.let { tx ->
                        app.change { unlinking(r, tx, app.l) }
                        assertTrue(app.s.recurring.none { o -> app.due(o.id).payments.any { it.id == tx.id } })
                    }
                    2 -> app.change { skipping(r, app.due(r.id).next) }
                    3 -> r.skipped.randomOrNull(random)?.let { app.change { unskipping(r, LocalDate.ofEpochDay(it)) } }
                    4 -> {
                        val paid = app.due(r.id).payments.filter { !it.isPlanned }.map { it.id }
                        app.change { editing(r.moved(periods.random(random), if (random.nextBoolean()) today.plusDays(random.nextLong(-20, 60)).toEpochDay() else null, app.due(r.id).last), app.l, today) }
                        assertTrue("An edit forgets nothing", app.due(r.id).payments.map { it.id }.containsAll(paid))
                    }
                    5 -> app.change { editing(r.costing(random.nextLong(5_000, 300_000), app.due(r.id).last), app.l, today) }
                    6 -> app.change { removing(app.due(r.id), today, random.nextBoolean()) }
                    7 -> app.change { withRecurring(r.copy(auto = !r.auto), today) }
                    8 -> app.edit { if (it.id == any?.id) it.copy(status = listOf(Status.IGNORED, Status.EXCLUDED, Status.COUNTED).random(random)) else it }
                    9 -> app.change { adjusting(app.due(r.id), today) }
                    10 -> recognisable(app.s, app.l, Categorizer(app.s, app.l), today).firstOrNull()?.let { (q, tx) -> app.change { linking(q, tx, app.l) } }
                }
                app.add(tx("Kiwi", 100, "$today"))
            }
            check(app, today)
        }
    }

    private fun check(app: App, today: LocalDate) {
        val s = app.s
        val l = app.l
        val dues = s.recurring.map { app.due(it.id) }
        val all = dues.flatMap { it.payments }.map { it.id }
        assertEquals("Ids", l.txs.size, l.txs.map { it.id }.toSet().size)
        assertEquals("Each payment is one thing only: " + dues.flatMap { d -> d.payments.map { it.id to d.of } }.groupBy({ it.first }, { it.second }).filter { it.value.size > 1 }.entries.firstOrNull(), all.size, all.toSet().size)
        for (d in dues) {
            assertTrue("The next one is ahead of the last", d.payments.filter { it.time > d.of.settled && !it.isPlanned }.all { t -> d.days[t.id]?.let { it < d.next } != false })
            assertTrue("A skipped one is not expected", d.next !in d.skipped)
            if (d.of.auto) assertTrue("One that counts by itself is never late: ${d.next} on $today, ${d.of}, days ${d.days}, has ${d.payments.map { it.id to it.time.toDate() }}, planned ${l.txs.filter { it.plannedFor == d.of.id }.map { listOf(it.id, it.plannedDay, it.status, it.duplicateOf) }}, belongs ${s.belongs}", !d.isLate)
            // A notification and what the app added are never both there for the same time
            val planned = d.payments.filter { it.isPlanned && it.duplicateOf == null }.map { it.plannedDay }
            val claimed = l.txs.mapNotNull { if (it.isPlanned) it.duplicateOf else null }.toSet()
            assertTrue("Not twice", d.payments.filter { !it.isPlanned && it.id !in claimed }.none { d.days[it.id] in planned })
        }
        val now = snapshot(s, l, at("$today"))
        val month = s.monthOf(today)
        assertEquals("The graph ends at the number", now.result, deltas(s, l, at("$today"), month).last().delta)
        assertTrue("Not more than there is", now.setAside in 0..maxOf(0, s.budgetFor(month)))
        assertTrue("Never less than nothing a day", now.perDay >= 0 && now.covered >= 0)
        // All that is counted is counted once, in some month
        val end = s.firstDay(month.plusMonths(1)).startMillis() - 1
        // As of the last day of the month, since what has not come by then may count as stopped.
        val b = Bills(s, l, end.toDate(), ZoneId.systemDefault())
        for (tx in l.counted) if (tx.time.toDate().toEpochDay() >= s.startDay) assertTrue("In a month: $tx", b.time(tx) in s.window(s.monthOf(b.time(tx).toDate())))
        // What is set aside is not lost: with it and without it is the same, but for what is saved for later
        val months = generateSequence(month) { it.minusMonths(1) }.takeWhile { it >= s.monthOf(LocalDate.ofEpochDay(s.startDay)) }.toList()
        val saved = months.sumOf { b.of(it).total } - months.sumOf { m -> l.counted.filter { b.time(it) in s.window(m) }.sumOf { b.of(m).covers(it) } }
        val with = months.sumOf { m -> monthResult(s, l, end, m) }
        val without = months.sumOf { m -> monthResult(s.copy(setAside = false), l, end, m) }
        val moved = l.counted.sumOf { tx -> (if (b.time(tx) > end) l.net(tx) else 0L) - (if (tx.time > end) l.net(tx) else 0L) }
        // In the first month, bills are taken from all of its budget, and not from only the part that counts
        val first = months.last()
        val before = maxOf(0, s.startDay - s.firstDay(first).toEpochDay())
        val whole = b.of(first).total.toDouble() * before / s.daysIn(first)
        assertEquals("Nothing is lost", without - saved + moved + whole, with.toDouble(), if (before == 0L) 0.0 else 2.0)
    }

    private fun monthResult(s: Settings, l: Ledger, end: Long, month: YearMonth) = snapshot(s.copy(carryOver = false), l, end, month).result
}
