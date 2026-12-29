package app.deltabudget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.deltabudget.Categorizer
import app.deltabudget.Due
import app.deltabudget.Ledger
import app.deltabudget.Period
import app.deltabudget.R
import app.deltabudget.Recurring
import app.deltabudget.Rule
import app.deltabudget.Settings
import app.deltabudget.Shops
import app.deltabudget.Span
import app.deltabudget.bills
import app.deltabudget.isPlanned
import app.deltabudget.Tx
import app.deltabudget.canInclude
import app.deltabudget.changedTo
import app.deltabudget.choices
import app.deltabudget.outgrown
import app.deltabudget.due
import app.deltabudget.keptOutBy
import app.deltabudget.leftAfter
import app.deltabudget.mentions
import app.deltabudget.money
import app.deltabudget.paid
import app.deltabudget.parseMoney
import app.deltabudget.recognisable
import app.deltabudget.repo
import app.deltabudget.snapshot
import app.deltabudget.stillToCome
import app.deltabudget.suggestRecurring
import app.deltabudget.toDate
import app.deltabudget.usualBudget
import app.deltabudget.withRecurring
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

private const val PAYMENTS_SHOWN = 6
private const val CHOICES_SHOWN = 100
private const val SKIPS_SHOWN = 45L

/** "15 January", with the year when it is far off. */
private fun LocalDate.short(today: LocalDate): String =
    format(DateTimeFormatter.ofPattern(if (abs(ChronoUnit.DAYS.between(today, this)) > 300) "d MMMM yyyy" else "d MMMM", Locale.ENGLISH))

/** When it comes, in few words. With [next] it says that it is about the next one. */
fun Due.time(today: LocalDate, next: Boolean = false): String {
    val days = ChronoUnit.DAYS.between(today, this.next)
    val time = when {
        isLost -> last?.let { "Last paid ${it.time.toDate().short(today)}" } ?: "Never came"
        isLate -> "Expected ${this.next.short(today)}"
        days == 0L -> "Today"
        days == 1L -> "Tomorrow"
        days <= 7 -> "In $days days"
        else -> this.next.short(today)
    }
    return if (next && !isLost && !isLate) "Next: ${time.replaceFirstChar(Char::lowercase)}" else time
}

private fun Due.price() = (if (of.varies) "about " else "") + money(amount, ore = !of.varies)

/** Rent, bills and subscriptions: what they cost, when they come, and those that look like it. */
@Composable
fun RecurringScreen(settings: Settings, ledger: Ledger, now: Long, onSetup: (Step) -> Unit, modifier: Modifier) {
    val categorizer = LocalCategorizing.current.of
    val today = now.date()
    val all = remember(categorizer, today) { due(settings, ledger, categorizer, today) }
    val suggested = remember(categorizer, today) { suggestRecurring(settings, ledger, categorizer, today) }
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    val asked = remember(categorizer, today) { recognisable(settings, ledger, categorizer, today) }

    val monthEnd = settings.firstDay(settings.monthOf(today).plusMonths(1))
    val (going, stopped) = all.partition { !it.isLost }
    val counted = going.filter { it.counts }
    val (late, coming) = going.partition { it.isLate }
    val (inside, outside) = coming.partition { it.counts }
    val (soon, later) = inside.partition { it.next < monthEnd }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (all.isEmpty()) item("setup") { SetupInvitation({ onSetup(Step.WHY) }, null) }
        if (counted.isNotEmpty()) item("sum") { Summary(settings, ledger, counted, now) }
        items(asked.size, { "a${asked[it].first.id}" }) { RecognizeCard(asked[it].first, asked[it].second) }
        dues("Paid yet?", "There has been no notification. Tap to say what happened.", late, categorizer, today) { open = it.of.id }
        if (all.isNotEmpty()) item("add") {
            FilledTonalButton({ onSetup(Step.OTHERS) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp)) { Text("Add a recurring payment") }
        }
        if (all.isNotEmpty() && suggested.isNotEmpty()) item("ask") { Heading("Do these repeat?", "They have come regularly so far.") }
        if (all.isNotEmpty()) items(suggested.size, { "s${suggested[it].shop}" }) { SuggestionRow(suggested[it], today) }
        fun section(title: String, text: String, list: List<Due>) = dues(title, text, list, categorizer, today) { open = it.of.id }
        section("Still to come this month", "", soon)
        section("Later", "", later)
        section("Outside the budget", "You have excluded these, so no money is set aside for them. Tap one to include it.", outside)
        section("Stopped?", "These have not come when they should. They are left out of the sums.", stopped)
    }
    all.find { it.of.id == open }?.let { RecurringSheet(it, today) { open = null } }
}

private fun LazyListScope.dues(title: String, text: String, list: List<Due>, categorizer: Categorizer, today: LocalDate, onClick: (Due) -> Unit) {
    if (list.isEmpty()) return
    item(title) { Heading(title, text) }
    items(list.size, { "r${list[it].of.id}" }) { DueRow(list[it], categorizer, today) { onClick(list[it]) } }
}

/** What is set aside this month, how much of it has been used, and what that leaves. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Summary(settings: Settings, ledger: Ledger, inside: List<Due>, now: Long) = Card(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    shape = MaterialTheme.shapes.extraLarge,
    colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
) {
    val month = settings.monthOf(now.date())
    val toCome = inside.stillToCome(settings, month)
    val paid = inside.paid(settings, month)
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column {
            Text("Still to come this month", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(money(toCome), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold)
        }
        if (paid + toCome > 0) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // The text below says the same.
            Box(
                Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest).clearAndSetSemantics {},
            ) {
                Box(Modifier.fillMaxWidth(paid.toFloat() / (paid + toCome)).height(12.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)))
            }
            Text(
                "${money(paid)} of ${money(paid + toCome)} is paid", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (settings.budgetFor(month) > 0) {
            val s = snapshot(settings, ledger, now)
            val left = inside.leftAfter(settings, ledger, month)
            Text(
                when {
                    settings.setAside && s.perDay > 0 -> "✓ Already set aside. You get ${money(s.perDay)} a day for everything else."
                    settings.setAside -> "These take the whole budget, so nothing is left for each day. Raise the budget in Settings."
                    left > 0 -> "Leaves ${money(left)} for everything else this month"
                    else -> "Takes you ${money(-left)} over budget by the end of the month"
                },
                style = MaterialTheme.typography.bodyLarge,
                color = if (if (settings.setAside) s.perDay > 0 else left > 0) MaterialTheme.colorScheme.onSurface else deltaColor(-1),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Figure("A month on average", money(inside.sumOf { it.perYear } / 12))
            Figure("A year", money(inside.sumOf { it.perYear }))
        }
    }
}

@Composable
private fun SuggestionRow(r: Recurring, today: LocalDate) {
    val repo = LocalContext.current.repo
    ListItem(
        headlineContent = { Text(r.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text((if (r.varies) "Different amounts" else money(r.amount, ore = true)) + ", ${r.every.short}") },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ repo.update { it.copy(notRecurring = it.notRecurring + r.shop) } }) { Text("No") }
                FilledTonalButton({ repo.update { it.withRecurring(r, today) } }) { Text("Yes") }
            }
        },
    )
}

@Composable
private fun DueRow(due: Due, categorizer: Categorizer, today: LocalDate, onClick: () -> Unit) = ListItem(
    headlineContent = { Text(due.of.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    leadingContent = {
        Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).clearAndSetSemantics {}, Alignment.Center) {
            val category = categorizer.current(Shops.category(due.of.name, categorizer.learned))
            Text(due.of.emoji.ifEmpty { due.last?.let(categorizer::emoji) ?: categorizer[category]?.emoji ?: UNKNOWN }, style = MaterialTheme.typography.titleLarge)
        }
    },
    supportingContent = {
        Column {
            Text(
                due.time(today) + if (due.of.every == Period.MONTH) "" else " · ${due.of.every.short}",
                color = if (due.isLate && !due.isLost) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (due.missed > 1) Text("No notification the last ${due.missed} times. Is it cancelled?")
            if (due.change != 0L) Text(due.changed(), color = deltaColor(-due.change))
        }
    },
    trailingContent = {
        Text(
            due.price().replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.titleMedium,
            color = if (due.isLost || !due.counts) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    },
    modifier = Modifier.clickable(onClick = onClick),
)

private fun Due.changed() = "${money(abs(change), ore = true)} ${if (change > 0) "more" else "less"} than before"

/** Leads to [RecurringScreen], and says the most important of what is there. */
@Composable
fun RecurringCard(settings: Settings, ledger: Ledger, now: Long, onClick: () -> Unit) {
    val categorizer = LocalCategorizing.current.of
    val today = now.date()
    val all = remember(categorizer, today) { due(settings, ledger, categorizer, today) }
    val suggested = remember(categorizer, today) { suggestRecurring(settings, ledger, categorizer, today).size }
    Card(
        onClick, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Recurring payments", style = MaterialTheme.typography.titleMedium)
            Text(
                listOfNotNull(
                    if (all.isEmpty()) null else "${money(all.stillToCome(settings, settings.monthOf(today)))} still to come this month",
                    if (suggested > 0) "$suggested to confirm" else null,
                ).joinToString(" · ").ifEmpty { "Rent, bills and subscriptions" },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One recurring payment: what it comes to, the payments so far, and ways to put right what is wrong. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecurringSheet(due: Due, today: LocalDate, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var including by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    val ledger by repo.ledger.collectAsStateWithLifecycle()
    // What was done, and how to undo it, is shown behind the sheet.
    fun then(action: () -> Unit): () -> Unit = { action(); onClose() }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val settings = LocalCategorizing.current.of.settings
            val saved = if (settings.setAside) remember(settings, ledger, due) { bills(settings, ledger, today, ZoneId.systemDefault()).saved(due.of) } else null
            RecurringDetails(
                due, today, saved,
                RecurringActions(
                    onEdit = { editing = true },
                    onInclude = if (settings.canInclude(due, settings.monthOf(today))) ({ including = true }) else null,
                    onNotThis = { then { repo.unlink(due.of, it) }() },
                    onPaid = then { repo.pay(due, today) },
                    onChoose = { choosing = true },
                    onSkip = then { repo.skip(due) },
                    onUnskip = { repo.unskip(due.of, it) },
                    onAdjust = then { repo.adjustBudget(due, today) },
                    onRemove = { if (due.of.raised > 0) removing = true else then { repo.removeRecurring(due, today, false) }() },
                ),
            )
        }
    }
    if (including) IncludeDialog(due, today) { including = false }
    if (editing) RecurringDialog(due.of, due.last, today, "Edit", { repo.editRecurring(it, today) }, cost = due.amount) { editing = false }
    if (choosing) ChoosePayment(due, ledger, { repo.link(due.of, it); onClose() }) { choosing = false }
    if (removing) RemoveDialog(due, { repo.removeRecurring(due, today, it); onClose() }) { removing = false }
}

/** What can be done about a recurring payment. */
class RecurringActions(
    val onEdit: () -> Unit = {},
    val onInclude: (() -> Unit)? = null,
    val onNotThis: (Tx) -> Unit = {},
    val onPaid: () -> Unit = {},
    val onChoose: () -> Unit = {},
    val onSkip: () -> Unit = {},
    val onUnskip: (LocalDate) -> Unit = {},
    val onAdjust: () -> Unit = {},
    val onRemove: () -> Unit = {},
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecurringDetails(due: Due, today: LocalDate, saved: Long?, actions: RecurringActions) {
    Column {
        Text(due.of.name, style = MaterialTheme.typography.titleLarge)
        Text(due.price().replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.headlineMedium)
        Text(
            if (due.isLost) "It should have come ${due.next.short(today)}. No money is set aside for it now."
            else due.of.every.short.replaceFirstChar(Char::uppercase) + " · " + due.time(today, next = true).replaceFirstChar(Char::lowercase) +
                if (due.isLate && saved != null && due.counts) ". The money stays set aside until ${due.until.short(today)}." else "",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (due.of.every != Period.MONTH) Figure("A month on average", money(due.perYear / 12))
        if (due.of.every != Period.YEAR) Figure("A year", money(due.perYear))
        if (!due.counts) Figure("Budget", "Outside")
        else if (saved != null && !due.isLost) Figure("Set aside so far", money(saved))
    }
    if (actions.onInclude != null) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "It is excluded, so it does not show in the budget at all. It can be part of it without changing what you have for the rest.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(actions.onInclude) { Text("Include in the budget") }
    }
    val more = due.outgrown
    if (abs(more) >= 100) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "It takes ${money(abs(more))} a month ${if (more > 0) "more" else "less"} than your budget has room for, so you have ${if (more > 0) "less" else "more"} for the rest.",
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedButton(actions.onAdjust) { Text("${if (more > 0) "Raise" else "Lower"} the budget by ${money(abs(more))}") }
    }
    if (due.change != 0L) Text("The last one was ${due.changed()}.", color = deltaColor(-due.change))
    if (due.of.guessed) Text("The app recognised the payment to ${due.payments.firstOrNull { !it.isPlanned }?.payee} by itself. Tap it below if it was something else.", style = MaterialTheme.typography.bodyMedium)
    // What there is a question about comes first.
    if (due.isLate) Problems(due, today, actions)
    if (due.payments.isNotEmpty()) Payments(due, today, actions.onNotThis)
    if (!due.isLate) Problems(due, today, actions)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(actions.onEdit) { Text("Edit") }
        TextButton(actions.onRemove) { Text("Remove") }
    }
}

/** What to call that [tx] is something else. It can have the same name. */
fun Recurring.isNot(tx: Tx) = if (Shops.key(tx.payee) == Shops.key(name)) "This was something else" else "This is not $name"

/** The payments so far. One that is tapped can be said to be something else. */
@Composable
private fun Payments(due: Due, today: LocalDate, onNotThis: (Tx) -> Unit) = Column {
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var all by rememberSaveable { mutableStateOf(false) }
    Text("Payments", style = MaterialTheme.typography.titleMedium)
    Text("Tap one if it is wrong", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    (if (all) due.payments else due.payments.take(PAYMENTS_SHOWN)).forEach { tx ->
        val isOpen = open == tx.id
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(if (isOpen) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
                .clickable(onClickLabel = if (isOpen) "Close" else "Change") { open = if (isOpen) null else tx.id },
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = if (isOpen) 12.dp else 0.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(tx.time.toDate().short(today), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(money(tx.amount, ore = true))
            }
            if (isOpen) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (tx.isPlanned) "${tx.sourceName}, without a notification" else "${tx.payee} · ${tx.sourceName}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton({ onNotThis(tx) }) { Text(if (tx.isPlanned) "It was not paid" else due.of.isNot(tx)) }
            }
        }
    }
    val more = due.payments.size - PAYMENTS_SHOWN
    if (more > 0 && !all) TextButton({ all = true }, contentPadding = PaddingValues(0.dp)) { Text("Show $more earlier") }
}

/** Asked right away when it has not come. Otherwise it is there for those who look for it. */
@Composable
private fun Problems(due: Due, today: LocalDate, actions: RecurringActions) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    var open by rememberSaveable { mutableStateOf(false) }
    // The user can regret one that was skipped until some time after it.
    due.skipped.filter { it >= today.minusDays(SKIPS_SHOWN) }.sorted().forEach { day ->
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("${day.short(today)} is skipped", Modifier.weight(1f))
            TextButton({ actions.onUnskip(day) }) { Text("Undo") }
        }
    }
    if (due.isLate) Text("Has it been paid?", style = MaterialTheme.typography.titleMedium)
    else if (open) Text("Something wrong?", style = MaterialTheme.typography.titleMedium)
    else OutlinedButton({ open = true }) { Text("Something wrong?") }
    if (due.isLate || open) {
        val day = due.next.short(today)
        Problem(
            if (due.isLate) "Yes, but there was no notification" else "It is paid already",
            "${money(due.amount, ore = true)} is added ${if (due.next < today) "on $day" else "today"}", actions.onPaid,
        )
        Problem(if (due.isLate) "Yes, let me find it" else "Find a payment that was this", "It can have another name or price", actions.onChoose)
        Problem(if (due.isLate) "No, skip it this time" else "Skip the next one", "$day. ${if (due.isLost) "The next one is waited for." else "What is set aside for it is given back."}", actions.onSkip)
    }
}

@Composable
private fun Problem(title: String, text: String, onClick: () -> Unit) = OutlinedCard(onClick, Modifier.fillMaxWidth()) {
    Column(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The payment that [due] was paid with, when the app did not see it. */
@Composable
private fun ChoosePayment(due: Due, ledger: Ledger, onChoose: (Tx) -> Unit, onClose: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val all = remember(due, ledger) { choices(due, ledger) }
    val shown = all.filter { it.mentions(query) }.take(CHOICES_SHOWN)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Which one was ${due.of.name}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchField(query, { query = it }, "Name or amount")
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    if (shown.isEmpty()) item { Text(if (query.isBlank()) "There are no other payments." else "Nothing found") }
                    items(shown.size, { shown[it].id }) {
                        val tx = shown[it]
                        ListItem(
                            headlineContent = { Text(tx.payee, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text("${money(tx.amount, ore = true)} · ${tx.time.date().title()}") },
                            colors = ListItemDefaults.colors(Color.Transparent),
                            modifier = Modifier.clickable { onChoose(tx) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

/** Which of [all] a payment was. */
@Composable
fun ChooseRecurring(all: List<Recurring>, onChoose: (Recurring) -> Unit, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text("Which one is it?") },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            all.forEach { r ->
                ListItem(
                    headlineContent = { Text(r.name) }, supportingContent = { Text(r.every.title) },
                    colors = ListItemDefaults.colors(Color.Transparent), modifier = Modifier.clickable { onChoose(r); onClose() },
                )
            }
        }
    },
    confirmButton = { TextButton(onClose) { Text("Cancel") } },
)

/** The budget was raised to have room for [due], so without it there would suddenly be more for the rest. */
@Composable
private fun RemoveDialog(due: Due, onRemove: (Boolean) -> Unit, onClose: () -> Unit) {
    var lower by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Remove ${due.of.name}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The payments so far are kept, but no more are expected.")
                SwitchRow(
                    "Lower the budget by ${money(due.of.raised)}",
                    if (lower) "It was raised by that for this. What you have for the rest stays the same." else "You get that much more for the rest each month.",
                    lower,
                ) { lower = it }
            }
        },
        confirmButton = { TextButton({ onRemove(lower); onClose() }) { Text("Remove") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
private fun IncludeDialog(due: Due, today: LocalDate, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val settings = LocalCategorizing.current.of.settings
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Include ${due.of.name}?") },
        text = { Text(includeText(settings, due, settings.monthOf(today))) },
        confirmButton = { TextButton({ repo.includeRecurring(due, today); onClose() }) { Text("Include") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

/** What the exclusion is about, to show in a sentence. */
fun Rule.words() = listOfNotNull(text.trim().takeIf(String::isNotEmpty)?.let { "“$it”" }, amount?.let { money(it, ore = true) }).joinToString(", ")

/** What including [due] will do, before it is done. */
fun includeText(settings: Settings, due: Due, month: YearMonth): String {
    val from = settings.usualBudget(month)
    val rules = settings.keptOutBy(due)
    val amount = if (due.of.every == Period.MONTH) due.amount else due.perYear / 12
    return "Your monthly budget goes from ${money(from)} to ${money(from + amount)}, and ${money(amount)} of it is set aside. " +
        (if (due.of.every == Period.MONTH) "" else "This month can be different, as it goes by what is due. ") + "What you get each day stays the same.\n\nThis applies from ${settings.title(month)}." +
        if (rules.isEmpty()) "" else "\n\nThis exclusion is removed: " + rules.joinToString { it.words() } + ". Other payments it matches will count from now on."
}

/** The recurring payment [tx] would be the start of, or null if its name does not tell it from others. */
fun Categorizer.recurring(tx: Tx): Recurring? =
    shop(tx)?.let { Recurring(tx.id, it, name(tx), tx.amount, Period.MONTH, tx.time.toDate().toEpochDay()) }

/**
 * Changes [old], whose latest payment is [last], or adds it if it is new. One without any payment is known only by
 * what is written here. The payment at hand may be one of [others] instead. [cost] is what it is expected to cost.
 */
@Composable
fun RecurringDialog(
    old: Recurring, last: Tx?, today: LocalDate, title: String, onSave: (Recurring) -> Unit, others: List<Recurring> = emptyList(),
    onOther: (Recurring) -> Unit = {}, cost: Long = old.amount, onClose: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(old.name) }
    var amount by rememberSaveable { mutableStateOf(if (cost == 0L) "" else money(cost, ore = true).removeSuffix("\u00A0kr")) }
    var every by rememberSaveable(stateSaver = periodSaver) { mutableStateOf(old.every) }
    var varies by rememberSaveable { mutableStateOf(old.varies) }
    var auto by rememberSaveable { mutableStateOf(old.auto) }
    /** Null to work it out from the last payment. */
    var day by rememberSaveable { mutableStateOf<Long?>(null) }
    var choosingDay by rememberSaveable { mutableStateOf(false) }
    var choosingOther by rememberSaveable { mutableStateOf(false) }

    val parsed = parseMoney(amount)?.takeIf { it > 0 }
    // Of one that varies only an average is known, so what is shown is not quite it.
    val isNewPrice = parsed != null && parsed != cost && amount != money(cost, ore = true).removeSuffix("\u00A0kr")
    val changed = old.changedTo(name, parsed?.takeIf { isNewPrice }, every, day, varies, auto, last)
    val next = changed.next(last)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (others.isNotEmpty()) OutlinedButton({ choosingOther = true }, Modifier.fillMaxWidth()) { Text("It is one I have added") }
                OutlinedTextField(
                    name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true,
                    supportingText = if (last == null) ({ Text("When a payment like it comes, the app asks if this is it") }) else null,
                )
                MoneyField(amount, { amount = it }, if (varies) "About how much" else if (last == null) "Amount" else "Amount from now on", isError = amount.isNotBlank() && parsed == null)
                RecurringChoices(every, { every = it }, next, today, { choosingDay = true }, varies, { varies = it }, auto) { auto = it }
            }
        },
        confirmButton = { TextButton({ onSave(changed); onClose() }, enabled = name.isNotBlank() && parsed != null) { Text("Save") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
    if (choosingOther) ChooseRecurring(others, { onOther(it); onClose() }) { choosingOther = false }
    if (choosingDay) DayDialog(next, today.minusMonths(1)..today.plusYears(2), { day = it.toEpochDay() }) { choosingDay = false }
}

/** So that it is kept when the phone is turned. */
private val periodSaver = listSaver<Period, Any>({ listOf(it.times, it.span.name) }, { Period(it[0] as Int, Span.valueOf(it[1] as String)) })

private val COMMON = listOf(Period.MONTH, Period.WEEK, Period.QUARTER, Period.HALF_YEAR, Period.YEAR)

/** The usual ones to tap, and any other to put together. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PeriodChoice(every: Period, onEvery: (Period) -> Unit) {
    var other by rememberSaveable { mutableStateOf(every !in COMMON) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), maxItemsInEachRow = 2) {
            (COMMON + null).forEach { p ->
                val on = if (p == null) other else !other && every == p
                Box(
                    // An outline shows on any background, also that of a dialog.
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .border(1.dp, if (on) Color.Transparent else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .selectable(on, role = Role.RadioButton) { other = p == null; onEvery(p ?: if (every in COMMON) Period(2, Span.WEEK) else every) }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    Alignment.CenterStart,
                ) {
                    Text(
                        if (p == null) "Other" else p.title, style = MaterialTheme.typography.bodyLarge, fontWeight = if (on) FontWeight.SemiBold else null,
                        color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        if (other) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(every.title, style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ onEvery(every.copy(times = every.times - 1)) }, enabled = every.times > 1) { Text("−", Modifier.semantics { contentDescription = "Less often by one" }) }
                    OutlinedButton({ onEvery(every.copy(times = every.times + 1)) }, enabled = every.times < 52) { Text("+", Modifier.semantics { contentDescription = "More by one" }) }
                }
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Span.entries.forEachIndexed { i, span ->
                    SegmentedButton(every.span == span, { onEvery(every.copy(span = span)) }, SegmentedButtonDefaults.itemShape(i, Span.entries.size)) {
                        Text(span.title.replaceFirstChar(Char::uppercase) + "s")
                    }
                }
            }
        }
    }
}

@Composable
fun RecurringChoices(
    every: Period, onEvery: (Period) -> Unit, next: LocalDate, today: LocalDate, onDay: () -> Unit, varies: Boolean, onVaries: (Boolean) -> Unit,
    auto: Boolean, onAuto: (Boolean) -> Unit,
) {
    PeriodChoice(every, onEvery)
    OutlinedButton(onDay, Modifier.fillMaxWidth()) { Text("Next: ${next.short(today)}") }
    SwitchRow("The amount varies", "Such as for electricity. Every payment to the shop is then this one.", varies, onChange = onVaries)
    AutoRow(auto, onAuto)
}

/** Whether the app is to add the payment by itself. */
@Composable
fun AutoRow(auto: Boolean, onAuto: (Boolean) -> Unit) = SwitchRow(
    "Count it without a notification", if (auto) "It counts on the day by itself. If a notification comes, also some days earlier or later, that is used instead." else "It counts only when a notification comes",
    auto, onChange = onAuto,
)
