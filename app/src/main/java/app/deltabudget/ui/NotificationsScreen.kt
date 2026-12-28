package app.deltabudget.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.deltabudget.Ledger
import app.deltabudget.Note
import app.deltabudget.NoteRule
import app.deltabudget.Parser
import app.deltabudget.R
import app.deltabudget.Settings
import app.deltabudget.Status
import app.deltabudget.Tx
import app.deltabudget.money
import app.deltabudget.parseMoney
import app.deltabudget.repo

/** Everything the chosen apps have posted lately, what became of it, and the rules made from it. */
@Composable
fun NotificationsScreen(settings: Settings, ledger: Ledger, modifier: Modifier) {
    val repo = LocalContext.current.repo
    val notes by repo.notes.collectAsStateWithLifecycle()
    val byKey = remember(ledger) { ledger.txs.groupBy { it.key } }
    fun recorded(note: Note) = byKey[note.key]?.find { note.repeats(it.key, it.time, it.text) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (settings.noteRules.isNotEmpty()) {
            item { Heading("Your rules", "New notifications with this text are handled like this.") }
            items(settings.noteRules.size) {
                val rule = settings.noteRules[it]
                ListItem(
                    headlineContent = { Text("“${rule.text}”", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(rule.meaning()) },
                    trailingContent = {
                        IconButton({ repo.update { s -> s.copy(noteRules = s.noteRules - rule) } }) {
                            Icon(painterResource(R.drawable.ic_close), "Remove the rule for ${rule.text}")
                        }
                    },
                )
            }
        }
        item {
            Heading(
                "Recent notifications",
                if (notes.isEmpty()) "Nothing yet. New ones from the apps you read appear here."
                else "Tap one to say what it means. Apps to read are chosen in Settings.",
            )
        }
        items(notes.size, { "${notes[it].id}#$it" }) {
            val note = notes[it]
            val tx = recorded(note)
            ListItem(
                overlineContent = { Text("${note.appName} · ${note.time.date().title()} ${note.time.clock()}") },
                headlineContent = { Text(note.title.ifBlank { note.body }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    Column {
                        if (note.title.isNotBlank() && note.body.isNotBlank()) {
                            Text(note.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            state(tx, ledger),
                            color = MaterialTheme.colorScheme.run { if (tx?.let(ledger::counts) == true) primary else onSurfaceVariant },
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                },
                modifier = Modifier.clickable { open = note.id },
            )
        }
    }
    notes.find { it.id == open }?.let { note -> NoteSheet(note, recorded(note), notes) { open = null } }
}

private val Note.id get() = "$key@$time"

private fun NoteRule.meaning() = when {
    ignore -> "Ignored"
    else -> listOf(
        name, if (incoming) "received" else "paid", amount?.let { money(it, ore = true) } ?: "amount from the text",
        if (count) "counted" else "not counted",
    ).joinToString(" · ")
}

private fun state(tx: Tx?, ledger: Ledger): String {
    if (tx == null || tx.status == Status.IGNORED) return "Not recorded"
    val amount = (if (tx.incoming) "+" else "") + money(tx.amount, ore = true)
    return "$amount · " + when {
        tx.status == Status.REVIEW -> "Needs a look"
        tx.status == Status.DUPLICATE -> "Duplicate, not counted"
        ledger.counts(tx) -> "Counted"
        else -> "Not counted"
    }
}

private enum class Meaning(val label: String) { PAID("I paid"), RECEIVED("I received"), IGNORE("Ignore") }

/** Says what a notification means. Starts from what the app made of it, where it did. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteSheet(note: Note, tx: Tx?, notes: List<Note>, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val parsed = remember(note) { Parser.parse(note) }
    val inText = remember(note) { Parser.amount(note.text)?.first }
    val current = tx?.takeIf { it.status != Status.IGNORED }

    var meaning by rememberSaveable {
        val incoming = if (current != null && current.status != Status.REVIEW) current.incoming else parsed?.incoming
        mutableStateOf(incoming?.let { if (it) Meaning.RECEIVED else Meaning.PAID })
    }
    var amount by rememberSaveable {
        mutableStateOf((current?.amount ?: inText)?.let { money(it, ore = true).removeSuffix("\u00A0kr") }.orEmpty())
    }
    var name by rememberSaveable { mutableStateOf(current?.payee ?: parsed?.payee ?: note.title.ifBlank { note.appName }) }
    var count by rememberSaveable { mutableStateOf(current == null || current.status == Status.COUNTED || current.status == Status.REVIEW) }
    var always by rememberSaveable { mutableStateOf(false) }
    var phrase by rememberSaveable { mutableStateOf(suggestedPhrase(note)) }

    val ignore = meaning == Meaning.IGNORE
    val ore = parseMoney(amount)?.takeIf { it > 0 }
    // An amount that was in the text is read anew each time; one the user came up with stays the same.
    val fixed = ore.takeIf { it != inText }
    val rule = NoteRule(note.pkg, phrase.trim(), meaning == Meaning.RECEIVED, name.trim(), fixed, count, ignore)
    val valid = meaning != null && (ignore || ore != null && name.isNotBlank()) && (!always || rule.matches(note))

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("What does this mean?", style = MaterialTheme.typography.titleLarge)
            Column {
                if (note.title.isNotBlank()) Text(note.title, style = MaterialTheme.typography.titleMedium)
                if (note.body.isNotBlank()) Text(note.body, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${note.appName}, ${note.time.date().title()} at ${note.time.clock()}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Meaning.entries.forEachIndexed { i, m ->
                    SegmentedButton(
                        meaning == m, { meaning = m }, SegmentedButtonDefaults.itemShape(i, Meaning.entries.size), icon = {},
                    ) { Text(m.label) }
                }
            }
            if (!ignore) {
                MoneyField(amount, { amount = it }, "Amount", isError = amount.isNotBlank() && ore == null)
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
                val effect = when {
                    !count -> "Recorded, but does not change the delta"
                    meaning == Meaning.RECEIVED -> "Adds all of it to what you can spend right now"
                    else -> null
                }
                SwitchRow("Count in the budget", effect, count) { count = it }
            }
            SwitchRow(
                "Do this for similar ones",
                when {
                    ignore -> "New ones like this will be ignored"
                    fixed != null -> "New ones like this will always be ${money(fixed, ore = true)}"
                    inText != null -> "The amount is read from each new one"
                    else -> "New ones like this will be recorded by themselves"
                },
                always,
            ) { always = it }
            if (always) {
                val similar = notes.count(rule::matches)
                OutlinedTextField(
                    phrase, { phrase = it }, Modifier.fillMaxWidth(),
                    label = { Text("Text they have in common") },
                    supportingText = {
                        Text(
                            when {
                                !rule.matches(note) -> "This has to be in the notification above"
                                similar == 1 -> "Fits only this one of the recent notifications"
                                else -> "Fits $similar of the recent notifications"
                            },
                        )
                    },
                    isError = !rule.matches(note),
                    singleLine = true,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({
                    if (ignore) repo.ignore(note) else repo.record(note, ore!!, rule.incoming, rule.name, count)
                    if (always) repo.addNoteRule(rule)
                    onClose()
                }, enabled = valid) { Text("Save") }
                TextButton(onClose) { Text("Cancel") }
            }
        }
    }
}

/** The first line without a number in it, since those change; else what comes before or after the number. */
private fun suggestedPhrase(note: Note): String {
    val lines = note.text.lines().filter(String::isNotBlank)
    return lines.firstOrNull { line -> line.none(Char::isDigit) }?.trim()
        ?: lines.firstOrNull()?.split(Regex("\\d[\\d .,\u00A0]*"))?.maxByOrNull { it.length }?.trim().orEmpty()
}
