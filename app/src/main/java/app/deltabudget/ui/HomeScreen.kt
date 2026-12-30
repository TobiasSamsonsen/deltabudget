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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.deltabudget.AutoBackup
import app.deltabudget.Due
import app.deltabudget.FromSavings
import app.deltabudget.Gap
import app.deltabudget.Ledger
import app.deltabudget.Mode
import app.deltabudget.Parser
import app.deltabudget.PaymentListener
import app.deltabudget.R
import app.deltabudget.Settings
import app.deltabudget.Shops
import app.deltabudget.Snapshot
import app.deltabudget.Status
import app.deltabudget.Surfaces
import app.deltabudget.Tx
import app.deltabudget.backupDue
import app.deltabudget.bills
import app.deltabudget.breakdown
import app.deltabudget.due
import app.deltabudget.money
import app.deltabudget.name
import app.deltabudget.nearLimits
import app.deltabudget.paidFromSavings
import app.deltabudget.parseMoney
import app.deltabudget.recognisable
import app.deltabudget.repo
import app.deltabudget.startMillis
import app.deltabudget.together
import app.deltabudget.unexplainedGifts
import app.deltabudget.viaVipps
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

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
    onAfford: () -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    var hasAccess by remember { mutableStateOf(hasListenerAccess(context)) }
    var canNotify by remember { mutableStateOf(Surfaces.canNotify(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasAccess = hasListenerAccess(context)
        canNotify = Surfaces.canNotify(context)
    }
    // Kept, as all of this is needed before the page can slide in.
    val month = kept("home month", settings, ledger, s.month) { ledger.txs.filter { settings.monthOf(it.time.date()) == s.month && it.status != Status.IGNORED && !ledger.isMerged(it) } }
    val portions = kept("home portions", settings, ledger, s.month, LocalDate.now()) { bills(settings, ledger, LocalDate.now(), ZoneId.systemDefault()).portions(s.month) }
    val later = portions.filter { it.isLater }
    // These stay, also from earlier months, until they are dealt with.
    val review = remember(ledger) { ledger.txs.filter { it.status == Status.REVIEW } }
    val owed = kept("owed", ledger) { ledger.txs.filter { ledger.owed(it) > 0 } }

    val categorizer = LocalCategorizing.current.of
    val unsorted = kept("unsorted", categorizer) { categorizer.unsorted() }
    val near = kept("near", categorizer, s.month) { nearLimits(settings, breakdown(bills(settings, ledger, LocalDate.now(), ZoneId.systemDefault()), categorizer, settings.window(s.month)), s.month) }
    val today = LocalDate.now()
    val coming = kept("coming", categorizer, today) {
        due(settings, ledger, categorizer, today).filter { it.counts && !it.isLost && it.next <= today.plusDays(COMING_DAYS) }
    }
    val asked = kept("asked", categorizer, today) { recognisable(settings, ledger, categorizer, today) }
    val fromSavings = kept("savings", categorizer, today) { paidFromSavings(settings, ledger, today.minusDays(ASKED_DAYS).startMillis(), today) }
    val gifts = kept("gifts", settings, ledger, today) { unexplainedGifts(settings, ledger, today.minusDays(ASKED_DAYS).startMillis()) }
    // Not in the card, which goes away as soon as the first purchase is chosen.
    var choosingFor by rememberSaveable { mutableStateOf<Long?>(null) }
    ledger.txs.find { it.id == choosingFor }?.let { ChoosePurchase(it, ledger) { choosingFor = null } }
    val backupDue = kept("backup", settings, ledger) { settings.backupDue(ledger, System.currentTimeMillis()) }
    val autoBackup by context.repo.autoBackup.collectAsStateWithLifecycle()
    val stopped = autoBackup?.takeIf { it.hasStopped(System.currentTimeMillis()) }

    var showOwed by rememberSaveable { mutableStateOf(false) }

    // What decides whether the numbers are right comes first.
    val questions = buildList<Pair<String, @Composable () -> Unit>> {
        if (!canNotify && settings.showNotification && s.monthBudget > 0) add("notify" to { NotifyCard { canNotify = Surfaces.canNotify(context) } })
        if (s.monthBudget > 0 && settings.recurring.isEmpty() && !settings.recurringAsked) add("setup" to {
            SetupInvitation(onSetup) { context.repo.update { it.copy(recurringAsked = true) } }
        })
        gifts.forEach { add("gift${it.id}" to { GiftCard(it, ledger) { choosingFor = it.id } }) }
        asked.forEach { (r, tx) -> add("is${r.id}" to { RecognizeCard(r, tx) }) }
        fromSavings.forEach { add("savings${it.purchase.id}" to { SavingsCard(it, onOpen) }) }
        gaps.forEach { add("gap${it.id}" to { GapCard(it, onFillGap) }) }
        if (stopped != null) add("stopped" to { StoppedCard(stopped) }) else if (backupDue) add("backup" to { BackupCard(settings.lastBackup) })
        val shop = unsorted.firstOrNull()
        if (shop != null && settings.askedAway != today.toEpochDay()) add("ask${shop.txs[0].id}" to {
            AskCard(shop) { context.repo.update { it.copy(askedAway = LocalDate.now().toEpochDay()) } }
        })
    }

    LazyColumn(modifier.fillMaxSize(), tabList(), contentPadding = pageEnd()) {
        if (s.monthBudget == 0L) part("budget") { BudgetSetup(s.month) } else part("hero") { Hero(s) }
        if (s.monthBudget > 0) group { row("afford") { AffordRow(settings, ledger, System.currentTimeMillis(), onAfford) } }
        if (!hasAccess) part("access") { AccessCard() }
        // One at a time, as the rest can wait.
        questions.firstOrNull()?.let { (key, card) ->
            part(key) { card() }
            if (questions.size > 1) part("more") {
                Hint(if (questions.size == 2) "1 more question after this" else "${questions.size - 1} more questions after this", Modifier.padding(horizontal = 32.dp))
            }
        }
        if (coming.isNotEmpty()) part("coming") { ComingCard(coming, today, settings.setAside, onRecurring) }
        group {
            rows(near.size, { "limit${near[it].first.id}" }) {
                val (category, total) = near[it]
                val limit = category.limitFor(s.month)!!
                GroupRow(category.name, limitText(total, limit), emoji = category.emoji, textColor = if (total > limit) deltaColor(-1) else null) { onCategory(category.id) }
            }
        }
        group("Needs a look", "These look like payments, but the app is not sure. Tap to confirm or correct them.") {
            rows(review.size, { "review${review[it].id}" }) { TxRow(review[it], ledger, onOpen, showDay = true) }
        }
        if (owed.isNotEmpty()) group {
            row("owed") {
                GroupRow(
                    "${money(owed.sumOf(ledger::owed))} owed to you", "For ${if (owed.size == 1) owed[0].name else "${owed.size} purchases"}. Counts as spent until it arrives.",
                    R.drawable.ic_received,
                    end = if (owed.size == 1) null else ({ Text(if (showOwed) "Hide" else "Show", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }),
                ) { if (owed.size == 1) onOpen(owed[0]) else showOwed = !showOwed }
            }
            if (showOwed && owed.size > 1) rows(owed.size, { "owed${owed[it].id}" }) { TxRow(owed[it], ledger, onOpen, showDay = true) }
        }
        payments(month.filter { it.status != Status.REVIEW }, ledger, onOpen, portions.ofSpread())
        spreadPayments(later, ledger, onOpen)
        if (month.isEmpty() && later.isEmpty() && hasAccess && s.monthBudget > 0) part("none") {
            Empty(R.drawable.ic_receipt, "No payments yet", "They appear here as the notifications arrive.")
        }
    }
}

@Composable
private fun Hero(s: Snapshot) = HeroCard(
    s.recovery?.let { "Over budget, back on track $it at the earliest" } ?: "Left to spend right now", s.delta, sign = true,
) {
    DeltaBar(s.barFraction)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Figure("Today", money(s.spentToday))
        Figure("This month", "${money(s.spent)} of ${money(s.monthBudget)}")
    }
    if (s.carried != 0L) Figure("Carried over from before", money(s.carried, sign = true))
    Hint(
        "${money(s.perDay)} " + (if (s.mode == Mode.DAILY) "added every midnight" else "a day, added every 15 minutes") +
            when {
                s.setAside == 0L -> ""
                s.spread == 0L -> ". ${money(s.setAside)} is set aside for recurring payments."
                s.spread == s.setAside -> ". ${money(s.setAside)} is set aside for purchases you have spread."
                else -> ". ${money(s.setAside)} is set aside for recurring payments and purchases you have spread."
            },
    )
}

private const val COMING_DAYS = 7L

/** How far back something is still worth asking about. */
private const val ASKED_DAYS = 31L

/** The recurring payments of the next days, so that they are no surprise to the budget. */
@Composable
private fun ComingCard(coming: List<Due>, today: LocalDate, setAside: Boolean, onClick: () -> Unit) = InfoCard(onClick, spacing = 8.dp) {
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

@Composable
private fun BackupCard(last: Long) {
    val repo = LocalContext.current.repo
    val backUp = rememberBackUp()
    val everyWeek = rememberAutoBackup()
    QuestionCard(
        "Back up your payments",
        (if (last == 0L) "You have not done it yet." else "It was last done ${last.date().inSentence()}.") +
            " They are only on this phone, and are lost if it is.",
    ) {
        Buttons {
            Button(everyWeek) { Text("Back up every week") }
            OutlinedButton(backUp) { Text("Only this time") }
            TextButton({ repo.update { it.copy(backupAskedAway = LocalDate.now().toEpochDay()) } }) { Text("Not now") }
        }
    }
}

/** The weekly backup does not work, and will not until the user does something. */
@Composable
private fun StoppedCard(auto: AutoBackup) {
    val repo = LocalContext.current.repo
    val everyWeek = rememberAutoBackup()
    QuestionCard(
        "The weekly backup has stopped",
        "Nothing could be saved in “${auto.name}” since ${auto.last.date().inSentence()}. The folder may have been moved or removed.",
    ) {
        Buttons {
            Button(everyWeek) { Text("Choose a folder") }
            TextButton({ repo.stopAutoBackup() }) { Text("Turn it off") }
        }
    }
}

private fun moment(time: Long) = "${time.date().inSentence()} at ${time.clock()}"

@Composable
private fun GapCard(gap: Gap, onFill: (Gap) -> Unit) {
    val repo = LocalContext.current.repo
    QuestionCard(
        "${money(gap.amount, ore = true)} left your account unnoticed",
        "Your Bulder balance fell by more than the payments you were notified about, " +
            "between ${moment(gap.from)} and ${moment(gap.until)}.",
    ) {
        Buttons {
            Button({ onFill(gap) }) { Text("Add a payment") }
            TextButton({ repo.update { it.copy(dismissedGaps = it.dismissedGaps + gap.id) } }) { Text("Not spending") }
        }
    }
}

/** Tells that money came in, and why it has not changed what is left to spend. */
@Composable
private fun GiftCard(tx: Tx, ledger: Ledger, onChoose: () -> Unit) {
    val repo = LocalContext.current.repo
    val counts = ledger.counts(tx)
    val both = remember(tx, ledger) { together(tx, ledger) }
    QuestionCard(
        "What was the ${money(tx.amount, ore = true)} ${if (Shops.isShop(tx.payee, tx.sourceName)) "from ${tx.name}" else "you received"} for?",
        (if (counts) "It counts as money to spend. If it pays back a purchase, choose which."
        else "It does not count for now, since only money that pays back a purchase does.") +
            if (both == null) "" else " ${both.purchases.names()} cost ${if (both.isHalf) "twice as much" else "as much"} together.",
    ) {
        Buttons {
            if (both == null) Button(onChoose) { Text("Choose a purchase") } else {
                Button({ repo.linkAll(tx, both.purchases) }) { Text(if (both.purchases.size == 2) "It was for both" else "It was for all three") }
                TextButton(onChoose) { Text("Choose a purchase") }
            }
            TextButton({ repo.gift(tx, counts) }) { Text(if (counts || !tx.viaVipps || Parser.isRefund(tx.text)) "Not for a purchase" else "It is a gift") }
            TextButton({ repo.gift(tx, !counts) }) { Text(if (counts) "Do not count it" else "Count it") }
        }
    }
}

/** Money was moved in for a purchase. The budget is not to pay for it as well. */
@Composable
private fun SavingsCard(it: FromSavings, onOpen: (Tx) -> Unit) {
    val repo = LocalContext.current.repo
    val tx = it.purchase
    QuestionCard(
        "Did you pay ${tx.name} with savings?",
        "${money(it.moved, ore = true)} came into your account around the time you paid ${money(tx.amount, ore = true)}. " +
            "A purchase paid with savings does not have to count in the budget.",
    ) {
        Buttons {
            Button({ repo.fromSavings(tx) }) { Text("Paid with savings") }
            TextButton({ repo.update { s -> s.copy(notFromSavings = s.notFromSavings + tx.id) } }) { Text("No") }
            TextButton({ onOpen(tx) }) { Text("See the payment") }
        }
    }
}

@Composable
private fun BudgetSetup(month: YearMonth) {
    val repo = LocalContext.current.repo
    var input by rememberSaveable { mutableStateOf("") }
    val amount = parseMoney(input)?.takeIf { it > 0 }
    QuestionCard("Set a monthly budget", "What you want to spend in a month on food, fun and everything else. Rent and bills come next.") {
        MoneyField(input, { input = it }, "Budget per month")
        Button({ repo.update { it.withBudget(month, amount!!) } }, enabled = amount != null) { Text("Set the budget") }
    }
}

@Composable
private fun AccessCard() {
    val context = LocalContext.current
    QuestionCard(
        "Allow notification access",
        "This is how payments are found. Only the apps you choose are read, and nothing leaves the phone.\n\n" +
            "If the switch is greyed out, open App info, tap the menu in the corner and choose " +
            "“Allow restricted settings”. Then try again.",
    ) {
        Buttons {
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
    QuestionCard("Show the delta bar", "Allow notifications to always have the bar in the notification shade.") {
        Buttons {
            Button({ if (Build.VERSION.SDK_INT >= 33) request.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow notifications") }
            TextButton({ context.repo.update { it.copy(showNotification = false) } }) { Text("No") }
        }
    }
}

fun hasListenerAccess(context: Context) = context.getSystemService(NotificationManager::class.java)
    .isNotificationListenerAccessGranted(PaymentListener.component(context))

fun openListenerSettings(context: Context) = context.startActivity(
    Intent(ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, PaymentListener.component(context).flattenToString()),
)
