package app.deltabudget.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.deltabudget.DAY_MS
import app.deltabudget.Gap
import app.deltabudget.KRONE
import app.deltabudget.Ledger
import app.deltabudget.MANUAL
import app.deltabudget.Parser
import app.deltabudget.R
import app.deltabudget.Rule
import app.deltabudget.Settings
import app.deltabudget.Shops
import app.deltabudget.Status
import app.deltabudget.Tx
import app.deltabudget.due
import app.deltabudget.isPlanned
import app.deltabudget.match
import app.deltabudget.mentions
import app.deltabudget.money
import app.deltabudget.name
import app.deltabudget.parseMoney
import app.deltabudget.paybacksFor
import app.deltabudget.payingBack
import app.deltabudget.purchases
import app.deltabudget.repo
import app.deltabudget.shownCategories
import app.deltabudget.startMillis
import app.deltabudget.together
import java.time.LocalDate
import java.time.ZoneId

/** One payment: what the notification said, and whether it counts. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TxSheet(tx: Tx, ledger: Ledger, now: Long, onCategory: (Tx) -> Unit, onOpen: (Tx) -> Unit, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var addingRule by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var reading by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var repeating by rememberSaveable { mutableStateOf(false) }
    var correcting by rememberSaveable { mutableStateOf(false) }
    var belonging by rememberSaveable { mutableStateOf(false) }
    var spreading by rememberSaveable { mutableStateOf(false) }
    val categories = LocalCategorizing.current.of
    val start = categories.recurring(tx)?.takeIf { Ledger.isPurchase(tx) }
    val today = now.date()
    val dues = remember(categories, today) { due(categories.settings, ledger, categories, today) }
    val repeats = dues.find { d -> d.payments.any { it.id == tx.id } }
    var openRecurring by rememberSaveable { mutableStateOf(false) }
    val notes by repo.notes.collectAsStateWithLifecycle()
    val note = notes.find { it.repeats(tx.key, tx.time, tx.text) }
    if (reading && note != null) {
        NoteSheet(note, tx, categories.settings.noteRules.firstOrNull { it.fits(note) }, notes, onClose = onClose)
        return
    }
    Sheet(onClose) {
        SheetTop(
            categories.name(tx), (if (tx.incoming) "+" else "") + money(tx.amount, ore = true),
            // One without a notification has a day, but no time.
            tx.time.date().title() + (if (tx.isPlanned) "" else " at ${tx.time.clock()}") + " · ${tx.sourceName}",
        )
        // What the bank writes in its fixed form is all said above.
        if (tx.text.isNotBlank() && (tx.status == Status.REVIEW || Parser.balance(tx.text) == null)) Text(tx.text, style = MaterialTheme.typography.bodyMedium)

        if (tx.status == Status.REVIEW) Buttons {
            Button({ repo.setDirection(tx, false); onClose() }) { Text("I paid this") }
            OutlinedButton({ repo.setDirection(tx, true); onClose() }) { Text("I received this") }
        } else {
            Group {
                if (tx.status == Status.COUNTED || tx.status == Status.EXCLUDED) {
                    GroupRow(categories.describe(tx), if (tx.incoming) "Tap to change" else "Tap to change or split", emoji = categories.emoji(tx)) { onCategory(tx) }
                }
                GroupSwitch("Count in the budget", if (ledger.isStranded(tx)) "Off because the purchase it paid back is gone" else explain(tx), R.drawable.ic_delta, tx.status == Status.COUNTED && !ledger.isStranded(tx)) {
                    repo.edit(tx.copy(status = if (it) Status.COUNTED else Status.EXCLUDED, askLink = false).let { new -> if (ledger.isStranded(tx)) new.payingBack(emptyList()) else new })
                }
            }
            if (tx.incoming && (tx.status == Status.COUNTED || tx.status == Status.EXCLUDED)) PaysBack(tx, ledger) { choosing = true }
            if (Ledger.isPurchase(tx)) Sharing(tx, ledger) { choosing = true }
        }
        val reports = ledger.reports(tx)
        if (reports.isNotEmpty()) Group("Also reported by") {
            reports.forEach { r -> GroupRow(r.sourceName, "${r.name} · ${r.time.clock()} · Counted only once", R.drawable.ic_notifications) { onOpen(r) } }
        }
        Group {
            if (repeats != null) GroupRow(
                "Repeats ${repeats.of.every.title.lowercase()}",
                repeats.time(today, next = true) + if (categories.settings.setAside && repeats.counts) ". Set aside in the budget." else "", R.drawable.ic_repeat,
            ) { openRecurring = true }
            else if (start != null) GroupRow("It repeats", "Make it a recurring payment", R.drawable.ic_repeat) { repeating = true }
            // The name does not tell it from others, but the user can.
            else if (Ledger.isPurchase(tx) && dues.isNotEmpty()) GroupRow("It is a recurring payment", "Choose which one", R.drawable.ic_repeat) { belonging = true }
            if (canSpread(tx, categories.settings)) GroupRow(
                if (tx.months > 1) "Spread over ${tx.months} months" else "Spread over several months",
                if (tx.months > 1) spreadText(tx, ledger, categories.settings) else "Count a part of it in each, for something large", R.drawable.ic_spread,
            ) { spreading = true }
            if (tx.source == MANUAL) GroupRow("Edit the payment", "Amount, name and day", R.drawable.ic_edit) { editing = true }
            GroupRow("Always exclude", "Leave out every payment like this one", R.drawable.ic_block) { addingRule = true }
            val canCorrect = tx.status != Status.REVIEW || note != null || repeats != null && !tx.isPlanned
            if (canCorrect && !correcting) GroupRow("Something wrong?", if (repeats != null && !tx.isPlanned) "Such as that this is not ${repeats.of.name}" else if (note != null) "See the notification, or change what it means" else if (tx.incoming) "Say that you paid it" else "Say that you received it", R.drawable.ic_help) { correcting = true }
        }
        if (correcting) Group("Something wrong?") {
            if (repeats != null && !tx.isPlanned) GroupRow(repeats.of.isNot(tx), "Take it away from ${repeats.of.name}", R.drawable.ic_repeat) { repo.unlink(repeats.of, tx); onClose() }
            if (tx.status != Status.REVIEW) GroupSwitch("Money I received", "On if it was paid to you, and off if you paid it", R.drawable.ic_swap, tx.incoming) { repo.setDirection(tx, it) }
            if (note != null) GroupRow("Change how it is read", tx.text, R.drawable.ic_notifications) { reading = true }
            else if (tx.text.isNotBlank()) GroupRow("The notification", tx.text, R.drawable.ic_notifications)
        }
        Group { GroupRow("Remove", icon = R.drawable.ic_remove) { repo.remove(tx); onClose() } }
    }
    if (openRecurring && repeats != null) RecurringSheet(repeats, today) { openRecurring = false }
    if (repeating && start != null) RecurringDialog(start, tx, today, "Add a recurring payment", { repo.editRecurring(it, today) }, dues.map { it.of }, { repo.link(it, tx) }) { repeating = false }
    if (belonging) ChooseRecurring(dues.map { it.of }, { repo.link(it, tx) }) { belonging = false }
    if (spreading) SpreadDialog(tx, ledger, categories.settings) { spreading = false }
    if (editing) AddDialog(now, old = tx) { editing = false }
    if (addingRule) RuleDialog(Rule(tx.payee), now) { addingRule = false }
    if (choosing) {
        if (tx.incoming) ChoosePurchase(tx, ledger) { choosing = false } else ChoosePaybacks(tx, ledger) { choosing = false }
    }
}

/** What does not count anyway has nothing to spread. */
private fun canSpread(tx: Tx, settings: Settings) =
    Ledger.isPurchase(tx) && tx.status == Status.COUNTED && tx.time >= LocalDate.ofEpochDay(settings.startDay).startMillis()

/** Such as "1 000 kr a month, until May 2027". */
private fun spreadText(tx: Tx, ledger: Ledger, settings: Settings) =
    "${money(ledger.cost(tx) / tx.months)} a month, until ${settings.title(settings.monthOf(tx.time.date()).plusMonths(tx.months - 1L))}"

private val SPREAD_MONTHS = listOf(1, 2, 3, 6, 12, 24)

/** Lets a large purchase count a little at a time. */
@Composable
private fun SpreadDialog(tx: Tx, ledger: Ledger, settings: Settings, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var months by rememberSaveable { mutableStateOf(tx.months) }
    val new = tx.copy(months = months)
    val then = remember(ledger, months) { Ledger(ledger.txs.map { if (it.id == tx.id) new else it }) }
    Popup("Spread over how many months?", "Save", { repo.spread(tx, months); onClose() }, onClose, enabled = months != tx.months) {
        Segments(SPREAD_MONTHS.map { "$it" }, SPREAD_MONTHS.indexOf(months)) { months = SPREAD_MONTHS[it] }
        Text(
            if (months == 1) "All of it counts on the day you paid."
            else "${spreadText(new, ledger, settings)}. The first part counts on the day you paid. " +
                if (settings.setAside) "The others are set aside from the start of each month, so what is left to spend does not fall when they count."
                else "The others count on the first day of each month.",
        )
        LeftNow(settings, settings, ledger, then)
    }
}

/** On money received: the purchase it is for, or the likely ones to choose between. */
@Composable
private fun PaysBack(tx: Tx, ledger: Ledger, onChoose: () -> Unit) {
    val repo = LocalContext.current.repo
    val categories = LocalCategorizing.current.of
    val purchases = ledger.purchasesOf(tx)
    if (purchases.isNotEmpty()) {
        val left = ledger.leftOver(tx).takeIf { it >= KRONE && ledger.counts(tx) }
        Group("Pays back") {
            purchases.forEach { p ->
                val share = ledger.share(tx, p)
                GroupRow(
                    p.name,
                    listOf(
                        p.time.date().title(),
                        if (p.status != Status.COUNTED || tx.status != Status.COUNTED) "${money(p.amount, ore = true)}, not counted"
                        else if (share == p.amount) "All of ${money(p.amount, ore = true)}" else "${money(share, ore = true)} of ${money(p.amount, ore = true)}",
                    ).joinToString(" · "),
                    emoji = categories.emoji(p),
                )
            }
            if (left != null) GroupRow("Add a purchase", "${money(left, ore = true)} is left over, and does not count. It may be for something else you paid for.", R.drawable.ic_add, onClick = onChoose)
            else GroupRow("Change what it was for", icon = R.drawable.ic_edit, onClick = onChoose)
            GroupRow("Not for a purchase", icon = R.drawable.ic_close) { repo.link(tx, null) }
        }
    } else Group("What was this for?") {
        match(tx, ledger).candidates.take(3).forEach { p ->
            GroupRow(p.name, "${money(p.amount, ore = true)} · ${p.time.date().title()}", emoji = categories.emoji(p)) { repo.link(tx, p) }
        }
        val both = remember(tx, ledger) { together(tx, ledger) }
        if (both != null) GroupRow(both.purchases.names(), "${money(both.purchases.sumOf(ledger::cost), ore = true)} together", R.drawable.ic_add) { repo.linkAll(tx, both.purchases) }
        GroupRow("Choose a purchase", "It can be for more than one", R.drawable.ic_search, onClick = onChoose)
        if (tx.askLink) GroupRow("Not for a purchase", icon = R.drawable.ic_close) { repo.link(tx, null) }
    }
}

/** On a purchase: how many share it, and what has come back. */
@Composable
private fun Sharing(tx: Tx, ledger: Ledger, onAdd: () -> Unit) {
    val repo = LocalContext.current.repo
    val received = ledger.received(tx)
    Group("How many are sharing this?") {
        GroupBox {
            Segments((1..6).map { if (it == 1) "Me" else "$it" }, tx.shares - 1) { repo.share(tx, it + 1) }
            val owed = ledger.owed(tx)
            val lines = listOfNotNull(
                if (tx.shares > 1) "${money(tx.amount / tx.shares, ore = true)} each." else null,
                if (received.isNotEmpty()) "You have paid ${money(ledger.cost(tx), ore = true)}." else null,
                if (owed > 0) "${money(owed, ore = true)} is still owed to you." else null,
            )
            if (lines.isNotEmpty()) Hint(lines.joinToString(" "))
        }
        received.forEach { r ->
            val share = ledger.share(r, tx)
            GroupRow(
                r.name, (if (Parser.isRefund(r.text)) "Gave back " else "Paid ") + money(share, ore = true) + if (r.amount - share >= KRONE) " of ${money(r.amount, ore = true)}" else "",
                emoji = LocalCategorizing.current.of.emoji(r), end = { TextButton({ repo.unlink(r, tx) }) { Text("Not for this") } },
            )
        }
        GroupRow("Add people who paid back", icon = R.drawable.ic_add, onClick = onAdd)
    }
}

/** Ticks off what [tx] was for. Closes when all of it has been placed, which it mostly is by the first one. */
@Composable
fun ChoosePurchase(tx: Tx, ledger: Ledger, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var query by rememberSaveable { mutableStateOf("") }
    // In the order they had when the list was opened, so that rows do not jump when ticked.
    val order = remember {
        (ledger.purchasesOf(tx) + match(tx, ledger).candidates + together(tx, ledger)?.purchases.orEmpty() + ledger.txs.filter { Ledger.isPurchase(it) && it.time <= tx.time }).map { it.id }.distinct()
    }
    val byId = remember(ledger) { ledger.txs.associateBy { it.id } }
    val shown = order.mapNotNull(byId::get).filter { it.mentions(query) }.take(100)
    val chosen = ledger.purchasesOf(tx)
    val left = if (chosen.isEmpty()) tx.amount else ledger.leftOver(tx)
    ListPopup(
        "What was this for?", onClose, if (chosen.isEmpty()) "Cancel" else "Done",
        when {
            chosen.isEmpty() -> "${money(tx.amount, ore = true)} from ${tx.name}. It can be for more than one."
            left >= KRONE -> "${money(left, ore = true)} of ${money(tx.amount, ore = true)} is left. Choose what else it was for."
            else -> "${money(tx.amount, ore = true)} from ${tx.name}."
        },
        query, { query = it },
        empty = if (shown.isNotEmpty()) null else if (query.isBlank()) "There are no purchases before this" else "Nothing found",
    ) {
        items(shown.size, { shown[it].id }) {
            val p = shown[it]
            CheckRow(p.name, "${money(p.amount, ore = true)} · ${p.time.date().title()}", p in chosen) { add ->
                if (add) repo.link(tx, p) else repo.unlink(tx, p)
                val now = repo.ledger.value
                if (add && now.txs.find { it.id == tx.id }?.let(now::leftOver)?.let { it < KRONE } != false) onClose()
            }
        }
    }
}

/** Ticks off who has paid back a purchase, among everything received or by hand. */
@Composable
private fun ChoosePaybacks(purchase: Tx, ledger: Ledger, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var query by rememberSaveable { mutableStateOf("") }
    var byHand by rememberSaveable { mutableStateOf(false) }
    // In the order they had when the list was opened, so that rows do not jump when ticked.
    val order = remember { paybacksFor(purchase, ledger).map { it.id } }
    val shown = remember(ledger, query) {
        val byId = ledger.txs.associateBy { it.id }
        order.mapNotNull(byId::get).filter { it.mentions(query) }.take(100)
    }
    if (byHand) {
        AddPayback(purchase, ledger, query) { byHand = false; onClose() }
        return
    }
    ListPopup(
        "Who paid back?", onClose, "Done",
        "${purchase.name}, ${money(purchase.amount, ore = true)}. You have paid ${money(ledger.cost(purchase), ore = true)}.",
        query, { query = it },
        empty = if (shown.isNotEmpty()) null else if (query.isBlank()) "No money received yet" else "Nothing found",
        other = { TextButton({ byHand = true }) { Text("Add by hand") } },
    ) {
        items(shown.size, { shown[it].id }) {
            val tx = shown[it]
            val on = purchase.id in tx.purchases
            val others = ledger.purchasesOf(tx).filter { it.id != purchase.id }
            CheckRow(
                tx.name, listOfNotNull(money(tx.amount, ore = true), tx.time.date().title(), if (others.isEmpty()) null else if (on) "also for ${others.names()}" else "now for ${others.names()}").joinToString(" · "), on,
            ) { add -> if (add) repo.link(tx, purchase) else repo.unlink(tx, purchase) }
        }
    }
}

/** Starts from what was searched for, and from what each one's share would be. */
@Composable
private fun AddPayback(purchase: Tx, ledger: Ledger, query: String, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val searchedAmount = parseMoney(query)
    val share = (purchase.amount / purchase.shares).takeIf { purchase.shares > 1 && ledger.owed(purchase) > 0 }
    var name by rememberSaveable { mutableStateOf(if (searchedAmount == null) query.trim() else "") }
    var amount by rememberSaveable {
        mutableStateOf((searchedAmount ?: share)?.let(::plainMoney).orEmpty())
    }
    val parsed = parseMoney(amount)?.takeIf { it > 0 }
    Popup(
        "Add by hand", "Add", { repo.addPayback(purchase, name.trim(), parsed!!); onClose() }, onClose, enabled = parsed != null && name.isNotBlank(),
    ) {
        Text("For cash, or anything else that came without a notification.")
        TextBox(name, { name = it }, "Name")
        MoneyField(amount, { amount = it }, "Amount")
    }
}

private fun explain(tx: Tx) = when (tx.status) {
    Status.DUPLICATE if tx.isPlanned -> "Off because there was a notification about it"
    Status.DUPLICATE -> "Off because another app reported the same payment"
    Status.EXCLUDED if tx.askLink -> "Off because it does not pay back a purchase"
    Status.EXCLUDED -> "Off because of a rule, its category, the income settings or your own choice"
    else -> null
}

/** Adds an exclusion starting from [initial], or changes the one it is [replacing]. Also applies to what is already recorded this month. */
@Composable
fun RuleDialog(initial: Rule, now: Long, replacing: Rule? = null, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var text by rememberSaveable { mutableStateOf(initial.text) }
    var amount by rememberSaveable { mutableStateOf(initial.amount?.let(::plainMoney).orEmpty()) }
    val parsed = parseMoney(amount)
    val valid = if (amount.isBlank()) text.isNotBlank() else parsed != null
    Popup(
        if (replacing != null) "Edit the exclusion" else if (initial.text.isEmpty()) "Add an exclusion" else "Always exclude",
        if (replacing != null) "Save" else if (initial.text.isEmpty()) "Add" else "Exclude",
        {
            repo.addRule(Rule(text.trim(), parsed), repo.settings.value.run { firstDay(monthOf(now.date())) }.startMillis(), replacing)
            onClose()
        },
        onClose, enabled = valid,
    ) {
        Text(
            "Payments that match are recorded but not counted, whichever app they are from. This includes the ones so far this month." +
                if (replacing != null) " Those already excluded stay as they are." else "",
        )
        TextBox(text, { text = it }, "Name or text")
        MoneyField(amount, { amount = it }, "Exact amount (optional)", isError = amount.isNotBlank() && parsed == null)
    }
}

/**
 * For cash, and anything that came without a notification, such as what is behind a [gap] in the balance.
 * With [old], corrects one that was added before.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddDialog(now: Long, gap: Gap? = null, old: Tx? = null, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var incoming by rememberSaveable { mutableStateOf(false) }
    var amount by rememberSaveable { mutableStateOf((gap?.amount ?: old?.amount)?.let(::plainMoney).orEmpty()) }
    var payee by rememberSaveable { mutableStateOf(old?.payee.orEmpty()) }
    var day by rememberSaveable { mutableStateOf((old?.time ?: now).date().toEpochDay()) }
    var choosingDay by rememberSaveable { mutableStateOf(false) }
    val date = LocalDate.ofEpochDay(day)
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    val categorizer = LocalCategorizing.current.of
    var choosing by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf(false) }
    var count by rememberSaveable { mutableStateOf(categorizer.settings.countGifts) }
    val parsed = parseMoney(amount)?.takeIf { it > 0 }
    fun save() {
        val name = payee.trim().ifEmpty { if (old?.incoming ?: incoming) "Received" else "Payment" }
        val time = when {
            old != null && date == old.time.date() -> old.time
            date == now.date() -> now
            else -> date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
        if (old != null) repo.editManual(old, parsed!!, name, time)
        else repo.addManual(parsed!!, incoming, name, gap?.until ?: time, gap, category.takeIf { !incoming }, count)
        onClose()
    }
    Popup(if (old == null) "Add a payment" else "Edit the payment", if (old == null) "Add" else "Save", ::save, onClose, enabled = parsed != null) {
        if (gap == null && old == null) Segments(listOf("Paid", "Received"), if (incoming) 1 else 0) { incoming = it == 1 }
        MoneyField(amount, { amount = it }, "Amount")
        TextBox(payee, { payee = it }, "Name (optional)")
        if (gap == null) {
            OutlinedButton({ choosingDay = true }, Modifier.fillMaxWidth()) { Text(date.title()) }
            if (day < categorizer.settings.startDay) {
                Text("This is before the app started counting, so it does not change your budget. You can choose an earlier first day in Settings.")
            }
        }
        if (incoming && old == null) SwitchRow("Count in the budget", "What pays back a purchase always counts", count) { count = it }
        // An old one has its category in the sheet behind this.
        if (!incoming && old == null) Box {
            val found = categorizer[category] ?: categorizer[categorizer.current(Shops.category(payee, categorizer.learned))]
            OutlinedButton({ choosing = true }, Modifier.fillMaxWidth()) { Text(found?.let { "${it.emoji} ${it.name}" } ?: "Choose a category") }
            DropdownMenu(choosing, { choosing = false }) {
                val categories = categorizer.settings.categories
                val first = categorizer.settings.shownCategories(found?.id)
                (if (all) first + (categories - first.toSet()) else first).forEach { c ->
                    DropdownMenuItem({ Text("${c.emoji} ${c.name}") }, { category = c.id; choosing = false })
                }
                if (!all && first.size < categories.size) DropdownMenuItem({ Text("More") }, { all = true })
            }
        }
    }
    if (choosingDay) DayDialog(date, now.date().minusYears(10)..now.date(), { day = it.toEpochDay() }) { choosingDay = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayDialog(chosen: LocalDate, days: ClosedRange<LocalDate>, onChoose: (LocalDate) -> Unit, onClose: () -> Unit) {
    // The picker counts in days of UTC, whatever the time zone.
    val state = rememberDatePickerState(
        chosen.toEpochDay() * DAY_MS,
        yearRange = days.start.year..days.endInclusive.year,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = LocalDate.ofEpochDay(utcTimeMillis / DAY_MS) in days
        },
    )
    DatePickerDialog(
        onClose,
        confirmButton = {
            TextButton({ state.selectedDateMillis?.let { onChoose(LocalDate.ofEpochDay(it / DAY_MS)) }; onClose() }) { Text("Choose") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    ) { DatePicker(state) }
}
