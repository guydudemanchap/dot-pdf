package app.dottools.tools

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.withFrameMillis
import app.dottools.core.TimeText
import app.dottools.data.Rings
import app.dottools.engine.Stopwatch
import app.dottools.ui.Hairline
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.LocalStyle
import app.dottools.ui.Touch
import app.dottools.ui.numStyle
import kotlinx.coroutines.launch

/** Elapsed time that redraws every frame while running, and stays still (cheap) when not. */
@Composable
private fun rememberUptime(running: Boolean): Long {
    val now by produceState(SystemClock.elapsedRealtime(), running) {
        value = SystemClock.elapsedRealtime()
        while (running) {
            withFrameMillis { }
            value = SystemClock.elapsedRealtime()
        }
    }
    return now
}

@Composable
fun StopwatchTool(env: ToolEnv) {
    val p = LocalPalette.current
    val view = LocalView.current
    val s by Stopwatch.state.collectAsState()
    val now = rememberUptime(s.running)
    val elapsed = s.elapsed(now)
    val (main, frac) = TimeText.stopwatch(elapsed)
    val lapStart = s.laps.lastOrNull() ?: 0L
    val compact = env.compact

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tall = maxHeight > 520.dp
        Column(
            Modifier.fillMaxSize().padding(horizontal = if (compact) 14.dp else 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .then(if (compact && !tall) Modifier.weight(1f) else Modifier.fillMaxWidth(if (compact) 0.92f else 0.86f))
                    .aspectRatio(1f, matchHeightConstraintsFirst = compact && !tall),
                contentAlignment = Alignment.Center,
            ) {
                SecondsRing(elapsed, s.running, Modifier.fillMaxSize())
                BoxWithConstraints(contentAlignment = Alignment.Center) {
                    val d = maxWidth.value
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(main, style = numStyle((d * 0.17f).coerceIn(26f, 64f).sp, if (s.idle) p.muted else p.fg))
                            Text(frac, style = numStyle((d * 0.09f).coerceIn(14f, 32f).sp, p.accent), modifier = Modifier.padding(start = 2.dp, bottom = 2.dp))
                        }
                        if (s.laps.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Label("LAP ${s.laps.size + 1} · ${TimeText.stopwatch(elapsed - lapStart).let { it.first + it.second }}", size = 10.sp)
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    s.running -> PressKey(Modifier.weight(1f), "Lap", height = 52.dp, onClick = {
                        Stopwatch.lap()
                        Haptics.play(view, Touch.CLICK)
                    }) { Label("LAP", color = p.fg) }
                    !s.idle -> HoldToReset(Modifier.weight(1f)) {
                        Stopwatch.reset()
                    }
                    else -> PressKey(Modifier.weight(1f), "Lap", height = 52.dp, enabled = false, onClick = {}) { Label("LAP", color = p.dim) }
                }
                PressKey(Modifier.weight(1f), if (s.running) "Pause" else "Start", height = 52.dp, filled = !s.running, onClick = {
                    if (Stopwatch.state.value.running) Stopwatch.pause() else Stopwatch.start()
                    Haptics.play(view, Touch.DETENT)
                }) {
                    Label(if (s.running) "PAUSE" else if (s.idle) "START" else "RESUME", color = if (s.running) p.fg else p.onAccent)
                }
            }

            if (s.laps.isNotEmpty() && (!compact || tall)) {
                Laps(s.laps, Modifier.fillMaxWidth().weight(1f))
            } else if (!compact) {
                Spacer(Modifier.weight(1f))
                Label("LAPS SHOW HERE · HOLD RESET TO CLEAR", Modifier.padding(bottom = 8.dp))
            }
        }
    }
}

/**
 * Sixty marks for the seconds of the current minute. They fill as the minute passes and
 * a bright head sweeps smoothly round.
 */
@Composable
private fun SecondsRing(elapsed: Long, running: Boolean, modifier: Modifier) {
    val p = LocalPalette.current
    val lines = LocalStyle.current.rings == Rings.LINES
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = minOf(size.width, size.height) / 2f - 8.dp.toPx()
        val secs = (elapsed % 60_000L) / 1000f
        val head = secs * 6f
        for (i in 0 until 60) {
            val deg = i * 6f
            val passed = i < secs.toInt()
            val big = i % 5 == 0
            val base = (if (big) 2.3f else 1.4f).dp.toPx()
            mark(c, deg, r, base, if (passed) p.fg.copy(alpha = 0.7f) else p.dim, lines)
        }
        if (elapsed > 0L || running) {
            drawCircle(p.accent, 4.dp.toPx(), polar(c, r, head))
        }
        // Minutes, as a dotted inner arc that fills once per hour.
        val minutes = ((elapsed / 60_000L) % 60).toInt()
        if (minutes > 0) {
            for (i in 0 until minutes) drawCircle(p.muted, 1.2.dp.toPx(), polar(c, r * 0.8f, i * 6f))
        }
    }
}

@Composable
private fun Laps(laps: List<Long>, modifier: Modifier) {
    val p = LocalPalette.current
    val lengths = remember(laps) { laps.mapIndexed { i, t -> t - if (i == 0) 0L else laps[i - 1] } }
    val extremes = remember(lengths) { TimeText.lapExtremes(lengths) }
    LazyColumn(modifier) {
        val rows = lengths.indices.reversed().toList()
        itemsIndexed(rows, key = { _, i -> i }) { n, i ->
            if (n > 0) Hairline()
            val tag = when (i) {
                extremes?.first -> "FASTEST"
                extremes?.second -> "SLOWEST"
                else -> ""
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Label("LAP ${(i + 1).toString().padStart(2, '0')}", Modifier.width(64.dp))
                Label(tag, Modifier.weight(1f), color = if (i == extremes?.first) p.accent else p.muted, size = 9.sp)
                val len = TimeText.stopwatch(lengths[i])
                Text(len.first + len.second, style = numStyle(16.sp, if (i == extremes?.first) p.accent else p.fg))
                Spacer(Modifier.width(14.dp))
                val at = TimeText.stopwatch(laps[i])
                Text(at.first + at.second, style = numStyle(13.sp, p.muted))
            }
        }
    }
}

/** Reset needs a hold: a ring fills, then it clears. No "are you sure?". */
@Composable
fun HoldToReset(modifier: Modifier = Modifier, label: String = "HOLD TO RESET", onReset: () -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val latestReset by androidx.compose.runtime.rememberUpdatedState(onReset)
    val progress = remember { Animatable(0f) }
    val tonal = app.dottools.ui.isTonal()
    val shape = if (tonal) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(12.dp)
    Box(
        modifier
            .height(52.dp)
            .clip(shape)
            .background(if (tonal) p.raise else p.surface)
            .then(if (tonal) Modifier else Modifier.border(1.dp, p.line, shape))
            .semantics { contentDescription = "Hold to reset" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    Haptics.play(view, Touch.TICK)
                    val job = scope.launch {
                        progress.snapTo(0f)
                        progress.animateTo(1f, tween(650))
                        latestReset()
                        Haptics.play(view, Touch.PRESS)
                    }
                    waitForUpOrCancellation()
                    if (progress.value < 1f) job.cancel()
                    scope.launch { progress.animateTo(0f, tween(180)) }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val v = progress.value
            if (v > 0f) drawRect(p.accent.copy(alpha = 0.22f), size = Size(size.width * v, size.height))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Reset, null, tint = p.fg, modifier = Modifier.padding(end = 8.dp).width(16.dp))
            Label(label, color = p.fg)
        }
    }
}
