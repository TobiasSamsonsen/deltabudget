package app.deltabudget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.deltabudget.Ledger
import app.deltabudget.Parser
import app.deltabudget.Portion
import app.deltabudget.R
import app.deltabudget.Settings
import app.deltabudget.Status
import app.deltabudget.Tx
import app.deltabudget.isPlanned
import app.deltabudget.money
import app.deltabudget.name
import app.deltabudget.toDate
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

fun Long.date(): LocalDate = toDate()

// Made once, as every row has a date.
private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
private val DAY_AND_YEAR = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
private val SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

fun YearMonth.title(): String = format(MONTH)

/** "December 2026", or the dates when months do not start on the 1st. */
fun Settings.title(month: YearMonth): String {
    if (monthStart == 1) return month.title()
    return "${firstDay(month).format(SHORT)} – ${firstDay(month.plusMonths(1)).minusDays(1).format(SHORT)}"
}

fun LocalDate.title(today: LocalDate = LocalDate.now()): String = when (this) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    // The year goes without saying only when it is this one.
    else -> format(if (year == today.year) DAY else DAY_AND_YEAR)
}

/** For use after other words. */
fun LocalDate.inSentence(): String = title().replace("Today", "today").replace("Yesterday", "yesterday")

fun String.capital() = replaceFirstChar(Char::uppercase)

fun Long.clock(): String =
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).format(CLOCK)

@Composable
fun deltaColor(delta: Long) = colorResource(if (delta < 0) R.color.negative_text else R.color.positive_text)

/** The same bar as in the notification: behind fills to the left of the middle, ahead to the right. */
@Composable
fun DeltaBar(fraction: Float, modifier: Modifier = Modifier) {
    val shown = filling(fraction)
    Row(
        // The figure next to it says the same in words.
        modifier.fillMaxWidth().height(28.dp).clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun half(side: Int, color: Int, shape: RoundedCornerShape) {
            val fill = colorResource(color)
            Box(Modifier.weight(1f).height(16.dp).clip(shape).background(trackColor()).drawBehind {
                val width = size.width * (side * shown.value).coerceIn(0f, 1f)
                translate(if (side < 0) size.width - width else 0f) { drawOutline(shape.createOutline(Size(width, size.height), layoutDirection, this), fill) }
            })
        }

        half(-1, R.color.negative, RoundedCornerShape(8.dp, 2.dp, 2.dp, 8.dp))
        Box(Modifier.width(3.dp).height(28.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)))
        half(1, R.color.positive, RoundedCornerShape(2.dp, 8.dp, 8.dp, 2.dp))
    }
}

/** How large one is among others. [fraction] is of the largest. */
@Composable
fun ShareBar(fraction: Float) {
    val shown = filling(fraction)
    val color = MaterialTheme.colorScheme.primary
    Spacer(Modifier.fillMaxWidth().height(8.dp).drawBehind { drawRoundRect(color, size = Size(size.width * shown.value.coerceIn(.01f, 1f), size.height), cornerRadius = CornerRadius(4.dp.toPx())) })
}

/**
 * Payments under a heading per day, each with what the day cost. [txs] must be newest first. [spread] is what those that
 * are spread count with here, by id.
 */
fun LazyListScope.payments(txs: List<Tx>, ledger: Ledger, onClick: (Tx) -> Unit, spread: Map<Long, Long> = emptyMap()) {
    txs.groupBy { it.time.date() }.forEach { (day, list) ->
        part("day$day") {
            DayHeading(day.title(), money(list.sumOf { spread[it.id] ?: ledger.effect(it) }))
        }
        group { rows(list.size, { "tx${list[it].id}" }) { TxRow(list[it], ledger, onClick, part = spread[list[it].id]) } }
    }
}

/** What counts in a month of purchases from before it. */
fun LazyListScope.spreadPayments(later: List<Portion>, ledger: Ledger, onClick: (Tx) -> Unit) =
    group("Spread from earlier months", "What this month’s part of them comes to.") {
        rows(later.size, { "spread${later[it].tx.id}" }) { TxRow(later[it].tx, ledger, onClick, showDay = true, part = later[it].amount) }
    }

/** What the purchases that are spread count with in a month, by id. */
fun List<Portion>.ofSpread(): Map<Long, Long> = filter { it.tx.months > 1 }.associate { it.tx.id to it.amount }

/** "Kiwi", "Kiwi and Oda", or "2 purchases from Kiwi". */
fun List<Tx>.names(): String {
    val names = map { it.name }.distinct()
    return if (names.size == 1) (if (size == 1) names[0] else "$size purchases from ${names[0]}") else names.dropLast(1).joinToString(", ") + " and " + names.last()
}

/** What a payment does to its day. Money for a purchase is already taken off the purchase itself. */
fun Ledger.effect(tx: Tx): Long = when {
    !counts(tx) || purchasesOf(tx).isNotEmpty() -> 0
    tx.incoming -> -tx.amount
    else -> cost(tx)
}

/** With [showDay] it is outside its day, and says which one instead of the time and the app. [part] is how much of the payment belongs where it is shown, if not simply all of it. */
@Composable
fun TxRow(tx: Tx, ledger: Ledger, onClick: (Tx) -> Unit, showDay: Boolean = false, part: Long? = null) {
    val categorizing = LocalCategorizing.current
    val isSplit = categorizing.of.split(tx).size > 1
    val counted = ledger.counts(tx)
    val purchases = ledger.purchasesOf(tx)
    val paidBack = ledger.received(tx)
    val owed = ledger.owed(tx)
    val notes = listOfNotNull(
        when (tx.status) {
            Status.EXCLUDED -> "Not counted"
            Status.DUPLICATE -> "Duplicate, not counted"
            Status.REVIEW -> "Needs a look"
            else -> if (counted) null else "Not counted"
        },
        if (purchases.isEmpty()) null else "For ${purchases.names()}",
        if (paidBack.isEmpty()) {
            null
        } else {
            val who = paidBack.map { it.name }.distinct().let { if (it.size == 1) it[0] else "${it.size} people" }
            val back = money(paidBack.sumOf { ledger.share(it, tx) }, ore = true)
            "${money(tx.amount, ore = true)}, " + if (paidBack.all { Parser.isRefund(it.text) }) "got $back back" else "$who paid $back"
        },
        if (owed > 0) "${money(owed, ore = true)} owed to you" else null,
        if (part != null && (isSplit || tx.months > 1)) "Part of ${money(tx.amount, ore = true)}" else if (isSplit) "Split" else null,
        if (counted && tx.months > 1) "Spread over ${tx.months} months" else null,
    )
    ListItem(
        // Another app can have told who it was.
        headlineContent = { Text(categorizing.of.name(tx), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingContent = {
            // Until it is settled that there was a payment, there is nothing to categorise.
            val canChange = tx.status == Status.COUNTED || tx.status == Status.EXCLUDED
            EmojiCircle(
                categorizing.of.emoji(tx),
                Modifier.clickable(onClickLabel = "Change category", onClick = tapping { if (canChange) categorizing.open(tx) else onClick(tx) })
                    .clearAndSetSemantics {
                        contentDescription = "Category: ${categorizing.of.describe(tx)}"
                        role = Role.Button
                        onClick("Change category") { if (canChange) categorizing.open(tx) else onClick(tx); true }
                    },
            )
        },
        supportingContent = { Text(((if (showDay) listOf(tx.time.date().title()) else listOfNotNull(if (tx.isPlanned) null else tx.time.clock(), tx.sourceName)) + notes).joinToString(" · ")) },
        trailingContent = {
            Text(
                (if (tx.incoming) "+" else "") + money(part?.let(::abs) ?: if (tx.incoming) tx.amount else ledger.cost(tx), ore = true),
                style = MaterialTheme.typography.titleMedium,
                color = when {
                    !counted || purchases.isNotEmpty() -> MaterialTheme.colorScheme.onSurfaceVariant
                    tx.incoming -> deltaColor(1)
                    else -> MaterialTheme.colorScheme.onSurface
                },
                textDecoration = if (counted || tx.status == Status.REVIEW) null else TextDecoration.LineThrough,
            )
        },
        colors = inGroup(),
        modifier = Modifier.tappable { onClick(tx) },
    )
}

/** What an amount field is filled in with. It has its own "kr". */
fun plainMoney(amount: Long) = money(amount, ore = true).removeSuffix("\u00A0kr")
