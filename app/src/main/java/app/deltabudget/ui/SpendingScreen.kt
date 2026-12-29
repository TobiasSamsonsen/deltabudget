package app.deltabudget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.deltabudget.Breakdown
import app.deltabudget.CategoryTotal
import app.deltabudget.Ledger
import app.deltabudget.R
import app.deltabudget.Settings
import app.deltabudget.Tx
import app.deltabudget.Usual
import app.deltabudget.breakdown
import app.deltabudget.money
import app.deltabudget.notable
import app.deltabudget.usual
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the month went to, and what it usually goes to. */
private class Month(val spending: Breakdown, val usual: Usual?, val isCurrent: Boolean) {
    /** Such as "320 kr more than usual by now". */
    fun compare(id: String?, total: Long): String? {
        if (usual == null) return null
        val difference = notable(total, usual[id]) ?: return null
        return money(abs(difference)) + (if (difference > 0) " more" else " less") +
            (if (usual.months == 1) " than the month before" else " than usual") + if (isCurrent) " by now" else ""
    }

    /** Such as "320 kr above usual", for where there is less room. */
    fun compareBriefly(id: String?, total: Long): String? =
        usual?.let { notable(total, it[id]) }?.let { "${money(abs(it))} ${if (it > 0) "above" else "below"} usual" }
}

@Composable
private fun month(settings: Settings, ledger: Ledger, now: Long, month: YearMonth): Month {
    val categorizer = LocalCategorizing.current.of
    // The comparison need not follow the clock by the second.
    val quarter = now / 900_000
    return remember(categorizer, month, quarter) {
        Month(
            breakdown(ledger, categorizer, settings.window(month)), usual(settings, ledger, categorizer, now, month),
            month == settings.monthOf(now.date()),
        )
    }
}

@Composable
fun SpendingScreen(
    settings: Settings,
    ledger: Ledger,
    now: Long,
    month: YearMonth,
    onMonth: (YearMonth) -> Unit,
    onCategory: (String?) -> Unit,
    onSort: () -> Unit,
    onRecurring: () -> Unit,
    modifier: Modifier,
) {
    val categorizer = LocalCategorizing.current.of
    val m = month(settings, ledger, now, month)
    val unsorted = remember(categorizer) { categorizer.unsorted().size }
    val current = settings.monthOf(now.date())
    val first = settings.monthOf(LocalDate.ofEpochDay(settings.startDay))
    // A limit is worth seeing before anything is spent, too.
    val unused = settings.categories.filter { it.limitFor(month) != null && m.spending[it.id] == null }.map { CategoryTotal(it.id, 0, emptyList()) }
    val rows = m.spending.categories + unused
    val whole = rows.sumOf { it.total.coerceAtLeast(0) }
    val largest = rows.maxOfOrNull { it.total } ?: 0
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item("month") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                IconButton({ onMonth(month.minusMonths(1)) }, enabled = month > first) { Icon(painterResource(R.drawable.ic_back), "Previous month") }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(settings.title(month), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(money(m.spending.total), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                }
                IconButton({ onMonth(month.plusMonths(1)) }, enabled = month < current) {
                    Icon(painterResource(R.drawable.ic_back), "Next month", Modifier.rotate(180f))
                }
            }
        }
        if (unsorted > 0) item("sort") {
            Card(onSort, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(if (unsorted == 1) "1 shop needs a category" else "$unsorted shops need a category", style = MaterialTheme.typography.titleMedium)
                    Text("One tap sorts all payments to a shop", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (month == current) item("recurring") { RecurringCard(settings, ledger, now, onRecurring) }
        if (rows.isEmpty() && m.spending.received.isEmpty()) item("none") { Heading("Nothing spent", "There are no payments that count this month.") }
        items(rows.size, { "c${rows[it].id}" }) {
            val row = rows[it]
            val limit = categorizer[row.id]?.limitFor(month)
            CategoryRow(
                categorizer[row.id]?.emoji ?: UNKNOWN, categorizer.name(row.id), row.total,
                if (largest > 0) row.total.toFloat() / largest else 0f,
                listOfNotNull(
                    if (whole > 0 && row.total > 0) "${(row.total * 100.0 / whole).roundToInt()} %" else null,
                    if (limit != null) limitText(row.total, limit) else m.compareBriefly(row.id, row.total),
                ).joinToString(" · "),
                isOver = limit != null && row.total > limit,
            ) { onCategory(row.id) }
        }
        if (m.spending.received.isNotEmpty()) item("received") {
            CategoryRow("💰", "Money received", m.spending.receivedTotal, null, "Goes back into the budget", false, null)
        }
    }
}

fun limitText(total: Long, limit: Long) =
    if (total > limit) "${money(total - limit)} over the limit of ${money(limit)}" else "${money(limit - total)} left of ${money(limit)}"

@Composable
private fun CategoryRow(emoji: String, name: String, total: Long, fraction: Float?, text: String, isOver: Boolean, onClick: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 16.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(emoji, Modifier.widthIn(min = 32.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(money(total), style = MaterialTheme.typography.titleMedium)
        }
        if (fraction != null && fraction > 0) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(.01f, 1f)).height(8.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(0.dp, 4.dp, 4.dp, 0.dp)))
        }
        if (text.isNotEmpty()) {
            Text(
                text, style = MaterialTheme.typography.bodyMedium,
                color = if (isOver) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** What is in one category, and how it compares. */
@Composable
fun CategoryScreen(settings: Settings, ledger: Ledger, now: Long, month: YearMonth, id: String?, onOpen: (Tx) -> Unit, modifier: Modifier) {
    val categorizer = LocalCategorizing.current.of
    val m = month(settings, ledger, now, month)
    val total = m.spending[id] ?: CategoryTotal(id, 0, emptyList())
    val category = categorizer[id]
    val limit = category?.limitFor(month)
    var limiting by rememberSaveable { mutableStateOf(false) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item("top") {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(settings.title(month), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(money(total.total), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                if (limit != null) {
                    val isOver = total.total > limit
                    val color = if (isOver) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    LinearProgressIndicator({ (total.total.toFloat() / limit).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color, drawStopIndicator = {})
                    Text(limitText(total.total, limit), color = if (isOver) color else MaterialTheme.colorScheme.onSurface)
                }
                m.compare(id, total.total)?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (category != null) OutlinedButton({ limiting = true }) { Text(if (limit == null) "Set a limit" else "Change the limit") }
            }
        }
        val days = total.entries.sortedByDescending { it.tx.time }.groupBy { it.tx.time.date() }
        days.forEach { (day, entries) ->
            item("day$day") {
                Text(
                    day.title(), Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(entries.size, { "tx${entries[it].tx.id}" }) { TxRow(entries[it].tx, ledger, onOpen, part = entries[it].amount) }
        }
        if (days.isEmpty()) item("none") { ListItem({ Text("No payments this month") }) }
    }
    if (limiting && category != null) LimitDialog(category, month, settings.title(month)) { limiting = false }
}
