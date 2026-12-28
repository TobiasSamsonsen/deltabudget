package app.deltabudget.ui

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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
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
import app.deltabudget.R
import app.deltabudget.Surfaces
import app.deltabudget.missedPayments
import app.deltabudget.repo
import app.deltabudget.snapshot
import kotlinx.coroutines.delay
import java.time.YearMonth

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val context = LocalContext.current
            MaterialTheme(if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)) { Root() }
        }
    }

    override fun onResume() {
        super.onResume()
        Surfaces.refresh(this)
    }
}

private enum class Tab(val label: String, val icon: Int) {
    BUDGET("Budget", R.drawable.ic_delta),
    HISTORY("History", R.drawable.ic_history),
    SETTINGS("Settings", R.drawable.ic_settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Root() {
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
    var openTx by rememberSaveable { mutableStateOf<Long?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var fillGap by rememberSaveable { mutableStateOf<Long?>(null) }
    val gaps = remember(ledger, settings.dismissedGaps, now.date()) {
        missedPayments(ledger.txs, settings.dismissedGaps, now - 31 * 24 * 3_600_000L)
    }

    val shownMonth = month?.takeIf { tab == Tab.HISTORY }?.let(YearMonth::parse)
    BackHandler(tab != Tab.BUDGET || showNotes) {
        when {
            showNotes -> showNotes = false
            shownMonth != null -> month = null
            tab == Tab.HISTORY && query.isNotEmpty() -> query = ""
            else -> tab = Tab.BUDGET
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when {
                            showNotes -> "Notifications"
                            shownMonth != null -> settings.title(shownMonth)
                            tab == Tab.BUDGET -> settings.title(settings.monthOf(now.date()))
                            else -> tab.label
                        },
                    )
                },
                navigationIcon = {
                    if (showNotes || shownMonth != null) {
                        IconButton({ if (showNotes) showNotes = false else month = null }) { Icon(painterResource(R.drawable.ic_back), "Back") }
                    }
                },
                actions = {
                    if (tab == Tab.BUDGET && !showNotes) {
                        IconButton({ showNotes = true }) { Icon(painterResource(R.drawable.ic_notifications), "Recent notifications") }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach {
                    NavigationBarItem(
                        selected = tab == it,
                        onClick = { month = null; showNotes = false; tab = it },
                        icon = { Icon(painterResource(it.icon), null) },
                        label = { Text(it.label) },
                    )
                }
            }
        },
        floatingActionButton = {
            if (tab == Tab.BUDGET && !showNotes) {
                FloatingActionButton({ adding = true }) { Icon(painterResource(R.drawable.ic_add), "Add a payment") }
            }
        },
    ) { padding ->
        val modifier = Modifier.padding(padding).consumeWindowInsets(padding)
        when {
            showNotes -> NotificationsScreen(settings, ledger, modifier)
            tab == Tab.SETTINGS -> SettingsScreen(settings, snapshot(settings, ledger, now), now, { showNotes = true }, modifier)
            shownMonth != null -> MonthScreen(
                settings, snapshot(settings, ledger, now, shownMonth), ledger, { openTx = it.id },
                onShop = { query = it; month = null }, modifier,
            )
            tab == Tab.HISTORY -> HistoryScreen(
                settings, ledger, now, query, { query = it }, { month = it.toString() }, { openTx = it.id }, modifier,
            )
            else -> HomeScreen(settings, snapshot(settings, ledger, now), ledger, gaps, { openTx = it.id }, { fillGap = it.id }, modifier)
        }
    }

    ledger.txs.find { it.id == openTx }?.let { TxSheet(it, ledger, now) { openTx = null } }
    gaps.find { it.id == fillGap }?.let { AddDialog(now, it) { fillGap = null } }
    if (adding) AddDialog(now) { adding = false }
}
