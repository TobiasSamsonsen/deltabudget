package app.deltabudget.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.deltabudget.DAY_MS
import app.deltabudget.Gap
import app.deltabudget.MANUAL
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.deltabudget.Ledger
import app.deltabudget.Rule
import app.deltabudget.Shops
import app.deltabudget.Status
import app.deltabudget.Tx
import app.deltabudget.due
import app.deltabudget.isPlanned
import app.deltabudget.match
import app.deltabudget.mentions
import app.deltabudget.money
import app.deltabudget.parseMoney
import app.deltabudget.paybacksFor
import app.deltabudget.repo
import app.deltabudget.startMillis
import app.deltabudget.withValidParts
import java.time.LocalDate
import java.time.ZoneId

/** One payment: what the notification said, and whether it counts. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TxSheet(tx: Tx, ledger: Ledger, now: Long, onCategory: (Tx) -> Unit, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var addingRule by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var reading by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var repeating by rememberSaveable { mutableStateOf(false) }
    var belonging by rememberSaveable { mutableStateOf(false) }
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
    fun finish(changed: Tx) {
        repo.edit(changed)
        onClose()
    }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text(tx.payee, style = MaterialTheme.typography.titleLarge)
                Text((if (tx.incoming) "+" else "") + money(tx.amount, ore = true), style = MaterialTheme.typography.headlineMedium)
                Text(
                    // One without a notification has a day, but no time.
                    tx.time.date().title() + (if (tx.isPlanned) "" else " at ${tx.time.clock()}") + " · ${tx.sourceName}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (tx.text.isNotBlank()) Text(tx.text, style = MaterialTheme.typography.bodyMedium)

            if (tx.status == Status.COUNTED || tx.status == Status.EXCLUDED) {
                val categorizer = LocalCategorizing.current.of
                OutlinedCard({ onCategory(tx) }, Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        Text(categorizer.emoji(tx), Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
                        Column {
                            Text(categorizer.describe(tx), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (tx.incoming) "Tap to change" else "Tap to change or split",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (tx.status == Status.REVIEW) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ finish(tx.copy(status = Status.COUNTED, incoming = false)) }) { Text("I paid this") }
                    OutlinedButton({ finish(tx.copy(status = Status.COUNTED, incoming = true)) }) { Text("I received this") }
                }
            } else {
                SwitchRow("Count in the budget", explain(tx), tx.status == Status.COUNTED) {
                    repo.edit(tx.copy(status = if (it) Status.COUNTED else Status.EXCLUDED))
                }
                SwitchRow("Money I received", null, tx.incoming) {
                    repo.edit(tx.copy(incoming = it, linkedTo = null, askLink = false, shares = 1).withValidParts())
                }
                if (tx.incoming && tx.status == Status.COUNTED) PaysBack(tx, ledger) { choosing = true }
                if (Ledger.isPurchase(tx)) Sharing(tx, ledger) { choosing = true }
            }
            if (repeats != null) OutlinedCard({ openRecurring = true }, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Repeats ${repeats.of.every.title.lowercase()}", style = MaterialTheme.typography.bodyLarge)
                    Text(repeats.time(today, next = true) + if (categories.settings.setAside && repeats.counts) ". Set aside in the budget." else "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (start != null) OutlinedButton({ repeating = true }) { Text("It repeats") }
            // The name does not tell it from others, but the user can.
            else if (Ledger.isPurchase(tx) && dues.isNotEmpty()) OutlinedButton({ belonging = true }) { Text("It is a recurring payment") }
            if (repeats != null && !tx.isPlanned) OutlinedButton({ repo.unlink(repeats.of, tx); onClose() }) { Text(repeats.of.isNot(tx)) }
            if (tx.source == MANUAL) OutlinedButton({ editing = true }) { Text("Edit") }
            if (note != null) OutlinedButton({ reading = true }) { Text("Change how it is read") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ addingRule = true }) { Text("Always exclude") }
                TextButton({ repo.remove(tx); onClose() }) { Text("Remove") }
            }
        }
    }
    if (openRecurring && repeats != null) RecurringSheet(repeats, today) { openRecurring = false }
    if (repeating && start != null) RecurringDialog(start, tx, today, "Recurring payment", { repo.editRecurring(it, today) }, dues.map { it.of }, { repo.link(it, tx) }) { repeating = false }
    if (belonging) ChooseRecurring(dues.map { it.of }, { repo.link(it, tx) }) { belonging = false }
    if (editing) AddDialog(now, old = tx) { editing = false }
    if (addingRule) RuleDialog(Rule(tx.payee), now) { addingRule = false }
    if (choosing) {
        if (tx.incoming) ChoosePurchase(tx, ledger) { choosing = false } else ChoosePaybacks(tx, ledger) { choosing = false }
    }
}

/** On money received: the purchase it is for, or the likely ones to choose between. */
@Composable
private fun PaysBack(tx: Tx, ledger: Ledger, onChoose: () -> Unit) {
    val repo = LocalContext.current.repo
    val purchase = ledger.purchaseOf(tx)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (purchase != null) {
            Text("Pays back ${purchase.payee}", style = MaterialTheme.typography.titleMedium)
            Text(
                "${money(purchase.amount, ore = true)}, ${purchase.time.date().title()}. " +
                    if (purchase.status == Status.COUNTED) "It counts on that day." else "Not counted, because the purchase is not.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onChoose) { Text("Change") }
                TextButton({ repo.link(tx, null) }) { Text("Not for a purchase") }
            }
        } else {
            Text("What was this for?", style = MaterialTheme.typography.titleMedium)
            match(tx, ledger).candidates.take(3).forEach { p ->
                OutlinedButton({ repo.link(tx, p) }, Modifier.fillMaxWidth()) {
                    Text("${p.payee}, ${money(p.amount, ore = true)}, ${p.time.date().title()}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onChoose) { Text("Choose a purchase") }
                if (tx.askLink) TextButton({ repo.link(tx, null) }) { Text("Not for a purchase") }
            }
        }
    }
}

/** On a purchase: how many share it, and what has come back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sharing(tx: Tx, ledger: Ledger, onAdd: () -> Unit) {
    val repo = LocalContext.current.repo
    val received = ledger.received(tx)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("How many are sharing this?", style = MaterialTheme.typography.titleMedium)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            for (n in 1..6) {
                SegmentedButton(tx.shares == n, { repo.share(tx, n) }, SegmentedButtonDefaults.itemShape(n - 1, 6), icon = {}) {
                    Text(if (n == 1) "Me" else "$n")
                }
            }
        }
        received.forEach { r ->
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("${r.payee} paid ${money(r.amount, ore = true)}", Modifier.weight(1f))
                TextButton({ repo.link(r, null) }) { Text("Unlink") }
            }
        }
        OutlinedButton(onAdd) { Text("Add people who paid back") }
        val owed = ledger.owed(tx)
        val lines = listOfNotNull(
            if (tx.shares > 1) "${money(tx.amount / tx.shares, ore = true)} each." else null,
            if (received.isNotEmpty()) "You have paid ${money(ledger.cost(tx), ore = true)}." else null,
            if (owed > 0) "${money(owed, ore = true)} is still owed to you." else null,
        )
        if (lines.isNotEmpty()) {
            Text(lines.joinToString(" "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ChoosePurchase(tx: Tx, ledger: Ledger, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val likely = match(tx, ledger).candidates
    var query by rememberSaveable { mutableStateOf("") }
    val purchases = (likely + ledger.txs.filter { Ledger.isPurchase(it) && it.time <= tx.time }).distinctBy { it.id }.filter { it.mentions(query) }.take(100)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Choose the purchase") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchField(query, { query = it }, "Name or amount")
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    if (purchases.isEmpty()) item { Text(if (query.isBlank()) "There are no purchases before this." else "Nothing found") }
                    items(purchases.size, { purchases[it].id }) {
                        val p = purchases[it]
                        ListItem(
                            headlineContent = { Text(p.payee, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text("${money(p.amount, ore = true)} · ${p.time.date().title()}") },
                            colors = ListItemDefaults.colors(Color.Transparent),
                            modifier = Modifier.clickable { repo.link(tx, p); onClose() },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Cancel") } },
    )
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
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Who paid back?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${purchase.payee}, ${money(purchase.amount, ore = true)}. You have paid ${money(ledger.cost(purchase), ore = true)}.")
                SearchField(query, { query = it }, "Name or amount")
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    if (shown.isEmpty()) item { Text(if (query.isBlank()) "No money received yet." else "Nothing found") }
                    items(shown.size, { shown[it].id }) {
                        val tx = shown[it]
                        val on = tx.linkedTo == purchase.id
                        val other = ledger.purchaseOf(tx)?.takeIf { !on }
                        ListItem(
                            headlineContent = { Text(tx.payee, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Text(
                                    listOfNotNull(
                                        money(tx.amount, ore = true), tx.time.date().title(), other?.let { o -> "now for ${o.payee}" },
                                    ).joinToString(" · "),
                                )
                            },
                            leadingContent = { Checkbox(on, null) },
                            colors = ListItemDefaults.colors(Color.Transparent),
                            modifier = Modifier.toggleable(on, role = Role.Checkbox) { add -> repo.link(tx, if (add) purchase else null) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Done") } },
        dismissButton = { TextButton({ byHand = true }) { Text("Add by hand") } },
    )
}

/** Starts from what was searched for, and from what each one's share would be. */
@Composable
private fun AddPayback(purchase: Tx, ledger: Ledger, query: String, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val searchedAmount = parseMoney(query)
    val share = (purchase.amount / purchase.shares).takeIf { purchase.shares > 1 && ledger.owed(purchase) > 0 }
    var name by rememberSaveable { mutableStateOf(if (searchedAmount == null) query.trim() else "") }
    var amount by rememberSaveable {
        mutableStateOf((searchedAmount ?: share)?.let { money(it, ore = true).removeSuffix("\u00A0kr") }.orEmpty())
    }
    val parsed = parseMoney(amount)?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add by hand") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("For cash, or anything else that came without a notification.")
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                MoneyField(amount, { amount = it }, "Amount")
            }
        },
        confirmButton = {
            TextButton({ repo.addPayback(purchase, name.trim(), parsed!!); onClose() }, enabled = parsed != null && name.isNotBlank()) {
                Text("Add")
            }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

private fun explain(tx: Tx) = when (tx.status) {
    Status.DUPLICATE if tx.isPlanned -> "Off because there was a notification about it"
    Status.DUPLICATE -> "Off because another app reported the same payment"
    Status.EXCLUDED -> "Off because of a rule, the income settings or your own choice"
    else -> null
}

@Composable
fun SwitchRow(title: String, text: String?, checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) = Row(
    modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (text != null) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Switch(checked, null)
}

/** Adds an exclusion starting from [initial], or changes the one it is [replacing]. Also applies to what is already recorded this month. */
@Composable
fun RuleDialog(initial: Rule, now: Long, replacing: Rule? = null, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var text by rememberSaveable { mutableStateOf(initial.text) }
    var amount by rememberSaveable { mutableStateOf(initial.amount?.let { money(it, ore = true).removeSuffix("\u00A0kr") }.orEmpty()) }
    val parsed = parseMoney(amount)
    val valid = if (amount.isBlank()) text.isNotBlank() else parsed != null
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Always exclude") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Payments that match are recorded but not counted, whichever app they are from. This includes the ones so far this month." +
                        if (replacing != null) " Those already excluded stay as they are." else "",
                )
                OutlinedTextField(text, { text = it }, label = { Text("Name or text") }, singleLine = true)
                MoneyField(amount, { amount = it }, "Exact amount (optional)", isError = amount.isNotBlank() && parsed == null)
            }
        },
        confirmButton = {
            TextButton({
                repo.addRule(Rule(text.trim(), parsed), repo.settings.value.run { firstDay(monthOf(now.date())) }.startMillis(), replacing)
                onClose()
            }, enabled = valid) { Text(if (replacing != null) "Save" else "Exclude") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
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
    var amount by rememberSaveable { mutableStateOf((gap?.amount ?: old?.amount)?.let { money(it, ore = true).removeSuffix("\u00A0kr") }.orEmpty()) }
    var payee by rememberSaveable { mutableStateOf(old?.payee.orEmpty()) }
    var day by rememberSaveable { mutableStateOf((old?.time ?: now).date().toEpochDay()) }
    var choosingDay by rememberSaveable { mutableStateOf(false) }
    val date = LocalDate.ofEpochDay(day)
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    val categorizer = LocalCategorizing.current.of
    var choosing by remember { mutableStateOf(false) }
    val parsed = parseMoney(amount)?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (old == null) "Add a payment" else "Edit the payment") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (gap == null && old == null) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("Paid", "Received").forEachIndexed { i, label ->
                        SegmentedButton(incoming == (i == 1), { incoming = i == 1 }, SegmentedButtonDefaults.itemShape(i, 2)) {
                            Text(label)
                        }
                    }
                }
                MoneyField(amount, { amount = it }, "Amount")
                OutlinedTextField(payee, { payee = it }, label = { Text("Description") }, singleLine = true)
                if (gap == null) {
                    OutlinedButton({ choosingDay = true }, Modifier.fillMaxWidth()) { Text(date.title()) }
                    if (day < categorizer.settings.startDay) Text(
                        "This is before the app started counting, so it does not change your budget. You can choose an earlier first day in Settings.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // An old one has its category in the sheet behind this.
                if (!incoming && old == null) Box {
                    val found = categorizer[category] ?: categorizer[categorizer.current(Shops.category(payee, categorizer.learned))]
                    OutlinedButton({ choosing = true }, Modifier.fillMaxWidth()) { Text(found?.let { "${it.emoji} ${it.name}" } ?: "Choose a category") }
                    DropdownMenu(choosing, { choosing = false }) {
                        categorizer.settings.categories.forEach { c ->
                            DropdownMenuItem({ Text("${c.emoji}  ${c.name}") }, { category = c.id; choosing = false })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                val name = payee.trim().ifEmpty { if (old?.incoming ?: incoming) "Received" else "Payment" }
                val time = when {
                    old != null && date == old.time.date() -> old.time
                    date == now.date() -> now
                    else -> date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }
                if (old != null) repo.editManual(old, parsed!!, name, time)
                else repo.addManual(parsed!!, incoming, name, gap?.until ?: time, gap, category.takeIf { !incoming })
                onClose()
            }, enabled = parsed != null) { Text(if (old == null) "Add" else "Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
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
            TextButton({ state.selectedDateMillis?.let { onChoose(LocalDate.ofEpochDay(it / DAY_MS)) }; onClose() }) { Text("OK") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    ) { DatePicker(state) }
}
