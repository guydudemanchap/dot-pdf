package app.dottools.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.SurfaceStyle
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

val Corner = RoundedCornerShape(12.dp)
val SmallCorner = RoundedCornerShape(8.dp)
val TonalCorner = RoundedCornerShape(22.dp)

@Composable
fun isTonal(): Boolean = LocalStyle.current.surface == SurfaceStyle.TONAL

@Composable
fun cardShape(): Shape = if (isTonal()) TonalCorner else Corner

@Composable
fun buttonShape(): Shape = if (isTonal()) CircleShape else SmallCorner

/** Tactile 0.94f -> 1f spring press scale matching TorchTool's PowerButton. */
@Composable
fun rememberPressScale(interactionSource: MutableInteractionSource): Float {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.94f else 1f,
        spring(dampingRatio = 0.5f, stiffness = 500f),
        label = "press",
    )
    return scale
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(LocalPalette.current.line))
}

@Composable
fun IconTap(icon: ImageVector, description: String, modifier: Modifier = Modifier, tint: Color = LocalPalette.current.fg, onClick: () -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    val tonal = isTonal()
    val shape = if (tonal) CircleShape else SmallCorner
    val interaction = remember { MutableInteractionSource() }
    val press = rememberPressScale(interaction)
    Box(
        modifier
            .size(44.dp)
            .scale(press)
            .clip(shape)
            .background(if (tonal) p.raise else p.surface)
            .then(if (tonal) Modifier else Modifier.border(1.dp, p.line, shape))
            .clickable(interactionSource = interaction, indication = LocalIndication.current) {
                Haptics.play(view, Touch.CLICK)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(20.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DotButton(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    touch: Touch = Touch.CLICK,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val view = LocalView.current
    val tonal = isTonal()
    val shape = if (tonal) CircleShape else SmallCorner
    val fg = if (primary) p.onAccent else p.fg
    val interaction = remember { MutableInteractionSource() }
    val press = rememberPressScale(interaction)
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .heightIn(min = 48.dp)
            .scale(press)
            .clip(shape)
            .background(if (primary) p.accent else p.raise)
            .then(if (tonal) Modifier else Modifier.border(1.dp, if (primary) p.accent else p.line, shape))
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                onLongClick = onLongClick?.let { held ->
                    {
                        Haptics.play(view, Touch.PRESS)
                        held()
                    }
                },
            ) {
                Haptics.play(view, touch)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(16.dp))
            if (text.isNotEmpty()) Spacer(Modifier.width(8.dp))
        }
        if (text.isNotEmpty()) Label(text, color = fg)
    }
}

/** Inline choice, never a dialog. Each change clicks like a detent. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    val tonal = isTonal()
    val outer = if (tonal) CircleShape else RoundedCornerShape(10.dp)
    val inner = if (tonal) CircleShape else SmallCorner
    Row(
        modifier
            .clip(outer)
            .background(if (tonal) p.raise else p.surface)
            .then(if (tonal) Modifier else Modifier.border(1.dp, p.line, outer))
            .padding(3.dp),
    ) {
        options.forEach { (value, label) ->
            val on = value == selected
            val bg by animateColorAsState(if (on) p.accent else Color.Transparent, label = "seg")
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(inner)
                    .background(bg)
                    .clickable {
                        if (!on) {
                            Haptics.play(view, Touch.DETENT)
                            onSelect(value)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Label(label, color = if (on) p.onAccent else p.muted)
            }
        }
    }
}

@Composable
fun DotSwitch(checked: Boolean, description: String, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    val tonal = isTonal()
    val x by animateDpAsState(if (checked) 20.dp else 0.dp, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium), label = "sw")
    val track by animateColorAsState(if (checked) p.accent else p.raise, label = "track")
    Box(
        Modifier
            .size(48.dp, 28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(track)
            .then(if (tonal && !checked) Modifier.border(1.dp, p.line.copy(alpha = 0.5f), RoundedCornerShape(14.dp)) else if (tonal) Modifier else Modifier.border(1.dp, if (checked) p.accent else p.line, RoundedCornerShape(14.dp)))
            .toggleable(value = checked, role = Role.Switch) {
                Haptics.play(view, Touch.CLICK)
                onChange(it)
            }
            .semantics { contentDescription = description }
            .padding(4.dp),
    ) {
        Box(Modifier.offset(x = x).size(20.dp).clip(CircleShape).background(if (checked) p.onAccent else p.muted))
    }
}

/**
 * A slider made of dots. Every dot you pass is a detent you can feel.
 * [value] runs 0..1 and snaps to [steps] positions.
 */
@Composable
fun DotSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, steps: Int = 20, description: String = "") {
    val p = LocalPalette.current
    val view = LocalView.current
    val latest by rememberUpdatedState(onChange)
    val current = (value.coerceIn(0f, 1f) * steps).roundToInt()
    var lastStep by remember { mutableIntStateOf(current) }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .semantics { contentDescription = description }
            .pointerInput(steps) {
                fun set(x: Float) {
                    val r = 6.dp.toPx()
                    val f = ((x - r) / (size.width - 2 * r).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    val step = (f * steps).roundToInt()
                    if (step != lastStep) {
                        lastStep = step
                        Haptics.play(view, Touch.DETENT)
                    }
                    latest(step / steps.toFloat())
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    set(down.position.x)
                    down.consume()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        set(c.position.x)
                        c.consume()
                    }
                }
            },
    ) {
        val r = 6.dp.toPx()
        val w = size.width - 2 * r
        val cy = size.height / 2f
        for (i in 0..steps) {
            val x = r + w * i / steps
            val on = i <= current
            val radius = when {
                i == current -> 5.5.dp.toPx()
                on -> 2.6.dp.toPx()
                else -> 2.dp.toPx()
            }
            drawCircle(if (i == current) p.accent else if (on) p.fg else p.dim, radius, Offset(x, cy))
        }
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    val tonal = isTonal()
    val shape = if (tonal) TonalCorner else Corner
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(p.surface)
            .then(if (tonal) Modifier else Modifier.border(1.dp, p.line, shape))
            .padding(16.dp),
        content = content,
    )
}

@Composable
fun SettingRow(title: String, hint: String? = null, trailing: @Composable BoxScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Title(title)
            if (hint != null) Body(hint, color = LocalPalette.current.muted, size = 13.sp)
        }
        Spacer(Modifier.width(12.dp))
        Box(content = trailing)
    }
}

@Composable
fun ScreenHeader(title: String, onBack: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTap(Icons.Back, "Back", onClick = onBack)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Label(title, color = LocalPalette.current.fg, size = 12.sp) }
        if (trailing != null) trailing() else Spacer(Modifier.size(44.dp))
    }
}

/**
 * For things that can't be undone: nothing happens on a tap. Press and hold, the bar fills,
 * and only when it is full does the action go through. Letting go early cancels.
 */
@Composable
fun HoldButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onDone: () -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    val tonal = isTonal()
    val shape = if (tonal) CircleShape else SmallCorner
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onDone)
    val fill = remember { Animatable(0f) }
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(p.raise)
            .then(if (tonal) Modifier else Modifier.border(1.dp, p.line, shape))
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onLongClick(label = text) {
                    done()
                    true
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown().consume()
                    Haptics.play(view, Touch.TICK)
                    val job = scope.launch {
                        fill.snapTo(0f)
                        fill.animateTo(1f, tween(1100, easing = LinearEasing))
                        Haptics.play(view, Touch.CONFIRM)
                        done()
                        fill.snapTo(0f)
                    }
                    waitForUpOrCancellation()
                    if (job.isActive) {
                        job.cancel()
                        scope.launch { fill.animateTo(0f, tween(160)) }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawRect(p.accent.copy(alpha = 0.28f), size = Size(size.width * fill.value, size.height))
        }
        Label(text, Modifier.padding(horizontal = 14.dp, vertical = 12.dp), color = p.fg)
    }
}

class FullScreenOverlayHost {
    var content by androidx.compose.runtime.mutableStateOf<(@Composable () -> Unit)?>(null)
}

val LocalFullScreenOverlay = androidx.compose.runtime.staticCompositionLocalOf<FullScreenOverlayHost?> { null }

tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Hides both status and navigation bars with transient swipe reveal while [active] is true,
 * and restores them cleanly on exit.
 */
@Composable
fun ImmersiveSystemBars(active: Boolean = true) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val view = LocalView.current
    androidx.compose.runtime.DisposableEffect(active, view) {
        val window = context.findActivity()?.window
        if (active && window != null) {
            val controller = androidx.core.view.WindowCompat.getInsetsController(window, view)
            controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            onDispose {
                controller.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            }
        } else {
            onDispose {}
        }
    }
}
