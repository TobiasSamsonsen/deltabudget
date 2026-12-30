package app.deltabudget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import app.deltabudget.R
import app.deltabudget.parseMoney

// The parts every screen is put together from. When to use which is in docs/ui-rules.md.

/** The place of a card in a list. */
val inList = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)

// Text

/** What explains the thing it is next to. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

/** Above a part of a list. Also what an empty list shows. */
@Composable
fun Heading(title: String, text: String = "") = Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp)) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    if (text.isNotEmpty()) Hint(text)
}

/** Above the payments of a day, with what they come to. */
@Composable
fun DayHeading(day: String, total: String = "") = Row(
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp), Arrangement.spacedBy(16.dp),
) {
    val style = MaterialTheme.typography.titleSmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Text(day, Modifier.weight(1f).semantics { heading() }, color, style = style)
    Text(total, color = color, style = style)
}

@Composable
fun Figure(label: String, value: String) = Column {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.titleMedium, softWrap = false)
}

// Cards

/** The state of things, with one large number. At most one on a page, at its top. */
@Composable
fun HeroCard(title: String, amount: String, color: Color = MaterialTheme.colorScheme.onSurface, content: @Composable ColumnScope.() -> Unit) = Card(
    inList.fillMaxWidth(), MaterialTheme.shapes.extraLarge, CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
) {
    Column(Modifier.padding(24.dp), Arrangement.spacedBy(16.dp)) {
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(amount, color = color, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.displayMedium)
        }
        content()
    }
}

/** Tells something, and can lead to more about it. */
@Composable
fun InfoCard(onClick: (() -> Unit)? = null, modifier: Modifier = inList, padding: Dp = 16.dp, spacing: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) {
    val colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer)
    val inside: @Composable ColumnScope.() -> Unit = { Column(Modifier.padding(padding), Arrangement.spacedBy(spacing), content = content) }
    if (onClick != null) Card(onClick, modifier.fillMaxWidth(), colors = colors, content = inside)
    else Card(modifier.fillMaxWidth(), colors = colors, content = inside)
}

/** Asks the user for something. The answers go in [content]. */
@Composable
fun QuestionCard(title: String, text: String, content: @Composable ColumnScope.() -> Unit) = OutlinedCard(inList.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Hint(text)
        content()
    }
}

/** One of several to choose between, or something to change. Can be tapped anywhere. */
@Composable
fun ChoiceCard(title: String, text: String? = null, emoji: String? = null, trailing: String? = null, control: (@Composable () -> Unit)? = null, onClick: () -> Unit) =
    OutlinedCard(onClick, Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 72.dp).padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            control?.invoke()
            if (emoji != null) Emoji(emoji)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (text != null) Hint(text)
            }
            if (trailing != null) Text(trailing, style = MaterialTheme.typography.titleMedium)
        }
    }

// Rows

/** The text next to it says the same. */
@Composable
fun Emoji(emoji: String, modifier: Modifier = Modifier) = Text(emoji, modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)

/** In front of what is or can be a payment. */
@Composable
fun EmojiCircle(emoji: String, modifier: Modifier = Modifier) = Box(
    Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).then(modifier), Alignment.Center,
) { Emoji(emoji) }

/** The rows of sheets and pop-ups, which have their own margins. */
@Composable
private fun InnerRow(
    title: String, text: String?, modifier: Modifier, maxLines: Int = Int.MAX_VALUE, end: (@Composable () -> Unit)? = null, textColor: Color? = null,
    start: (@Composable () -> Unit)? = null,
) = Row(modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    start?.invoke()
    Column(Modifier.weight(1f)) {
        Text(title, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        if (text != null) Text(text, color = textColor ?: MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
    end?.invoke()
}

@Composable
fun SwitchRow(title: String, text: String?, checked: Boolean, onChange: (Boolean) -> Unit) =
    InnerRow(title, text, Modifier.toggleable(checked, role = Role.Switch, onValueChange = onChange), end = { Switch(checked, null) })

@Composable
fun CheckRow(title: String, text: String?, checked: Boolean, onChange: (Boolean) -> Unit) =
    InnerRow(title, text, Modifier.toggleable(checked, role = Role.Checkbox, onValueChange = onChange), 1) { Checkbox(checked, null) }

/** To be put in a column that is a selectableGroup. */
@Composable
fun RadioRow(title: String, text: String?, selected: Boolean, onSelect: () -> Unit) =
    InnerRow(title, text, Modifier.selectable(selected, role = Role.RadioButton, onClick = onSelect)) { RadioButton(selected, null) }

/** Chooses [title] and closes the pop-up. */
@Composable
fun ChooseRow(title: String, text: String? = null, emoji: String? = null, onClick: () -> Unit) =
    InnerRow(title, text, Modifier.clickable(onClick = onClick), 1, start = emoji?.let { { Emoji(it) } })

// Groups, which pages and sheets are made of

/** What belongs together: rows with a small gap, and round corners around them all. */
@Composable
fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (title != null) Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large), Arrangement.spacedBy(2.dp), content = content)
}

/** What a [group] holds, from the top. */
class GroupRows internal constructor() {
    internal class Part(val count: Int, val key: (Int) -> Any, val content: @Composable (Int) -> Unit)

    internal val parts = mutableListOf<Part>()

    fun row(key: Any, content: @Composable () -> Unit) = rows(1, { key }) { content() }

    fun rows(count: Int, key: (Int) -> Any, content: @Composable (Int) -> Unit) {
        if (count > 0) parts += Part(count, key, content)
    }
}

/** As [Group], in a list that can be long. Shows nothing at all when it has no rows. */
fun LazyListScope.group(title: String = "", text: String = "", build: GroupRows.() -> Unit) {
    val parts = GroupRows().apply(build).parts
    if (parts.isEmpty()) return
    if (title.isNotEmpty()) item("heading $title") { Heading(title, text) }
    parts.forEachIndexed { p, part ->
        items(part.count, part.key) {
            val isFirst = p == 0 && it == 0
            val isLast = p == parts.lastIndex && it == part.count - 1
            val top = if (isFirst) MaterialTheme.shapes.large.topStart else ZeroCornerSize
            val bottom = if (isLast) MaterialTheme.shapes.large.topStart else ZeroCornerSize
            Box(
                Modifier.padding(start = 16.dp, end = 16.dp, top = if (isFirst) 8.dp else 0.dp, bottom = if (isLast) 8.dp else 2.dp)
                    .fillMaxWidth().clip(MaterialTheme.shapes.large.copy(top, top, bottom, bottom)).grouped(),
            ) { part.content(it) }
        }
    }
}

/** A sheet is darker than a page, and so are the groups on it. */
private val LocalInSheet = compositionLocalOf { false }

@Composable
private fun Modifier.grouped() = background(if (LocalInSheet.current) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer)

/** For a ListItem in a [group], which has the colour already. */
@Composable
fun inGroup() = ListItemDefaults.colors(containerColor = Color.Transparent)

private val groupSpace = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)

/** Icons and emoji take the same room, so that the texts of a group are in line. */
@Composable
private fun Lead(icon: Int?, emoji: String?) = Box(Modifier.widthIn(min = with(LocalDensity.current) { 32.sp.toDp() }), Alignment.Center) {
    if (emoji != null) Emoji(emoji) else if (icon != null) Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Something to do, or to know if there is no [onClick]. [end] is for a value, or for the one other thing that can be done with it. */
@Composable
fun GroupRow(
    title: String, text: String? = null, icon: Int? = null, emoji: String? = null, end: (@Composable () -> Unit)? = null, textColor: Color? = null,
    onClick: (() -> Unit)? = null,
) = InnerRow(
    title, text, Modifier.grouped().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).then(groupSpace),
    2, end, textColor,
) { Lead(icon, emoji) }

/** Something that is on or off. All in a group have an icon, or none. */
@Composable
fun GroupSwitch(title: String, text: String?, icon: Int?, checked: Boolean, onChange: (Boolean) -> Unit) = InnerRow(
    title, text, Modifier.grouped().toggleable(checked, role = Role.Switch, onValueChange = onChange).then(groupSpace),
    end = { Switch(checked, null) }, start = icon?.let { { Lead(it, null) } },
)

/** Last in a group of what the user has made. */
@Composable
fun AddRow(title: String, text: String? = null, onClick: () -> Unit) = GroupRow(title, text, R.drawable.ic_add, onClick = onClick)

/** The other thing that can be done with a row. */
@Composable
fun RemoveButton(what: String, onClick: () -> Unit) = IconButton(onClick) { Icon(painterResource(R.drawable.ic_close), "Remove $what") }

/** For what is not a row, such as [Segments]. */
@Composable
fun GroupBox(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().grouped().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(16.dp), Arrangement.spacedBy(8.dp), content = content,
)

// Fields and choices

@Composable
fun TextBox(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, isError: Boolean = false, hint: String? = null,
    placeholder: String? = null, singleLine: Boolean = true, keyboard: KeyboardType = KeyboardType.Text,
) = OutlinedTextField(
    value, onChange, modifier.fillMaxWidth(),
    label = { Text(label) },
    placeholder = placeholder?.let { { Text(it) } },
    supportingText = hint?.let { { Text(it) } },
    isError = isError,
    singleLine = singleLine,
    keyboardOptions = KeyboardOptions(keyboardType = keyboard),
)

/** Marked as wrong when it says something else than an amount above 0. */
@Composable
fun MoneyField(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    isError: Boolean = value.isNotBlank() && (parseMoney(value) ?: 0) <= 0,
) = OutlinedTextField(
    value, onChange, modifier.fillMaxWidth(),
    label = { Text(label) },
    suffix = { Text("kr") },
    isError = isError,
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
)

@Composable
fun SearchField(query: String, onQuery: (String) -> Unit, label: String, modifier: Modifier = Modifier) = OutlinedTextField(
    query, onQuery, modifier.fillMaxWidth(),
    label = { Text(label) },
    singleLine = true,
    trailingIcon = {
        if (query.isNotEmpty()) IconButton({ onQuery("") }) { Icon(painterResource(R.drawable.ic_close), "Clear the search") }
    },
)

/** Two to six short choices that are all to be seen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Segments(labels: List<String>, chosen: Int, modifier: Modifier = Modifier, onChoose: (Int) -> Unit) =
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, label ->
            SegmentedButton(
                chosen == i, { onChoose(i) }, SegmentedButtonDefaults.itemShape(i, labels.size),
                // With more than two there is no room for the tick.
                icon = { if (labels.size == 2) SegmentedButtonDefaults.Icon(chosen == i) },
            ) {
                // Shrinks rather than breaks when the text is set large, since that would make one taller than the others.
                val size = MaterialTheme.typography.labelLarge.fontSize
                Text(label, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(8.sp, size))
            }
        }
    }

/** How much of something is used. The text next to it says the same. */
@Composable
fun UsedBar(fraction: Float, color: Color = MaterialTheme.colorScheme.primary) =
    LinearProgressIndicator({ fraction.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().clearAndSetSemantics {}, color, drawStopIndicator = {})

// Pop-ups and sheets

/** The buttons of a card or sheet. They go on to the next line when there is no room. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Buttons(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }

/** Asks for something, or for a yes. [action] says what happens, in the words of the title. */
@Composable
fun Popup(
    title: String, action: String, onAction: () -> Unit, onClose: () -> Unit, enabled: Boolean = true, cancel: String = "Cancel",
    content: @Composable ColumnScope.() -> Unit,
) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = { Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp), content = content) },
    confirmButton = { TextButton(onAction, enabled = enabled) { Text(action) } },
    dismissButton = { TextButton(onClose) { Text(cancel) } },
)

/** For what takes effect at once, so that there is nothing to save or cancel. */
@Composable
fun DonePopup(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = { Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp), content = content) },
    confirmButton = { TextButton(onClose) { Text("Done") } },
)

/**
 * A list to choose from, with a search if there is a [query]. [close] is "Done" when several can be chosen. [empty] is
 * shown instead of the list. It [keepsHeight] if it is always long, so that it does not jump while searching.
 */
@Composable
fun ListPopup(
    title: String, onClose: () -> Unit, close: String = "Cancel", text: String? = null, query: String? = null, onQuery: (String) -> Unit = {},
    label: String = "Name or amount", empty: String? = null, keepsHeight: Boolean = false, other: (@Composable () -> Unit)? = null, list: LazyListScope.() -> Unit,
) = AlertDialog(
    onDismissRequest = onClose,
    // Above the keyboard, so that the buttons can be reached while searching.
    modifier = if (query != null) Modifier.imePadding() else Modifier,
    properties = DialogProperties(decorFitsSystemWindows = query == null),
    title = { Text(title) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (text != null) Text(text)
            if (query != null) SearchField(query, onQuery, label)
            LazyColumn(Modifier.weight(1f, fill = keepsHeight).fillMaxWidth()) {
                if (empty != null) item { Text(empty, Modifier.padding(vertical = 16.dp)) } else list()
            }
        }
    },
    confirmButton = { TextButton(onClose) { Text(close) } },
    dismissButton = other,
)

/** Asks before something the user made is removed, when it cannot be undone. */
@Composable
fun ConfirmRemove(title: String, text: String, onRemove: () -> Unit, onClose: () -> Unit) =
    Popup(title, "Remove", { onRemove(); onClose() }, onClose) { Text(text) }

/** Everything about one thing. [bottom] is for what has to be saved, and stays in sight. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onClose: () -> Unit, bottom: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { CompositionLocalProvider(LocalInSheet provides true) {
        Column(if (bottom != null) Modifier.imePadding() else Modifier) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, bottom = if (bottom == null) 24.dp else 0.dp),
                Arrangement.spacedBy(16.dp), content = content,
            )
            if (bottom != null) {
                HorizontalDivider(Modifier.padding(top = 8.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp, Alignment.End)) { bottom() }
            }
        }
    } }

/** What a sheet is about: its name, what it costs, and when. */
@Composable
fun SheetTop(title: String, amount: String?, text: String) = Column {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    if (amount != null) Text(amount, style = MaterialTheme.typography.headlineMedium)
    Hint(text)
}
