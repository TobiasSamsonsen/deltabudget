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
fun SettingsScreen(settings: Settings, s: Snapshot, now: Long, onNotes: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val repo = context.repo
    val month = s.month
    var dialog by rememberSaveable { mutableStateOf<Dialog?>(null) }
    val inset = Modifier.padding(horizontal = 16.dp)

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Section("Budget")
        LinkRow("Monthly budget", settings.budgetFor(month).let { if (it == 0L) "Not set" else money(it, ore = true) }) {
            dialog = Dialog.BUDGET
        }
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
        SwitchRow("Carry over between months", "What is left, or overspent, moves on to the next month", settings.carryOver, inset) { on ->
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
            SwitchRow(
                "Count from the start of the month",
                "Now counting from ${start.title()}, when you installed the app. Turn on if you add the earlier payments yourself.",
                false, inset,
            ) { repo.update { it.copy(startDay = it.firstDay(month).toEpochDay()) } }
        }

        Section("Money you receive")
        SwitchRow("Count Vipps", "When a friend pays their share, it goes back into your budget", settings.countVipps, inset) { on ->
            repo.update { it.copy(countVipps = on) }
        }
        SwitchRow("Count other income", "Salary and transfers. Refunds always count.", settings.countOtherIncome, inset) { on ->
            repo.update { it.copy(countOtherIncome = on) }
        }

        Section("Always excluded")
        settings.rules.forEach { rule ->
            ListItem(
                headlineContent = { Text(rule.title()) },
                trailingContent = {
                    IconButton({ repo.update { it.copy(rules = it.rules - rule) } }) {
                        Icon(painterResource(R.drawable.ic_close), "Remove ${rule.title()}")
                    }
                },
            )
        }
        LinkRow("Add an exclusion", "Such as rent, by name or exact amount") { dialog = Dialog.RULE }

        Section("Notifications and widget")
        SwitchRow("Show the delta bar", "As a silent, permanent notification", settings.showNotification, inset) { on ->
            repo.update { it.copy(showNotification = on) }
        }
        val widgets = AppWidgetManager.getInstance(context)
        if (widgets.isRequestPinAppWidgetSupported) {
            LinkRow("Add the widget", "Put the delta bar on your home screen") {
                widgets.requestPinAppWidget(ComponentName(context, DeltaWidget::class.java), null, null)
            }
        }
        val names = remember(settings.sources) { settings.sources.mapNotNull { appLabel(context, it) }.sorted() }
        LinkRow("Apps to read", names.joinToString().ifEmpty { "None installed" }) { dialog = Dialog.APPS }
        LinkRow("Recent notifications", "Choose what they mean, and make rules for similar ones", onNotes)
        LinkRow("Notification access", if (hasListenerAccess(context)) "Allowed" else "Not allowed") { openListenerSettings(context) }

        Section("Your data")
        DataRows()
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

@Composable
private fun LinkRow(title: String, text: String, onClick: () -> Unit) =
    ListItem({ Text(title) }, Modifier.clickable(onClick = onClick), supportingContent = { Text(text) })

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
        title = { Text("Apps to read") },
        text = {
            LazyColumn {
                items(apps.size, { apps[it].first }) {
                    val (pkg, label) = apps[it]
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
        },
        confirmButton = { TextButton(onClose) { Text("Done") } },
    )
}

private fun appLabel(context: Context, pkg: String): String? = runCatching {
    context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() }
}.getOrNull()

private fun launchableApps(context: Context): List<Pair<String, String>> {
    val pm = context.packageManager
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.packageName }.distinct()
        .filter { it != context.packageName }
        .map { it to (appLabel(context, it) ?: it) }
}
