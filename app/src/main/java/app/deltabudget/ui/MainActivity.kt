package app.deltabudget.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.deltabudget.Categorizer
import app.deltabudget.R
import app.deltabudget.Surfaces
import app.deltabudget.missedPayments
import app.deltabudget.repo
import app.deltabudget.snapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import java.time.YearMonth

class MainActivity : ComponentActivity() {
    /** The payment to categorise, when opened from the notification for that. */
    private var asked by mutableStateOf<Long?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        asked = askedFor(intent)
    }

    private fun askedFor(intent: Intent) = intent.getLongExtra(Surfaces.EXTRA_TX, -1).takeIf { it >= 0 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) asked = askedFor(intent)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val context = LocalContext.current
            MaterialTheme(if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)) { Root(asked) { asked = null } }
        }
    }

    override fun onResume() {
        super.onResume()
        repo.refresh()
    }
}

private enum class Tab(val label: String, val icon: Int) {
    BUDGET("Budget", R.drawable.ic_delta),
    HISTORY("History", R.drawable.ic_history),
    SPENDING("Spending", R.drawable.ic_spending),
    SETTINGS("Settings", R.drawable.ic_settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Root(asked: Long?, onAsked: () -> Unit) {
    val repo = LocalContext.current.repo
    val settings by repo.settings.collectAsStateWithLifecycle()
    val ledger by repo.ledger.collectAsStateWithLifecycle()

    // Keeps the figures current while the app is open; also re-read when coming back to it.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { now = System.currentTimeMillis() }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }

    var tab by rememberSaveable { mutableStateOf(Tab.BUDGET) }
    var month by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var showNotes by rememberSaveable { mutableStateOf(false) }
    var rulesFirst by rememberSaveable { mutableStateOf(false) }
    var openTx by rememberSaveable { mutableStateOf<Long?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var categorising by rememberSaveable { mutableStateOf<Long?>(null) }
    var spendingMonth by rememberSaveable { mutableStateOf<String?>(null) }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var sorting by rememberSaveable { mutableStateOf(false) }
    var recurring by rememberSaveable { mutableStateOf(false) }
    // The step the setup of recurring payments was started from.
    var setup by rememberSaveable { mutableStateOf<Step?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var choosingGraph by rememberSaveable { mutableStateOf(false) }
    var fillGap by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(asked) {
        if (asked != null) {
            openTx = null
            categorising = asked
            onAsked()
        }
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(repo) {
        repo.changes.collectLatest {
            val more = it.more
            if (snackbar.showSnackbar(it.text, more?.first ?: "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                (more?.second ?: it.undo)()
            }
        }
    }
    val categorizing = remember(settings, ledger) { Categorizing(Categorizer(settings, ledger)) { categorising = it.id } }
    val gaps = remember(ledger, settings.dismissedGaps, now.date()) {
        missedPayments(ledger.txs, settings.dismissedGaps, now - 31 * 24 * 3_600_000L)
    }

    val shownMonth = month?.takeIf { tab == Tab.HISTORY }?.let(YearMonth::parse)
    val shownSpending = spendingMonth?.let(YearMonth::parse) ?: settings.monthOf(now.date())
    // Screens on top of a tab, which the arrow and the back gesture both close.
    val isDeeper = showNotes || editing || shownMonth != null || tab == Tab.SPENDING && (sorting || recurring || category != null)
    fun close() = when {
        showNotes -> showNotes = false
        editing -> editing = false
        tab == Tab.SPENDING && sorting -> sorting = false
        tab == Tab.SPENDING && recurring -> recurring = false
        tab == Tab.SPENDING -> category = null
        else -> month = null
    }
    BackHandler(tab != Tab.BUDGET || showNotes) {
        when {
            isDeeper -> close()
            tab == Tab.HISTORY && query.isNotEmpty() -> query = ""
            else -> tab = Tab.BUDGET
        }
    }

    setup?.let { from ->
        CompositionLocalProvider(LocalCategorizing provides categorizing) { RecurringSetup(settings, ledger, now, from) { setup = null } }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when {
                            showNotes -> "Notifications"
                            editing -> "Categories"
                            tab == Tab.SPENDING && sorting -> "Shops to sort"
                            tab == Tab.SPENDING && recurring -> "Recurring payments"
                            tab == Tab.SPENDING && category != null -> categorizing.of.name(category)
                            shownMonth != null -> settings.title(shownMonth)
                            tab == Tab.BUDGET -> settings.title(settings.monthOf(now.date()))
                            else -> tab.label
                        },
                    )
                },
                navigationIcon = {
                    if (isDeeper) {
                        IconButton({ close() }) { Icon(painterResource(R.drawable.ic_back), "Back") }
                    }
                },
                actions = {
                    if (tab == Tab.BUDGET && !showNotes) {
                        IconButton({ rulesFirst = false; showNotes = true }) { Icon(painterResource(R.drawable.ic_notifications), "Recent notifications") }
                    }
                    if (shownMonth != null && !showNotes && !editing) TextButton({ choosingGraph = true }) { Text("Graph") }
                    if (tab == Tab.SPENDING && !isDeeper) TextButton({ editing = true }) { Text("Categories") }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach {
                    NavigationBarItem(
                        selected = tab == it,
                        onClick = {
                            month = null
                            spendingMonth = null
                            category = null
                            showNotes = false
                            sorting = false
                            recurring = false
                            editing = false
                            tab = it
                        },
                        icon = { Icon(painterResource(it.icon), null) },
                        label = { Text(it.label) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (tab == Tab.BUDGET && !showNotes) {
                FloatingActionButton({ adding = true }) { Icon(painterResource(R.drawable.ic_add), "Add a payment") }
            }
        },
    ) { padding ->
        val modifier = Modifier.padding(padding).consumeWindowInsets(padding)
        CompositionLocalProvider(LocalCategorizing provides categorizing) { when {
            showNotes -> NotificationsScreen(settings, ledger, now, rulesFirst, modifier)
            editing -> CategoriesScreen(settings, settings.monthOf(now.date()), modifier)
            tab == Tab.SPENDING && sorting -> SortScreen(modifier)
            tab == Tab.SPENDING && recurring -> RecurringScreen(settings, ledger, now, { setup = it }, modifier)
            tab == Tab.SPENDING && category != null -> CategoryScreen(
                settings, ledger, now, shownSpending, category?.ifEmpty { null }, { openTx = it.id }, modifier,
            )
            tab == Tab.SPENDING -> SpendingScreen(
                settings, ledger, now, shownSpending, { spendingMonth = it.toString() }, { category = it.orEmpty() }, { sorting = true }, { recurring = true }, modifier,
            )
            tab == Tab.SETTINGS -> SettingsScreen(settings, snapshot(settings, ledger, now), { rulesFirst = true; showNotes = true }, { editing = true }, modifier)
            shownMonth != null -> MonthScreen(
                settings, snapshot(settings, ledger, now, shownMonth), ledger, now, { openTx = it.id },
                onShop = { query = it; month = null }, modifier,
            )
            tab == Tab.HISTORY -> HistoryScreen(
                settings, ledger, now, query, { query = it }, { month = it.toString() }, { openTx = it.id }, modifier,
            )
            else -> HomeScreen(settings, snapshot(settings, ledger, now), ledger, gaps, { openTx = it.id }, { fillGap = it.id }, { spendingMonth = null; sorting = false; recurring = false; category = it; tab = Tab.SPENDING }, { spendingMonth = null; sorting = false; category = null; recurring = true; tab = Tab.SPENDING }, { setup = Step.WHY }, modifier)
        } }
    }

    CompositionLocalProvider(LocalCategorizing provides categorizing) {

        ledger.txs.find { it.id == openTx }?.let { TxSheet(it, ledger, now, { tx -> openTx = null; categorising = tx.id }) { openTx = null } }
        ledger.txs.find { it.id == categorising }?.let { CategorySheet(it, categorizing.of) { categorising = null } }
        gaps.find { it.id == fillGap }?.let { AddDialog(now, it) { fillGap = null } }
        if (choosingGraph) GraphDialog(settings) { choosingGraph = false }
        if (adding) AddDialog(now) { adding = false }
    }
}
