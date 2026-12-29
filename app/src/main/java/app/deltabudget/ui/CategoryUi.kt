package app.deltabudget.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import app.deltabudget.repo
import app.deltabudget.withCategory
import app.deltabudget.withShopRule
import app.deltabudget.withoutCategory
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
 * that splitting is the same thing and not a task of its own.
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
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.spacedBy(16.dp)) {
                Text(categorizer.name(tx), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(money(tx.amount, ore = true), style = MaterialTheme.typography.titleLarge)
            }
            tx.parts.forEach { part ->
                Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val category = categorizer.current(part.category)
                    Text("${categorizer[category]?.emoji ?: UNKNOWN}  ${money(part.amount, ore = true)} is ${categorizer.name(category)}", Modifier.weight(1f))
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
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
            Text(
                if (typed && fits) "${money(amount!!, ore = true)} was for" else if (tx.parts.isEmpty()) "It was for" else "The other ${money(left, ore = true)} was for",
                Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.titleMedium,
            )
            // Always in the same order, so that the hand learns where they are.
            categorizer.settings.categories.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
                    row.forEach { category ->
                        Tile(category, category.id == main && !typed, !typed || fits, Modifier.weight(1f)) {
                            val change = when {
                                typed -> repo.split(tx, category.id, amount!!)
                                category.id == main -> null
                                else -> repo.categorise(tx, category.id)
                            }
                            change?.let(repo.changes::tryEmit)
                            onClose()
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun Tile(category: Category, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) = Surface(
    selected, onClick, modifier.fillMaxHeight(),
    enabled = enabled,
    shape = MaterialTheme.shapes.medium,
    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
    contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .4f),
) {
    Column(Modifier.heightIn(min = 64.dp).padding(horizontal = 4.dp, vertical = 8.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(category.emoji, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
        // Shrinks rather than breaks a long word when the text is set large.
        Text(
            category.name, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(8.sp, MaterialTheme.typography.labelMedium.fontSize),
        )
    }
}

/** The likely categories for a shop, one tap each. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickChoices(shop: Unsorted, categorizing: Categorizing, end: @Composable () -> Unit = {}) {
    val repo = LocalContext.current.repo
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        categorizing.of.likely.take(3).forEach { c ->
            SuggestionChip({ repo.changes.tryEmit(repo.categorise(shop.txs[0], c.id, shop.isShop)) }, { Text("${c.emoji} ${c.name}") })
        }
        SuggestionChip({ categorizing.open(shop.txs[0]) }, { Text("More") })
        end()
    }
}

fun Unsorted.summary() = "${money(total)} · " + if (txs.size == 1) txs[0].time.date().title() else "${txs.size} payments"

/** One question at a time about a shop the app does not know. */
@Composable
fun AskCard(shop: Unsorted, onLater: () -> Unit) = Card(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Text("What is ${shop.name}?", style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(shop.summary(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        QuickChoices(shop, LocalCategorizing.current) { TextButton(onLater) { Text("Not today") } }
    }
}

/** All shops without a category, the most expensive first. */
@Composable
fun SortScreen(modifier: Modifier) {
    val categorizing = LocalCategorizing.current
    val shops = remember(categorizing.of) { categorizing.of.unsorted() }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item("top") {
            if (shops.isEmpty()) {
                Heading("All sorted", "Every payment has a category.")
            } else {
                Heading("One tap each", "It applies to all payments to the shop, also new ones.")
            }
        }
        items(shops.size, { shops[it].txs[0].id }) {
            val shop = shops[it]
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                Text(shop.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(shop.summary(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                QuickChoices(shop, categorizing)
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
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(settings.categories.size, { "c${settings.categories[it].id}" }) {
            val c = settings.categories[it]
            ListItem(
                headlineContent = { Text(c.name) },
                leadingContent = { Text(c.emoji, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge) },
                supportingContent = c.limitFor(month)?.let { limit -> { Text("At most ${money(limit)} a month") } },
                modifier = Modifier.clickable { editing = c.id },
            )
        }
        item("add") {
            ListItem(
                headlineContent = { Text("Add a category") },
                leadingContent = { Icon(painterResource(R.drawable.ic_add), null) },
                modifier = Modifier.clickable { editing = "" },
            )
        }
        val rules = settings.shopRules.sortedBy { it.shop }
        item("shops") {
            Heading("Shops you have placed", if (rules.isEmpty()) "Change the category of a payment, and its shop is remembered here." else "Other shops are recognised by name.")
        }
        items(rules.size, { "s${rules[it].shop}" }) {
            val rule = rules[it]
            ListItem(
                headlineContent = { Text(rule.title()) },
                supportingContent = { Text(categorizer.name(categorizer.current(rule.category))) },
                trailingContent = { IconButton({ forgetting = rule }) { Icon(painterResource(R.drawable.ic_close), "Forget ${rule.title()}") } },
            )
        }
    }
    editing?.let { id -> CategoryDialog(settings.categories.find { it.id == id }, settings, month) { editing = null } }
    forgetting?.let { rule ->
        ConfirmRemove(
            "Forget ${rule.title()}?", "Its payments go back to the category the app finds by itself, if any.",
            { repo.update { it.withShopRule(rule.shop, null) } },
        ) { forgetting = null }
    }
}

private fun ShopRule.title() = shop.replaceFirstChar(Char::uppercase)

@Composable
private fun CategoryDialog(old: Category?, settings: Settings, month: YearMonth, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
    var emoji by rememberSaveable { mutableStateOf(old?.emoji.orEmpty()) }
    var limit by rememberSaveable { mutableStateOf(old?.limitFor(month)?.let(::plainMoney).orEmpty()) }
    var removing by rememberSaveable { mutableStateOf(false) }
    val amount = parseMoney(limit)
    val taken = settings.categories.any { it.id != old?.id && it.name.equals(name.trim(), ignoreCase = true) }
    if (removing && old != null) {
        RemoveCategory(old, settings, onClose)
        return
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (old == null) "Add a category" else "Edit category") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    name, { name = it }, label = { Text("Name") }, singleLine = true, isError = taken,
                    supportingText = if (taken) ({ Text("There is already one with this name") }) else null,
                )
                OutlinedTextField(emoji, { emoji = it.take(12) }, label = { Text("Emoji") }, placeholder = { Text("🏷️") }, singleLine = true)
                MoneyField(limit, { limit = it }, "Limit per month (optional)", isError = limit.isNotBlank() && amount == null)
                if (old != null && settings.categories.size > 1) TextButton({ removing = true }) { Text("Remove this category") }
            }
        },
        confirmButton = {
            TextButton({
                val base = old ?: Category("c${System.currentTimeMillis()}", "", "")
                val changed = base.copy(name = name.trim(), emoji = emoji.trim().ifEmpty { "🏷️" })
                val limited = if (amount == changed.limitFor(month) || amount == 0L && changed.limitFor(month) == null) changed else changed.withLimit(month, amount)
                repo.update { it.withCategory(limited) }
                onClose()
            }, enabled = name.isNotBlank() && !taken && (limit.isBlank() || amount != null)) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

/** Choosing where the payments go is also what confirms it. */
@Composable
private fun RemoveCategory(old: Category, settings: Settings, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    fun move(into: String?) {
        repo.update { it.withoutCategory(old.id, into) }
        onClose()
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Remove ${old.name} and move its payments to") },
        text = {
            LazyColumn {
                val others = settings.categories - old
                items(others.size) {
                    ListItem(
                        headlineContent = { Text("${others[it].emoji}  ${others[it].name}") },
                        colors = ListItemDefaults.colors(Color.Transparent),
                        modifier = Modifier.clickable { move(others[it].id) },
                    )
                }
                item {
                    ListItem(
                        headlineContent = { Text("$UNKNOWN  Uncategorised") },
                        colors = ListItemDefaults.colors(Color.Transparent),
                        modifier = Modifier.clickable { move(null) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Cancel") } },
    )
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
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Limit for ${category.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Applies from $title. It only shows how you are doing, and does not change your budget.")
                MoneyField(input, { input = it }, "Limit per month", isError = input.isNotBlank() && amount == null)
            }
        },
        confirmButton = { TextButton({ save(amount) }, enabled = amount != null) { Text("Save") } },
        dismissButton = {
            if (old != null) TextButton({ save(null) }) { Text("Remove limit") }
            TextButton(onClose) { Text("Cancel") }
        },
    )
}

/** For an amount field that has its own "kr". */
internal fun plainMoney(amount: Long) = money(amount, ore = true).removeSuffix("\u00A0kr")
