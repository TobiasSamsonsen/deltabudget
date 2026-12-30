package app.deltabudget.ui

import android.os.SystemClock
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.util.lerp
import app.deltabudget.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// How things move and feel. All of it goes by the springs of Material (MaterialTheme.motionScheme): the spatial ones for
// what moves or changes size, and the effects ones, which never go too far, for colours, fading and amounts.
// Android turns it off by itself for those who have turned off animations or touch feedback.

// What is felt

/** What the hand feels. An ordinary tap is the lightest, so that the others still mean something. */
class Touch internal constructor(private val haptics: HapticFeedback) {
    /** Something was tapped. */
    fun tapped() = haptics.performHapticFeedback(HapticFeedbackType.ContextClick)

    /** Something was pulled so far that it closes, or back so that it does not. */
    fun pulled() = haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)

    /** Something was turned on or off. */
    fun toggled(on: Boolean) = haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)

    /** Another one of a few was chosen. */
    fun chose() = haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)

    /** The finger went past one of many. */
    fun passed() = haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)

    /** Something was saved or changed. Only once, also when both a pop-up and what it changed tell of it. */
    fun done() {
        val now = SystemClock.uptimeMillis()
        if (now - lastDone > 500) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        lastDone = now
    }

    private companion object { var lastDone = 0L }
}

@Composable
fun touch(): Touch = LocalHapticFeedback.current.let { remember(it) { Touch(it) } }

/** [onClick] for all that can be tapped, and is not felt in another way. */
@Composable
fun tapping(onClick: () -> Unit): () -> Unit = touch().let { { it.tapped(); onClick() } }

// Pages

/**
 * Shows [target], and slides to it from the side it is on: [order] is higher for what is further right or deeper. Two with
 * the same [key] are the same page. With [onBack] the page follows the finger when swiping back.
 */
@Composable
fun <T> Pages(target: T, key: (T) -> Any, order: (T) -> Int, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, content: @Composable (T) -> Unit) {
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val appear = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val disappear = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val transition = updateTransition(target, "page")
    val scope = rememberCoroutineScope()
    val swiped = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf<Any?>(null) }
    val current by rememberUpdatedState(key(target))
    val back by rememberUpdatedState(onBack)
    PredictiveBackHandler(onBack != null) { swipe ->
        val from = current
        leaving = from
        try {
            swipe.collect { swiped.snapTo(it.progress) }
            back?.invoke()
            // It can ask something first, or go back within the page. If not, the page leaves from where it is.
            scope.launch {
                withFrameNanos { }
                if (current == from) swiped.animateTo(0f, appear)
            }
        } catch (e: CancellationException) {
            scope.launch { swiped.animateTo(0f, appear) }
            throw e
        }
    }
    LaunchedEffect(transition.isRunning) {
        if (!transition.isRunning) {
            leaving = null
            swiped.snapTo(0f)
        }
    }
    transition.AnimatedContent(
        modifier,
        transitionSpec = {
            val side = if (order(targetState) >= order(initialState)) 1 else -1
            ContentTransform(
                slideInHorizontally(spatial) { side * it / 6 } + fadeIn(appear), slideOutHorizontally(spatial) { -side * it / 6 } + fadeOut(disappear), sizeTransform = null,
            )
        },
        contentKey = key,
    ) { page ->
        val own = key(page)
        // One that comes in where something was just tapped does not take the second of two quick taps.
        var isNew by remember { mutableStateOf(own != key(transition.currentState)) }
        LaunchedEffect(Unit) {
            delay(DOUBLE_TAP_MS)
            isNew = false
        }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                if (leaving == own) {
                    scaleX = 1 - .1f * swiped.value
                    scaleY = scaleX
                }
            },
        ) {
            content(page)
            // Neither does one that is on its way out.
            if (isNew || own != key(transition.targetState)) Box(
                Modifier.matchParentSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
            )
        }
    }
}

private const val DOUBLE_TAP_MS = 250L

/** Fades from one text or picture to another in the same place. */
@Composable
fun <T> Fading(target: T, align: Alignment = Alignment.CenterStart, content: @Composable (T) -> Unit) {
    val appear = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val disappear = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedContent(target, transitionSpec = { fadeIn(appear) togetherWith fadeOut(disappear) using SizeTransform(clip = false) }, contentAlignment = align, label = "fading") { content(it) }
}

/** Makes room for itself when it comes, and gives it back when it goes. */
@Composable
fun Appearing(isShown: Boolean, content: @Composable () -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        isShown, enter = fadeIn(motion.defaultEffectsSpec()) + expandHorizontally(motion.defaultSpatialSpec()),
        exit = fadeOut(motion.fastEffectsSpec()) + shrinkHorizontally(motion.defaultSpatialSpec()),
    ) { content() }
}

// Between pages

/** What has been worked out, so that a page is there at once when coming back to it. */
class Kept {
    private class One(val from: Array<out Any?>, val value: Any?)

    private val all = HashMap<String, One>()

    /** Compares [from] as it is, since looking through all payments would take longer than what is saved. */
    @Suppress("UNCHECKED_CAST")
    fun <T> get(name: String, from: Array<out Any?>, work: () -> T): T {
        all[name]?.let { one -> if (one.from.size == from.size && from.indices.all { i -> isSame(one.from[i], from[i]) }) return one.value as T }
        return work().also { all[name] = One(from, it) }
    }

    private fun isSame(a: Any?, b: Any?) = a === b || a !is Settings && a == b
}

val LocalKept = staticCompositionLocalOf { Kept() }

/** As remember, but also for the next time the page is opened. Only the last one with each [name] is kept. */
@Composable
fun <T> kept(name: String, vararg from: Any?, work: () -> T): T = LocalKept.current.let { all -> remember(all, name, *from) { all.get(name, from, work) } }

// Lists

/** Changes each time the tab that is shown is tapped again. */
val LocalToTop = compositionLocalOf { 0 }

/** For the list of a tab, which goes to its top when the tab is tapped again. */
@Composable
fun tabList(): LazyListState = rememberLazyListState().also { state -> OnToTop { state.animateScrollToItem(0) } }

@Composable
fun OnToTop(scroll: suspend () -> Unit) {
    val now = LocalToTop.current
    var seen by remember { mutableIntStateOf(now) }
    LaunchedEffect(now) {
        if (now != seen) {
            seen = now
            scroll()
        }
    }
}

/** Fades in and out, and moves when what is above it comes or goes. */
@Composable
fun LazyItemScope.moving(): Modifier = MaterialTheme.motionScheme.let {
    Modifier.animateItem(it.defaultEffectsSpec(), it.defaultSpatialSpec(), it.fastEffectsSpec())
}

/** A part of a list that is not a [group]. */
fun LazyListScope.part(key: Any, content: @Composable () -> Unit) = item(key) { Box(moving().fillMaxWidth()) { content() } }

// Parts of a page

/** What opens within a sheet or pop-up makes it grow, rather than jump. */
@Composable
fun Modifier.growing() = animateContentSize(MaterialTheme.motionScheme.defaultEffectsSpec())

// What changes in every frame is given as a State. Read it where it is drawn, in a drawBehind, a Canvas or a graphicsLayer, and
// not before, or all that is around it is put together again in every frame.

/** Fills from nothing the first time it is seen, and then moves on from where it was. */
@Composable
fun filling(fraction: Float): State<Float> {
    var isSeen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { isSeen = true }
    return animateFloatAsState(if (isSeen) fraction else 0f, MaterialTheme.motionScheme.slowSpatialSpec(), label = "filling")
}

/** Shows an amount that counts from the last one to [amount]. The first one is there at once, so that nothing wrong is read. */
@Composable
fun Counting(amount: Long, content: @Composable (Long) -> Unit) {
    val spec = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    val part = remember { Animatable(1f) }
    var from by remember { mutableLongStateOf(amount) }
    var to by remember { mutableLongStateOf(amount) }
    fun shown() = if (part.value >= 1f) to else from + ((to - from) * part.value.toDouble()).toLong()
    LaunchedEffect(amount) {
        if (amount == to) return@LaunchedEffect
        from = shown()
        part.snapTo(0f)
        to = amount
        part.animateTo(1f, spec)
    }
    content(shown())
}

/** 1 while it is pressed or [on], and 0 when not, with what is between. */
@Composable
fun pressing(touched: InteractionSource, on: Boolean = false): State<Float> {
    val isPressed by touched.collectIsPressedAsState()
    return animateFloatAsState(if (isPressed || on) 1f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "pressing")
}

/** Cuts it off along [shape], which can change in every frame. */
fun Modifier.shaped(shape: () -> Shape) = graphicsLayer {
    this.shape = shape()
    clip = true
}

/** A corner on its way from one to another. */
fun between(from: CornerSize, to: CornerSize, part: Float) = object : CornerSize {
    override fun toPx(shapeSize: Size, density: Density) = lerp(from.toPx(shapeSize, density), to.toPx(shapeSize, density), part.coerceIn(0f, 1f))
}
