package app.deltabudget.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.deltabudget.Applied
import app.deltabudget.Ledger
import app.deltabudget.Period
import app.deltabudget.R
import app.deltabudget.Recurring
import app.deltabudget.Settings
import app.deltabudget.Setup
import app.deltabudget.Shops
import app.deltabudget.Tx
import app.deltabudget.applied
import app.deltabudget.candidates
import app.deltabudget.money
import app.deltabudget.monthly
import app.deltabudget.parseMoney
import app.deltabudget.repo
import app.deltabudget.snapshot
import app.deltabudget.suggestRecurring
import app.deltabudget.usualBudget
import app.deltabudget.withRecurring
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

enum class Step { WHY, HOME, FOUND, OTHERS, BUDGET, REVIEW }

private enum class Ask { WHICH, AMOUNT, WHEN }

/** One that is being added, a question at a time. */
@Serializable
private data class Adding(
    val name: String,
    val emoji: String,
    val isHome: Boolean = false,
    val asks: List<Ask>,
    val at: Int = 0,
    /** The payment it was chosen from. */
    val from: Long? = null,
    val amount: String = "",
    val varies: Boolean = false,
    val every: Period = Period.MONTH,
    val day: Long? = null,
    val auto: Boolean = true,
    val category: String? = null,
)

@Serializable
private data class Draft(
    val step: Step,
    val items: List<Recurring> = emptyList(),
    /** Which of [items] is the home. */
    val home: Long? = null,
    val declined: Set<String> = emptySet(),
    val makeRoom: Boolean? = null,
    /** Instead of [makeRoom], to have [budget] for all of it. */
    val newBudget: Boolean = false,
    val budget: String = "",
    val adding: Adding? = null,
)

private val draftSaver = Saver<Draft, String>({ Json.encodeToString(it) }, { Json.decodeFromString(it) })

private class Kind(val name: String, val emoji: String, val category: String, val varies: Boolean = false)

private val KINDS = listOf(
    Kind("Electricity", "⚡", "home", varies = true), Kind("Internet", "🌐", "home"), Kind("Phone", "📱", "home"), Kind("Insurance", "🛡️", "home"),
    Kind("Loan", "🏦", "home"), Kind("Gym", "🏋️", "health"), Kind("Streaming", "📺", "subscriptions"), Kind("Travel card", "🚌", "transport"),
)

private const val SHOWN = 6

/**
 * Sets up the recurring payments one question at a time, starting [from] a step. Nothing is saved before the end.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecurringSetup(settings: Settings, ledger: Ledger, now: Long, from: Step, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val categorizer = LocalCategorizing.current.of
    val today = now.date()
    val suggested = remember(categorizer, today) { if (from == Step.WHY) suggestRecurring(settings, ledger, categorizer, today) else emptyList() }
    var draft by rememberSaveable(stateSaver = draftSaver) { mutableStateOf(Draft(from)) }
    var leaving by rememberSaveable { mutableStateOf(false) }

    val own = draft.items.map { it.shop }.toSet()
    val found = suggested.filter { it.shop !in own }
    val isPastFound = draft.step > Step.FOUND
    val items = draft.items + if (isPastFound) found.filter { it.shop !in draft.declined } else emptyList()
    val steps = Step.entries.filter { it >= from && (it != Step.FOUND || found.isNotEmpty()) }
    val hasBudget = settings.budgetFor(settings.monthOf(today)) > 0
    val typedBudget = parseMoney(draft.budget)?.takeIf { it > 0 }

    fun go(by: Int) {
        val i = steps.indexOf(draft.step) + by
        if (i in steps.indices) draft = draft.copy(step = steps[i]) else if (draft.items.isEmpty()) onClose() else leaving = true
    }
    fun change(adding: Adding?) { draft = draft.copy(adding = adding) }
    fun payment(id: Long?) = ledger.txs.find { it.id == id }
    fun add(a: Adding) {
        val tx = payment(a.from)
        val shop = tx?.let(categorizer::shop)
        val r = if (tx != null && shop != null) {
            Recurring(tx.id, shop, categorizer.name(tx), tx.amount, a.every, tx.time.date().toEpochDay(), a.varies, emoji = a.emoji).moved(a.every, a.day, tx)
        } else {
            Recurring(System.currentTimeMillis(), Shops.key(a.name), a.name.trim(), parseMoney(a.amount)!!, a.every, a.day!!, a.varies, emoji = a.emoji, auto = a.auto, category = a.category)
        }
        val others = draft.items.filter { !a.isHome || it.id != draft.home }
        draft = draft.copy(items = others + r, home = if (a.isHome) r.id else draft.home, adding = null)
        if (a.isHome) go(1)
    }
    fun back() {
        val a = draft.adding
        when {
            a == null -> go(-1)
            // Chosen from the payments, or not after all: back to typing it in.
            a.asks[0] == Ask.WHICH && a.at == 0 -> change(a.copy(asks = TYPED, from = null))
            a.at > 0 -> change(a.copy(at = a.at - 1))
            else -> change(null)
        }
    }
    fun forward(a: Adding) = if (a.at < a.asks.lastIndex) change(a.copy(at = a.at + 1)) else add(a)
    BackHandler { back() }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(if (from == Step.WHY) "Recurring payments" else "Add payments") },
                    navigationIcon = { IconButton({ back() }) { Icon(painterResource(R.drawable.ic_back), "Back") } },
                    actions = { TextButton({ if (draft.items.isEmpty()) onClose() else leaving = true }) { Text("Close") } },
                )
                // Never empty, and a question within a step counts as part of the way.
                val part = draft.adding?.let { (it.at + 1f) / (it.asks.size + 1) } ?: 0f
                LinearProgressIndicator({ (steps.indexOf(draft.step) + 1 + part) / (steps.size + 1) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding).imePadding()) {
            // Each question starts at its top.
            key(draft.step, draft.adding?.at) {
                val a = draft.adding
                val choices = remember { candidates(settings, ledger, categorizer, today, items.map { it.shop }.toSet(), a?.isHome == true).take(SHOWN) }
                val setup = Setup(items, draft.declined, draft.makeRoom == true, if (hasBudget && !draft.newBudget) null else typedBudget)
                when {
                    a != null -> when (a.asks[a.at]) {
                        Ask.WHICH -> WhichStep(
                            a, choices,
                        ) { tx -> change(a.copy(from = tx.id, at = 1)) }
                        Ask.AMOUNT -> AmountStep(a, ::change, if (choices.isEmpty()) null else ({ change(a.copy(asks = listOf(Ask.WHICH, Ask.WHEN), at = 0)) })) { forward(a) }
                        Ask.WHEN -> WhenStep(a, payment(a.from), today, ::change) { forward(a) }
                    }
                    draft.step == Step.WHY -> WhyStep { go(1) }
                    draft.step == Step.HOME -> HomeStep(
                        draft.items.find { it.id == draft.home }, today,
                        onYes = { name -> change(Adding(name, "🏠", isHome = true, asks = TYPED, category = "home")) },
                        onNone = { draft = draft.copy(items = draft.items.filter { it.id != draft.home }, home = null); go(1) },
                    ) { go(1) }
                    draft.step == Step.FOUND -> FoundStep(found, draft.declined, { draft = draft.copy(declined = it) }) { go(1) }
                    draft.step == Step.OTHERS -> OthersStep(
                        items, today,
                        onRemove = { r ->
                            draft = if (r in draft.items) draft.copy(items = draft.items - r, home = draft.home.takeIf { it != r.id }) else draft.copy(declined = draft.declined + r.shop)
                        },
                        onAdd = { kind ->
                            change(Adding(kind?.name.orEmpty(), kind?.emoji ?: "🔁", asks = TYPED, varies = kind?.varies == true, category = kind?.category))
                        },
                    ) {
                        if (items.isNotEmpty()) go(1) else {
                            repo.update { it.copy(recurringAsked = true, notRecurring = it.notRecurring + draft.declined) }
                            onClose()
                        }
                    }
                    draft.step == Step.BUDGET -> BudgetStep(
                        settings, ledger, now, setup, draft.makeRoom, draft.newBudget, draft.budget,
                        onRoom = { draft = draft.copy(makeRoom = it, newBudget = false) },
                        onNew = { draft = draft.copy(makeRoom = null, newBudget = true) },
                        onType = { draft = draft.copy(budget = it) },
                    ) { go(1) }
                    else -> ReviewStep(settings, ledger, now, setup) { repo.finish(setup, today); onClose() }
                }
            }
        }
    }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("Leave without saving?") },
        text = { Text("What you have added here is not kept.") },
        confirmButton = { TextButton(onClose) { Text("Leave") } },
        dismissButton = { TextButton({ leaving = false }) { Text("Stay") } },
    )
}

/** What to ask about one that has not come yet. */
private val TYPED = listOf(Ask.AMOUNT, Ask.WHEN)

/** One question, with what leads on always in the same place. */
@Composable
private fun Page(
    title: String, text: String?, next: String, enabled: Boolean = true, onNext: (() -> Unit)?, other: String? = null, onOther: () -> Unit = {},
    content: @Composable () -> Unit,
) = Column(Modifier.fillMaxSize()) {
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            if (text != null) Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        content()
    }
    if (onNext != null || other != null) Column(Modifier.navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (onNext != null) Button(onNext, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled) { Text(next, style = MaterialTheme.typography.titleMedium) }
        if (other != null) TextButton(onOther, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(other) }
    }
}

@Composable
private fun WhyStep(onNext: () -> Unit) = Page(
    "Rent and bills should not eat your daily budget", "The app can set that money aside first, so you only see what is yours to spend.",
    "Start", onNext = onNext,
) {
    Picture("Without", "The day rent is paid, you seem far behind.", listOf(0f, .14f, .28f, .42f, -.58f, -.44f, -.3f, -.16f, -.02f), colorResource(R.color.negative))
    Picture("With", "Rent is paid, and you are still on track.", listOf(0f, .07f, .14f, .21f, .28f, .35f, .42f, .49f, .56f), colorResource(R.color.positive))
    Text("Nothing changes until you save at the end.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** How the delta goes through a month where rent is paid in the middle. [text] says what it shows. */
@Composable
private fun Picture(title: String, text: String, points: List<Float>, color: Color) = Card(
    Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
) {
    val zero = MaterialTheme.colorScheme.outline
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(Modifier.fillMaxWidth().height(60.dp).padding(top = 8.dp)) {
            fun at(i: Int) = Offset(size.width * i / points.lastIndex, size.height * (.5f - points[i] * .8f))
            drawLine(zero, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
            val line = Path().apply { points.indices.forEach { if (it == 0) moveTo(at(it).x, at(it).y) else lineTo(at(it).x, at(it).y) } }
            drawPath(line, color, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Something to choose, which can be tapped anywhere. */
@Composable
private fun Choice(title: String, text: String?, emoji: String? = null, trailing: String? = null, control: (@Composable () -> Unit)? = null, modifier: Modifier = Modifier, onClick: () -> Unit) =
    OutlinedCard(onClick, modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 72.dp).padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            control?.invoke()
            if (emoji != null) Text(emoji, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (trailing != null) Text(trailing, style = MaterialTheme.typography.titleMedium)
        }
    }

@Composable
private fun PaymentChoice(tx: Tx, onClick: () -> Unit) {
    val categorizer = LocalCategorizing.current.of
    Choice(categorizer.name(tx), "Paid ${tx.time.date().inSentence()}", categorizer.emoji(tx), money(tx.amount), onClick = onClick)
}

@Composable
private fun HomeStep(chosen: Recurring?, today: LocalDate, onYes: (String) -> Unit, onNone: () -> Unit, onNext: () -> Unit) = Page(
    "Do you pay rent or a mortgage?",
    if (chosen != null) null else "It is usually the largest one, so it matters the most.",
    "Continue", onNext = if (chosen != null) onNext else null, other = if (chosen != null) "Remove it" else "No, neither", onOther = onNone,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (chosen != null) {
            ItemCard(chosen, today, null)
        } else {
            Choice("Rent", null, "🏠") { onYes("Rent") }
            Choice("Mortgage", null, "🏦") { onYes("Mortgage") }
        }
    }
}

@Composable
private fun FoundStep(found: List<Recurring>, declined: Set<String>, onChange: (Set<String>) -> Unit, onNext: () -> Unit) = Page(
    if (found.size == 1) "The app has found one that repeats" else "The app has found ${found.size} that repeat", "Take away the tick if it is not a recurring payment.", "Continue", onNext = onNext,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        found.forEach { r ->
            val on = r.shop !in declined
            fun toggle() = onChange(if (on) declined + r.shop else declined - r.shop)
            OutlinedCard(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.toggleable(on, role = Role.Checkbox) { toggle() }.fillMaxWidth().heightIn(min = 72.dp).padding(16.dp),
                    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
                ) {
                    Checkbox(on, null)
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(r.every.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text((if (r.varies) "about " else "") + money(r.amount), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OthersStep(items: List<Recurring>, today: LocalDate, onRemove: (Recurring) -> Unit, onAdd: (Kind?) -> Unit, onNext: () -> Unit) = Page(
    if (items.isEmpty()) "What do you pay regularly?" else "Anything else?", "Tap one to add it. You can always add more later.",
    if (items.isEmpty()) "I have none" else "That’s all", onNext = onNext,
) {
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(12.dp), maxItemsInEachRow = 2) {
        val left = KINDS.filter { k -> items.none { it.name == k.name || it.emoji == k.emoji } }
        (left + null).forEach { kind ->
            Card({ onAdd(kind) }, Modifier.weight(1f), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(kind?.emoji ?: "➕", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium)
                    Text(kind?.name ?: "Other", style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        // Keeps the last one as wide as the others.
        if (left.size % 2 == 0) Box(Modifier.weight(1f))
    }
    if (items.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text("Added", style = MaterialTheme.typography.titleMedium)
            Text("${money(monthly(items))} a month", style = MaterialTheme.typography.titleMedium)
        }
        items.forEach { ItemCard(it, today) { onRemove(it) } }
    }
}

@Composable
private fun ItemCard(r: Recurring, today: LocalDate, onRemove: (() -> Unit)?) = OutlinedCard(Modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 16.dp, end = if (onRemove == null) 16.dp else 4.dp, top = 8.dp, bottom = 8.dp).heightIn(min = 48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        val category = LocalCategorizing.current.of.let { it[it.current(Shops.category(r.name, it.learned))]?.emoji }
        Text(r.emoji.ifEmpty { category ?: UNKNOWN }, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
        Column(Modifier.weight(1f)) {
            Text(r.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${(if (r.varies) "About " else "") + money(r.amount)}, ${r.every.short}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onRemove != null) IconButton(onRemove) { Icon(painterResource(R.drawable.ic_close), "Remove ${r.name}") }
    }
}

@Composable
private fun WhichStep(a: Adding, choices: List<Tx>, onChoose: (Tx) -> Unit) = Page(
    if (a.name.isEmpty()) "Which payment is it?" else "Which one is ${a.name.lowercase()}?", "Tap it, and the app knows the amount and the name.", "", onNext = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        choices.forEach { PaymentChoice(it) { onChoose(it) } }
    }
}

@Composable
private fun AmountStep(a: Adding, onChange: (Adding) -> Unit, onPick: (() -> Unit)?, onNext: () -> Unit) {
    val amount = parseMoney(a.amount)?.takeIf { it > 0 }
    // Whether the kind came with a name, and not whether there is one now, or the field would go away.
    val asksName = remember { a.isHome.not() && KINDS.none { it.name == a.name } }
    Page(
        if (asksName) "What is it, and how much?" else "How much is ${if (a.isHome) "the " else ""}${a.name.lowercase()}?", null, "Continue",
        enabled = amount != null && a.name.isNotBlank(), onNext = onNext, other = if (onPick != null) "Choose from my payments instead" else null, onOther = { onPick?.invoke() },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (asksName) OutlinedTextField(a.name, { onChange(a.copy(name = it)) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
            MoneyField(a.amount, { onChange(a.copy(amount = it)) }, "Amount each time", isError = a.amount.isNotBlank() && amount == null)
            SwitchRow("It varies", if (a.varies) "Write about what it usually is" else "Turn on if it is different each time", a.varies) { onChange(a.copy(varies = it)) }
        }
    }
}

@Composable
private fun WhenStep(a: Adding, last: Tx?, today: LocalDate, onChange: (Adding) -> Unit, onNext: () -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val next = a.day?.let(LocalDate::ofEpochDay)
        ?: last?.let { tx -> tx.time.date().let { day -> Recurring(0, "", "", tx.amount, a.every, day.toEpochDay()).next(tx) } }
    Page("When is it paid?", null, "Add", enabled = next != null, onNext = onNext) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("How often", style = MaterialTheme.typography.titleMedium)
            PeriodChoice(a.every) { onChange(a.copy(every = it)) }
            if (a.every.days > 31) Text("A little is set aside each month until it comes.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Next time", style = MaterialTheme.typography.titleMedium)
            Choice(next?.inSentence()?.replaceFirstChar(Char::uppercase) ?: "Choose the day", if (next == null) "If it is already paid, choose the one after" else "Tap to change", "📅") { choosing = true }
        }
        if (a.from == null) AutoRow(a.auto) { onChange(a.copy(auto = it)) }
    }
    if (choosing) DayDialog(next ?: today, today..today.plusYears(5), { onChange(a.copy(day = it.toEpochDay())) }) { choosing = false }
}

@Composable
private fun BudgetStep(
    settings: Settings, ledger: Ledger, now: Long, setup: Setup, makeRoom: Boolean?, isNew: Boolean, typed: String,
    onRoom: (Boolean) -> Unit, onNew: () -> Unit, onType: (String) -> Unit, onNext: () -> Unit,
) {
    val budget = settings.usualBudget(settings.monthOf(now.date()))
    val sum = monthly(setup.items)
    val amount = parseMoney(typed)?.takeIf { it > 0 }
    val new = remember(settings, ledger, setup.items, amount) { amount?.let { setup.copy(budget = it).applied(settings, ledger, now.date()) } }
    val isValid = amount != null && new != null && amount > new.covered
    if (budget == 0L) {
        Page("What is your budget for a month?", "For everything, also rent and bills. You can write your salary.", "Continue", enabled = isValid, onNext = onNext) {
            NewBudget(now, typed, amount, new, false, onType)
        }
        return
    }
    fun perDay(room: Boolean) = setup.copy(makeRoom = room, budget = null).applied(settings, ledger, now.date()).let { snapshot(it.settings.copy(setAside = true), it.ledger, now).perDay }
    val (with, without) = remember(settings, ledger, setup.items) { perDay(true) to perDay(false) }
    // This month can have some left even so, if not all of them fall in it.
    val isEnough = remember(settings, setup.items) { setup.items.fold(settings) { s, r -> s.withRecurring(r, now.date()) }.let { monthly(it.recurring) < budget } }
    var justChosen by remember { mutableStateOf(false) }
    Page(
        "Is your budget of ${money(budget)} meant to cover these?", "They come to ${money(sum)} a month.", "Continue", enabled = if (isNew) isValid else makeRoom != null, onNext = onNext,
    ) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Choice(
                "No, it is for everything else", "The budget becomes ${money(budget + sum)}.\nYou get ${money(with)} a day.",
                control = { RadioButton(makeRoom == true, null) },
            ) { onRoom(true) }
            Choice(
                "Yes, they are part of it", "The budget stays ${money(budget)}.\n" + if (isEnough && without > 0) "You get ${money(without)} a day." else "But that leaves nothing for each day.",
                control = { RadioButton(makeRoom == false, null) },
            ) { onRoom(false) }
            Choice("Set a new budget", "For everything, also these. You can write your salary.", control = { RadioButton(isNew, null) }) {
                justChosen = true
                onNew()
            }
        }
        if (isNew) NewBudget(now, typed, amount, new, justChosen, onType)
    }
}

/** Asks for the budget for a month, and tells what [new], which it leads to, leaves for each day. */
@Composable
private fun NewBudget(now: Long, typed: String, amount: Long?, new: Applied?, focus: Boolean, onType: (String) -> Unit) {
    val field = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { field.requestFocus() }
    // What it comes to is to be seen above the keyboard.
    val all = remember { BringIntoViewRequester() }
    LaunchedEffect(amount) { if (amount != null) all.bringIntoView() }
    val isTooLow = amount != null && new != null && amount <= new.covered
    Column(Modifier.bringIntoViewRequester(all), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MoneyField(typed, onType, "Budget for a month", Modifier.focusRequester(field), isError = typed.isNotBlank() && amount == null)
        if (new != null) {
            val covered = money(new.covered)
            val perDay = remember(new) { snapshot(new.settings.copy(setAside = true), new.ledger, now).perDay }
            Text(
                // Not as an error, since it is too low until all of it is written.
                if (isTooLow) "It has to be more than $covered, which the recurring payments come to." else "You get ${money(perDay)} a day, after $covered a month for recurring payments.",
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun ReviewStep(settings: Settings, ledger: Ledger, now: Long, setup: Setup, onSave: () -> Unit) {
    val done = remember(settings, ledger, setup) { setup.applied(settings, ledger, now.date()) }
    val s = remember(done) { snapshot(done.settings.copy(setAside = true), done.ledger, now) }
    val month = settings.monthOf(now.date())
    val budget = done.settings.budgetFor(month.plusMonths(1))
    // All of them, also those from before.
    val fixed = monthly(done.settings.recurring).coerceAtMost(budget)
    Page("This is your month", null, "Save", onNext = onSave) {
        Column {
            Text("Yours to spend", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${money(s.perDay)} a day", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BudgetBar(fixed, budget)
            Line(MaterialTheme.colorScheme.outline, "Recurring payments", fixed)
            Line(MaterialTheme.colorScheme.primary, "Everything else", budget - fixed)
            Line(null, "Budget each month", budget)
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val style = MaterialTheme.typography.bodyMedium
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            Text("When one of them is paid, what you have left does not fall. If the price is different, only the difference counts.", style = style, color = color)
            if ((setup.makeRoom || setup.budget != null) && done.settings.budgetFor(month) < budget * 9 / 10) Text("Some of them are not paid again this month, so the budget is lower until ${settings.title(month.plusMonths(1))}.", style = style, color = color)
            if (done.removedRules.isNotEmpty()) Text(
                "These are no longer excluded: " + done.removedRules.joinToString { it.words() } + ". Other payments that matched will count from now on.", style = style, color = color,
            )
            if (setup.items.any { it.auto }) Text("Those you have typed in count on their day, also without a notification.", style = style, color = color)
        }
    }
}

/** How much of [budget] is [fixed], and the rest. */
@Composable
private fun BudgetBar(fixed: Long, budget: Long) = Row(Modifier.fillMaxWidth().height(20.dp).clearAndSetSemantics {}, Arrangement.spacedBy(2.dp)) {
    if (fixed > 0) Box(Modifier.weight(fixed.toFloat()).fillMaxSize().clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.outline))
    if (budget > fixed) Box(Modifier.weight((budget - fixed).toFloat()).fillMaxSize().clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary))
}

@Composable
private fun Line(color: Color?, text: String, amount: Long) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(color ?: Color.Transparent))
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    Text(money(amount), style = MaterialTheme.typography.titleMedium)
}

/** Leads to the setup from an empty page or from the budget. */
@Composable
fun SetupInvitation(onStart: () -> Unit, onAway: (() -> Unit)?) = OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Do you pay rent or bills?", style = MaterialTheme.typography.titleLarge)
        Text(
            "Set the money aside from the start of the month, so that you see what is left for everything else.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onStart) { Text("Set it up") }
            if (onAway != null) TextButton(onAway) { Text("Not now") }
        }
    }
}

/** Asks whether [tx] is [r], when the name or the price is not as expected. */
@Composable
fun RecognizeCard(r: Recurring, tx: Tx) {
    val repo = LocalContext.current.repo
    val categorizer = LocalCategorizing.current.of
    val shop = categorizer.shop(tx) ?: return
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Was this “${r.name}”?", style = MaterialTheme.typography.titleLarge)
            Text(
                "${money(tx.amount, ore = true)} to ${categorizer.name(tx)}, ${tx.time.date().inSentence()}. If so, it is taken from what was set aside, and the app knows it the next time.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ repo.link(r, tx) }) { Text("Yes") }
                OutlinedButton({ repo.decline(r, tx, shop) }) { Text("No") }
            }
        }
    }
}
