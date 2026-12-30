package app.deltabudget.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.deltabudget.DayDelta
import app.deltabudget.MonthGraph
import app.deltabudget.R
import app.deltabudget.Settings
import app.deltabudget.money
import app.deltabudget.repo
import app.deltabudget.ticks
import java.time.LocalDate
import java.time.format.TextStyle as NameStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt


/**
 * How far ahead or behind each of [days] ended, with room for the days left before [end], drawn as [kind]. Tap
 * or drag to pick one. With [mark], the best and the worst stand out until then.
 */
@Composable
fun DeltaGraph(days: List<DayDelta>, end: LocalDate, kind: MonthGraph, mark: Boolean, shown: DayDelta?, onPick: (DayDelta?) -> Unit) {
    if (days.isEmpty()) return
    val picked = days.indexOf(shown).takeIf { it >= 0 }
    // What a tap does depends on these, and the drawing keeps the first function it was given.
    val latest by rememberUpdatedState(picked)
    val choose by rememberUpdatedState(onPick)
    val best = days.maxBy { it.delta }
    val worst = days.minBy { it.delta }
    val touch = touch()
    fun drag(i: Int) { if (i != latest) { touch.passed(); choose(days[i]) } }
    fun toggle(i: Int?) { touch.chose(); choose(i?.takeIf { it != latest }?.let(days::get)) }
    val description = "Graph of each day. Most ahead ${best.day.title()}, ${money(best.delta, sign = true)}. " +
        "Furthest behind ${worst.day.title()}, ${money(worst.delta, sign = true)}. Last, ${money(days.last().delta, sign = true)}."

    Column(Modifier.semantics { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (shown == null) "How each day ended. Tap one to see it."
            else "${shown.day.title()}: ${money(shown.delta, sign = true)}, ${money(shown.spent)} spent" +
                if (shown.covered > 0) ", ${money(shown.covered)} from set aside" else "",
            style = MaterialTheme.typography.bodyMedium,
            color = if (shown == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        val marked = if (mark && shown == null) listOf(best, worst).distinctBy { it.delta }.map(days::indexOf) else emptyList()
        if (kind == MonthGraph.CALENDAR) DayCalendar(days, end, picked, marked, { toggle(it) }, { drag(it) })
        else key(kind) { DayPlot(days, end, kind, picked, marked, { toggle(it) }, { drag(it) }) }
        if (kind == MonthGraph.TOTALS) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Key(MaterialTheme.colorScheme.onSurface, "Spent")
            Key(MaterialTheme.colorScheme.outline, "Budget so far")
        }
    }
}

@Composable
private fun Key(color: Color, text: String) {
    Box(Modifier.size(16.dp, 2.dp).background(color))
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** What all the drawing needs. */
private class Pens(
    val measurer: TextMeasurer, val small: TextStyle, val strong: TextStyle,
    val ahead: Color, val behind: Color, val background: Color, val ink: Color, val zero: Color, val grid: Color,
) {
    // What is written needs more room when the text is set large.
    val smallLine = measurer.measure("0", small).size.height
    val strongLine = measurer.measure("0", strong).size.height

    fun of(delta: Long) = if (delta < 0) behind else ahead
}

@Composable
private fun pens(): Pens {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    // Room for all that a graph can say, as it is drawn again in each frame while it rises.
    val measurer = rememberTextMeasurer(128)
    val (ahead, behind) = colorResource(R.color.positive) to colorResource(R.color.negative)
    return remember(colors, type, measurer, ahead, behind) {
        colors.run {
            Pens(
                measurer, type.labelSmall.copy(color = onSurfaceVariant), type.labelMedium.copy(color = onSurface),
                ahead, behind, surfaceBright, onSurface, outline, outlineVariant,
            )
        }
    }
}

/** All the kinds with the days along the bottom. */
@Composable
private fun DayPlot(days: List<DayDelta>, end: LocalDate, kind: MonthGraph, picked: Int?, marked: List<Int>, onTap: (Int) -> Unit, onDrag: (Int) -> Unit) {
    val pens = pens()
    val count = (end.toEpochDay() - days.first().day.toEpochDay()).toInt()
    val spent = remember(days) { days.runningFold(0L) { sum, d -> sum + d.spent }.drop(1) }
    val budget = remember(days) { days.indices.map { spent[it] + days[it].delta } }
    val values = remember(days) { if (kind == MonthGraph.TOTALS) spent + budget else days.map { it.delta } }
    val grid = kind != MonthGraph.SIMPLE
    val amounts = remember(values, pens.small, pens.measurer) {
        ticks(values).map { it to pens.measurer.measure(money(it, sign = kind != MonthGraph.TOTALS), pens.small) }
    }
    val density = LocalDensity.current
    val inset = with(density) { 8.dp.toPx() }
    val left = if (grid) amounts.maxOf { it.second.size.width } + with(density) { 14.dp.toPx() } else inset
    fun step(width: Float) = (width - left - inset) / (count - 1).coerceAtLeast(1)
    fun pick(x: Float, width: Int) = ((x - left) / step(width.toFloat())).roundToInt().coerceIn(days.indices)

    val spending = kind == MonthGraph.SPENDING
    // The days rise from zero the first time they are seen.
    val rising = filling(1f)
    val written = with(density) { (2 * pens.strongLine + pens.smallLine).toDp() }
    Canvas(
        // Besides what is written, the same room for the graph whatever the size of the text.
        Modifier.fillMaxWidth().height((if (spending) 208.dp else 152.dp) + written)
            .pointerInput(days, count, left) { detectTapGestures { onTap(pick(it.x, size.width)) } }
            // Only sideways, so that the page can still be scrolled from here.
            .pointerInput(days, count, left) {
                detectHorizontalDragGestures { change, _ -> onDrag(pick(change.position.x, size.width)) }
            },
    ) {
        // Room for a number above the highest point and below the lowest.
        val top = 8.dp.toPx() + pens.strongLine
        val base = size.height - 8.dp.toPx() - pens.smallLine
        val bottom = base - (if (spending) 58 else 2).dp.toPx() - pens.strongLine
        val low = if (grid) amounts.first().first else minOf(0, values.min())
        val high = if (grid) amounts.last().first else maxOf(values.max(), low + 1, 0)
        val step = step(size.width)
        val risen = rising.value
        fun x(i: Int) = left + i * step
        fun y(amount: Long) = bottom - (amount - low).toFloat() / (high - low) * (bottom - top)
        fun at(i: Int, amount: Long) = Offset(x(i), y(0) + (y(amount) - y(0)) * risen)
        fun rule(y: Float, color: Color) = drawLine(color, Offset(left - inset, y), Offset(size.width, y), 1.dp.toPx())
        fun faded(i: Int) = if (picked == null || picked == i) 1f else 0.4f
        val barWidth = (step - 2.dp.toPx()).coerceIn(1f, 24.dp.toPx())
        val zero = y(0)

        if (grid) amounts.forEach { (amount, label) ->
            rule(y(amount), if (amount == 0L) pens.zero else pens.grid)
            drawText(label, topLeft = Offset(left - 14.dp.toPx() - label.size.width, y(amount) - label.size.height / 2f))
        } else rule(zero, pens.zero)
        for (i in 0 until count step 7) {
            val label = pens.measurer.measure("${days.first().day.plusDays(i.toLong()).dayOfMonth}", pens.small)
            drawText(label, topLeft = Offset((x(i) - label.size.width / 2f).coerceAtLeast(0f), size.height - label.size.height))
        }

        when (kind) {
            MonthGraph.BARS -> days.forEachIndexed { i, d ->
                val height = abs(at(i, d.delta).y - zero).coerceAtLeast(1.dp.toPx())
                drawRoundRect(
                    pens.of(d.delta), Offset(x(i) - barWidth / 2, if (d.delta < 0) zero else zero - height),
                    Size(barWidth, height), CornerRadius(2.dp.toPx()), alpha = faded(i),
                )
            }
            MonthGraph.TOTALS -> {
                val spentLine = days.indices.map { at(it, spent[it]) }
                val budgetLine = days.indices.map { at(it, budget[it]) }
                val gap = path(spentLine + budgetLine.reversed(), closed = true)
                listOf(pens.behind to 0f, pens.ahead to size.height).forEach { (color, edge) ->
                    val side = path(budgetLine + Offset(x(days.lastIndex), edge) + Offset(x(0), edge), closed = true)
                    clipPath(side) { drawPath(gap, color, alpha = 0.45f) }
                }
                drawPath(path(budgetLine), pens.zero, style = stroke())
                drawPath(path(spentLine), pens.ink, style = stroke())
            }
            else -> {
                val points = days.indices.map { at(it, days[it].delta) }
                val area = path(points + Offset(x(days.lastIndex), zero) + Offset(x(0), zero), closed = true)
                // The same shape in both colours, each on its own side of zero.
                listOf(Triple(pens.ahead, 0f, zero), Triple(pens.behind, zero, size.height)).forEach { (color, from, to) ->
                    clipRect(top = from, bottom = to) {
                        drawPath(area, color, alpha = 0.18f)
                        drawPath(path(points), color, style = stroke())
                    }
                }
            }
        }
        if (spending) {
            // More came back than was paid on some days; that shows in the line.
            val most = days.maxOf { it.spent }.coerceAtLeast(1)
            rule(base, pens.zero)
            val label = pens.measurer.measure("Spent", pens.small)
            drawText(label, topLeft = Offset(left - 14.dp.toPx() - label.size.width, base - label.size.height))
            days.forEachIndexed { i, d ->
                val height = d.spent.coerceAtLeast(0).toFloat() / most * 44.dp.toPx() * risen
                drawRoundRect(pens.small.color, Offset(x(i) - barWidth / 2, base - height), Size(barWidth, height), CornerRadius(2.dp.toPx()), alpha = faded(i))
            }
        }

        fun dot(i: Int) {
            val center = at(i, if (kind == MonthGraph.TOTALS) spent[i] else days[i].delta)
            drawCircle(pens.background, 6.dp.toPx(), center)
            drawCircle(if (kind == MonthGraph.TOTALS) pens.ink else pens.of(days[i].delta), 4.dp.toPx(), center)
        }
        // The first is the best. The line is always below it, and above the worst, so it does not run through the numbers.
        if (kind != MonthGraph.TOTALS) marked.forEachIndexed { n, i ->
            val delta = days[i].delta
            val label = pens.measurer.measure(money(delta, sign = true), pens.strong)
            val (width, height) = label.size.run { width.toFloat() to height.toFloat() }
            val edge = if (kind != MonthGraph.BARS) delta else if (n == 0) maxOf(delta, 0) else minOf(delta, 0)
            val from = Offset(
                (x(i) - width / 2).coerceIn(left - inset, maxOf(left - inset, size.width - width)),
                y(edge) + if (n == 0) -8.dp.toPx() - height else 8.dp.toPx(),
            )
            drawRect(pens.background, from, Size(width, height), alpha = 0.8f)
            drawText(label, topLeft = from, alpha = risen.coerceIn(0f, 1f))
            if (kind != MonthGraph.BARS) dot(i)
        }
        if (kind != MonthGraph.BARS) {
            if (picked != null) drawLine(pens.zero, Offset(x(picked), top), Offset(x(picked), if (spending) base else bottom), 1.dp.toPx())
            dot(picked?.takeIf { it in days.indices } ?: days.lastIndex)
        }
    }
}

private fun path(points: List<Offset>, closed: Boolean = false) = Path().apply {
    points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
    if (closed) close()
}

private fun DrawScope.stroke(width: Dp = 2.dp) = Stroke(width.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

/** A cell per day with its date and how it ended, stronger the further from zero. */
@Composable
private fun DayCalendar(days: List<DayDelta>, end: LocalDate, picked: Int?, marked: List<Int>, onTap: (Int?) -> Unit, onDrag: (Int) -> Unit) {
    val pens = pens()
    val first = days.first().day
    val count = (end.toEpochDay() - first.toEpochDay()).toInt()
    val offset = first.dayOfWeek.value - 1
    val rows = (offset + count + 6) / 7
    val most = days.maxOf { abs(it.delta) }.coerceAtLeast(1)
    val density = LocalDensity.current
    val weekdays = with(density) { 4.dp.toPx() } + pens.smallLine
    val cellHeight = with(density) { 12.dp.toPx() } + 2 * pens.smallLine
    fun pick(at: Offset, width: Int): Int? {
        val column = (at.x / (width / 7f)).toInt().coerceIn(0, 6)
        val row = ((at.y - weekdays) / cellHeight).toInt()
        return (row * 7 + column - offset).takeIf { at.y >= weekdays && it in days.indices }
    }
    val rising = filling(1f)
    Canvas(
        Modifier.fillMaxWidth().height(with(density) { (weekdays + cellHeight * rows).toDp() })
            .pointerInput(days, count, cellHeight) { detectTapGestures { onTap(pick(it, size.width)) } }
            .pointerInput(days, count, cellHeight) { detectHorizontalDragGestures { change, _ -> pick(change.position, size.width)?.let(onDrag) } },
    ) {
        val width = size.width / 7
        val risen = rising.value
        val gap = 2.dp.toPx()
        fun centered(text: String, style: TextStyle, column: Int, y: Float) {
            val label = pens.measurer.measure(text, style)
            drawText(label, topLeft = Offset(column * width + (width - label.size.width) / 2, y))
        }
        java.time.DayOfWeek.entries.forEachIndexed { i, d -> centered(d.getDisplayName(NameStyle.SHORT, Locale.ENGLISH), pens.small, i, 0f) }
        val tight = pens.small.copy(color = pens.ink, letterSpacing = 0.sp)
        /** In thousands when there is no room for all of it. */
        fun amount(delta: Long): String {
            val full = money(delta, sign = true).removeSuffix("\u00A0kr")
            if (pens.measurer.measure(full, tight).size.width <= width - 2 * gap) return full
            return (if (delta < 0) "\u2212" else "+") + "%.1fk".format(Locale.forLanguageTag("nb"), abs(delta) / 100_000f)
        }
        for (i in 0 until count) {
            val column = (i + offset) % 7
            val at = Offset(column * width + gap / 2, weekdays + (i + offset) / 7 * cellHeight + gap / 2)
            val cell = Size(width - gap, cellHeight - gap)
            val corner = CornerRadius(6.dp.toPx())
            val delta = days.getOrNull(i)?.delta
            if (delta == null) drawRoundRect(pens.grid, at, cell, corner, alpha = 0.3f)
            else drawRoundRect(pens.of(delta), at, cell, corner, alpha = 0.12f + 0.4f * abs(delta) / most * risen.coerceIn(0f, 1f))
            if (i == picked || i in marked) {
                val line = 2.dp.toPx()
                drawRoundRect(
                    if (i == picked) pens.ink else pens.of(delta ?: 0), at + Offset(line / 2, line / 2),
                    Size(cell.width - line, cell.height - line), corner, style = Stroke(line),
                )
            }
            centered("${first.plusDays(i.toLong()).dayOfMonth}", pens.small, column, at.y + 4.dp.toPx())
            if (delta != null) centered(amount(delta), tight, column, at.y + 5.dp.toPx() + pens.smallLine)
        }
    }
}

/** Takes effect at once, so that the graph behind shows it. */
@Composable
fun GraphDialog(settings: Settings, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    DonePopup("Graph of a month", onClose) {
        Column(Modifier.selectableGroup()) {
            MonthGraph.entries.forEach { kind ->
                RadioRow(kind.title, kind.meaning, settings.monthGraph == kind) { repo.update { it.copy(monthGraph = kind) } }
            }
        }
        SwitchRow(
            "Mark the best and worst day", if (settings.monthGraph == MonthGraph.TOTALS) "Not shown on this graph" else null, settings.markDays,
        ) { on -> repo.update { it.copy(markDays = on) } }
    }
}
