package app.deltabudget.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.deltabudget.DeltaWidget
import app.deltabudget.Mode
import app.deltabudget.R
import app.deltabudget.Settings
import app.deltabudget.Snapshot
import app.deltabudget.emptyMonths
import app.deltabudget.money
import app.deltabudget.parseMoney
import app.deltabudget.repo
import app.deltabudget.usualBudget
import app.deltabudget.withUsualBudget
import java.time.LocalDate
import java.time.YearMonth

private enum class Dialog { BUDGET, APPS, MONTH, START, GRAPH }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: Settings, s: Snapshot, onRules: () -> Unit, onCategories: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val repo = context.repo
    val month = s.month
    var dialog by rememberSaveable { mutableStateOf<Dialog?>(null) }
    var hasAccess by remember { mutableStateOf(hasListenerAccess(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { hasAccess = hasListenerAccess(context) }

    val scroll = rememberScrollState()
    OnToTop { scroll.animateScrollTo(0) }
    Column(
        modifier.fillMaxSize().verticalScroll(scroll).padding(pageEnd()).padding(start = 16.dp, end = 16.dp, top = 8.dp),
        Arrangement.spacedBy(24.dp),
    ) {
        Group("Budget") {
            GroupRow(
                "Monthly budget", settings.budgetFor(month).let { if (it == 0L) "Not set" else money(it) } +
                    if (s.setAside > 0) " · ${money(s.setAside)} set aside" else "", R.drawable.ic_wallet,
            ) { dialog = Dialog.BUDGET }
            GroupBox {
                Text("When it is added", style = MaterialTheme.typography.bodyLarge)
                Segments(listOf("Per day", "Continuous"), settings.mode.ordinal) { i -> repo.update { it.copy(mode = Mode.entries[i]) } }
                Hint(if (settings.mode == Mode.DAILY) "You get a whole day’s budget at midnight" else "Your budget grows a little every 15 minutes")
            }
            GroupSwitch("Set aside recurring payments", "So that rent, bills and purchases you have spread do not make what is left to spend fall", R.drawable.ic_repeat, settings.setAside) { on ->
                repo.update { it.copy(setAside = on) }
            }
            GroupRow("Categories", "Names, limits and the shops in them", R.drawable.ic_label, onClick = onCategories)
        }

        Group("Months") {
            GroupRow("Month starts on", if (settings.monthStart == 1) "The 1st" else "Day ${settings.monthStart} · now ${settings.title(month)}", R.drawable.ic_calendar) {
                dialog = Dialog.MONTH
            }
            GroupRow("Count from", LocalDate.ofEpochDay(settings.startDay).title(), R.drawable.ic_flag) { dialog = Dialog.START }
            GroupSwitch("Carry over between months", "What is left, or overspent, moves on to the next month", R.drawable.ic_forward, settings.carryOver) { on ->
                repo.update { it.copy(carryOver = on) }
            }
            CarryRow(settings, s)
            GroupRow("Graph of a month", settings.monthGraph.title, R.drawable.ic_graph) { dialog = Dialog.GRAPH }
        }

        Group("Reading payments") {
            GroupRow(
                "Notification access", if (hasAccess) "Allowed" else "Not allowed, so no payments are found. Tap to allow.", R.drawable.ic_notifications,
                textColor = if (hasAccess) null else MaterialTheme.colorScheme.error,
            ) { openListenerSettings(context) }
            val names = remember(settings.sources) { settings.sources.mapNotNull { appLabel(context, it) }.sorted() }
            GroupRow("Apps to read", names.joinToString().ifEmpty { "None installed" }, R.drawable.ic_apps) { dialog = Dialog.APPS }
            val rules = settings.noteRules.size + settings.rules.size
            GroupRow("Rules", "What to read, ignore or exclude" + if (rules == 0) "" else " · $rules of your own", R.drawable.ic_rules, onClick = onRules)
        }

        Group("Money you receive") {
            GroupSwitch("Count gifts", "Money from people that does not pay back a purchase", R.drawable.ic_gift, settings.countGifts) { on ->
                repo.update { it.copy(countGifts = on) }
            }
            GroupSwitch("Count other income", "Salary, transfers, and refunds for something the app does not know of", R.drawable.ic_received, settings.countOtherIncome) { on ->
                repo.update { it.copy(countOtherIncome = on) }
            }
        }

        Group("Delta bar") {
            GroupSwitch("Show as a notification", "Silent, and always there", R.drawable.ic_delta, settings.showNotification) { on ->
                repo.update { it.copy(showNotification = on) }
            }
            if (settings.showNotification) {
                GroupSwitch("Include the latest payment", "To change its category or split it from there. Hidden while the phone is locked.", R.drawable.ic_receipt, settings.showLatest) { on ->
                    repo.update { it.copy(showLatest = on) }
                }
            }
            val widgets = AppWidgetManager.getInstance(context)
            if (widgets.isRequestPinAppWidgetSupported) {
                GroupRow("Add the widget", "Shows it on your home screen", R.drawable.ic_widget) {
                    widgets.requestPinAppWidget(ComponentName(context, DeltaWidget::class.java), null, null)
                }
            }
        }

        Group("Your data") { DataRows(settings.lastBackup) }
    }

    when (dialog) {
        Dialog.BUDGET -> BudgetDialog(settings, month) { dialog = null }
        Dialog.APPS -> AppsDialog(settings) { dialog = null }
        Dialog.MONTH -> MonthDialog(settings) { dialog = null }
        Dialog.START -> StartDialog(settings) { dialog = null }
        Dialog.GRAPH -> GraphDialog(settings) { dialog = null }
        null -> Unit
    }
}

@Composable
private fun BudgetDialog(settings: Settings, month: YearMonth, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val current = settings.usualBudget(month)
    var input by rememberSaveable { mutableStateOf(if (current == 0L) "" else plainMoney(current)) }
    val amount = parseMoney(input)?.takeIf { it > 0 }
    Popup("Monthly budget", "Save", { repo.setUsualBudget(month, amount!!); onClose() }, onClose, enabled = amount != null) {
        Text("Applies from ${settings.title(month)}. Earlier months keep the budget they had. To correct one of those, open it under History.")
        MoneyField(input, { input = it }, "Budget per month")
        if (settings.budgetFor(month) != current) Text(
            "${settings.title(month)} has ${money((if (amount == null) settings else settings.withUsualBudget(month, amount)).budgetFor(month))}, since not all recurring payments fall in it.",
        )
    }
}

/** Chooses the first day that counts, such as when earlier payments have been added by hand, or the first ones were only a try. */
@Composable
private fun StartDialog(settings: Settings, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val ledger by repo.ledger.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    var day by rememberSaveable { mutableStateOf(settings.startDay) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val new = settings.copy(startDay = day)
    Popup("Count from", "Save", { repo.startFrom(LocalDate.ofEpochDay(day)); onClose() }, onClose, enabled = day != settings.startDay) {
        Text("The first day that is part of the budget. Payments from before it are kept, but do not count.")
        OutlinedButton({ choosing = true }, Modifier.fillMaxWidth()) { Text(LocalDate.ofEpochDay(day).title()) }
        LeftNow(settings, new, ledger)
        val empty = remember(day, ledger) { new.emptyMonths(ledger, today) }
        if (settings.carryOver && day < settings.startDay && empty.isNotEmpty()) Text(
            (if (empty.size == 1) "${settings.title(empty[0])} has no payments, so all of its budget counts" else "${empty.size} of the months have no payments, so all of their budget counts") +
                " as left. Add what you paid, or let the month after start from zero under History.",
        )
    }
    if (choosing) DayDialog(LocalDate.ofEpochDay(day), minOf(LocalDate.ofEpochDay(settings.startDay), today.minusYears(5))..today, { day = it.toEpochDay() }) { choosing = false }
}

@Composable
private fun MonthDialog(settings: Settings, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var input by rememberSaveable { mutableStateOf("${settings.monthStart}") }
    val day = input.trim().toIntOrNull()?.takeIf { it in 1..28 }
    Popup("Month starts on", "Save", { repo.update { it.copy(monthStart = day!!) }; onClose() }, onClose, enabled = day != null) {
        Text("For example the day you are paid. Earlier months are divided up again in the same way.")
        TextBox(input, { input = it }, "Day, from 1 to 28", isError = day == null, keyboard = KeyboardType.Number)
    }
}

@Composable
private fun AppsDialog(settings: Settings, onClose: () -> Unit) {
    val context = LocalContext.current
    // Chosen ones first, as they were when the dialog opened, so that rows do not jump when tapped.
    val apps = remember { launchableApps(context).sortedWith(compareBy({ it.first !in settings.sources }, { it.second.lowercase() })) }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = apps.filter { it.second.contains(query.trim(), ignoreCase = true) }
    ListPopup(
        "Apps to read", onClose, "Done", query = query, onQuery = { query = it }, label = "Search apps",
        empty = if (shown.isEmpty()) "Nothing found" else null, keepsHeight = true,
    ) {
        items(shown.size, { shown[it].first }) {
            val (pkg, label) = shown[it]
            CheckRow(label, null, pkg in settings.sources) { add ->
                context.repo.update { s -> s.copy(sources = if (add) s.sources + pkg else s.sources - pkg) }
            }
        }
    }
}

fun appLabel(context: Context, pkg: String): String? = runCatching {
    context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() }
}.getOrNull()

private fun launchableApps(context: Context): List<Pair<String, String>> {
    val pm = context.packageManager
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.packageName }.distinct()
        .filter { it != context.packageName }
        .map { it to (appLabel(context, it) ?: it) }
}
