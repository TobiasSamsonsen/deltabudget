package app.deltabudget.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.deltabudget.Categorizer
import app.deltabudget.Category
import app.deltabudget.R
import app.deltabudget.Settings
import app.deltabudget.ShopRule
import app.deltabudget.Tx
import app.deltabudget.Unsorted
import app.deltabudget.money
import app.deltabudget.parseMoney
import app.deltabudget.parseSum
import app.deltabudget.recounted
import app.deltabudget.repo
import app.deltabudget.shownCategories
import app.deltabudget.withCategory
import app.deltabudget.withShopRule
import app.deltabudget.withoutCategory
import java.time.LocalDate
import java.time.YearMonth

const val UNKNOWN = "❔"
private const val INCOME = "💰"

/** The categories of the payments, and how to open the sheet that changes them, for any row that shows one. */
class Categorizing(val of: Categorizer, val open: (Tx) -> Unit)

val LocalCategorizing = compositionLocalOf<Categorizing> { error("No categories") }

fun Categorizer.name(id: String?) = this[id]?.name ?: "Uncategorised"

fun Categorizer.emoji(tx: Tx) = this[main(tx)]?.emoji ?: if (isIncome(tx)) INCOME else UNKNOWN

/** "Groceries", or "Groceries 312,40 kr, Alcohol 84,90 kr". */
fun Categorizer.describe(tx: Tx): String {
    val shares = split(tx)
    return when {
        isIncome(tx) -> "Money received"
        shares.size == 1 -> name(shares[0].category)
        else -> shares.joinToString { "${name(it.category)} ${money(it.amount, ore = true)}" }
    }
}

/**
 * Chooses the category of a payment with one tap. With an amount typed first, the tap moves only that much, so
 * that splitting is the same thing and not a task of its own. What is split out is never for other payments.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategorySheet(tx: Tx, categorizer: Categorizer, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val typed = input.text.isNotBlank()
    val left = tx.amount - tx.parts.sumOf { it.amount }
    val amount = parseSum(input.text)
    val fits = amount != null && amount <= left
    val main = categorizer.main(tx)
    val hasShop = !tx.incoming && categorizer.shop(tx) != null
    // A shop that is not known yet is most likely to be the same the next time as well.
    var always by rememberSaveable { mutableStateOf(main == null) }
    var all by rememberSaveable { mutableStateOf(false) }
    var choosingShown by rememberSaveable { mutableStateOf(false) }
    val categories = categorizer.settings.categories
    val first = categorizer.settings.shownCategories(main)
    Sheet(onClose) { close ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
            Text(categorizer.name(tx), Modifier.weight(1f), style = MaterialTheme.typography.titleLargeEmphasized, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(money(tx.amount, ore = true), style = MaterialTheme.typography.titleLargeEmphasized)
        }
        tx.parts.forEach { part ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val category = categorizer.current(part.category)
                Text("${categorizer[category]?.emoji ?: UNKNOWN} ${money(part.amount, ore = true)} is ${categorizer.name(category)}", Modifier.weight(1f))
                IconButton({ repo.edit(tx.copy(parts = tx.parts - part)) }) {
                    Icon(painterResource(R.drawable.ic_close), "Put ${money(part.amount, ore = true)} back")
                }
            }
        }
        if (!tx.incoming && left > 0) {
            OutlinedTextField(
                input, { input = it }, Modifier.fillMaxWidth(),
                label = { Text("Only part of it? Amount") },
                suffix = { Text("kr") },
                trailingIcon = {
                    // The number keyboard has no plus.
                    TextButton({
                        val text = input.text.trimEnd().removeSuffix("+") + "+"
                        input = TextFieldValue(text, TextRange(text.length))
                    }, Modifier.semantics { contentDescription = "Add another price" }, enabled = amount != null) {
                        Text("+", style = MaterialTheme.typography.titleLarge)
                    }
                },
                supportingText = {
                    Text(
                        when {
                            !typed -> "Such as the alcohol among groceries. Use + for several prices."
                            amount == null -> "Not an amount"
                            !fits -> "There is only ${money(left, ore = true)} to divide"
                            else -> "${money(left - amount, ore = true)} stays in ${categorizer.name(main)}"
                        },
                    )
                },
                isError = typed && !fits,
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        }
        if (hasShop && !typed) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Segments(listOf("Only this one", "Always"), if (always) 1 else 0) { always = it == 1 }
            Hint(if (always) "For all payments to ${categorizer.name(tx)}, also new ones" else "Other payments to ${categorizer.name(tx)} stay as they are")
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (typed && fits) "${money(amount!!, ore = true)} was for" else if (tx.parts.isEmpty()) "It was for" else "The other ${money(left, ore = true)} was for",
                style = MaterialTheme.typography.titleMedium,
            )
            // Always in the same order, so that the hand learns where they are. The rest come after, so that none of them move.
            (if (all) first + (categories - first.toSet()) else first).chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
                    row.forEach { category ->
                        Tile(category, category.id == main && !typed, !typed || fits, Modifier.weight(1f)) {
                            val change = when {
                                typed -> repo.split(tx, category.id, amount!!)
                                // It can be so for this one already, but not for the others.
                                category.id == main && !(hasShop && always && categorizer.automatic(tx) != main) -> null
                                else -> repo.categorise(tx, category.id, hasShop && always)
                            }
                            close { change?.let(repo.changes::tryEmit) }
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (!all && first.size < categories.size) TextButton({ all = true }) { Text("More") }
            else TextButton({ choosingShown = true }) { Text("Choose which to show") }
        }
    }
    if (choosingShown) ShownCategories(categorizer.settings) { choosingShown = false }
}

/** Those the user does not use are kept out of the way, but can still be reached. */
@Composable
private fun ShownCategories(settings: Settings, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    ListPopup("Choose which to show", onClose, "Done", "The others are behind “More” when you choose a category.") {
        items(settings.categories.size, { settings.categories[it].id }) {
            val c = settings.categories[it]
            CheckRow("${c.emoji} ${c.name}", null, !c.hidden) { on -> repo.update { s -> s.withCategory(c.copy(hidden = !on)) } }
        }
    }
}

/** What the user has to pay for. The rest is what could be cut; see [AffordScreen]. */
@Composable
fun EssentialCategories(settings: Settings, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    ListPopup("Choose what is essential", onClose, "Done", "What you have to pay for. The rest is extras, which you could cut to get back on budget.") {
        items(settings.categories.size, { settings.categories[it].id }) {
            val c = settings.categories[it]
            CheckRow("${c.emoji} ${c.name}", null, c.isEssential) { on -> repo.update { s -> s.withCategory(c.copy(essential = on)) } }
        }
    }
}

/** Opens [EssentialCategories]. To be put in a [group]. */
@Composable
fun EssentialRow(settings: Settings, onClick: () -> Unit) {
    val names = settings.shownCategories().filter { it.isEssential }.map { it.name }
    GroupRow("Choose what is essential", if (names.isEmpty()) "Nothing is" else names.joinToString(), R.drawable.ic_essential, onClick = onClick)
}

@Composable
private fun Tile(category: Category, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) =
    Option(selected, onClick, modifier.fillMaxHeight(), enabled) {
        Column(Modifier.heightIn(min = 64.dp).padding(horizontal = 4.dp, vertical = 8.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Emoji(category.emoji)
            // Shrinks rather than breaks a long word when the text is set large.
            Text(
                category.name, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(8.sp, MaterialTheme.typography.labelMedium.fontSize),
            )
        }
    }

/** The likely categories for a shop, one tap each. They stay on one line, and the rest can be reached by dragging it. */
@Composable
fun QuickChoices(shop: Unsorted, categorizing: Categorizing) {
    val repo = LocalContext.current.repo
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        categorizing.of.likely.take(6).forEach { c ->
            SuggestionChip({ repo.changes.tryEmit(repo.categorise(shop.txs[0], c.id, shop.isShop)) }, { Text("${c.emoji} ${c.name}") })
        }
    }
}

fun Unsorted.summary() = "${money(total)} · " + if (txs.size == 1) txs[0].time.date().title() else "${txs.size} payments"

/** One question at a time about a shop the app does not know. */
@Composable
fun AskCard(shop: Unsorted, onLater: () -> Unit) = QuestionCard("What is ${shop.name}?", shop.summary()) {
    val categorizing = LocalCategorizing.current
    QuickChoices(shop, categorizing)
    Buttons {
        OutlinedButton({ categorizing.open(shop.txs[0]) }) { Text("Something else") }
        TextButton(onLater) { Text("Not now") }
    }
}

/** All shops without a category, the most expensive first. */
@Composable
fun SortScreen(modifier: Modifier) {
    val categorizing = LocalCategorizing.current
    val shops = remember(categorizing.of) { categorizing.of.unsorted() }
    LazyColumn(modifier.fillMaxSize(), contentPadding = pageEnd()) {
        part("top") {
            if (shops.isEmpty()) {
                Empty(R.drawable.ic_label, "All sorted", "Every payment has a category.")
            } else {
                Heading("One tap each", "It applies to all payments to the shop, also new ones.")
            }
        }
        group {
            rows(shops.size, { shops[it].txs[0].id }) {
                val shop = shops[it]
                GroupBox {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(shop.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Hint(shop.summary())
                        }
                        TextButton({ categorizing.open(shop.txs[0]) }) { Text("More") }
                    }
                    QuickChoices(shop, categorizing)
                }
            }
        }
    }
}

/** Names, emoji and limits of the categories, and the shops the user has placed in them. */
@Composable
fun CategoriesScreen(settings: Settings, month: YearMonth, modifier: Modifier) {
    val repo = LocalContext.current.repo
    val categorizer = LocalCategorizing.current.of
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var forgetting by remember { mutableStateOf<ShopRule?>(null) }
    var choosingShown by rememberSaveable { mutableStateOf(false) }
    var choosingEssential by rememberSaveable { mutableStateOf(false) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = pageEnd()) {
        group {
            rows(settings.categories.size, { "c${settings.categories[it].id}" }) {
                val c = settings.categories[it]
                val text = listOfNotNull(
                    c.limitFor(month)?.let { limit -> "At most ${money(limit)} a month" }, if (c.countPaid) null else "Paid does not count",
                    if (c.countReceived == true) "Received counts" else null, if (c.isEssential) "Essential" else null, if (c.hidden) "Behind “More”" else null,
                )
                GroupRow(c.name, text.joinToString(" · ").ifEmpty { null }, emoji = c.emoji) { editing = c.id }
            }
            row("add") { AddRow("Add a category") { editing = "" } }
        }
        group {
            row("shown") {
                val shown = settings.categories.count { !it.hidden }
                GroupRow("Choose which to show", if (shown == settings.categories.size) "All of them" else "$shown of ${settings.categories.size}", R.drawable.ic_label) { choosingShown = true }
            }
            row("essential") { EssentialRow(settings) { choosingEssential = true } }
        }
        val rules = settings.shopRules.sortedBy { it.shop }
        if (rules.isEmpty()) part("shops") { Heading("Shops you have placed", "Choose “Always” when you change the category of a payment, and its shop is remembered here.") }
        group("Shops you have placed", "Other shops are recognised by name.") {
            rows(rules.size, { "s${rules[it].shop}" }) {
                val rule = rules[it]
                val category = categorizer.current(rule.category)
                GroupRow(rule.title(), categorizer.name(category), emoji = categorizer[category]?.emoji ?: UNKNOWN, end = { RemoveButton(rule.title()) { forgetting = rule } })
            }
        }
    }
    if (choosingShown) ShownCategories(settings) { choosingShown = false }
    if (choosingEssential) EssentialCategories(settings) { choosingEssential = false }
    editing?.let { id -> CategoryDialog(settings.categories.find { it.id == id }, settings, month) { editing = null } }
    forgetting?.let { rule ->
        ConfirmRemove(
            "Remove ${rule.title()}?", "Its payments go back to the category the app finds by itself, if any.",
            { repo.updateCategories { it.withShopRule(rule.shop, null) } },
        ) { forgetting = null }
    }
}

private fun ShopRule.title() = shop.capital()

@Composable
private fun CategoryDialog(old: Category?, settings: Settings, month: YearMonth, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
    var emoji by rememberSaveable { mutableStateOf(old?.emoji.orEmpty()) }
    var limit by rememberSaveable { mutableStateOf(old?.limitFor(month)?.let(::plainMoney).orEmpty()) }
    var removing by rememberSaveable { mutableStateOf(false) }
    val amount = parseMoney(limit)
    val receivedBefore = old?.countReceived ?: (settings.countGifts && settings.countOtherIncome)
    var paid by rememberSaveable { mutableStateOf(old?.countPaid ?: true) }
    var received by rememberSaveable { mutableStateOf(receivedBefore) }
    var essential by rememberSaveable { mutableStateOf(old?.isEssential ?: false) }
    val taken = settings.categories.any { it.id != old?.id && it.name.equals(name.trim(), ignoreCase = true) }
    if (removing && old != null) {
        RemoveCategory(old, settings, onClose)
        return
    }
    // Until it is chosen, what is received goes by the settings.
    fun Category.counting() = copy(countPaid = paid, countReceived = if (received == receivedBefore) countReceived else received)
    fun save() {
        val base = old ?: Category("c${System.currentTimeMillis()}", "", "")
        val changed = base.copy(name = name.trim(), emoji = emoji.trim().ifEmpty { "🏷️" }, essential = if (essential == base.isEssential) base.essential else essential).counting()
        val limited = if (amount == changed.limitFor(month) || amount == 0L && changed.limitFor(month) == null) changed else changed.withLimit(month, amount)
        repo.updateCategories { it.withCategory(limited) }
        onClose()
    }
    Popup(
        if (old == null) "Add a category" else "Edit the category", if (old == null) "Add" else "Save", { save() }, onClose,
        enabled = name.isNotBlank() && !taken && (limit.isBlank() || amount != null),
    ) {
        TextBox(name, { name = it }, "Name", isError = taken, hint = if (taken) "There is already one with this name" else null)
        TextBox(emoji, { emoji = it.take(12) }, "Emoji", placeholder = "🏷️")
        MoneyField(limit, { limit = it }, "Limit per month (optional)", isError = limit.isNotBlank() && amount == null)
        SwitchRow("Essential", if (essential) "You have to pay for it" else "An extra, which you could cut to get back on budget", essential) { essential = it }
        SwitchRow("Count what you pay", if (paid) "Payments in it are part of the budget" else "Payments in it are recorded, but do not count", paid) { paid = it }
        SwitchRow("Count what you receive", if (received) "Money received in it is added to what is left to spend" else "Only what pays back a purchase counts", received) { received = it }
        if (old != null && old.counting() != old) {
            Text("This is for payments from this month on. You can still choose otherwise for one of them.")
            val ledger = LocalCategorizing.current.of.ledger
            val new = settings.withCategory(old.counting())
            LeftNow(settings, new, ledger, remember(settings, ledger, paid, received) { ledger.recounted(settings, new, LocalDate.now()) })
        }
        if (old != null && settings.categories.size > 1) TextButton({ removing = true }) { Text("Remove the category") }
    }
}

/** Choosing where the payments go is also what confirms it. */
@Composable
private fun RemoveCategory(old: Category, settings: Settings, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    fun move(into: String?) {
        repo.updateCategories { it.withoutCategory(old.id, into) }
        onClose()
    }
    val others = settings.categories - old
    ListPopup("Remove ${old.name}?", onClose, text = "Choose where its payments are to go.") {
        items(others.size) { ChooseRow(others[it].name, emoji = others[it].emoji) { move(others[it].id) } }
        item { ChooseRow("Uncategorised", emoji = UNKNOWN) { move(null) } }
    }
}

@Composable
fun LimitDialog(category: Category, month: YearMonth, title: String, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val old = category.limitFor(month)
    var input by rememberSaveable { mutableStateOf(old?.let(::plainMoney).orEmpty()) }
    val amount = parseMoney(input)?.takeIf { it > 0 }
    fun save(limit: Long?) {
        repo.update { it.withCategory(category.withLimit(month, limit)) }
        onClose()
    }
    Popup("Limit for ${category.name}", "Save", { save(amount) }, onClose, enabled = amount != null) {
        Text("Applies from $title. It only shows how you are doing, and does not change your budget.")
        MoneyField(input, { input = it }, "Limit per month")
        if (old != null) TextButton({ save(null) }) { Text("Remove the limit") }
    }
}
