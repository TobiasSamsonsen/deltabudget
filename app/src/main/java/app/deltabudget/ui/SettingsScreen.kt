package app.deltabudget.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.deltabudget.DeltaWidget
import app.deltabudget.Mode
import app.deltabudget.R
import app.deltabudget.Rule
import app.deltabudget.Settings
import app.deltabudget.Snapshot
import app.deltabudget.money
import app.deltabudget.parseMoney
import app.deltabudget.repo
import java.time.LocalDate
import java.time.YearMonth

private enum class Dialog { BUDGET, APPS, RULE, MONTH }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: Settings, s: Snapshot, now: Long, onNotes: () -> Unit, onCategories: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val repo = context.repo
    val month = s.month
    var dialog by rememberSaveable { mutableStateOf<Dialog?>(null) }
    var removing by rememberSaveable { mutableStateOf(-1) }
    var hasAccess by remember { mutableStateOf(hasListenerAccess(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { hasAccess = hasListenerAccess(context) }
    val inset = Modifier.padding(horizontal = 16.dp)

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Section("Budget")
        LinkRow("Monthly budget", settings.budgetFor(month).let { if (it == 0L) "Not set" else money(it, ore = true) }) {
            dialog = Dialog.BUDGET
        }
        Text("When it is added", inset.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge)
        SingleChoiceSegmentedButtonRow(inset.fillMaxWidth().padding(vertical = 8.dp)) {
            Mode.entries.forEachIndexed { i, mode ->
                SegmentedButton(
                    settings.mode == mode,
                    { repo.update { it.copy(mode = mode) } },
                    SegmentedButtonDefaults.itemShape(i, Mode.entries.size),
                ) { Text(if (mode == Mode.DAILY) "Per day" else "Continuous") }
            }
        }
        Text(
            if (settings.mode == Mode.DAILY) "You get a whole day's budget at midnight." else "Your budget grows a little every 15 minutes.",
            inset, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
        )
        LinkRow("Month starts on", if (settings.monthStart == 1) "The 1st" else "Day ${settings.monthStart}, now ${settings.title(month)}") {
            dialog = Dialog.MONTH
        }
        SwitchItem("Carry over between months", "What is left, or overspent, moves on to the next month", settings.carryOver) { on ->
            repo.update { it.copy(carryOver = on) }
        }
        val isReset = month.toString() in settings.carryResets
        if (settings.carryOver && (s.carried != 0L || isReset)) {
            LinkRow(
                if (isReset) "Started this month from zero" else "Carried over ${money(s.carried, sign = true)}",
                if (isReset) "Tap to carry over after all" else "Tap to start this month from zero instead",
            ) {
                repo.update { it.copy(carryResets = if (isReset) it.carryResets - "$month" else it.carryResets + "$month") }
            }
        }
        val start = LocalDate.ofEpochDay(settings.startDay)
        if (settings.monthOf(start) == month && start > settings.firstDay(month)) {
            val since = if (start == LocalDate.now()) "today" else start.title()
            LinkRow(
                "Count from the start of the month",
                "Now counting from $since, when you installed the app. Tap to change it, if you add the earlier payments yourself.",
            ) { repo.update { it.copy(startDay = it.firstDay(month).toEpochDay()) } }
        }

        Section("Reading payments")
        LinkRow(
            "Notification access",
            if (hasAccess) "Allowed" else "Not allowed, so no payments are found. Tap to allow.",
            if (hasAccess) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        ) { openListenerSettings(context) }
        val names = remember(settings.sources) { settings.sources.mapNotNull { appLabel(context, it) }.sorted() }
        LinkRow("Apps to read", names.joinToString().ifEmpty { "None installed" }) { dialog = Dialog.APPS }
        val rules = settings.noteRules.size
        LinkRow(
            "Notifications and rules",
            if (rules == 0) "See what was read, and correct it" else "$rules ${if (rules == 1) "rule" else "rules"} of your own", onClick = onNotes,
        )

        Section("Spending")
        LinkRow("Categories", "Names, limits and the shops in them", onClick = onCategories)

        Section("Money you receive")
        SwitchItem("Count Vipps", "When a friend pays their share, it goes back into your budget", settings.countVipps) { on ->
            repo.update { it.copy(countVipps = on) }
        }
        SwitchItem("Count other income", "Salary and transfers. Refunds always count.", settings.countOtherIncome) { on ->
            repo.update { it.copy(countOtherIncome = on) }
        }

        Section("Always excluded")
        settings.rules.forEach { rule ->
            ListItem(
                headlineContent = { Text(rule.title()) },
                trailingContent = {
                    IconButton({ removing = settings.rules.indexOf(rule) }) {
                        Icon(painterResource(R.drawable.ic_close), "Remove ${rule.title()}")
                    }
                },
            )
        }
        LinkRow("Add an exclusion", "Such as rent, by name or exact amount") { dialog = Dialog.RULE }

        Section("Delta bar")
        SwitchItem("Show as a notification", "Silent, and always there", settings.showNotification) { on ->
            repo.update { it.copy(showNotification = on) }
        }
        if (settings.showNotification) {
            SwitchItem("Include the latest payment", "Change its category or split it from the notification. Hidden while the phone is locked.", settings.showLatest) { on ->
                repo.update { it.copy(showLatest = on) }
            }
        }
        val widgets = AppWidgetManager.getInstance(context)
        if (widgets.isRequestPinAppWidgetSupported) {
            LinkRow("Add the widget", "Shows it on your home screen") {
                widgets.requestPinAppWidget(ComponentName(context, DeltaWidget::class.java), null, null)
            }
        }

        Section("Your data")
        DataRows()
    }

    settings.rules.getOrNull(removing)?.let { rule ->
        ConfirmRemove(
            "Remove this exclusion?", "New payments with ${rule.title()} will count again. Those already excluded stay as they are.",
            { repo.update { it.copy(rules = it.rules - rule) } },
        ) { removing = -1 }
    }
    when (dialog) {
        Dialog.BUDGET -> BudgetDialog(settings, month) { dialog = null }
        Dialog.APPS -> AppsDialog(settings) { dialog = null }
        Dialog.RULE -> RuleDialog("", now) { dialog = null }
        Dialog.MONTH -> MonthDialog(settings) { dialog = null }
        null -> Unit
    }
}

private fun Rule.title() = listOfNotNull(text.ifBlank { null }, amount?.let { "exactly ${money(it, ore = true)}" }).joinToString(", ")

@Composable
private fun Section(title: String) = Text(
    title,
    Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp),
    MaterialTheme.colorScheme.primary,
    style = MaterialTheme.typography.titleSmall,
)

/** Like the other rows, so that all are as tall and can be tapped from edge to edge. */
@Composable
private fun SwitchItem(title: String, text: String, checked: Boolean, onChange: (Boolean) -> Unit) = ListItem(
    headlineContent = { Text(title) },
    supportingContent = { Text(text) },
    trailingContent = { Switch(checked, null) },
    modifier = Modifier.toggleable(checked, role = Role.Switch, onValueChange = onChange),
)

@Composable
private fun LinkRow(title: String, text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant, onClick: () -> Unit) =
    ListItem({ Text(title) }, Modifier.clickable(onClick = onClick), supportingContent = { Text(text, color = color) })

@Composable
private fun BudgetDialog(settings: Settings, month: YearMonth, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val current = settings.budgetFor(month)
    var input by rememberSaveable { mutableStateOf(if (current == 0L) "" else money(current, ore = true).removeSuffix("\u00A0kr")) }
    val amount = parseMoney(input)?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Monthly budget") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Applies from ${settings.title(month)}. Earlier months keep the budget they had.")
                MoneyField(input, { input = it }, "Budget per month", isError = input.isNotBlank() && amount == null)
            }
        },
        confirmButton = {
            TextButton({ repo.update { it.withBudget(month, amount!!) }; onClose() }, enabled = amount != null) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
private fun MonthDialog(settings: Settings, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    var input by rememberSaveable { mutableStateOf("${settings.monthStart}") }
    val day = input.trim().toIntOrNull()?.takeIf { it in 1..28 }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Month starts on") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("For example the day you are paid. Earlier months are divided up again in the same way.")
                OutlinedTextField(
                    input, { input = it }, Modifier.fillMaxWidth(),
                    label = { Text("Day, from 1 to 28") },
                    isError = day == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        },
        confirmButton = {
            TextButton({ repo.update { it.copy(monthStart = day!!) }; onClose() }, enabled = day != null) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
private fun AppsDialog(settings: Settings, onClose: () -> Unit) {
    val context = LocalContext.current
    // Chosen ones first, as they were when the dialog opened, so that rows do not jump when tapped.
    val apps = remember { launchableApps(context).sortedWith(compareBy({ it.first !in settings.sources }, { it.second.lowercase() })) }
    AlertDialog(
        onDismissRequest = onClose,
        // Above the keyboard, so that Done can be reached while searching.
        modifier = Modifier.imePadding(),
        properties = DialogProperties(decorFitsSystemWindows = false),
        title = { Text("Apps to read") },
        text = {
            var query by rememberSaveable { mutableStateOf("") }
            val shown = apps.filter { it.second.contains(query.trim(), ignoreCase = true) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchField(query, { query = it }, "Search apps")
                // Keeps its height while searching, so that the dialog does not jump.
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if (shown.isEmpty()) item { Text("Nothing found", Modifier.padding(vertical = 16.dp)) }
                    items(shown.size, { shown[it].first }) {
                        val (pkg, label) = shown[it]
                        val on = pkg in settings.sources
                        ListItem(
                            headlineContent = { Text(label) },
                            leadingContent = { Checkbox(on, null) },
                            colors = ListItemDefaults.colors(Color.Transparent),
                            modifier = Modifier.toggleable(on, role = Role.Checkbox) { add ->
                                context.repo.update { s -> s.copy(sources = if (add) s.sources + pkg else s.sources - pkg) }
                            },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Done") } },
    )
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
