package app.deltabudget.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
            AppTheme { Root(asked) { asked = null } }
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

/** What is open on top of a tab. */
private enum class Deeper { MONTH, AFFORD, CATEGORY, RECURRING, SORT, NOTIFICATIONS, CATEGORIES }

/** The page that is shown. It keeps what it is about, also while it slides away. */
private data class Place(val tab: Tab, val deeper: Deeper?, val month: YearMonth?, val category: String?) {
    val key = listOfNotNull(tab, deeper, month.takeIf { deeper == Deeper.MONTH }, category).joinToString(" ")
    val order = tab.ordinal * 2 + if (deeper == null) 0 else 1
}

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
    var affording by rememberSaveable { mutableStateOf(false) }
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
    var toTop by remember { mutableIntStateOf(0) }
    // Where the tabs were scrolled to, to come back to.
    val kept = rememberSaveableStateHolder()
    var fillGap by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(asked) {
        if (asked != null) {
            openTx = null
            categorising = asked
            onAsked()
        }
    }
    val snackbar = remember { SnackbarHostState() }
    val touch = touch()
    LaunchedEffect(repo) {
        repo.changes.collectLatest {
            touch.done()
            if (snackbar.showSnackbar(it.text, "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) it.undo()
        }
    }
    val categorizing = remember(settings, ledger) { Categorizing(Categorizer(settings, ledger)) { categorising = it.id } }
    val gaps = remember(ledger, settings.dismissedGaps, now.date()) {
        missedPayments(ledger.txs, settings.dismissedGaps, now - 31 * 24 * 3_600_000L)
    }

    val state = remember(settings, ledger, now) { snapshot(settings, ledger, now) }
    val shownSpending = spendingMonth?.let(YearMonth::parse) ?: settings.monthOf(now.date())
    // Which one is in front if several are open, which the arrow and the back gesture close one at a time.
    fun front() = when {
        showNotes -> Deeper.NOTIFICATIONS
        editing -> Deeper.CATEGORIES
        tab == Tab.BUDGET && affording -> Deeper.AFFORD
        tab == Tab.HISTORY && month != null -> Deeper.MONTH
        tab == Tab.SPENDING && sorting -> Deeper.SORT
        tab == Tab.SPENDING && recurring -> Deeper.RECURRING
        tab == Tab.SPENDING && category != null -> Deeper.CATEGORY
        else -> null
    }
    val deeper = front()
    val place = Place(tab, deeper, if (deeper == Deeper.MONTH) month?.let(YearMonth::parse) else shownSpending, category.takeIf { deeper == Deeper.CATEGORY })
    // Looks at what is open when it is called, as whoever closes it can have been given this a while ago.
    fun close() = when (front()) {
        Deeper.NOTIFICATIONS -> showNotes = false
        Deeper.CATEGORIES -> editing = false
        Deeper.AFFORD -> affording = false
        Deeper.MONTH -> month = null
        Deeper.SORT -> sorting = false
        Deeper.RECURRING -> recurring = false
        Deeper.CATEGORY -> category = null
        null -> tab = Tab.BUDGET
    }
    val isSearching = deeper == null && tab == Tab.HISTORY && query.isNotEmpty()

    setup?.let { from ->
        CompositionLocalProvider(LocalCategorizing provides categorizing) { RecurringSetup(settings, ledger, now, from) { setup = null } }
        return
    }

    Scaffold(
        topBar = {
            TopBar(
                when (deeper) {
                    Deeper.NOTIFICATIONS -> "Notifications"
                    Deeper.CATEGORIES -> "Categories"
                    Deeper.AFFORD -> "Can I afford it?"
                    Deeper.MONTH -> settings.title(place.month!!)
                    Deeper.SORT -> "Shops to sort"
                    Deeper.RECURRING -> "Recurring payments"
                    Deeper.CATEGORY -> categorizing.of.name(category)
                    null -> if (tab == Tab.BUDGET) settings.title(settings.monthOf(now.date())) else tab.label
                },
                if (deeper != null) ({ close() }) else null,
                actions = {
                    Appearing(tab == Tab.BUDGET && deeper == null) {
                        IconButton({ rulesFirst = false; showNotes = true }) { Icon(painterResource(R.drawable.ic_notifications), "Recent notifications") }
                    }
                    Appearing(deeper == Deeper.MONTH) { TextButton({ choosingGraph = true }) { Text("Graph") } }
                    Appearing(tab == Tab.SPENDING && deeper == null) { TextButton({ editing = true }) { Text("Categories") } }
                },
            )
        },
        bottomBar = {
            TabBar(
                Tab.entries.map { it.label to it.icon }, tab.ordinal,
                action = { AddButton("Add a payment") { adding = true } },
            ) {
                if (place.deeper == null && it == tab.ordinal) toTop++
                month = null
                spendingMonth = null
                category = null
                showNotes = false
                affording = false
                sorting = false
                recurring = false
                editing = false
                tab = Tab.entries[it]
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        // What is on a page can be seen behind the bar, and ends above it.
        val top = PaddingValues(top = padding.calculateTopPadding())
        val modifier = Modifier.padding(top).consumeWindowInsets(top)
        fun openCategory(id: String) { spendingMonth = null; sorting = false; recurring = false; category = id; tab = Tab.SPENDING }
        fun openRecurring() { spendingMonth = null; sorting = false; category = null; recurring = true; tab = Tab.SPENDING }
        CompositionLocalProvider(LocalCategorizing provides categorizing, LocalBarHeight provides padding.calculateBottomPadding(), LocalToTop provides toTop) {
            Pages(place, Place::key, Place::order, modifier, if (isSearching || tab == Tab.BUDGET && deeper == null) null else ({ close() })) { shown ->
                val page = Modifier
                when (shown.deeper) {
                    Deeper.NOTIFICATIONS -> NotificationsScreen(settings, ledger, now, rulesFirst, page)
                    Deeper.CATEGORIES -> CategoriesScreen(settings, settings.monthOf(now.date()), page)
                    Deeper.AFFORD -> AffordScreen(settings, ledger, now, { openCategory(it) }, { openRecurring() }, page)
                    Deeper.MONTH -> MonthScreen(
                        settings, remember(settings, ledger, now, shown.month) { snapshot(settings, ledger, now, shown.month!!) }, ledger, now, { openTx = it.id },
                        onShop = { query = it; month = null }, page,
                    )
                    Deeper.SORT -> SortScreen(page)
                    Deeper.RECURRING -> RecurringScreen(settings, ledger, now, { setup = it }, page)
                    Deeper.CATEGORY -> CategoryScreen(settings, ledger, now, shown.month!!, shown.category?.ifEmpty { null }, { openTx = it.id }, page)
                    null -> kept.SaveableStateProvider(shown.tab) { when (shown.tab) {
                        Tab.BUDGET -> HomeScreen(
                            settings, state, ledger, gaps, { openTx = it.id }, { fillGap = it.id }, { openCategory(it) }, { openRecurring() },
                            { setup = Step.WHY }, { affording = true }, page,
                        )
                        Tab.HISTORY -> HistoryScreen(settings, ledger, now, query, { query = it }, { month = it.toString() }, { openTx = it.id }, page)
                        Tab.SPENDING -> SpendingScreen(
                            settings, ledger, now, shown.month!!, { spendingMonth = it.toString() }, { category = it.orEmpty() }, { sorting = true }, { recurring = true }, page,
                        )
                        Tab.SETTINGS -> SettingsScreen(settings, state, { rulesFirst = true; showNotes = true }, { editing = true }, page)
                    } }
                }
            }
            BackHandler(isSearching) { query = "" }
        }
    }

    CompositionLocalProvider(LocalCategorizing provides categorizing) {
        ledger.txs.find { it.id == openTx }?.let { key(it.id) { TxSheet(it, ledger, now, { tx -> openTx = null; categorising = tx.id }, { tx -> openTx = tx.id }) { openTx = null } } }
        ledger.txs.find { it.id == categorising }?.let { CategorySheet(it, categorizing.of) { categorising = null } }
        gaps.find { it.id == fillGap }?.let { AddDialog(now, it) { fillGap = null } }
        if (choosingGraph) GraphDialog(settings) { choosingGraph = false }
        if (adding) AddDialog(now) { adding = false }
    }
}
