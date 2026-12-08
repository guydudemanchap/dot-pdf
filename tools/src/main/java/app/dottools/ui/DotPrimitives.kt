package app.dottools.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shared living-dot Compose Canvas primitives for Dot Tools.
 * All drawing is allocation-light and uses Nothing OS OLED / Red / Graphite palette tokens.
 */

/** Discrete circular dot ring gauge (for thermal rings, hue dials, RPM/tuner gauges). */
@Composable
fun DotRing(
    fraction: Float,
    modifier: Modifier = Modifier,
    dotCount: Int = 24,
    activeColor: Color = LocalPalette.current.accent,
    inactiveColor: Color = LocalPalette.current.dim,
    headColor: Color = activeColor,
    accentIndex: Int = -1,
    dotRadius: Dp = 2.6.dp,
    startAngleDeg: Float = -90f,
    sweepDeg: Float = 360f,
) {
    Canvas(modifier) {
        val c = center
        val r = min(size.width, size.height) / 2f - dotRadius.toPx() * 2.2f
        if (r <= 0f || dotCount <= 0) return@Canvas
        val clamped = fraction.coerceIn(0f, 1f)
        val lit = (clamped * dotCount).roundToInt().coerceIn(0, dotCount)
        val baseR = dotRadius.toPx()
        val denom = if (sweepDeg >= 360f) dotCount.toFloat() else (dotCount - 1).coerceAtLeast(1).toFloat()
        for (i in 0 until dotCount) {
            val deg = startAngleDeg + (i / denom) * sweepDeg
            val rad = deg * (PI / 180.0)
            val pt = Offset(c.x + (cos(rad) * r).toFloat(), c.y + (sin(rad) * r).toFloat())
            val isAccent = accentIndex == i
            val isHead = isAccent || (accentIndex < 0 && lit > 0 && i == lit - 1)
            val on = i < lit
            val col = when {
                isHead -> headColor
                on -> activeColor
                else -> inactiveColor
            }
            val radPx = when {
                isHead -> baseR * 1.45f
                on -> baseR * 1.05f
                else -> baseR * 0.72f
            }
            drawCircle(col, radPx, pt)
        }
    }
}

/** Discrete horizontal dot bar meter (UV, AQI, RGB channels, duty cycle, signal level). */
@Composable
fun DotBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    dots: Int = 10,
    activeColor: Color = LocalPalette.current.fg,
    highColor: Color = LocalPalette.current.accent,
    highThreshold: Float = 0.75f,
    inactiveColor: Color = LocalPalette.current.dim,
    dotRadius: Dp = 3.2.dp,
) {
    Canvas(modifier.height(dotRadius * 3.4f)) {
        if (dots <= 0) return@Canvas
        val clamped = fraction.coerceIn(0f, 1f)
        val lit = (clamped * dots).roundToInt().coerceIn(0, dots)
        val baseR = dotRadius.toPx()
        val cy = size.height / 2f
        val step = if (dots == 1) 0f else (size.width - baseR * 2f) / (dots - 1)
        val hot = clamped >= highThreshold
        for (i in 0 until dots) {
            val x = baseR + i * step
            val on = i < lit
            val isHead = lit > 0 && i == lit - 1
            val col = when {
                !on -> inactiveColor
                hot && (isHead || i >= (dots * highThreshold).toInt()) -> highColor
                isHead -> highColor
                else -> activeColor
            }
            drawCircle(col, if (isHead) baseR * 1.28f else if (on) baseR else baseR * 0.68f, Offset(x, cy))
        }
    }
}

/**
 * Scrolling dot-matrix oscilloscope plotting signed or unsigned column telemetry.
 * Positive values rise above [baselineRow]; negative values fall below it.
 */
@Composable
fun DotOscilloscope(
    samples: List<Float>,
    maxAbs: Float,
    modifier: Modifier = Modifier,
    columns: Int = 32,
    rows: Int = 12,
    bipolar: Boolean = true,
    positiveColor: Color = LocalPalette.current.fg,
    negativeColor: Color = LocalPalette.current.muted,
    alertColor: Color = LocalPalette.current.accent,
    inactiveColor: Color = LocalPalette.current.dim,
    isAlert: (Float) -> Boolean = { false },
) {
    Canvas(modifier) {
        if (columns <= 0 || rows <= 0 || maxAbs <= 0f) return@Canvas
        val dx = size.width / columns
        val dy = size.height / rows
        val r = min(dx, dy) * 0.28f
        val midRow = rows / 2
        val start = columns - samples.size
        for (c in 0 until columns) {
            val x = dx * (c + 0.5f)
            val v = samples.getOrNull(c - start)
            val alert = v != null && isAlert(v)
            if (bipolar) {
                val norm = ((v ?: 0f) / maxAbs).coerceIn(-1f, 1f)
                val span = (kotlin.math.abs(norm) * midRow).roundToInt().coerceIn(0, midRow)
                for (row in 0 until rows) {
                    val y = dy * (row + 0.5f)
                    val lit = when {
                        v == null -> false
                        norm >= 0f -> row in (midRow - span) until midRow
                        else -> row in midRow until (midRow + span)
                    }
                    val col = when {
                        !lit -> inactiveColor.copy(alpha = if (row == midRow || row == midRow - 1) 0.55f else 0.35f)
                        alert -> alertColor
                        norm >= 0f -> positiveColor
                        else -> negativeColor
                    }
                    drawCircle(col, if (lit) r * 1.15f else r * 0.65f, Offset(x, y))
                }
            } else {
                val norm = ((v ?: 0f) / maxAbs).coerceIn(0f, 1f)
                val litCount = (norm * rows).roundToInt().coerceIn(0, rows)
                for (row in 0 until rows) {
                    val fromBottom = rows - 1 - row
                    val y = dy * (row + 0.5f)
                    val lit = v != null && fromBottom < litCount
                    val col = when {
                        !lit -> inactiveColor.copy(alpha = 0.4f)
                        alert -> alertColor
                        fromBottom == litCount - 1 -> alertColor
                        else -> positiveColor
                    }
                    drawCircle(col, if (lit) r * 1.15f else r * 0.65f, Offset(x, y))
                }
            }
        }
    }
}

/**
 * 5x5 or custom NxN dot-matrix glyph renderer (for weather glyphs, chamber sigils, status icons).
 * [bits] encodes row-major lit cells (bit `row * cols + col`).
 */
@Composable
fun DotMatrixGlyph(
    cols: Int,
    rows: Int,
    bits: Long,
    modifier: Modifier = Modifier,
    accentBits: Long = 0L,
    onColor: Color = LocalPalette.current.fg,
    accentColor: Color = LocalPalette.current.accent,
    offColor: Color = LocalPalette.current.dim.copy(alpha = 0.45f),
) {
    Canvas(modifier) {
        if (cols <= 0 || rows <= 0) return@Canvas
        val dx = size.width / cols
        val dy = size.height / rows
        val r = min(dx, dy) * 0.30f
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val bit = 1L shl (row * cols + col)
                val isAcc = (accentBits and bit) != 0L
                val isOn = (bits and bit) != 0L
                val color = when {
                    isAcc -> accentColor
                    isOn -> onColor
                    else -> offColor
                }
                drawCircle(
                    color = color,
                    radius = if (isAcc || isOn) r else r * 0.55f,
                    center = Offset(dx * (col + 0.5f), dy * (row + 0.5f)),
                )
            }
        }
    }
}

/** String-grid convenience overload for DotMatrixGlyph ('#' = lit, '!' = accent, '.' = off). */
@Composable
fun DotMatrixGlyph(
    grid: List<String>,
    modifier: Modifier = Modifier,
    onColor: Color = LocalPalette.current.fg,
    accentColor: Color = LocalPalette.current.accent,
    offColor: Color = LocalPalette.current.dim.copy(alpha = 0.45f),
) {
    val rows = grid.size
    val cols = grid.firstOrNull()?.length ?: 0
    var bits = 0L
    var accentBits = 0L
    for (r in 0 until rows) {
        val row = grid[r]
        for (c in 0 until min(cols, row.length)) {
            val idx = r * cols + c
            if (idx < 63) {
                when (row[c]) {
                    '#' -> bits = bits or (1L shl idx)
                    '!' -> accentBits = accentBits or (1L shl idx)
                }
            }
        }
    }
    DotMatrixGlyph(
        cols = cols,
        rows = rows,
        bits = bits,
        modifier = modifier,
        accentBits = accentBits,
        onColor = onColor,
        accentColor = accentColor,
        offColor = offColor,
    )
}

/**
 * Hyper-subtle focal micro-pulse emitted ONLY on physical convergence moments
 * (dead-level 0.0°, ±2¢ pitch lock, exact cardinal/90° snap, first 3D GPS fix, 78% slide arm, 00:00 timer).
 * Fixed tight radius 10.dp -> 20.dp, 8 crisp micro-dots (1.6.dp -> 0.7.dp), 170 ms fast-out, peak alpha 0.58f.
 */
@Composable
fun DotLockShockwave(
    trigger: Int,
    modifier: Modifier = Modifier,
    color: Color = LocalPalette.current.accent,
    dots: Int = 8,
) {
    val progress = remember { Animatable(1f) }
    LaunchedEffect(trigger) {
        if (trigger > 0) {
            progress.snapTo(0f)
            progress.animateTo(
                1f,
                tween(durationMillis = 170, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            )
        }
    }
    val t = progress.value
    if (t >= 0.999f) return
    Canvas(modifier) {
        val c = center
        val startR = 10.dp.toPx()
        val endR = 20.dp.toPx()
        val r = startR + (endR - startR) * t
        val alpha = ((1f - t) * 0.58f).coerceIn(0f, 0.58f)
        val dotR = (1.6f - 0.9f * t).dp.toPx().coerceAtLeast(0.7f)
        for (i in 0 until dots) {
            val ang = (i.toDouble() / dots) * (2.0 * PI)
            val pt = Offset(c.x + (cos(ang) * r).toFloat(), c.y + (sin(ang) * r).toFloat())
            drawCircle(color.copy(alpha = alpha), dotR, pt)
        }
    }
}

/**
 * Debounced physical-convergence trigger counter: only increments when [converged] enters true
 * after spending at least [rearmMs] (default 350 ms) out of state.
 */
@Composable
fun rememberDebouncedPulse(converged: Boolean, rearmMs: Long = 350L): Int {
    val pulse = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val armed = remember { booleanArrayOf(!converged) }
    val leftAt = remember { longArrayOf(0L) }
    LaunchedEffect(converged) {
        val now = android.os.SystemClock.uptimeMillis()
        if (!converged) {
            if (leftAt[0] == 0L) leftAt[0] = now
            kotlinx.coroutines.delay(rearmMs)
            armed[0] = true
        } else {
            if (armed[0] && (leftAt[0] == 0L || now - leftAt[0] >= rearmMs)) {
                pulse.intValue++
                armed[0] = false
            }
            leftAt[0] = 0L
        }
    }
    return pulse.intValue
}

/**
 * Elastic spring-sliding segmented pill selector with Feel.FULL detent haptics.
 */
@Composable
fun <T> SlidingDotSegmented(
    options: List<Pair<T, String>>,
    selected: T,
    modifier: Modifier = Modifier,
    onSelect: (T) -> Unit,
) {
    val p = LocalPalette.current
    val view = LocalView.current
    val tonal = isTonal()
    val outer = if (tonal) CircleShape else RoundedCornerShape(10.dp)
    val inner = if (tonal) CircleShape else SmallCorner
    val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val count = options.size.coerceAtLeast(1)

    BoxWithConstraints(
        modifier
            .height(46.dp)
            .clip(outer)
            .background(if (tonal) p.raise else p.surface)
            .then(if (tonal) Modifier else Modifier.border(1.dp, p.line, outer))
            .padding(3.dp),
    ) {
        val itemWidth = maxWidth / count
        val xOffset by animateDpAsState(
            targetValue = itemWidth * index,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
            label = "segSlide",
        )
        Box(
            Modifier
                .offset { androidx.compose.ui.unit.IntOffset(xOffset.roundToPx(), 0) }
                .width(itemWidth)
                .fillMaxHeight()
                .clip(inner)
                .background(p.accent),
        )
        Row(Modifier.fillMaxSize()) {
            options.forEach { (value, label) ->
                val on = value == selected
                val fg by animateColorAsState(if (on) p.onAccent else p.muted, label = "segFg")
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(inner)
                        .clickable {
                            if (!on) {
                                Haptics.play(view, Touch.DETENT)
                                onSelect(value)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Label(label, color = fg)
                }
            }
        }
    }
}
