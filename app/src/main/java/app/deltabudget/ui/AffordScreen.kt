package app.deltabudget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.deltabudget.Cut
import app.deltabudget.Forecast
import app.deltabudget.Habits
import app.deltabudget.Ledger
import app.deltabudget.R
import app.deltabudget.Settings
import app.deltabudget.TICK_MS
import app.deltabudget.due
import app.deltabudget.habits
import app.deltabudget.money
import app.deltabudget.parseMoney
import java.time.LocalDate

/** On the Budget page: leads to [AffordScreen], and says what can be expected when the user is behind. */
@Composable
fun AffordRow(settings: Settings, ledger: Ledger, now: Long, onClick: () -> Unit) {
    val categorizer = LocalCategorizing.current.of
    val quarter = now / TICK_MS
    val text = remember(categorizer, quarter) {
        val forecast = Forecast(settings, ledger, now)
        val usual = if (forecast.left < 0) habits(settings, ledger, categorizer, now.date()) else null
        if (usual == null) "See what a purchase does to your budget"
        else forecast.daysBack(usual.perDay(Cut.NONE)).let { if (it == null) "As you usually spend, you do not get back on budget" else "As you usually spend, you are back on budget in ${days(it)}" }
    }
    GroupRow("Can I afford it?", text, R.drawable.ic_calculate, onClick = onClick)
}

private fun days(count: Int) = if (count == 1) "1 day" else "$count days"

/** What a purchase does to the budget, and how long it takes to be back on it, going by what the user usually spends. */
@Composable
fun AffordScreen(settings: Settings, ledger: Ledger, now: Long, onCategory: (String) -> Unit, onRecurring: () -> Unit, modifier: Modifier) {
    val categorizer = LocalCategorizing.current.of
    val today = now.date()
    var input by rememberSaveable { mutableStateOf("") }
    var months by rememberSaveable { mutableIntStateOf(1) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val amount = parseMoney(input) ?: 0
    // It need not follow the clock by the second.
    val quarter = now / TICK_MS
    val usual = remember(categorizer, today) { habits(settings, ledger, categorizer, today) }
    val forecast = remember(categorizer, quarter, amount, months) { Forecast(settings, ledger, now, amount, months) }
    val recurring = remember(categorizer, today) {
        due(settings, ledger, categorizer, today).filter { d -> d.counts && !d.isLost && categorizer[d.last?.let(categorizer::main) ?: d.of.category]?.isEssential == false }.sumOf { it.perYear } / 12
    }
    val isBehind = forecast.left < 0
    LazyColumn(modifier.fillMaxSize().imePadding(), contentPadding = pageEnd()) {
        part("answer") { Answer(forecast, usual, amount) }
        part("price") { MoneyField(input, { input = it }, "Price", Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
        group {
            row("months") {
                GroupBox {
                    Text("Spread over how many months?", style = MaterialTheme.typography.bodyLarge)
                    Segments(SPREAD_MONTHS.map { "$it" }, SPREAD_MONTHS.indexOf(months)) { months = SPREAD_MONTHS[it] }
                    Hint(if (months == 1) "All of it counts today" else if (amount == 0L) "A part of it counts in each month" else spreadText(amount, months, today, settings))
                }
            }
        }
        if (usual == null) part("few") {
            Heading("Not much to go by yet", "After two weeks of payments, you also see how it goes as you usually spend.")
        }
        val basis = if (usual == null) "" else "Going by the last ${usual.days} days, apart from recurring payments."
        val cuts = Cut.entries.filter { cut ->
            when (cut) {
                Cut.NONE -> usual != null
                Cut.HALF, Cut.ESSENTIALS -> usual != null && usual.perDay(Cut.ESSENTIALS) < usual.perDay(Cut.NONE)
                // How long it takes at the least. What is left when the month ends says nothing then.
                Cut.ALL -> isBehind
            }
        }
        group(if (isBehind) "Back on budget" else "When the month ends", basis) {
            rows(cuts.size, { "cut${cuts[it]}" }) {
                val spending = usual?.perDay(cuts[it]) ?: 0
                if (isBehind) BackRow(cuts[it], spending, forecast, today) else {
                    val end = forecast.atMonthEnd(spending)
                    GroupRow(cuts[it].title, "${money(spending)} a day", end = { Text(money(end, sign = true), color = deltaColor(end), style = MaterialTheme.typography.titleMedium) })
                }
            }
        }
        val saved = usual?.run { perDay(Cut.NONE) - perDay(Cut.ESSENTIALS) } ?: 0
        group(
            "Extras",
            (if (saved > 0) "What is not essential. Without it you would spend ${money(saved)} less each day." else "What is not essential, and could be cut.") +
                if (usual?.hasUnknown == true) " Payments without a category are not among them." else "",
        ) {
            val extras = usual?.extras.orEmpty()
            rows(extras.size, { "extra${extras[it].first.id}" }) {
                val (category, monthly) = extras[it]
                GroupRow(category.name, "A month on average", emoji = category.emoji, end = { Text(money(monthly), style = MaterialTheme.typography.titleMedium) }) { onCategory(category.id) }
            }
            if (recurring > 0) row("recurring") {
                GroupRow("Recurring payments", "Those that are not essential, a month on average", R.drawable.ic_repeat, end = { Text(money(recurring), style = MaterialTheme.typography.titleMedium) }, onClick = onRecurring)
            }
            row("essential") { EssentialRow(settings) { choosing = true } }
        }
    }
    if (choosing) EssentialCategories(settings) { choosing = false }
}

@Composable
private fun Answer(forecast: Forecast, usual: Habits?, amount: Long) {
    val left = forecast.left
    val runsOut = usual != null && forecast.atMonthEnd(usual.perDay(Cut.NONE)) < 0
    HeroCard(
        when {
            amount == 0L -> if (left < 0) "Over budget right now" else "Left to spend right now"
            left < 0 -> "It would take you over budget"
            runsOut -> "Only if you spend less than usual"
            else -> "You can afford it"
        },
        left, sign = true,
    ) {
        DeltaBar(forecast.after.barFraction)
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Figure("You get each day", money(forecast.after.perDay))
            if (usual != null) Figure("You usually spend", money(usual.perDay(Cut.NONE)))
        }
        Hint(if (amount == 0L) "Type a price to see what is left after it." else "This is what is left after it. Without it you have ${money(forecast.leftNow, sign = true)}.")
    }
}

@Composable
private fun BackRow(cut: Cut, spending: Long, forecast: Forecast, today: LocalDate) {
    val back = forecast.daysBack(spending)
    GroupRow(
        cut.title, "${money(spending)} a day" + if (back != null) " · ${today.plusDays(back.toLong()).title()}" else "",
        end = { Text(if (back == null) "Not in 2 years" else days(back), style = MaterialTheme.typography.titleMedium) },
    )
}
