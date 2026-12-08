package app.dottools.tools

import android.Manifest
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.core.TimeText
import app.dottools.data.Rings
import app.dottools.engine.CountdownTimer
import app.dottools.engine.CountdownTimer.Phase
import app.dottools.sensors.PermissionTick
import app.dottools.ui.Haptics
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.LocalStyle
import app.dottools.ui.Segmented
import app.dottools.ui.Touch
import app.dottools.ui.numStyle
import java.text.DateFormat
import java.util.Date

private enum class DialUnit { MIN, SEC }

@Composable
private fun rememberWallClock(ticking: Boolean): Long {
    val now by produceState(System.currentTimeMillis(), ticking) {
        value = System.currentTimeMillis()
        while (ticking) {
            withFrameMillis { }
            value = System.currentTimeMillis()
        }
    }
    return now
}

/**
 * Turn the ring to set it (a click a minute, firmer every five; tap the middle to set seconds),
 * or pick a preset. The ring drains as time runs out, and it rings even if Dot Tools is closed.
 */
@Composable
fun TimerTool(env: ToolEnv) {
    val p = LocalPalette.current
    val view = LocalView.current
    val context = LocalContext.current
    val s by CountdownTimer.state.collectAsState()
    val ticking = s.phase == Phase.RUNNING
    val now = rememberWallClock(ticking)
    val left = s.left(now)
    var unit by rememberSaveable { mutableStateOf(DialUnit.MIN) }
    val notifOk = remember(PermissionTick.value) { CountdownTimer.notificationsAllowed(context) }

    var zeroPulse by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // If the screen sees the end before the alarm arrives, ring now. Ringing twice is harmless.
    LaunchedEffect(s.phase, left <= 0L) {
        if (s.phase == Phase.RUNNING && left <= 0L) {
            zeroPulse++
            CountdownTimer.ring(context)
            Haptics.play(view, Touch.CONFIRM)
        }
    }
    if (s.phase == Phase.RINGING && !notifOk) LocalAlarm()

    fun turn(d: Int) {
        val st = CountdownTimer.state.value
        if (st.phase != Phase.IDLE) return
        val stepMs = if (unit == DialUnit.MIN) 60_000L else 1_000L
        val next = (st.duration + d * stepMs).coerceIn(0L, 24 * 3_600_000L)
        if (next == st.duration) {
            Haptics.play(view, Touch.REJECT)
            return
        }
        CountdownTimer.setDuration(context, next)
        val count = if (unit == DialUnit.MIN) next / 60_000L else (next / 1000L) % 60
        Haptics.play(view, if (count % 5 == 0L) Touch.DETENT else Touch.TICK)
    }

    fun start() {
        val ask = env.requestPermissions
        if (Build.VERSION.SDK_INT >= 33 && !notifOk && ask != null && CountdownTimer.shouldAskForNotifications(context)) {
            CountdownTimer.markAskedForNotifications(context)
            ask(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
        if (CountdownTimer.start(context)) Haptics.play(view, Touch.CONFIRM) else Haptics.play(view, Touch.REJECT)
    }

    val compact = env.compact
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val roomy = !compact || maxHeight > 520.dp
        Column(
            Modifier.fillMaxSize().padding(horizontal = if (compact) 14.dp else 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!compact && s.phase == Phase.IDLE) {
                Segmented(listOf(DialUnit.MIN to "Turn for minutes", DialUnit.SEC to "Turn for seconds"), unit, Modifier.fillMaxWidth()) { unit = it }
            }
            Box(
                Modifier
                    .then(if (roomy) Modifier.fillMaxWidth(if (compact) 0.92f else 0.86f) else Modifier.weight(1f))
                    .aspectRatio(1f, matchHeightConstraintsFirst = !roomy)
                    .rotary(Unit, 6f, onTapCenter = {
                        if (CountdownTimer.state.value.phase == Phase.IDLE) {
                            unit = if (unit == DialUnit.MIN) DialUnit.SEC else DialUnit.MIN
                            Haptics.play(view, Touch.DETENT)
                        }
                    }) { turn(it) },
                contentAlignment = Alignment.Center,
            ) {
                TimerRing(s, left, unit, Modifier.fillMaxSize())
                app.dottools.ui.DotLockShockwave(trigger = zeroPulse, modifier = Modifier.matchParentSize(), color = p.accent)
                Centre(s, left, unit, short = !compact)
            }

            Controls(s, compact, ::start)

            if (s.phase == Phase.IDLE) {
                Presets()
                if (!notifOk) {
                    Label(
                        if (env.requestPermissions != null) "NOTIFICATIONS ARE OFF · IT CAN ONLY RING WHILE DOT TOOLS IS OPEN" else "ALLOW NOTIFICATIONS IN DOT TOOLS SO IT CAN RING ANYWHERE",
                        Modifier.fillMaxWidth(),
                        color = p.accent,
                        size = 9.sp,
                    )
                }
            }
            if (roomy) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun Centre(s: CountdownTimer.State, left: Long, unit: DialUnit, short: Boolean) {
    val p = LocalPalette.current
    val blink = rememberInfiniteTransition(label = "blink")
    val a by blink.animateFloat(1f, 0.35f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
    BoxWithConstraints(contentAlignment = Alignment.Center) {
        val d = maxWidth.value
        val big = (d * 0.19f).coerceIn(28f, 72f).sp
        val small = (d * 0.035f).coerceIn(8f, 11f).sp
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val text = when (s.phase) {
                Phase.IDLE -> TimeText.countdown(s.duration)
                Phase.RINGING -> "00:00"
                else -> TimeText.countdown(left)
            }
            val color = when (s.phase) {
                Phase.RINGING -> p.accent.copy(alpha = a)
                Phase.PAUSED -> p.fg.copy(alpha = a)
                Phase.IDLE -> if (s.duration == 0L) p.muted else p.fg
                Phase.RUNNING -> p.fg
            }
            Text(text, style = numStyle(big, color))
            Spacer(Modifier.height(4.dp))
            val note = when (s.phase) {
                Phase.IDLE -> when {
                    short -> "TURN THE RING"
                    unit == DialUnit.MIN -> "TURN FOR MINUTES · TAP FOR SECONDS"
                    else -> "TURN FOR SECONDS · TAP FOR MINUTES"
                }
                Phase.RUNNING -> "ENDS AT ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(s.endAt)).uppercase()}"
                Phase.PAUSED -> "PAUSED"
                Phase.RINGING -> "TIME'S UP"
            }
            if (s.phase == Phase.IDLE && !short) {
                // Two short lines fit a small dial; one long line would be cut off.
                Label(if (unit == DialUnit.MIN) "TURN FOR MINUTES" else "TURN FOR SECONDS", color = p.muted, size = small)
                Label(if (unit == DialUnit.MIN) "TAP FOR SECONDS" else "TAP FOR MINUTES", color = p.dim, size = small)
            } else {
                Label(note, color = if (s.phase == Phase.RINGING) p.accent else p.muted, size = small)
            }
        }
    }
}

/**
 * Sixty marks. While setting, they fill to the minutes (or seconds) you've chosen.
 * While running, they drain with the time left and a small dot sweeps the seconds.
 */
@Composable
private fun TimerRing(s: CountdownTimer.State, left: Long, unit: DialUnit, modifier: Modifier) {
    val p = LocalPalette.current
    val lines = LocalStyle.current.rings == Rings.LINES
    val pulse = rememberInfiniteTransition(label = "ring")
    val beat by pulse.animateFloat(0.35f, 1f, infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "beat")
    Canvas(modifier.semantics { contentDescription = "Timer ${TimeText.countdown(if (s.phase == Phase.IDLE) s.duration else left)}" }) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = minOf(size.width, size.height) / 2f - 8.dp.toPx()
        val lit: Int
        val headSecond: Float?
        when (s.phase) {
            Phase.IDLE -> {
                val units = if (unit == DialUnit.MIN) s.duration / 60_000L else s.duration / 1000L
                val rem = (units % 60L).toInt()
                lit = if (units > 0L && rem == 0) 60 else rem
                headSecond = null
            }
            Phase.RINGING -> {
                lit = 60
                headSecond = null
            }
            else -> {
                lit = kotlin.math.ceil(left.toDouble() / s.total * 60).toInt().coerceIn(0, 60)
                headSecond = ((left / 1000f) % 60f)
            }
        }
        for (i in 0 until 60) {
            val deg = i * 6f
            val big = i % 5 == 0
            val base = (if (big) 2.4f else 1.5f).dp.toPx()
            val on = i < lit
            val color = when {
                s.phase == Phase.RINGING -> p.accent.copy(alpha = beat)
                on && i == lit - 1 -> p.accent
                on -> p.fg.copy(alpha = 0.8f)
                else -> p.dim
            }
            mark(c, deg, r, if (on && i == lit - 1) base * 1.5f else base, color, lines)
        }
        if (s.phase == Phase.IDLE && lit == 0) drawCircle(p.accent, 3.dp.toPx(), polar(c, r, 0f))
        if (headSecond != null) drawCircle(p.muted, 2.dp.toPx(), polar(c, r * 0.86f, headSecond * 6f))
        // Whole hours, as dots under the time.
        val hours = ((if (s.phase == Phase.IDLE) s.duration else left) / 3_600_000L).toInt().coerceAtMost(12)
        for (h in 0 until hours) {
            val x = c.x + (h - (hours - 1) / 2f) * 9.dp.toPx()
            drawCircle(p.accent, 2.dp.toPx(), Offset(x, c.y + r * 0.52f))
        }
    }
}

@Composable
private fun Controls(s: CountdownTimer.State, compact: Boolean, start: () -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    val context = LocalContext.current
    val h = if (compact) 48.dp else 52.dp
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (s.phase) {
            Phase.IDLE -> PressKey(Modifier.weight(1f), "Start", height = h, filled = s.duration >= 1000L, enabled = s.duration >= 1000L, onClick = start) {
                Label("START", color = if (s.duration >= 1000L) p.onAccent else p.dim)
            }
            Phase.RUNNING, Phase.PAUSED -> {
                PressKey(Modifier.weight(1f), "Cancel", height = h, onClick = {
                    CountdownTimer.cancel(context)
                    Haptics.play(view, Touch.DETENT)
                }) { Label("CANCEL", color = p.fg) }
                val running = s.phase == Phase.RUNNING
                PressKey(Modifier.weight(1f), if (running) "Pause" else "Resume", height = h, filled = !running, onClick = {
                    if (CountdownTimer.state.value.phase == Phase.RUNNING) CountdownTimer.pause(context) else CountdownTimer.resume(context)
                    Haptics.play(view, Touch.DETENT)
                }) { Label(if (running) "PAUSE" else "RESUME", color = if (running) p.fg else p.onAccent) }
                PressKey(Modifier.width(if (compact) 64.dp else 76.dp), "Add a minute", height = h, onClick = { CountdownTimer.addMinute(context) }) {
                    Label("+1 MIN", color = p.fg, size = 10.sp)
                }
            }
            Phase.RINGING -> {
                PressKey(Modifier.weight(1f), "Stop", height = h, filled = true, onClick = {
                    CountdownTimer.cancel(context)
                    Haptics.play(view, Touch.DETENT)
                }) { Label("STOP", color = p.onAccent) }
                PressKey(Modifier.width(if (compact) 64.dp else 76.dp), "Add a minute", height = h, onClick = { CountdownTimer.addMinute(context) }) {
                    Label("+1 MIN", color = p.fg, size = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun Presets() {
    val p = LocalPalette.current
    val view = LocalView.current
    val context = LocalContext.current
    val s by CountdownTimer.state.collectAsState()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(1, 3, 5, 10, 15, 30).forEach { m ->
            val on = s.duration == m * 60_000L
            PressKey(Modifier.weight(1f), "$m minutes", height = 40.dp, filled = on, onClick = {
                CountdownTimer.setDuration(context, m * 60_000L)
                Haptics.play(view, Touch.DETENT)
            }) {
                Label("$m", color = if (on) p.onAccent else p.fg, size = 12.sp)
            }
        }
    }
}

/** Notifications are off, so ring from here while the timer is on screen. */
@Composable
private fun LocalAlarm() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val ring = try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            RingtoneManager.getRingtone(context, uri)?.apply {
                audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
        } catch (_: Exception) {
            null
        }
        onDispose {
            try {
                ring?.stop()
            } catch (_: Exception) {
            }
        }
    }
}
