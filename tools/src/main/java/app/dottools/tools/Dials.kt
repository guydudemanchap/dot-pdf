package app.dottools.tools

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.dottools.ui.Haptics
import app.dottools.ui.LocalPalette
import app.dottools.ui.Touch
import app.dottools.ui.isTonal
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Angle of a vector in degrees: 0 at twelve o'clock, growing clockwise. */
fun angleOf(v: Offset): Float = Math.toDegrees(atan2(v.x.toDouble(), -v.y.toDouble())).toFloat()

/** A point on a circle, with 0° at twelve o'clock. */
fun polar(center: Offset, radius: Float, degrees: Float): Offset {
    val r = Math.toRadians(degrees.toDouble())
    return Offset(center.x + radius * sin(r).toFloat(), center.y - radius * cos(r).toFloat())
}

/**
 * One mark on a dial: a dot, or a short radial line when the style asks for lines.
 * [size] is the dot radius; lines are drawn about three times as long.
 */
fun DrawScope.mark(center: Offset, degrees: Float, radius: Float, size: Float, color: Color, lines: Boolean) {
    if (lines) {
        val half = size * 1.6f
        drawLine(
            color, polar(center, radius - half, degrees), polar(center, radius + half, degrees),
            strokeWidth = (size * 0.9f).coerceAtLeast(1.dp.toPx()), cap = StrokeCap.Round,
        )
    } else {
        drawCircle(color, size, polar(center, radius, degrees))
    }
}

/**
 * Turn a dial by dragging around it. Every [stepDegrees] of travel calls [onStep] with +1 or −1,
 * so each step can click. A tap near the middle calls [onTapCenter]. Consumes the touch, so the
 * edge panel never mistakes turning for a swipe.
 */
fun Modifier.rotary(
    key: Any?,
    stepDegrees: Float,
    onTapCenter: (() -> Unit)? = null,
    onStep: (Int) -> Unit,
): Modifier = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val c = Offset(size.width / 2f, size.height / 2f)
        val outer = min(size.width, size.height) / 2f
        val inCenter = (down.position - c).getDistance() < outer * 0.42f
        var last = angleOf(down.position - c)
        var acc = 0f
        var moved = false
        down.consume()
        while (true) {
            val ev = awaitPointerEvent()
            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
            if (!ch.pressed) {
                if (!moved && inCenter) onTapCenter?.invoke()
                break
            }
            val v = ch.position - c
            if (!moved && (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
            // Right at the centre the angle swings wildly; ignore it there.
            if (v.getDistance() > outer * 0.14f) {
                val a = angleOf(v)
                var d = a - last
                if (d > 180f) d -= 360f
                if (d < -180f) d += 360f
                last = a
                if (moved) {
                    acc += d
                    while (acc >= stepDegrees) {
                        onStep(1)
                        acc -= stepDegrees
                    }
                    while (acc <= -stepDegrees) {
                        onStep(-1)
                        acc += stepDegrees
                    }
                }
            }
            ch.consume()
        }
    }
}

/**
 * A key that clicks the moment your finger lands, sinks a little, and acts on release.
 * [onHold] (optional) fires after a long press instead of [onClick].
 */
@Composable
fun PressKey(
    modifier: Modifier = Modifier,
    description: String,
    height: Dp = 52.dp,
    enabled: Boolean = true,
    filled: Boolean = false,
    onHold: (() -> Unit)? = null,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val p = LocalPalette.current
    val view = LocalView.current
    val tonal = isTonal()
    var pressed by remember { mutableStateOf(false) }
    val click by rememberUpdatedState(onClick)
    val hold by rememberUpdatedState(onHold)
    val sink by animateFloatAsState(if (pressed) 0.94f else 1f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "sink")
    val shape = if (tonal) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(12.dp)
    Box(
        modifier
            .defaultMinSize(minWidth = 44.dp)
            .height(height)
            .scale(sink)
            .clip(shape)
            .background(if (filled) p.accent else if (pressed) p.raise else if (tonal) p.raise else p.surface)
            .then(if (tonal) Modifier else Modifier.border(1.dp, if (filled) p.accent else p.line, shape))
            .semantics {
                contentDescription = description
                role = Role.Button
                this.onClick(label = null) {
                    click()
                    true
                }
            }
            .pointerInput(enabled) {
                // The press is only taken once it's clearly a press: a finger that moves is
                // scrolling the screen, and is left to do so.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!enabled) {
                        Haptics.play(view, Touch.REJECT)
                        return@awaitEachGesture
                    }
                    pressed = true
                    Haptics.play(view, Touch.TICK)
                    val h = hold
                    try {
                        val outcome = if (h != null) {
                            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { follow(down, viewConfiguration.touchSlop) }
                        } else {
                            follow(down, viewConfiguration.touchSlop)
                        }
                        when (outcome) {
                            null -> {
                                // Held still long enough: the hold action, then wait for the finger to lift.
                                Haptics.play(view, Touch.PRESS)
                                h?.invoke()
                                waitUp(down.id)
                            }
                            Press.UP_INSIDE -> click()
                            else -> Unit
                        }
                    } finally {
                        pressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/** Waits for the finger to lift. True if it lifted inside the key, false if it slid off or was cancelled. */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.waitUp(id: androidx.compose.ui.input.pointer.PointerId): Boolean {
    while (true) {
        val ev = awaitPointerEvent()
        val c = ev.changes.firstOrNull { it.id == id } ?: return false
        if (!c.pressed) {
            val inside = c.position.x in 0f..size.width.toFloat() && c.position.y in 0f..size.height.toFloat()
            return inside
        }
        c.consume()
    }
}

private enum class Press { UP_INSIDE, UP_OUTSIDE, MOVED }

/** Follows one finger until it lifts or starts to scroll. Nothing is consumed, so a scroll can take over. */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.follow(
    down: androidx.compose.ui.input.pointer.PointerInputChange,
    slop: Float,
): Press {
    while (true) {
        val ev = awaitPointerEvent()
        val c = ev.changes.firstOrNull { it.id == down.id } ?: return Press.MOVED
        if (c.isConsumed) return Press.MOVED
        if (!c.pressed) {
            val inside = c.position.x in 0f..size.width.toFloat() && c.position.y in 0f..size.height.toFloat()
            return if (inside) Press.UP_INSIDE else Press.UP_OUTSIDE
        }
        if ((c.position - down.position).getDistance() > slop) return Press.MOVED
    }
}
