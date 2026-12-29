package app.deltabudget.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.deltabudget.Ledger
import app.deltabudget.Note
import app.deltabudget.NoteRule
import app.deltabudget.Parser
import app.deltabudget.Preset
import app.deltabudget.R
import app.deltabudget.Rule
import app.deltabudget.Settings
import app.deltabudget.Spot
import app.deltabudget.Status
import app.deltabudget.Suggestion
import app.deltabudget.Tx
import app.deltabudget.Words
import app.deltabudget.draft
import app.deltabudget.hasWord
import app.deltabudget.isOn
import app.deltabudget.money
import app.deltabudget.parseMoney
import app.deltabudget.repo
import app.deltabudget.suggest
import app.deltabudget.suggestedPhrase
import app.deltabudget.tap
import app.deltabudget.tapKeyword
import app.deltabudget.with

private enum class NotesTab(val label: String) { RECENT("Recent"), RULES("Rules") }

/** Everything the chosen apps have posted lately and what became of it, and all rules: for reading, ignoring and excluding. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(settings: Settings, ledger: Ledger, now: Long, rulesFirst: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val repo = context.repo
    val notes by repo.notes.collectAsStateWithLifecycle()
    val byKey = remember(ledger) { ledger.txs.groupBy { it.key } }
    fun recorded(note: Note) = byKey[note.key]?.find { note.repeats(it.key, it.time, it.text) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(-1) }

    var tab by rememberSaveable { mutableStateOf(if (rulesFirst) NotesTab.RULES else NotesTab.RECENT) }
    var removing by rememberSaveable { mutableStateOf(-1) }
    var excluding by rememberSaveable { mutableStateOf(false) }
    var editingExclusion by rememberSaveable { mutableStateOf(-1) }
    var removingExclusion by rememberSaveable { mutableStateOf(-1) }

    Column(modifier.fillMaxSize()) {
        PrimaryTabRow(tab.ordinal) {
            NotesTab.entries.forEach { Tab(tab == it, { tab = it }, text = { Text(it.label) }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        when (tab) {
            NotesTab.RECENT -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Text(
                        if (notes.isEmpty()) "Nothing yet. New ones from the apps you read appear here." else "Tap one to change how it is read.",
                        Modifier.padding(16.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                items(notes.size, { "${notes[it].id}#$it" }) { NoteRow(notes[it], recorded(notes[it]), settings.noteRules, ledger, notes) { open = notes[it].id } }
            }
            NotesTab.RULES -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Heading(
                        "Your rules",
                        "To read or ignore a kind of notification, tap one under Recent. The first rule for its app that fits is used. " +
                            "Exclusions apply to payments from all apps.",
                    )
                }
                items(settings.noteRules.size) {
                    val rule = settings.noteRules[it]
                    val app = appLabel(context, rule.source) ?: rule.source
                    ListItem(
                        overlineContent = { Text(app) },
                        headlineContent = { Text(rule.title(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(rule.meaning()) },
                        trailingContent = {
                            IconButton({ removing = it }) {
                                Icon(painterResource(R.drawable.ic_close), "Remove the rule ${rule.title()} for $app")
                            }
                        },
                        modifier = Modifier.clickable {
                            if (notes.any(rule::fits)) editing = it
                            else Toast.makeText(context, "No recent notification fits this rule, so there is none to change it on", Toast.LENGTH_LONG).show()
                        },
                    )
                }
                items(settings.rules.size) {
                    val rule = settings.rules[it]
                    ListItem(
                        overlineContent = { Text("All apps") },
                        headlineContent = { Text(rule.title(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text("Excluded: recorded, but not counted") },
                        trailingContent = {
                            IconButton({ removingExclusion = it }) {
                                Icon(painterResource(R.drawable.ic_close), "Remove the exclusion ${rule.title()}")
                            }
                        },
                        modifier = Modifier.clickable { editingExclusion = it },
                    )
                }
                item {
                    ListItem(
                        headlineContent = { Text("Add an exclusion") },
                        supportingContent = { Text("Such as rent, by name or exact amount") },
                        leadingContent = { Icon(painterResource(R.drawable.ic_add), null) },
                        modifier = Modifier.clickable { excluding = true },
                    )
                }
                item { Heading("Presets", "Kinds the app already knows. Your own rules go first.") }
                items(Preset.entries.size) {
                    val preset = Preset.entries[it]
                    val on = settings.isOn(preset)
                    ListItem(
                        headlineContent = { Text(preset.title) },
                        supportingContent = {
                            Text(
                                when {
                                    on -> preset.meaning
                                    preset.source !in settings.sources -> "Off. Turning this on also starts reading the app."
                                    else -> "Off. These are not recorded."
                                },
                            )
                        },
                        trailingContent = { Switch(on, null) },
                        modifier = Modifier.toggleable(on, role = Role.Switch) { new -> repo.update { s -> s.with(preset, new) } },
                    )
                }
            }
        }
    }
    settings.noteRules.getOrNull(removing)?.let { rule ->
        ConfirmRemove(
            "Remove this rule?", "${rule.title()} will no longer be handled by it. Payments already recorded stay.",
            { repo.update { s -> s.copy(noteRules = s.noteRules - rule) } },
        ) { removing = -1 }
    }
    settings.rules.getOrNull(removingExclusion)?.let { rule ->
        ConfirmRemove(
            "Remove this exclusion?", "New payments with ${rule.title()} will count again. Those already excluded stay as they are.",
            { repo.update { s -> s.copy(rules = s.rules - rule) } },
        ) { removingExclusion = -1 }
    }
    if (excluding) RuleDialog(Rule(""), now) { excluding = false }
    settings.rules.getOrNull(editingExclusion)?.let { RuleDialog(it, now, replacing = it) { editingExclusion = -1 } }
    notes.find { it.id == open }?.let { note ->
        NoteSheet(note, recorded(note), settings.noteRules.firstOrNull { it.fits(note) }, notes) { open = null }
    }
    settings.noteRules.getOrNull(editing)?.let { rule ->
        notes.firstOrNull(rule::fits)?.let { NoteSheet(it, null, rule, notes, onlyRule = true) { editing = -1 } }
    }
}

private val Note.id get() = "$key@$time"

@Composable
private fun NoteRow(note: Note, tx: Tx?, rules: List<NoteRule>, ledger: Ledger, notes: List<Note>, onClick: () -> Unit) {
    val suggestion = remember(note, notes, tx == null) { if (tx == null) suggest(note, notes).takeIf { it.amount != null } else null }
    val ignored = tx == null && remember(note, rules) { rules.firstOrNull { it.fits(note) }?.ignore == true }
    ListItem(
        overlineContent = { Text("${note.appName} · ${note.time.date().title()} ${note.time.clock()}") },
        headlineContent = { Text(note.title.ifBlank { note.body }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                if (note.title.isNotBlank() && note.body.isNotBlank()) {
                    Text(note.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    when {
                        ignored -> "Ignored by your rule"
                        tx == null && Parser.isRequest(note) -> "Asks for money · Not recorded"
                        suggestion != null -> "Not recorded · ${suggestion.summary()}"
                        else -> state(tx, ledger)
                    },
                    color = MaterialTheme.colorScheme.run {
                        when {
                            tx?.status == Status.REVIEW -> tertiary
                            tx?.let(ledger::counts) == true -> primary
                            else -> onSurfaceVariant
                        }
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

private fun Rule.title() = listOfNotNull(
    text.ifBlank { null }?.let { "“$it”" }, amount?.let { "exactly ${money(it, ore = true)}" },
).joinToString(", ")

private fun NoteRule.title() = when {
    keywords.isNotEmpty() -> keywords.quoted()
    text.isBlank() -> "Everything with an amount"
    else -> "“$text”"
}

private fun List<String>.quoted() = joinToString(" or ") { "“$it”" }

/** Keywords as written in one field. */
private fun keywordsIn(text: String) = text.split(',').map(String::trim).filter(String::isNotEmpty).distinctBy(String::lowercase)

/** Only what sets it apart: that the values are read from the text and counted goes without saying. */
private fun NoteRule.meaning() = if (ignore) "Ignored" else listOfNotNull(
    when {
        paidWord.isNotBlank() && receivedWord.isNotBlank() -> "Paid if it says “$paidWord”, received if “$receivedWord”"
        paidWord.isNotBlank() -> "Paid if it says “$paidWord”, else received"
        receivedWord.isNotBlank() -> "Received if it says “$receivedWord”, else paid"
        incoming -> "Received"
        else -> "Paid"
    },
    amount?.let { "always ${money(it, ore = true)}" },
    if (nameAt == null) "always named $name" else null,
    if (count) null else "not counted",
).joinToString(" · ")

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

/** What a tap on a word in the notification chooses. */
private enum class Pick(val label: String) { AMOUNT("Amount"), NAME("Name"), WORD("Paid or received"), KEYWORD("Ignored") }

/**
 * Says what a notification means, by pointing at the values in it. Starts from the [rule] that reads it, what
 * was recorded, or else the app's own suggestion. With [onlyRule], [note] is just an example to edit [rule] on.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteSheet(note: Note, tx: Tx?, rule: NoteRule?, notes: List<Note>, onlyRule: Boolean = false, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val words = remember(note) { Words(note) }
    val start = remember(note) { draft(note, tx, rule, notes) }

    var meaning by rememberSaveable {
        mutableStateOf(if (start.ignore) Meaning.IGNORE else start.incoming?.let { if (it) Meaning.RECEIVED else Meaning.PAID })
    }
    var amount by rememberSaveable { mutableStateOf(start.amount?.let(::amountText).orEmpty()) }
    var name by rememberSaveable { mutableStateOf(start.name) }
    var count by rememberSaveable { mutableStateOf(start.count) }
    var always by rememberSaveable { mutableStateOf(onlyRule || start.always) }
    var pick by rememberSaveable { mutableStateOf(Pick.AMOUNT) }
    // Which words were pointed at. They only apply for as long as the field still says the same.
    var amountWord by rememberSaveable { mutableStateOf(start.amountAt) }
    var nameFrom by rememberSaveable { mutableStateOf(start.nameAt?.first) }
    var nameTo by rememberSaveable { mutableStateOf(start.nameAt?.last) }
    var byWord by rememberSaveable { mutableStateOf(start.byWord) }
    var paidWord by rememberSaveable { mutableStateOf(start.paidWord) }
    var receivedWord by rememberSaveable { mutableStateOf(start.receivedWord) }
    /** Null until the user writes one, so that it follows what is pointed at. */
    var ownPhrase by rememberSaveable { mutableStateOf(start.text) }

    /** Separated by commas. Null until the user chooses some, so that the first tap replaces the suggestion. */
    var ownKeywords by rememberSaveable {
        // One text from before there were keywords is not to become several, so a comma in it cuts it short.
        mutableStateOf(rule?.takeIf { it.ignore }?.run { if (keywords.isEmpty()) keywordsIn(text).maxByOrNull { it.length } else keywords.joinToString(", ") })
    }

    var showMore by rememberSaveable { mutableStateOf(false) }

    val ignore = meaning == Meaning.IGNORE
    val incoming = meaning == Meaning.RECEIVED
    val ore = parseMoney(amount)?.takeIf { it > 0 }
    // What a tap depends on is derived state, not plain values: Compose keeps the first [tapped] it was given.
    val pickedAmount by remember { derivedStateOf { amountWord?.takeIf { words[it].amount == parseMoney(amount) } } }
    val pickedName by remember {
        derivedStateOf { nameFrom?.let { from -> nameTo?.let { from..it } }?.takeIf { words.text(it) == name.trim() } }
    }
    val wordsUsed = always && byWord && !ignore
    val tellingWords = if (wordsUsed) listOf(paidWord, receivedWord).filter(String::isNotBlank) else emptyList()
    val tellingAt = words.indices.filter { i -> tellingWords.any { hasWord(it, words[i].text) } }.toSet()

    val amountAt = remember(note, pickedAmount) { pickedAmount?.let { Spot.ofAmount(words, it) } }
    val nameAt = remember(note, pickedName, pickedAmount) { pickedName?.let { Spot.ofName(words, it, pickedAmount) } }
    val phrase = ownPhrase
        ?: words.suggestedPhrase(tellingAt + setOfNotNull(pickedAmount) + (pickedName?.toSet().orEmpty().takeIf { nameAt != null }.orEmpty()))
    val keywordText = ownKeywords ?: remember(note, pickedName) {
        // Not the name if there is anything else, or purchases there would be ignored too.
        keywordsIn(words.suggestedPhrase(pickedName?.toSet().orEmpty()).ifEmpty { suggestedPhrase(note) }).maxByOrNull { it.length }.orEmpty()
    }
    val keywords = keywordsIn(keywordText)
    val keywordsAt = if (always || ownKeywords != null) keywords.flatMap { words.find(it) ?: IntRange.EMPTY }.toSet() else emptySet()
    val newRule = if (ignore) NoteRule(note.pkg, "", false, "", ignore = true, keywords = keywords) else NoteRule(
        note.pkg, phrase.trim(), incoming, name.trim(), ore.takeIf { amountAt == null }, count,
        amountAt = amountAt, nameAt = nameAt,
        paidWord = if (wordsUsed) paidWord.trim() else "", receivedWord = if (wordsUsed) receivedWord.trim() else "",
    )
    // Another text means another kind of notification, so the rule that read this one stays for the rest.
    // One that ignores by keyword would go before the new one, so it cannot stay.
    val replaced = rule?.takeIf {
        onlyRule || if (ignore) it.ignore else it.keywords.isNotEmpty() || it.text.equals(newRule.text, ignoreCase = true)
    }
    val wordsFit = !wordsUsed || tellingWords.isNotEmpty() && newRule.direction(note.text) == incoming
    val valid = meaning != null && (ignore || ore != null && name.isNotBlank()) && (!always || newRule.matches(note) && wordsFit)

    val choosing by remember {
        derivedStateOf {
            val canPickWord = always && byWord && (meaning == Meaning.PAID || meaning == Meaning.RECEIVED)
            if (meaning == Meaning.IGNORE) Pick.KEYWORD else if (pick == Pick.WORD && !canPickWord) Pick.AMOUNT else pick
        }
    }
    fun tapped(i: Int) {
        when (choosing) {
            Pick.AMOUNT -> if (i == pickedAmount) amountWord = null else words[i].amount?.let {
                amountWord = i
                amount = amountText(it)
            }
            Pick.NAME -> {
                val new = words.tap(pickedName, i)
                nameFrom = new?.first
                nameTo = new?.last
                new?.let(words::text)?.let { name = it }
            }
            Pick.WORD -> {
                val word = words[i].text
                if (meaning == Meaning.RECEIVED) receivedWord = if (receivedWord == word) "" else word
                else paidWord = if (paidWord == word) "" else word
            }
            Pick.KEYWORD -> {
                ownKeywords = words.tapKeyword(keywordsIn(ownKeywords.orEmpty()), i).joinToString(", ")
                always = true
            }
        }
    }

    val wordProblem = when {
        !wordsUsed -> null
        meaning == null -> "Choose above whether you paid or received this one"
        tellingWords.isEmpty() -> "Tap a word above, or write one"
        !wordsFit -> "With these words, this notification does not come out as ${if (incoming) "received" else "paid"}"
        else -> null
    }
    val textProblem = when {
        !always || newRule.matches(note) -> null
        ignore && keywords.isEmpty() -> "Tap a word above, or write one"
        ignore -> "At least one has to be in the notification above"
        phrase.isBlank() -> "Write some text, so that other messages are left alone"
        else -> "This has to be in the notification above"
    }

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding()) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column {
                    Text(if (onlyRule) "Change the rule" else "What does this mean?", style = MaterialTheme.typography.titleLarge)
                    Hint(
                        if (onlyRule) "Shown on the latest one it fits. Payments already recorded stay as they are."
                        else "${note.appName}, ${note.time.date().title()} at ${note.time.clock()}",
                    )
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Meaning.entries.forEachIndexed { i, m ->
                        SegmentedButton(
                            meaning == m, { meaning = m }, SegmentedButtonDefaults.itemShape(i, Meaning.entries.size), icon = {},
                        ) { Text(m.label) }
                    }
                }
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!ignore) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Pick.entries.filter { it != Pick.KEYWORD && (it != Pick.WORD || wordsUsed && meaning != null) }.forEach {
                                    val (background, foreground) = it.colors()
                                    FilterChip(
                                        choosing == it, { pick = it }, { Text(it.label) },
                                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = background, selectedLabelColor = foreground),
                                    )
                                }
                            }
                        }
                        Hint(
                            when (choosing) {
                                Pick.AMOUNT -> "Tap the number that is the amount"
                                Pick.NAME -> "Tap the words that are the name"
                                Pick.WORD -> if (incoming) "Tap a word that shows you received money" else "Tap a word that shows you paid"
                                Pick.KEYWORD -> "Tap words to ignore every notification with one of them"
                            },
                        )
                        if (ignore) NoteWords(words, emptySet(), emptySet(), emptySet(), keywordsAt, choosing, ::tapped)
                        else NoteWords(words, setOfNotNull(pickedAmount), pickedName?.toSet().orEmpty(), tellingAt, emptySet(), choosing, ::tapped)
                    }
                }
                if (!ignore) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MoneyField(amount, { amount = it }, "Amount", isError = amount.isNotBlank() && ore == null)
                        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
                    }
                    val effect = when {
                        !count -> "Recorded, but does not change the delta"
                        incoming -> "Adds all of it to what you can spend right now"
                        else -> null
                    }
                    SwitchRow("Count in the budget", effect, count) { count = it }
                }
                if (!onlyRule) SwitchRow(
                    if (rule != null) "Change the rule for similar ones too" else "Do this for similar ones",
                    when {
                        ignore -> "New ones like this will be ignored"
                        amountAt != null && nameAt != null -> "Reads the amount and name from each new one"
                        amountAt != null -> "Reads the amount from each new one. The name stays the same."
                        nameAt != null -> "Reads the name from each new one. The amount stays the same."
                        else -> "New ones get this same amount and name"
                    },
                    always,
                ) { always = it }
                if (always) {
                    val fits = remember(newRule, notes) { notes.filter(newRule::fits) }
                    val others = fits.filter { it != note }.take(PREVIEWS)
                    val open = showMore || wordProblem != null || textProblem != null
                    Column(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                            .clickable(onClickLabel = if (open) "Hide" else "Change", role = Role.Button) { showMore = !open }
                            .padding(vertical = 8.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                            Text("Which ones are similar", style = MaterialTheme.typography.bodyLarge)
                            Text(if (open) "Hide" else "Change", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        }
                        Hint(
                            (if (ignore) "From ${note.appName}, with ${keywords.quoted().ifEmpty { "no keyword yet" }}" else if (phrase.isBlank()) "Everything from ${note.appName} with an amount" else "From ${note.appName}, with “${phrase.trim()}”") +
                                if (others.isEmpty()) ". No other recent ones." else ". ${fits.size - 1} other recent ${if (fits.size == 2) "one" else "ones"}:",
                        )
                        others.forEach {
                            Text(
                                if (ignore) it.text.replace('\n', ' ') else preview(newRule, it),
                                Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (open) {
                        if (ignore) OutlinedTextField(
                            keywordText, { ownKeywords = it }, Modifier.fillMaxWidth(),
                            label = { Text("Keywords") },
                            supportingText = { Text(textProblem ?: "Separate with commas. One is enough, anywhere in the text, also inside a longer word.") },
                            isError = textProblem != null,
                        ) else OutlinedTextField(
                            phrase, { ownPhrase = it }, Modifier.fillMaxWidth(),
                            label = { Text("Text they have in common") },
                            supportingText = { Text(textProblem ?: "Leave empty for everything with an amount") },
                            isError = textProblem != null,
                            singleLine = true,
                        )
                        if (!ignore) SwitchRow("A word tells if I paid or received", "For messages that come in both kinds", byWord) {
                            byWord = it
                            showMore = true
                            pick = if (it) Pick.WORD else Pick.AMOUNT
                        }
                        if (wordsUsed) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                paidWord, { paidWord = it }, Modifier.fillMaxWidth(), label = { Text("Word when I paid") },
                                isError = wordProblem != null, singleLine = true,
                            )
                            OutlinedTextField(
                                receivedWord, { receivedWord = it }, Modifier.fillMaxWidth(), label = { Text("Word when I received") },
                                supportingText = {
                                    Text(
                                        wordProblem ?: when {
                                            tellingWords.size < 2 -> "Ones without the word count as the opposite"
                                            phrase.isBlank() -> "Ones with neither or both are read as if there was no rule"
                                            else -> "Ones with neither or both will need a look"
                                        },
                                    )
                                },
                                isError = wordProblem != null, singleLine = true,
                            )
                        }
                    }
                }
            }
            // Outside what scrolls, so that a good suggestion takes one tap to accept.
            HorizontalDivider(Modifier.padding(top = 8.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClose) { Text("Cancel") }
                Button({
                    if (!onlyRule) {
                        if (ignore) repo.ignore(note) else repo.record(note, ore!!, incoming, name.trim(), count)
                    }
                    if (always) repo.addNoteRule(newRule, replaced)
                    onClose()
                }, enabled = valid) { Text("Save") }
            }
        }
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The colour each kind of value is marked with, and the one to write on it with. */
@Composable
private fun Pick.colors() = MaterialTheme.colorScheme.run {
    when (this@colors) {
        Pick.AMOUNT -> primary to onPrimary
        Pick.NAME -> tertiary to onTertiary
        Pick.WORD -> secondary to onSecondary
        Pick.KEYWORD -> error to onError
    }
}

private const val PREVIEWS = 4

private fun amountText(ore: Long) = money(ore, ore = true).removeSuffix("\u00A0kr")

private fun Suggestion.summary() = "looks like ${money(amount!!, ore = true)}" + when (incoming) {
    true -> " received, "
    false -> " paid, "
    null -> ", "
} + name

private fun preview(rule: NoteRule, note: Note): String = rule.read(note)!!.let {
    val direction = when (it.incoming) {
        true -> "received"
        false -> "paid"
        null -> "needs a look"
    }
    "${money(it.amount, ore = true)} · $direction · ${it.payee}"
}

/** The notification with each word to tap, and the values marked. */
@Composable
private fun NoteWords(words: Words, amount: Set<Int>, name: Set<Int>, telling: Set<Int>, keywords: Set<Int>, pick: Pick, onTap: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val lines = remember(words) {
        words.indices.fold(mutableListOf(mutableListOf<Int>())) { lines, i ->
            val newLine = words[i].text == "\n" || i > 0 && words[i].inTitle != words[i - 1].inTitle
            if (newLine) lines += mutableListOf<Int>()
            if (words[i].text != "\n") lines.last() += i
            lines
        }.filter { it.isNotEmpty() }
    }
    lines.forEach { line ->
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            line.forEach { i ->
                val (role, background, foreground) = when {
                    i in amount -> Pick.AMOUNT.colors().let { (b, f) -> Triple("amount", b, f) }
                    i in name -> Pick.NAME.colors().let { (b, f) -> Triple("name", b, f) }
                    i in telling -> Pick.WORD.colors().let { (b, f) -> Triple("paid or received", b, f) }
                    i in keywords -> Pick.KEYWORD.colors().let { (b, f) -> Triple("keyword", b, f) }
                    else -> Triple(null, colors.surfaceContainerHighest, colors.onSurface)
                }
                val enabled = when (pick) {
                    Pick.AMOUNT -> words[i].amount != null
                    // Numbers differ from one to the next.
                    Pick.KEYWORD -> words[i].text.first().isLetter()
                    else -> true
                }
                Text(
                    words[i].text,
                    Modifier.clip(MaterialTheme.shapes.small)
                        .clickable(enabled, role = Role.Button) { onTap(i) }
                        .semantics { if (role != null) contentDescription = "${words[i].text}, $role" }
                        .background(background)
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                    color = if (enabled || role != null) foreground else colors.onSurfaceVariant,
                    style = if (words[i].inTitle) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

/** For ones to ignore: the first line without a number in it, since those change; else the text around the number. */
private fun suggestedPhrase(note: Note): String {
    val lines = note.text.lines().filter(String::isNotBlank)
    return lines.firstOrNull { line -> line.none(Char::isDigit) }?.trim()
        ?: lines.firstOrNull()?.split(Regex("\\d[\\d .,\u00A0]*"))?.maxByOrNull { it.length }?.trim().orEmpty()
}
