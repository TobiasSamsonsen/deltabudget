package app.deltabudget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.deltabudget.Ledger
import app.deltabudget.R
import app.deltabudget.Settings
import app.deltabudget.Status
import app.deltabudget.Tx
import app.deltabudget.money
import app.deltabudget.toDate
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun Long.date(): LocalDate = toDate()

fun YearMonth.title(): String = format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))

/** "December 2026", or the dates when months do not start on the 1st. */
fun Settings.title(month: YearMonth): String {
    if (monthStart == 1) return month.title()
    val short = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    return "${firstDay(month).format(short)} – ${firstDay(month.plusMonths(1)).minusDays(1).format(short)}"
}

fun LocalDate.title(today: LocalDate = LocalDate.now()): String = when (this) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH))
}

fun Long.clock(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

@Composable
fun deltaColor(delta: Long) = colorResource(if (delta < 0) R.color.negative_text else R.color.positive_text)

/** The same bar as in the notification: behind fills to the left of the middle, ahead to the right. */
@Composable
fun DeltaBar(fraction: Float, modifier: Modifier = Modifier) {
    Row(
        // The figure next to it says the same in words.
        modifier.fillMaxWidth().height(28.dp).clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun half(fill: Float, color: Int, end: Alignment, shape: RoundedCornerShape) = Box(
            Modifier.weight(1f).height(16.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = end,
        ) { Box(Modifier.fillMaxWidth(fill).fillMaxHeight().background(colorResource(color))) }

        half((-fraction).coerceAtLeast(0f), R.color.negative, Alignment.CenterEnd, RoundedCornerShape(8.dp, 2.dp, 2.dp, 8.dp))
        Box(Modifier.width(3.dp).height(28.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)))
        half(fraction.coerceAtLeast(0f), R.color.positive, Alignment.CenterStart, RoundedCornerShape(2.dp, 8.dp, 8.dp, 2.dp))
    }
}

/** Payments under a heading per day, each with what the day cost. [txs] must be newest first. */
fun LazyListScope.payments(txs: List<Tx>, ledger: Ledger, onClick: (Tx) -> Unit) {
    txs.groupBy { it.time.date() }.forEach { (day, list) ->
        item("day$day") {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val style = MaterialTheme.typography.titleSmall
                val color = MaterialTheme.colorScheme.onSurfaceVariant
                Text(day.title(), style = style, color = color)
                Text(money(list.sumOf { ledger.effect(it) }), style = style, color = color)
            }
        }
        items(list.size, { "tx${list[it].id}" }) { TxRow(list[it], ledger, onClick) }
    }
}

/** What a payment does to its day. Money for a purchase is already taken off the purchase itself. */
fun Ledger.effect(tx: Tx): Long = when {
    !counts(tx) || purchaseOf(tx) != null -> 0
    tx.incoming -> -tx.amount
    else -> cost(tx)
}

@Composable
fun TxRow(tx: Tx, ledger: Ledger, onClick: (Tx) -> Unit, showDay: Boolean = false) {
    val counted = ledger.counts(tx)
    val purchase = ledger.purchaseOf(tx)
    val paidBack = ledger.received(tx).isNotEmpty()
    val owed = ledger.owed(tx)
    val notes = listOfNotNull(
        when (tx.status) {
            Status.EXCLUDED -> "Not counted"
            Status.DUPLICATE -> "Duplicate, not counted"
            Status.REVIEW -> "Needs a look"
            else -> null
        },
        purchase?.let { "For ${it.payee}" },
        if (paidBack) "${money(tx.amount, ore = true)} minus paybacks" else null,
        if (owed > 0) "${money(owed)} owed to you" else null,
    )
    ListItem(
        headlineContent = { Text(tx.payee, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text((listOf(if (showDay) tx.time.date().title() else tx.time.clock(), tx.sourceName) + notes).joinToString(" · ")) },
        trailingContent = {
            Text(
                (if (tx.incoming) "+" else "") + money(if (tx.incoming) tx.amount else ledger.cost(tx), ore = true),
                style = MaterialTheme.typography.titleMedium,
                color = when {
                    !counted || purchase != null -> MaterialTheme.colorScheme.onSurfaceVariant
                    tx.incoming -> deltaColor(1)
                    else -> MaterialTheme.colorScheme.onSurface
                },
                textDecoration = if (counted || tx.status == Status.REVIEW) null else TextDecoration.LineThrough,
            )
        },
        modifier = Modifier.clickable { onClick(tx) },
    )
}

@Composable
fun MoneyField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, isError: Boolean = false) =
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth(),
        label = { Text(label) },
        suffix = { Text("kr") },
        isError = isError,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )

@Composable
fun SearchField(query: String, onQuery: (String) -> Unit, label: String, modifier: Modifier = Modifier) = OutlinedTextField(
    query, onQuery, modifier.fillMaxWidth(),
    label = { Text(label) },
    singleLine = true,
    trailingIcon = {
        if (query.isNotEmpty()) IconButton({ onQuery("") }) { Icon(painterResource(R.drawable.ic_close), "Clear the search") }
    },
)

/** Asks before something the user made is removed, since it cannot be brought back. */
@Composable
fun ConfirmRemove(title: String, text: String, onRemove: () -> Unit, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton({ onRemove(); onClose() }) { Text("Remove") } },
    dismissButton = { TextButton(onClose) { Text("Cancel") } },
)
