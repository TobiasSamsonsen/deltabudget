package app.deltabudget.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import app.deltabudget.Ledger
import app.deltabudget.R
import app.deltabudget.Settings
import app.deltabudget.Snapshot
import app.deltabudget.Status
import app.deltabudget.Tx
import app.deltabudget.mentions
import app.deltabudget.money
import app.deltabudget.shopTotals
import app.deltabudget.snapshot
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun HistoryScreen(
    settings: Settings,
    ledger: Ledger,
    now: Long,
    query: String,
    onQuery: (String) -> Unit,
    onMonth: (YearMonth) -> Unit,
    onOpen: (Tx) -> Unit,
    modifier: Modifier,
) {
    val current = settings.monthOf(now.date())
    val first = settings.monthOf(LocalDate.ofEpochDay(settings.startDay)).coerceAtMost(current)
    val months = generateSequence(current) { it.minusMonths(1) }.takeWhile { it >= first }.toList()
    val words = query.trim()
    val found = remember(words, ledger) {
        ledger.txs.filter { it.status != Status.IGNORED && it.mentions(words) }
    }
    LazyColumn(modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item("search") {
            SearchField(query, onQuery, "Search all payments", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
        if (words.isEmpty()) {
            items(months.size, { months[it].toString() }) {
                val month = months[it]
                Card({ onMonth(month) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    MonthSummary(
                        settings.title(month), snapshot(settings, ledger, now, month), month == current, Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            item("total") {
                val total = money(found.sumOf { ledger.effect(it) })
                Heading(if (found.isEmpty()) "Nothing found" else total, if (found.size == 1) "1 payment" else "${found.size} payments")
            }
            payments(found, ledger, onOpen)
        }
    }
}

@Composable
private fun MonthSummary(title: String?, s: Snapshot, current: Boolean, modifier: Modifier) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title ?: "Result", style = MaterialTheme.typography.titleMedium)
            Text(money(s.result, sign = true), style = MaterialTheme.typography.titleMedium, color = deltaColor(s.result))
        }
        // A finished month is measured against what it released, which is less than the budget in the first one.
        val total = if (current) s.monthBudget else s.allowance
        LinearProgressIndicator(
            progress = { if (total == 0L) 0f else (s.spent.toFloat() / total).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = colorResource(if (s.result < 0) R.color.negative else R.color.positive),
        )
        Text(
            "${money(s.spent)} of ${money(total)}" + (if (current) " so far" else "") +
                if (s.carried != 0L) " · ${money(s.carried, sign = true)} carried in" else "",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonthScreen(
    settings: Settings,
    s: Snapshot,
    ledger: Ledger,
    onOpen: (Tx) -> Unit,
    onShop: (String) -> Unit,
    modifier: Modifier,
) {
    val list = ledger.txs.filter { settings.monthOf(it.time.date()) == s.month && it.status != Status.IGNORED && !ledger.isMerged(it) }
    var byShop by rememberSaveable { mutableStateOf(false) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { MonthSummary(null, s, s.month == settings.monthOf(LocalDate.now()), Modifier.padding(16.dp)) }
        if (list.isEmpty()) {
            item { Heading("No payments", "Nothing was recorded this month.") }
            return@LazyColumn
        }
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                listOf("Payments", "Shops").forEachIndexed { i, label ->
                    SegmentedButton(byShop == (i == 1), { byShop = i == 1 }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
        }
        if (!byShop) {
            payments(list, ledger, onOpen)
        } else {
            val shops = shopTotals(list, ledger)
            items(shops.size, { "shop${shops[it].name}" }) { ShopRow(shops[it].name, shops[it].count, shops[it].total, onShop) }
            // Money that is not for a purchase, so that the list adds up to the month.
            val other = list.filter { it.incoming && ledger.effect(it) != 0L }
            if (other.isNotEmpty()) item { ShopRow("Money received", other.size, other.sumOf { ledger.effect(it) }, null) }
        }
    }
}

@Composable
private fun ShopRow(name: String, count: Int, total: Long, onClick: ((String) -> Unit)?) = ListItem(
    headlineContent = { Text(name) },
    supportingContent = { Text(if (count == 1) "1 payment" else "$count payments") },
    trailingContent = { Text(money(total), style = MaterialTheme.typography.titleMedium) },
    modifier = if (onClick != null) Modifier.clickable { onClick(name) } else Modifier,
)
