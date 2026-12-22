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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Numerals
import app.dottools.core.Sky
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

// polar() lives in Dials.kt: 0° at the top, clockwise, the same convention.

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
        dottedLine(Offset(c.x - r, c.y), Offset(c.x + r, c.y), p.dim.copy(alpha = 0.75f), 1.2f * u, 10f * u)
        dottedLine(Offset(c.x, c.y - r), Offset(c.x, c.y + r), p.dim.copy(alpha = 0.75f), 1.2f * u, 10f * u)
        // Cardinal ticks highlighted in crisp accent.
        for (deg in listOf(0f, 90f, 180f, 270f)) {
            val outer = polar(c, r + 2f * u, deg)
            val inner = polar(c, r - 11f * u, deg)
            drawLine(p.accent, inner, outer, strokeWidth = 2.4f * u, cap = StrokeCap.Round)
        }
        if (s.fullLabels) {
            val small = TextStyle(fontFamily = MonoFamily, fontSize = (9f * u / density).sp, color = p.muted)
            label(tm, "5°", small, Offset(c.x + r * 0.33f + 10f * u, c.y - 9f * u))
            label(tm, "10°", small, Offset(c.x + r * 0.66f + 12f * u, c.y - 9f * u))
        }
        // Center target ring with crisp accent lock highlight.
        if (level) {
            drawCircle(p.accent.copy(alpha = 0.14f), 28f * u, c)
        }
        drawCircle(
            color = if (level) p.accent else p.accent.copy(alpha = 0.65f),
            radius = 24f * u,
            center = c,
            style = Stroke(if (level) 2.6f * u else 1.8f * u),
        )
        drawCircle(if (level) p.accent else p.fg, 2.2f * u, c)
        val ox = (bx / 15f).coerceIn(-1f, 1f) * r * 0.92f
        val oy = (by / 15f).coerceIn(-1f, 1f) * r * 0.92f
        val b = Offset(c.x + ox, c.y + oy)
        drawCircle(p.accent.copy(alpha = 0.22f), 34f * u, b)
        drawCircle(p.accent, 19f * u, b)
        drawCircle(p.onAccent, 4.2f * u, b)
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
        // Plumb (0°/180°) and level (90°/270°) cardinal reference marks in crisp accent.
        for (deg in listOf(0f, 90f, 180f, 270f)) {
            val outer = polar(c, r + 2f * u, deg)
            val inner = polar(c, r - 12f * u, deg)
            drawLine(p.accent, inner, outer, strokeWidth = 2.6f * u, cap = StrokeCap.Round)
        }
        // The phone's edge.
        val d = deviation.coerceIn(-45f, 45f)
        rotate(d, c) {
            dottedLine(Offset(c.x - r * 0.9f, c.y), Offset(c.x + r * 0.9f, c.y), if (level) p.accent else p.fg, 2.8f * u, 9f * u)
        }
        drawCircle(p.accent.copy(alpha = 0.22f), 16f * u, c)
        drawCircle(p.accent, 9.5f * u, c)
        drawCircle(p.onAccent, 3f * u, c)
        // Little marks at ±5 and ±10 degrees.
        for (m in listOf(-10f, -5f, 5f, 10f)) {
            val col = if (m == -5f || m == 5f) p.accent.copy(alpha = 0.75f) else p.muted
            drawCircle(col, 2.4f * u, polar(c, r * 0.97f, 90f + m))
            drawCircle(col, 2.4f * u, polar(c, r * 0.97f, 270f + m))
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

// ---------------------------------------------------------------- sun

/**
 * The sky seen from above: the horizon is the ring, straight up is the centre. [track] is the
 * sun's path for today and the first [done] points of it are already behind the sun.
 * With a [heading] the dial turns like the compass, so held flat the sun's dot points at the sun.
 */
@Composable
fun SunDial(
    heading: Float?,
    track: List<Sky.Spot>,
    done: Int,
    sun: Sky.Spot,
    moon: Sky.Spot?,
    modifier: Modifier = Modifier,
) {
    val s = LocalStyle.current
    val p = LocalPalette.current
    val tm = rememberTextMeasurer()
    val dots = s.numerals == Numerals.DOTS
    Canvas(modifier.aspectRatio(1f)) {
        val c = center
        val u = size.minDimension / 320f
        val r = size.minDimension / 2f - 26f * u
        val turn = heading ?: 0f
        val letter = TextStyle(
            fontFamily = if (dots) DotoFamily else GeistFamily,
            fontWeight = if (dots) FontWeight.Bold else FontWeight.Medium,
            fontSize = (17f * u / density).sp,
        )
        fun place(spot: Sky.Spot): Offset =
            polar(c, r * (90f - spot.altitude.toFloat().coerceIn(0f, 90f)) / 90f, spot.azimuth.toFloat())

        if (heading != null) {
            // Fixed: where you face. Inside the ring, so the letters outside it stay readable.
            val tri = Path().apply {
                moveTo(c.x - 6f * u, c.y - r + 24f * u)
                lineTo(c.x + 6f * u, c.y - r + 24f * u)
                lineTo(c.x, c.y - r + 12f * u)
                close()
            }
            drawPath(tri, p.accent)
        }
        rotate(-turn, c) {
            ring(c, r, 72, s.rings, p.dim, 3f * u)
            // Halfway up the sky.
            ring(c, r * 0.5f, 36, s.rings, p.dim.copy(alpha = 0.55f), 2.2f * u)
            listOf("N" to 0f, "E" to 90f, "S" to 180f, "W" to 270f).forEach { (t, a) ->
                label(tm, t, letter.copy(color = if (t == "N") p.accent else p.muted), polar(c, r + 15f * u, a), upright = turn)
            }
            track.forEachIndexed { i, spot ->
                drawCircle(if (i < done) p.accent else p.muted.copy(alpha = 0.55f), 1.9f * u, place(spot))
            }
            if (track.isNotEmpty()) {
                drawCircle(p.fg, 4f * u, place(track.first()))
                drawCircle(p.fg, 4f * u, place(track.last()))
            }
            if (moon != null && moon.altitude > 0.0) {
                val m = place(moon)
                drawCircle(p.bg, 6.5f * u, m)
                drawCircle(p.fg, 6.5f * u, m, style = Stroke(2f * u))
            }
            if (sun.altitude > -0.83) {
                val at = place(sun)
                drawCircle(p.accent.copy(alpha = 0.2f), 17f * u, at)
                drawCircle(p.accent, 8.5f * u, at)
            }
        }
        drawCircle(p.muted, 2.5f * u, c)
    }
}

/** The moon as it looks tonight. [lit] runs from 0 (new) to 1 (full). */
@Composable
fun MoonFace(lit: Float, waxing: Boolean, southern: Boolean, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Canvas(modifier.aspectRatio(1f)) {
        val c = center
        val r = size.minDimension / 2f - 1.dp.toPx()
        drawCircle(p.raise, r, c)
        // Seen from the north the growing moon is lit on the right; from the south, on the left.
        val litOnRight = waxing != southern
        val k = (1f - 2f * lit.coerceIn(0f, 1f))
        val half = r * kotlin.math.abs(k)
        val shape = Path().apply {
            moveTo(c.x, c.y - r)
            arcTo(androidx.compose.ui.geometry.Rect(c.x - r, c.y - r, c.x + r, c.y + r), -90f, 180f, false)
            if (half > 0.5f) {
                arcTo(androidx.compose.ui.geometry.Rect(c.x - half, c.y - r, c.x + half, c.y + r), 90f, if (k > 0f) -180f else 180f, false)
            }
            close()
        }
        if (litOnRight) {
            drawPath(shape, p.fg)
        } else {
            scale(-1f, 1f, c) { drawPath(shape, p.fg) }
        }
        drawCircle(p.line, r, c, style = Stroke(1.dp.toPx()))
    }
}

// ---------------------------------------------------------------- trail

/** A place to draw on the trail: metres east and north of wherever the drawing is centred. */
class TrailMark(val east: Float, val north: Float, val name: String)

/**
 * The trail as a line of dots, north up, scaled to fit. No map underneath: just the shape of
 * the walk, where it began, where you are, and the spots you saved, with a bar to judge distance.
 */
@Composable
fun TrailPlot(
    trail: List<Offset>,
    here: Offset?,
    heading: Float?,
    spots: List<TrailMark>,
    modifier: Modifier = Modifier,
) {
    val s = LocalStyle.current
    val p = LocalPalette.current
    val tm = rememberTextMeasurer()
    val dots = s.numerals == Numerals.DOTS
    Canvas(modifier) {
        val u = 1.dp.toPx()
        val pad = 34f * u
        val all = trail + listOfNotNull(here) + spots.map { Offset(it.east, it.north) }
        val minE = all.minOfOrNull { it.x } ?: 0f
        val maxE = all.maxOfOrNull { it.x } ?: 0f
        val minN = all.minOfOrNull { it.y } ?: 0f
        val maxN = all.maxOfOrNull { it.y } ?: 0f
        // Never zoom in closer than a 60 m window: standing still, GPS wobble would fill the screen.
        val spanE = (maxE - minE).coerceAtLeast(60f)
        val spanN = (maxN - minN).coerceAtLeast(60f)
        val perMetre = min((size.width - 2 * pad) / spanE, (size.height - 2 * pad) / spanN)
        val midE = (minE + maxE) / 2f
        val midN = (minN + maxN) / 2f
        fun at(m: Offset) = Offset(size.width / 2f + (m.x - midE) * perMetre, size.height / 2f - (m.y - midN) * perMetre)

        val small = TextStyle(fontFamily = MonoFamily, fontWeight = FontWeight.Medium, fontSize = 9.5.sp, color = p.muted, letterSpacing = 1.2.sp)

        // A faint field of dots, one every 16 dp, so the trail sits on something.
        val gap = 16f * u
        var gy = gap / 2f
        while (gy < size.height) {
            var gx = gap / 2f
            while (gx < size.width) {
                drawCircle(p.dim.copy(alpha = 0.45f), 0.8f * u, Offset(gx, gy))
                gx += gap
            }
            gy += gap
        }

        // The trail, as evenly spaced dots however fast you walked.
        if (trail.size == 1) drawCircle(p.accent, 2.4f * u, at(trail[0]))
        var carry = 0f
        val every = 7f * u
        for (i in 1 until trail.size) {
            val a = at(trail[i - 1])
            val b = at(trail[i])
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = kotlin.math.sqrt(dx * dx + dy * dy)
            if (len <= 0f) continue
            var t = carry
            while (t <= len) {
                drawCircle(p.accent, 2.2f * u, Offset(a.x + dx * t / len, a.y + dy * t / len))
                t += every
            }
            carry = t - len
        }

        for (spot in spots) {
            val pt = at(Offset(spot.east, spot.north))
            drawCircle(p.bg, 4.5f * u, pt)
            drawCircle(p.fg, 4.5f * u, pt, style = Stroke(1.6f * u))
            label(tm, spot.name.uppercase().take(14), small.copy(color = p.fg), pt + Offset(0f, 13f * u))
        }

        trail.firstOrNull()?.let { first ->
            val pt = at(first)
            val h = 5.5f * u
            drawRect(p.bg, topLeft = pt - Offset(h, h), size = androidx.compose.ui.geometry.Size(2 * h, 2 * h))
            drawRect(p.fg, topLeft = pt - Offset(h, h), size = androidx.compose.ui.geometry.Size(2 * h, 2 * h), style = Stroke(1.8f * u))
            label(tm, "START", small.copy(color = p.fg), pt - Offset(0f, 15f * u))
        }

        if (here != null) {
            val pt = at(here)
            drawCircle(p.accent.copy(alpha = 0.2f), 15f * u, pt)
            if (heading != null) {
                // A small wedge on the side you are facing.
                val tip = polar(pt, 19f * u, heading)
                val left = polar(pt, 10f * u, heading - 28f)
                val right = polar(pt, 10f * u, heading + 28f)
                drawPath(Path().apply { moveTo(tip.x, tip.y); lineTo(left.x, left.y); lineTo(right.x, right.y); close() }, p.accent)
            }
            drawCircle(p.accent, 6.5f * u, pt)
        }

        // North, and a bar a round number of metres long.
        val north = TextStyle(fontFamily = if (dots) DotoFamily else GeistFamily, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = p.accent)
        label(tm, "N", north, Offset(size.width - 16f * u, 16f * u))
        val steps = listOf(10f, 20f, 50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f, 20000f, 50000f)
        val bar = steps.lastOrNull { it * perMetre <= size.width * 0.3f } ?: steps.first()
        val barPx = bar * perMetre
        val y = size.height - 14f * u
        dottedLine(Offset(12f * u, y), Offset(12f * u + barPx, y), p.fg, 1.3f * u, 5f * u)
        val text = if (bar >= 1000f) "${(bar / 1000f).roundToInt()} KM" else "${bar.roundToInt()} M"
        val layout = tm.measure(text, small.copy(color = p.fg))
        drawText(layout, topLeft = Offset(12f * u + barPx + 8f * u, y - layout.size.height / 2f))
    }
}
