package app.deltabudget.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import app.deltabudget.R
import app.deltabudget.money
import app.deltabudget.parseMoney
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

// The parts every screen is put together from. When to use which is in docs/ui-rules.md.

/** The place of a card in a list. */
val inList = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)

// Text

/** What explains the thing it is next to. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

/** Above a part of a list. */
@Composable
fun Heading(title: String, text: String = "") = Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp)) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMediumEmphasized)
    if (text.isNotEmpty()) Hint(text)
}

/** All there is on a page or in a part of it, when there is nothing to show yet. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Empty(icon: Int, title: String, text: String) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
) {
    val size = filling(1f)
    Box(
        Modifier.padding(bottom = 8.dp).size(96.dp).graphicsLayer { scaleX = size.value; scaleY = scaleX }.clip(MaterialShapes.Cookie9Sided.toShape())
            .background(MaterialTheme.colorScheme.secondaryContainer),
        Alignment.Center,
    ) { Icon(painterResource(icon), null, Modifier.size(40.dp), MaterialTheme.colorScheme.onSecondaryContainer) }
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLargeEmphasized, textAlign = TextAlign.Center)
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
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

/** The state of things, with one large number. At most one on a page, at its top. With [sign] it is ahead or behind, and has the colour of it. */
@Composable
fun HeroCard(title: String, amount: Long, sign: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Card(
    inList.fillMaxWidth(), MaterialTheme.shapes.extraLargeIncreased, CardDefaults.cardColors(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onSurface),
) {
    // What explains is as easy to read on this colour as on a page.
    MaterialTheme(MaterialTheme.colorScheme.run { copy(onSurfaceVariant = onPrimaryContainer) }) { Column(Modifier.padding(24.dp), Arrangement.spacedBy(16.dp)) {
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Shrinks rather than breaks when the text is set large, as an amount is never cut.
            val style = MaterialTheme.typography.displayLargeEmphasized
            val color by animateColorAsState(if (sign) deltaColor(amount) else MaterialTheme.colorScheme.onSurface, MaterialTheme.motionScheme.slowEffectsSpec(), label = "amount")
            Counting(amount) { Text(money(it, sign = sign), color = color, style = style, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(24.sp, style.fontSize)) }
        }
        content()
    } }
}

/** Tells something, and can lead to more about it. */
@Composable
fun InfoCard(onClick: (() -> Unit)? = null, modifier: Modifier = inList, padding: Dp = 16.dp, spacing: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) =
    PlainCard(onClick?.let { tapping(it) }, modifier, padding, spacing, content)

/** Is not felt by itself. */
@Composable
private fun PlainCard(onClick: (() -> Unit)?, modifier: Modifier, padding: Dp, spacing: Dp, content: @Composable ColumnScope.() -> Unit) {
    val colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceBright, MaterialTheme.colorScheme.onSurface)
    val shape = MaterialTheme.shapes.largeIncreased
    val inside: @Composable ColumnScope.() -> Unit = { Column(Modifier.padding(padding), Arrangement.spacedBy(spacing), content = content) }
    if (onClick != null) Card(onClick, modifier.fillMaxWidth(), shape = shape, colors = colors, content = inside)
    else Card(modifier.fillMaxWidth(), shape, colors, content = inside)
}

/** Asks the user for something. The answers go in [content]. */
@Composable
fun QuestionCard(title: String, text: String, content: @Composable ColumnScope.() -> Unit) = Card(
    inList.fillMaxWidth(), MaterialTheme.shapes.extraLarge, CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSurface),
) {
    Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLargeEmphasized)
        Hint(text)
        content()
    }
}

/** One of several to choose between, or something to change. Can be tapped anywhere. */
@Composable
fun ChoiceCard(title: String, text: String? = null, emoji: String? = null, trailing: String? = null, control: (@Composable () -> Unit)? = null, onClick: () -> Unit) =
    PlainCard(touch().let { { if (control != null) it.chose() else it.tapped(); onClick() } }, Modifier, 0.dp, 0.dp) {
        Row(Modifier.heightIn(min = 72.dp).padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            control?.invoke()
            if (emoji != null) EmojiCircle(emoji)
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
    Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer).then(modifier), Alignment.Center,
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

/** Turning something on or off is felt. */
@Composable
private fun felt(onChange: (Boolean) -> Unit): (Boolean) -> Unit = touch().let { { on -> it.toggled(on); onChange(on) } }

@Composable
fun SwitchRow(title: String, text: String?, checked: Boolean, onChange: (Boolean) -> Unit) =
    InnerRow(title, text, Modifier.toggleable(checked, role = Role.Switch, onValueChange = felt(onChange)), end = { Switch(checked, null) })

@Composable
fun CheckRow(title: String, text: String?, checked: Boolean, onChange: (Boolean) -> Unit) =
    InnerRow(title, text, Modifier.toggleable(checked, role = Role.Checkbox, onValueChange = felt(onChange)), 1) { Checkbox(checked, null) }

/** To be put in a column that is a selectableGroup. */
@Composable
fun RadioRow(title: String, text: String?, selected: Boolean, onSelect: () -> Unit) =
    InnerRow(title, text, Modifier.selectable(selected, role = Role.RadioButton, onClick = touch().let { { if (selected) it.tapped() else it.chose(); onSelect() } })) { RadioButton(selected, null) }

/** Chooses [title] and closes the pop-up. */
@Composable
fun ChooseRow(title: String, text: String? = null, emoji: String? = null, onClick: () -> Unit) =
    InnerRow(title, text, Modifier.clickable(onClick = tapping(onClick)), 1, start = emoji?.let { { Emoji(it) } })

// Groups, which pages and sheets are made of

/** What belongs together: rows with a small gap, and round corners around them all. */
@Composable
fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (title != null) Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMediumEmphasized)
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.largeIncreased), Arrangement.spacedBy(2.dp), content = content)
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
    if (title.isNotEmpty()) part("heading $title") { Heading(title, text) }
    parts.forEachIndexed { p, part ->
        items(part.count, part.key) {
            val isFirst = p == 0 && it == 0
            val isLast = p == parts.lastIndex && it == part.count - 1
            val touched = remember { MutableInteractionSource() }
            Box(
                moving().padding(start = 16.dp, end = 16.dp, top = if (isFirst) 8.dp else 0.dp, bottom = if (isLast) 8.dp else 2.dp)
                    .fillMaxWidth().grouped(touched, isFirst, isLast),
            ) { CompositionLocalProvider(LocalTouched provides touched) { part.content(it) } }
        }
    }
}

/** What is pressed in the row of a [group], which changes shape with it. In a [Group], the row does it by itself. */
private val LocalTouched = compositionLocalOf<MutableInteractionSource?> { null }

/** The colour and corners of a row: rounder at the ends of the group, and all around while it is pressed. */
@Composable
private fun Modifier.grouped(touched: InteractionSource, isFirst: Boolean = false, isLast: Boolean = false): Modifier {
    val (inner, outer) = MaterialTheme.shapes.run { extraSmall.topStart to largeIncreased.topStart }
    val first = pressing(touched, isFirst)
    val last = pressing(touched, isLast)
    val shape = MaterialTheme.shapes.largeIncreased
    return shaped {
        val top = between(inner, outer, first.value)
        val bottom = between(inner, outer, last.value)
        shape.copy(top, top, bottom, bottom)
    }.background(MaterialTheme.colorScheme.surfaceBright)
}

/** For all of a row in a [group] that can be tapped. */
@Composable
fun Modifier.tappable(label: String? = null, onClick: () -> Unit): Modifier {
    val own = remember { MutableInteractionSource() }
    return clickable(LocalTouched.current ?: own, LocalIndication.current, role = Role.Button, onClickLabel = label, onClick = tapping(onClick))
}

/** [grouped], and tapped as [tapped] says, wherever the row is. */
@Composable
private fun Modifier.groupRow(tapped: @Composable Modifier.(MutableInteractionSource) -> Modifier): Modifier {
    val around = LocalTouched.current
    val touched = around ?: remember { MutableInteractionSource() }
    return (if (around == null) grouped(touched) else this).tapped(touched)
}

/** For a ListItem in a [group], which has the colour already. */
@Composable
fun inGroup() = ListItemDefaults.colors(containerColor = Color.Transparent)

private val groupSpace = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)

/** Icons and emoji are in the same circle, so that the texts of a group are in line. */
@Composable
private fun Lead(icon: Int?, emoji: String?) {
    if (emoji != null) EmojiCircle(emoji) else if (icon != null) Box(
        Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center,
    ) { Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onSecondaryContainer) }
}

/** Something to do, or to know if there is no [onClick]. [end] is for a value, or for the one other thing that can be done with it. */
@Composable
fun GroupRow(
    title: String, text: String? = null, icon: Int? = null, emoji: String? = null, end: (@Composable () -> Unit)? = null, textColor: Color? = null,
    onClick: (() -> Unit)? = null,
) = InnerRow(
    title, text, Modifier.groupRow { if (onClick != null) clickable(it, LocalIndication.current, role = Role.Button, onClick = tapping(onClick)) else this }.then(groupSpace),
    2, end, textColor, if (icon == null && emoji == null) null else ({ Lead(icon, emoji) }),
)

/** Something that is on or off. All in a group have an icon, or none. */
@Composable
fun GroupSwitch(title: String, text: String?, icon: Int?, checked: Boolean, onChange: (Boolean) -> Unit) = InnerRow(
    title, text, Modifier.groupRow { toggleable(checked, it, LocalIndication.current, role = Role.Switch, onValueChange = felt(onChange)) }.then(groupSpace),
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
    Modifier.fillMaxWidth().groupRow { if (onClick != null) clickable(it, LocalIndication.current, role = Role.Button, onClick = tapping(onClick)) else this }.padding(16.dp), Arrangement.spacedBy(8.dp), content = content,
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
    shape = MaterialTheme.shapes.large,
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
    shape = MaterialTheme.shapes.large,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
)

@Composable
fun SearchField(query: String, onQuery: (String) -> Unit, label: String, modifier: Modifier = Modifier) = TextField(
    query, onQuery, modifier.fillMaxWidth(),
    placeholder = { Text(label) },
    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
    singleLine = true,
    shape = CircleShape,
    colors = MaterialTheme.colorScheme.run {
        TextFieldDefaults.colors(
            focusedContainerColor = surfaceBright, unfocusedContainerColor = surfaceBright,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        )
    },
    trailingIcon = {
        if (query.isNotEmpty()) IconButton({ onQuery("") }) { Icon(painterResource(R.drawable.ic_close), "Clear the search") }
    },
)

/** Two to six short choices that are all to be seen. */
@Composable
fun Segments(labels: List<String>, chosen: Int, modifier: Modifier = Modifier, onChoose: (Int) -> Unit) =
    Row(modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        val touch = touch()
        labels.forEachIndexed { i, label ->
            ToggleButton(
                chosen == i, { if (chosen != i) touch.chose() else touch.tapped(); onChoose(i) }, Modifier.weight(1f).heightIn(min = 48.dp).semantics { role = Role.RadioButton },
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                colors = ToggleButtonDefaults.colors(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                // Shrinks rather than breaks when the text is set large, since that would make one taller than the others.
                val size = MaterialTheme.typography.labelLarge.fontSize
                Text(label, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(8.sp, size))
            }
        }
    }

/** One of several choices next to each other, which gets rounder when it is chosen. To be put in a selectableGroup. */
@Composable
fun Option(chosen: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable BoxScope.() -> Unit) {
    val touched = remember { MutableInteractionSource() }
    val touch = touch()
    val part = pressing(touched, chosen)
    val colors = MaterialTheme.colorScheme
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val back = animateColorAsState(if (chosen) colors.primary else colors.secondaryContainer, spec, label = "option")
    val front by animateColorAsState(if (chosen) colors.onPrimary else colors.onSecondaryContainer.copy(alpha = if (enabled) 1f else .4f), spec, label = "option text")
    val (square, round) = MaterialTheme.shapes.run { medium.topStart to extraLarge.topStart }
    CompositionLocalProvider(LocalContentColor provides front) {
        Box(
            modifier.shaped { CircleShape.copy(between(square, round, part.value)) }.drawBehind { drawRect(back.value) }
                .selectable(chosen, touched, LocalIndication.current, enabled, Role.RadioButton) { if (chosen) touch.tapped() else touch.chose(); onClick() },
            Alignment.Center, content = content,
        )
    }
}

/** How much of something is used. The text next to it says the same. */
@Composable
fun UsedBar(fraction: Float, color: Color = MaterialTheme.colorScheme.primary) = filling(fraction.coerceIn(0f, 1f)).let { shown ->
    LinearProgressIndicator({ shown.value.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(12.dp).clearAndSetSemantics {}, color, trackColor(), drawStopIndicator = {})
}

/** What is not filled of a bar. Can be seen on every card and group. */
@Composable
fun trackColor() = MaterialTheme.colorScheme.onSurface.copy(alpha = .12f)

// Buttons, which change shape while they are pressed. Used instead of the ones from Material, by having the same names.

@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.Button(tapping(onClick), ButtonDefaults.shapes(), modifier, enabled, content = content)

@Composable
fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.OutlinedButton(tapping(onClick), ButtonDefaults.shapes(), modifier, enabled, content = content)

/** For a yes in each row of a list, where a filled one would be too much. */
@Composable
fun FilledTonalButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.FilledTonalButton(tapping(onClick), ButtonDefaults.shapes(), modifier, enabled, content = content)

/** Only an icon, at the end of a row or the top of a page. */
@Composable
fun IconButton(onClick: () -> Unit, content: @Composable () -> Unit) = androidx.compose.material3.IconButton(tapping(onClick), content = content)

/** Only an icon, for going on to the next of something. */
@Composable
fun RoundButton(icon: Int, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    FilledTonalIconButton(tapping(onClick), IconButtonDefaults.shapes(), modifier, enabled) { Icon(painterResource(icon), description) }

/** The one thing to do from every page. */
@Composable
fun AddButton(description: String, onClick: () -> Unit) {
    val touched = remember { MutableInteractionSource() }
    val corner = between(CircleShape.topStart, MaterialTheme.shapes.largeIncreased.topStart, pressing(touched).value)
    FloatingActionButton(tapping(onClick), Modifier.size(64.dp), CircleShape.copy(corner), MaterialTheme.colorScheme.primary, interactionSource = touched) { Icon(painterResource(R.drawable.ic_add), description) }
}

@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.TextButton(tapping(onClick), ButtonDefaults.shapes(), modifier, enabled, contentPadding = contentPadding, content = content)

// The top and bottom of a page, pop-ups and sheets

/** How much of the bottom of a page the [TabBar] is in front of. */
val LocalBarHeight = compositionLocalOf { 0.dp }

/** Lets the last of a page be scrolled to above the [TabBar]. */
@Composable
fun pageEnd() = PaddingValues(bottom = LocalBarHeight.current + 24.dp)

/** Floats in front of the page, with [action] next to it on every page, so that the tabs do not move. */
@Composable
fun TabBar(tabs: List<Pair<String, Int>>, chosen: Int, action: @Composable () -> Unit, onChoose: (Int) -> Unit) = Row(
    Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.background)))
        .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
    Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
) {
    Surface(Modifier.weight(1f, fill = false).widthIn(max = 360.dp), CircleShape, MaterialTheme.colorScheme.secondaryContainer, shadowElevation = 6.dp) {
        val at = animateFloatAsState(chosen.toFloat(), MaterialTheme.motionScheme.defaultSpatialSpec(), label = "tab")
        val touch = touch()
        val pill = MaterialTheme.colorScheme.primary
        Row(
            Modifier.height(64.dp).padding(4.dp).selectableGroup().drawBehind {
                val width = size.width / tabs.size
                drawRoundRect(pill, Offset(at.value * width, 0f), Size(width, size.height), CornerRadius(size.height / 2))
            },
        ) {
            tabs.forEachIndexed { i, (label, icon) ->
                val isChosen = i == chosen
                // By how much of the pill is behind it, also when the pill only passes by.
                val (away, under) = MaterialTheme.colorScheme.run { onSecondaryContainer to onPrimary }
                val front = ColorProducer { lerp(away, under, (1 - abs(at.value - i)).coerceIn(0f, 1f)) }
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(CircleShape).selectable(isChosen, role = Role.Tab) { if (isChosen) touch.tapped() else touch.chose(); onChoose(i) }.padding(horizontal = 4.dp),
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    Icon(painterResource(icon), front, null)
                    // Shrinks rather than breaks when the text is set large, as the bar does not grow.
                    val style = MaterialTheme.typography.labelMedium
                    BasicText(label, color = front, style = style.copy(textAlign = TextAlign.Center), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(8.sp, minOf(style.fontSize.value * LocalDensity.current.fontScale, 13f).let { (it / LocalDensity.current.fontScale).sp }))
                }
            }
        }
    }
    action()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) = TopAppBar(
    title = { Fading(title) { Text(it, style = MaterialTheme.typography.titleLargeEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
    navigationIcon = { Appearing(onBack != null) { IconButton({ onBack?.invoke() }) { Icon(painterResource(R.drawable.ic_back), "Back") } } },
    actions = actions,
    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
)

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
    text = { Column(Modifier.growing().verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp), content = content) },
    // Felt as done, and not as a tap too.
    confirmButton = { androidx.compose.material3.TextButton(touch().let { { it.done(); onAction() } }, ButtonDefaults.shapes(), enabled = enabled) { Text(action) } },
    dismissButton = { TextButton(onClose) { Text(cancel) } },
)

/** For what takes effect at once, so that there is nothing to save or cancel. */
@Composable
fun DonePopup(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = { Column(Modifier.growing().verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp), content = content) },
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

/** Everything about one thing. [bottom] is for what has to be saved, and stays in sight. Both are given what closes it, and then does something. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onClose: () -> Unit, bottom: (@Composable (close: (() -> Unit) -> Unit) -> Unit)? = null, content: @Composable ColumnScope.(close: (() -> Unit) -> Unit) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var isClosing by remember { mutableStateOf(false) }
    // Slides away first. Only the first tap counts, as there is time for another one.
    val close: (() -> Unit) -> Unit = { then ->
        if (!isClosing) {
            isClosing = true
            scope.launch { state.hide() }.invokeOnCompletion { then(); onClose() }
        }
    }
    val touch = touch()
    LaunchedEffect(state) {
        // Not while it opens.
        snapshotFlow { state.currentValue }.first { it != SheetValue.Hidden }
        snapshotFlow { state.targetValue }.drop(1).collect { if (!isClosing) touch.pulled() }
    }
    // Stays below the status bar, instead of making room for it within. That room changes as the sheet is dragged, and so would its height,
    // which makes Material put it back where it was.
    ModalBottomSheet(
        onClose, Modifier.statusBarsPadding(), state, containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = { BottomSheetDefaults.standardWindowInsets },
    ) {
        Column(if (bottom != null) Modifier.imePadding() else Modifier) {
            Column(
                Modifier.weight(1f, fill = false).growing().verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, bottom = if (bottom == null) 24.dp else 0.dp),
                Arrangement.spacedBy(16.dp),
            ) { content(close) }
            if (bottom != null) {
                HorizontalDivider(Modifier.padding(top = 8.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp, Alignment.End)) { bottom(close) }
            }
        }
    }
}

/** What a sheet is about: its name, what it costs, and when. */
@Composable
fun SheetTop(title: String, amount: String?, text: String) = Column {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLargeEmphasized)
    if (amount != null) Text(amount, style = MaterialTheme.typography.headlineMediumEmphasized)
    Hint(text)
}
