package app.deltabudget.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE
import android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.deltabudget.Category
import app.deltabudget.Due
import app.deltabudget.Gap
import app.deltabudget.Ledger
import app.deltabudget.Mode
import app.deltabudget.PaymentListener
import app.deltabudget.Settings
import app.deltabudget.Snapshot
import app.deltabudget.Status
import app.deltabudget.Surfaces
import app.deltabudget.Tx
import app.deltabudget.backupDue
import app.deltabudget.breakdown
import app.deltabudget.due
import app.deltabudget.money
import app.deltabudget.nearLimits
import app.deltabudget.parseMoney
import app.deltabudget.recognisable
import app.deltabudget.repo
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun HomeScreen(
    settings: Settings,
    s: Snapshot,
    ledger: Ledger,
    gaps: List<Gap>,
    onOpen: (Tx) -> Unit,
    onFillGap: (Gap) -> Unit,
    onCategory: (String) -> Unit,
    onRecurring: () -> Unit,
    onSetup: () -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    var hasAccess by remember { mutableStateOf(hasListenerAccess(context)) }
    var canNotify by remember { mutableStateOf(Surfaces.canNotify(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasAccess = hasListenerAccess(context)
        canNotify = Surfaces.canNotify(context)
    }
    val month = ledger.txs.filter { settings.monthOf(it.time.date()) == s.month && it.status != Status.IGNORED && !ledger.isMerged(it) }
    // These stay, also from earlier months, until they are dealt with.
    val review = ledger.txs.filter { it.status == Status.REVIEW }
    val ask = ledger.txs.filter { it.askLink && it.status == Status.COUNTED }
    val owed = ledger.txs.filter { ledger.owed(it) > 0 }

    val categorizer = LocalCategorizing.current.of
    val unsorted = remember(categorizer) { categorizer.unsorted() }
    val near = remember(categorizer, s.month) { nearLimits(settings, breakdown(ledger, categorizer, settings.window(s.month)), s.month) }
    val today = LocalDate.now()
    val coming = remember(categorizer, today) {
        due(settings, ledger, categorizer, today).filter { it.counts && !it.isLost && it.next <= today.plusDays(COMING_DAYS) }
    }
    val asked = remember(categorizer, today) { recognisable(settings, ledger, categorizer, today) }
    val backupDue = remember(settings, ledger) { settings.backupDue(ledger, System.currentTimeMillis()) }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        if (s.monthBudget == 0L) item { BudgetSetup(s.month) } else item { Hero(s) }
        if (!hasAccess) item { AccessCard() }
        if (!canNotify && settings.showNotification && s.monthBudget > 0) item {
            NotifyCard { canNotify = Surfaces.canNotify(context) }
        }
        items(asked.size, { "is${asked[it].first.id}" }) { RecognizeCard(asked[it].first, asked[it].second) }
        if (s.monthBudget > 0 && settings.recurring.isEmpty() && !settings.recurringAsked) item("setup") {
            SetupInvitation(onSetup) { context.repo.update { it.copy(recurringAsked = true) } }
        }
        if (coming.isNotEmpty()) item("coming") { ComingCard(coming, today, settings.setAside, onRecurring) }
        if (near.isNotEmpty()) item("limits") { LimitsCard(near, s.month, onCategory) }
        val shop = unsorted.firstOrNull()
        if (shop != null && settings.askedAway != LocalDate.now().toEpochDay()) item("ask") {
            AskCard(shop) { context.repo.update { it.copy(askedAway = LocalDate.now().toEpochDay()) } }
        }
        if (backupDue) item("backup") { BackupCard(settings.lastBackup) }
        items(gaps.size, { "gap${gaps[it].id}" }) { GapCard(gaps[it], onFillGap) }
        if (ask.isNotEmpty()) {
            item { Heading("What was this for?", "Tap to choose the purchase, so that it shows what you really paid.") }
            items(ask.size, { "ask${ask[it].id}" }) { TxRow(ask[it], ledger, onOpen, showDay = true) }
        }
        if (review.isNotEmpty()) {
            item {
                Heading("Needs a look", "These look like payments, but the app is not sure. Tap to confirm or correct them.")
            }
            items(review.size, { "review${review[it].id}" }) { TxRow(review[it], ledger, onOpen, showDay = true) }
        }
        if (owed.isNotEmpty()) {
            item { Heading("Owed to you: ${money(owed.sumOf(ledger::owed))}", "Counted as spent until it arrives.") }
            items(owed.size, { "owed${owed[it].id}" }) { TxRow(owed[it], ledger, onOpen, showDay = true) }
        }
        payments(month.filter { it.status != Status.REVIEW }, ledger, onOpen)
        if (month.isEmpty() && hasAccess && s.monthBudget > 0) item {
            Heading("No payments yet", "They appear here as the notifications arrive.")
        }
    }
}

@Composable
private fun Hero(s: Snapshot) = Card(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    shape = MaterialTheme.shapes.extraLarge,
    colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
) {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text(
                s.recovery?.let { "Over budget, back on track $it" } ?: "Left to spend right now",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                money(s.delta, sign = true),
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.SemiBold,
                color = deltaColor(s.delta),
            )
        }
        DeltaBar(s.barFraction)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Figure("Today", money(s.spentToday))
            Figure("This month", "${money(s.spent)} of ${money(s.monthBudget)}")
        }
        if (s.carried != 0L) Figure("Carried over from before", money(s.carried, sign = true))
        Text(
            "${money(s.perDay)} " + (if (s.mode == Mode.DAILY) "added every midnight" else "a day, added every 15 minutes") +
                if (s.setAside > 0) ". ${money(s.setAside)} is set aside for recurring payments." else "",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val COMING_DAYS = 7L

/** The recurring payments of the next days, so that they are no surprise to the budget. */
@Composable
private fun ComingCard(coming: List<Due>, today: LocalDate, setAside: Boolean, onClick: () -> Unit) = Card(
    onClick, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(if (setAside) "Coming up, set aside" else "Coming up", style = MaterialTheme.typography.titleMedium)
            Text(money(coming.sumOf { it.amount }), style = MaterialTheme.typography.titleMedium)
        }
        coming.forEach {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
                val style = MaterialTheme.typography.bodyMedium
                val color = MaterialTheme.colorScheme.onSurfaceVariant
                Text(it.of.name, Modifier.weight(1f), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(it.time(today), style = style, color = color)
            }
        }
    }
}

/** The limits that are nearly used up, or more than that. */
@Composable
private fun LimitsCard(near: List<Pair<Category, Long>>, month: YearMonth, onCategory: (String) -> Unit) = Card(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
) {
    near.forEach { (category, total) ->
        val limit = category.limitFor(month)!!
        Row(
            Modifier.fillMaxWidth().clickable { onCategory(category.id) }.padding(horizontal = 16.dp, vertical = 12.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            Text(category.emoji, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
            Column {
                Text(category.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    limitText(total, limit), style = MaterialTheme.typography.bodyMedium,
                    color = if (total > limit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BackupCard(last: Long) {
    val repo = LocalContext.current.repo
    val backUp = rememberBackUp()
    SetupCard(
        "Back up your payments",
        (if (last == 0L) "You have not done it yet." else "It was last done ${last.date().inSentence()}.") +
            " They are only on this phone, and are lost if it is.",
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(backUp) { Text("Back up") }
            TextButton({ repo.update { it.copy(backupAskedAway = LocalDate.now().toEpochDay()) } }) { Text("Not now") }
        }
    }
}

private fun moment(time: Long) = "${time.date().title().replace("Today", "today").replace("Yesterday", "yesterday")} at ${time.clock()}"

@Composable
private fun GapCard(gap: Gap, onFill: (Gap) -> Unit) {
    val repo = LocalContext.current.repo
    SetupCard(
        "${money(gap.amount, ore = true)} left your account unnoticed",
        "Your Bulder balance fell by more than the payments you were notified about, " +
            "between ${moment(gap.from)} and ${moment(gap.until)}.",
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ onFill(gap) }) { Text("Add payment") }
            TextButton({ repo.update { it.copy(dismissedGaps = it.dismissedGaps + gap.id) } }) { Text("Not spending") }
        }
    }
}

@Composable
fun Figure(label: String, value: String) = Column {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.titleMedium, softWrap = false)
}

@Composable
fun Heading(title: String, text: String) = Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp)) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SetupCard(title: String, text: String, content: @Composable () -> Unit) =
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }

@Composable
private fun BudgetSetup(month: YearMonth) {
    val repo = LocalContext.current.repo
    var input by rememberSaveable { mutableStateOf("") }
    val amount = parseMoney(input)?.takeIf { it > 0 }
    SetupCard("Set a monthly budget", "What you want to spend in a month on food, fun and everything else. Rent and bills come next.") {
        MoneyField(input, { input = it }, "Budget per month")
        Button({ repo.update { it.withBudget(month, amount!!) } }, enabled = amount != null) { Text("Set budget") }
    }
}

@Composable
private fun AccessCard() {
    val context = LocalContext.current
    SetupCard(
        "Allow notification access",
        "This is how payments are found. Only the apps you choose are read, and nothing leaves the phone.\n\n" +
            "If the switch is greyed out, open App info, tap the menu in the corner and choose " +
            "“Allow restricted settings”. Then try again.",
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ openListenerSettings(context) }) { Text("Allow access") }
            TextButton({
                context.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
            }) { Text("App info") }
        }
    }
}

@Composable
private fun NotifyCard(onResult: () -> Unit) {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        onResult()
        if (granted) {
            Surfaces.refresh(context)
        } else {
            // After two refusals Android no longer asks, so lead to where it can be turned on.
            context.startActivity(Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, context.packageName))
        }
    }
    SetupCard("Show the delta bar", "Allow notifications to always have the bar in the notification shade.") {
        Button({ if (Build.VERSION.SDK_INT >= 33) request.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
            Text("Allow notifications")
        }
    }
}

fun hasListenerAccess(context: Context) = context.getSystemService(NotificationManager::class.java)
    .isNotificationListenerAccessGranted(PaymentListener.component(context))

fun openListenerSettings(context: Context) = context.startActivity(
    Intent(ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, PaymentListener.component(context).flattenToString()),
)
