package app.dottools.tools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Numerals
import app.dottools.data.Rings
import app.dottools.sensors.Sat
import app.dottools.ui.DotoFamily
import app.dottools.ui.GeistFamily
import app.dottools.ui.LocalPalette
import app.dottools.ui.LocalStyle
import app.dottools.ui.MonoFamily
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private fun rad(deg: Float) = Math.toRadians(deg.toDouble())

/** A point on a circle, 0° at the top, clockwise. */
private fun polar(c: Offset, r: Float, deg: Float): Offset {
    val a = rad(deg - 90f)
    return Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat())
}

/** A ring of marks: dots or short radial lines, depending on the style. */
private fun DrawScope.ring(c: Offset, r: Float, count: Int, rings: Rings, color: Color, mark: Float, skip: Int = 0) {
    for (i in 0 until count) {
        if (skip > 0 && i % skip == 0) continue
        val d = i * 360f / count
        val p = polar(c, r, d)
        if (rings == Rings.DOTS) {
            drawCircle(color, mark / 2f, p)
        } else {
            val inner = polar(c, r - mark * 2.2f, d)
            drawLine(color, inner, p, strokeWidth = (mark * 0.42f).coerceAtLeast(1f), cap = StrokeCap.Round)
        }
    }
}

private fun DrawScope.dottedLine(from: Offset, to: Offset, color: Color, dot: Float, gap: Float) {
    val dx = to.x - from.x
    val dy = to.y - from.y
    val len = kotlin.math.sqrt(dx * dx + dy * dy)
    if (len <= 0f) return
    val n = (len / gap).toInt()
    for (i in 0..n) {
        val t = i * gap / len
        drawCircle(color, dot, Offset(from.x + dx * t, from.y + dy * t))
    }
}

private fun DrawScope.label(tm: TextMeasurer, text: String, style: TextStyle, at: Offset, upright: Float = 0f) {
    val layout = tm.measure(text, style)
    val topLeft = at - Offset(layout.size.width / 2f, layout.size.height / 2f)
    if (upright != 0f) {
        rotate(upright, at) { drawText(layout, topLeft = topLeft) }
    } else {
        drawText(layout, topLeft = topLeft)
    }
}

// ---------------------------------------------------------------- compass

/**
 * The dial turns so the top always shows where you face. Letters stay upright as it turns.
 * [target] is a bearing to point at (a saved place), on the same north as [heading].
 */
@Composable
fun CompassDial(heading: Float, target: Float?, modifier: Modifier = Modifier, numbers: Boolean = true, locked: Float? = null) {
    val s = LocalStyle.current
    val p = LocalPalette.current
    val tm = rememberTextMeasurer()
    val dots = s.numerals == Numerals.DOTS
    Canvas(modifier.aspectRatio(1f)) {
        val c = center
        val u = size.minDimension / 320f
        val r = size.minDimension / 2f - 26f * u
        val letter = TextStyle(
            fontFamily = if (dots) DotoFamily else GeistFamily,
            fontWeight = if (dots) FontWeight.Bold else FontWeight.Medium,
            fontSize = (22f * u / density).sp,
        )
        val small = TextStyle(fontFamily = MonoFamily, fontSize = (9.5f * u / density).sp, color = p.muted)

        // Fixed: where you face.
        val tri = Path().apply {
            moveTo(c.x - 7f * u, c.y - r - 22f * u)
            lineTo(c.x + 7f * u, c.y - r - 22f * u)
            lineTo(c.x, c.y - r - 10f * u)
            close()
        }
        drawPath(tri, p.accent)
        dottedLine(Offset(c.x, c.y - 10f * u), Offset(c.x, c.y - r + 18f * u), p.accent.copy(alpha = 0.8f), 1.4f * u, 8f * u)

        rotate(-heading, c) {
            ring(c, r, 72, s.rings, p.dim, 3f * u)
            ring(c, r, 12, s.rings, p.fg, 6.5f * u)
            drawCircle(p.accent, 7f * u, polar(c, r, 0f))
            if (locked != null) {
                val lp = polar(c, r + 14f * u, locked)
                drawCircle(p.fg, 3.2f * u, lp)
            }
            listOf("N" to 0f, "E" to 90f, "S" to 180f, "W" to 270f).forEach { (t, a) ->
                label(tm, t, letter.copy(color = if (t == "N") p.accent else p.fg), polar(c, r * 0.76f, a), upright = heading)
            }
            if (numbers && s.fullLabels) {
                for (d in 30 until 360 step 30) {
                    if (d % 90 != 0) label(tm, "$d", small, polar(c, r * 0.88f, d.toFloat()), upright = heading)
                }
            }
            if (target != null) {
                val tp = polar(c, r, target)
                drawCircle(p.bg, 8f * u, tp)
                drawCircle(p.accent, 8f * u, tp, style = Stroke(2.5f * u))
            }
        }
        drawCircle(p.fg, 4.5f * u, c)
    }
}

// ---------------------------------------------------------------- level

/** Flat bubble level. [bx], [by] are the bubble's offsets in degrees (screen right and down). */
@Composable
fun BubbleLevel(bx: Float, by: Float, level: Boolean, modifier: Modifier = Modifier) {
    val s = LocalStyle.current
    val p = LocalPalette.current
    val tm = rememberTextMeasurer()
    Canvas(modifier.aspectRatio(1f)) {
        val c = center
        val u = size.minDimension / 320f
        val r = size.minDimension / 2f - 12f * u
        ring(c, r, 72, s.rings, p.dim, 3f * u)
        ring(c, r * 0.66f, 48, s.rings, p.dim.copy(alpha = 0.7f), 2.4f * u)
        ring(c, r * 0.33f, 24, s.rings, p.dim.copy(alpha = 0.7f), 2.4f * u)
        dottedLine(Offset(c.x - r, c.y), Offset(c.x + r, c.y), p.dim.copy(alpha = 0.7f), 1.2f * u, 10f * u)
        dottedLine(Offset(c.x, c.y - r), Offset(c.x, c.y + r), p.dim.copy(alpha = 0.7f), 1.2f * u, 10f * u)
        if (s.fullLabels) {
            val small = TextStyle(fontFamily = MonoFamily, fontSize = (9f * u / density).sp, color = p.muted)
            label(tm, "5°", small, Offset(c.x + r * 0.33f + 10f * u, c.y - 9f * u))
            label(tm, "10°", small, Offset(c.x + r * 0.66f + 12f * u, c.y - 9f * u))
        }
        drawCircle(if (level) p.accent else p.fg, 24f * u, c, style = Stroke(1.6f * u))
        val ox = (bx / 15f).coerceIn(-1f, 1f) * r * 0.92f
        val oy = (by / 15f).coerceIn(-1f, 1f) * r * 0.92f
        val b = Offset(c.x + ox, c.y + oy)
        drawCircle(p.accent.copy(alpha = 0.16f), 34f * u, b)
        drawCircle(p.accent, 19f * u, b)
    }
}

/** Edge level: a line that tilts with the phone against a fixed reference. */
@Composable
fun EdgeLevel(deviation: Float, level: Boolean, modifier: Modifier = Modifier) {
    val s = LocalStyle.current
    val p = LocalPalette.current
    Canvas(modifier.aspectRatio(1f)) {
        val c = center
        val u = size.minDimension / 320f
        val r = size.minDimension / 2f - 12f * u
        ring(c, r, 72, s.rings, p.dim, 3f * u)
        // Reference: true level.
        dottedLine(Offset(c.x - r * 0.9f, c.y), Offset(c.x + r * 0.9f, c.y), p.dim, 1.6f * u, 9f * u)
        // The phone's edge.
        val d = deviation.coerceIn(-45f, 45f)
        rotate(d, c) {
            dottedLine(Offset(c.x - r * 0.9f, c.y), Offset(c.x + r * 0.9f, c.y), if (level) p.accent else p.fg, 2.6f * u, 9f * u)
        }
        drawCircle(p.accent, 9f * u, c)
        // Little marks at ±5 and ±10 degrees.
        for (m in listOf(-10f, -5f, 5f, 10f)) {
            drawCircle(p.muted, 2.2f * u, polar(c, r * 0.97f, 90f + m))
            drawCircle(p.muted, 2.2f * u, polar(c, r * 0.97f, 270f + m))
        }
    }
}

// ---------------------------------------------------------------- GPS sky

@Composable
fun SkyPlot(sats: List<Sat>, modifier: Modifier = Modifier) {
    val s = LocalStyle.current
    val p = LocalPalette.current
    val tm = rememberTextMeasurer()
    val dots = s.numerals == Numerals.DOTS
    Canvas(modifier.aspectRatio(1f)) {
        val c = center
        val u = size.minDimension / 300f
        val r = size.minDimension / 2f - 14f * u
        ring(c, r, 80, s.rings, p.dim, 2.6f * u)
        ring(c, r * 0.66f, 56, s.rings, p.dim.copy(alpha = 0.7f), 2.4f * u)
        ring(c, r * 0.33f, 30, s.rings, p.dim.copy(alpha = 0.7f), 2.4f * u)
        drawCircle(p.muted, 2.5f * u, c)
        val n = TextStyle(fontFamily = if (dots) DotoFamily else GeistFamily, fontWeight = FontWeight.Bold, fontSize = (13f * u / density).sp, color = p.accent)
        label(tm, "N", n, Offset(c.x, c.y - r - 2f * u))
        for (sat in sats) {
            if (sat.elevation < 0f) continue
            val dist = r * (90f - sat.elevation.coerceIn(0f, 90f)) / 90f
            val pt = polar(c, dist, sat.azimuth)
            if (sat.used) {
                drawCircle(p.accent, 6f * u, pt)
            } else {
                drawCircle(p.muted, 5f * u, pt, style = Stroke(1.5f * u))
            }
        }
    }
}

// ---------------------------------------------------------------- sound

/** Sound over the last few seconds as columns of dots. Newest on the right. */
@Composable
fun DotHistory(values: List<Float>, modifier: Modifier = Modifier, columns: Int = 36, rows: Int = 10, alarm: Float = 85f) {
    val p = LocalPalette.current
    Canvas(modifier.fillMaxWidth().height((rows * 12).dp)) {
        val gapX = size.width / columns
        val gapY = size.height / rows
        val dot = min(gapX, gapY) * 0.28f
        val start = columns - values.size
        for (col in 0 until columns) {
            val v = values.getOrNull(col - start)
            val lit = if (v == null) 0 else (((v - 30f) / 80f).coerceIn(0f, 1f) * rows).roundToInt()
            for (row in 0 until rows) {
                val x = gapX * (col + 0.5f)
                val y = size.height - gapY * (row + 0.5f)
                val on = row < lit
                val color = when {
                    !on -> p.dim.copy(alpha = 0.6f)
                    v != null && v >= alarm && row == lit - 1 -> p.accent
                    col == columns - 1 && row == lit - 1 -> p.accent
                    else -> p.fg
                }
                drawCircle(color, if (on) dot * 1.15f else dot * 0.8f, Offset(x, y))
            }
        }
    }
}

// ---------------------------------------------------------------- light

/** Light on a log scale from 1 to 100,000 lux, one dot per step. */
@Composable
fun LuxScale(lux: Float, modifier: Modifier = Modifier, steps: Int = 30) {
    val p = LocalPalette.current
    Canvas(modifier.fillMaxWidth().height(28.dp)) {
        val f = (log10(lux.coerceAtLeast(1f)) / 5f).coerceIn(0f, 1f)
        val lit = (f * (steps - 1)).roundToInt()
        val gap = size.width / steps
        for (i in 0 until steps) {
            val x = gap * (i + 0.5f)
            val on = i <= lit
            drawCircle(if (i == lit) p.accent else if (on) p.fg else p.dim, if (i == lit) 5.dp.toPx() else if (on) 2.6.dp.toPx() else 2.dp.toPx(), Offset(x, size.height / 2f))
        }
    }
}
