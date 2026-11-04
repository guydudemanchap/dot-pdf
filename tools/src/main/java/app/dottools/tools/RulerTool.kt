package app.dottools.tools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Rings
import app.dottools.data.Settings
import app.dottools.ui.Body
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.LocalStyle
import app.dottools.ui.Num
import app.dottools.ui.Segmented
import app.dottools.ui.Touch
import app.dottools.ui.numStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Width of any bank, ID or loyalty card (ISO/IEC 7810 ID-1). */
private const val CARD_MM = 85.6f

@Composable
fun RulerTool(env: ToolEnv) {
    val p = LocalPalette.current
    val s = LocalStyle.current
    val view = LocalView.current
    val metrics = LocalContext.current.resources.displayMetrics
    val scale by Settings.rulerScale.collectAsState()
    val inches by Settings.rulerInches.collectAsState()
    val pxPerMm = metrics.ydpi / 25.4f * scale
    val pxPerInch = metrics.ydpi * scale
    var lengthPx by rememberSaveable { mutableFloatStateOf(metrics.ydpi / 25.4f * 40f) }
    var calibrating by remember { mutableStateOf(false) }
    val tm = rememberTextMeasurer()
    val numberStyle = numStyle(13.sp)

    val mm = lengthPx / pxPerMm
    val step = if (inches) (lengthPx / (pxPerInch / 16f)).roundToInt() else mm.roundToInt()
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(step) {
        if (first[0]) {
            first[0] = false
        } else {
            val major = if (inches) step % 16 == 0 else step % 10 == 0
            Haptics.play(view, if (major) Touch.DETENT else Touch.TICK)
        }
    }

    val right = env.edgeOnRight
    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(pxPerMm) {
                    val top = 10.dp.toPx()
                    fun set(y: Float) {
                        lengthPx = (y - top).coerceIn(0f, size.height - top - 4.dp.toPx())
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        set(down.position.y)
                        down.consume()
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            set(c.position.y)
                            c.consume()
                        }
                    }
                },
        ) {
            val top = 10.dp.toPx()
            val x0 = if (right) size.width else 0f
            val dir = if (right) -1f else 1f
            val unit = if (inches) pxPerInch / 16f else pxPerMm
            val count = ((size.height - top) / unit).toInt()
            drawRect(p.accent.copy(alpha = 0.08f), topLeft = Offset(0f, top), size = Size(size.width, lengthPx))
            for (i in 0..count) {
                val y = top + i * unit
                val major = if (inches) i % 16 == 0 else i % 10 == 0
                val mid = if (inches) i % 8 == 0 else i % 5 == 0
                val quarter = inches && i % 4 == 0
                if (s.rings == Rings.DOTS && !major) {
                    val r = when {
                        mid -> 2.4.dp.toPx()
                        quarter -> 1.9.dp.toPx()
                        else -> 1.3.dp.toPx()
                    }
                    drawCircle(if (mid) p.fg else p.muted, r, Offset(x0 + dir * 7.dp.toPx(), y))
                    if (mid) drawCircle(p.fg, 2.dp.toPx(), Offset(x0 + dir * 17.dp.toPx(), y))
                } else {
                    val len = when {
                        major -> 30.dp.toPx()
                        mid -> 18.dp.toPx()
                        quarter -> 13.dp.toPx()
                        else -> 9.dp.toPx()
                    }
                    drawLine(
                        if (major || mid) p.fg else p.muted,
                        Offset(x0, y), Offset(x0 + dir * len, y),
                        strokeWidth = if (major) 1.8.dp.toPx() else 1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                if (major) {
                    val n = i / (if (inches) 16 else 10)
                    val layout = tm.measure("$n", numberStyle)
                    val tx = if (right) x0 - 40.dp.toPx() - layout.size.width else x0 + 40.dp.toPx()
                    drawText(layout, topLeft = Offset(tx, y - layout.size.height / 2f))
                }
            }
            drawLine(p.accent.copy(alpha = 0.6f), Offset(0f, top), Offset(size.width, top), strokeWidth = 1.dp.toPx())
            val hy = top + lengthPx
            drawLine(p.accent, Offset(0f, hy), Offset(size.width, hy), strokeWidth = 2.dp.toPx())
            val kx = if (right) 30.dp.toPx() else size.width - 30.dp.toPx()
            drawCircle(p.accent, 14.dp.toPx(), Offset(kx, hy))
            drawLine(p.onAccent, Offset(kx - 6.dp.toPx(), hy - 2.5.dp.toPx()), Offset(kx + 6.dp.toPx(), hy - 2.5.dp.toPx()), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
            drawLine(p.onAccent, Offset(kx - 6.dp.toPx(), hy + 2.5.dp.toPx()), Offset(kx + 6.dp.toPx(), hy + 2.5.dp.toPx()), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
            if (calibrating) {
                val cardY = top + CARD_MM * pxPerMm
                var x = 0f
                while (x < size.width) {
                    drawCircle(p.fg, 1.6.dp.toPx(), Offset(x, cardY))
                    x += 7.dp.toPx()
                }
            }
        }

        val value = if (inches) mm / 25.4f else mm
        val text = if (inches) String.format(Locale.US, "%.2f", value) else mm.roundToInt().toString()
        val secondary = if (inches) "${mm.roundToInt()} MM" else "${one(mm / 10f)} CM · ${String.format(Locale.US, "%.2f", mm / 25.4f)} IN"
        Column(
            Modifier
                .align(if (env.compact) Alignment.Center else Alignment.TopCenter)
                .padding(top = if (env.compact) 0.dp else 120.dp)
                .padding(start = if (right) 0.dp else 64.dp, end = if (right) 64.dp else 0.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Num(text, if (env.compact) 52.sp else 104.sp)
                Spacer(Modifier.width(8.dp))
                Label(if (inches) "IN" else "MM", Modifier.padding(bottom = if (env.compact) 8.dp else 16.dp), size = 14.sp)
            }
            Label(secondary)
        }

        if (!env.compact) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = if (right) 16.dp else 72.dp, end = if (right) 72.dp else 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (calibrating) {
                    Card {
                        Body("Put a bank or ID card on the screen against the edge, starting at the top line. Nudge until the dotted line meets the card's end.", size = 14.sp)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DotButton("Shorter", Modifier.weight(1f), icon = Icons.Minus, touch = Touch.TICK) { Settings.setRulerScale((scale - 0.002f).coerceIn(0.85f, 1.15f)) }
                        DotButton("Longer", Modifier.weight(1f), icon = Icons.Plus, touch = Touch.TICK) { Settings.setRulerScale((scale + 0.002f).coerceIn(0.85f, 1.15f)) }
                        DotButton("Done", primary = true, touch = Touch.CONFIRM) { calibrating = false }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Segmented(listOf(false to "mm", true to "inch"), inches, Modifier.weight(1f)) { Settings.setRulerInches(it) }
                        DotButton("Calibrate") { calibrating = true }
                    }
                }
            }
        } else {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp, start = if (right) 0.dp else 56.dp, end = if (right) 56.dp else 0.dp)) {
                Segmented(listOf(false to "mm", true to "in"), inches, Modifier.width(140.dp)) { Settings.setRulerInches(it) }
            }
        }
    }
}
