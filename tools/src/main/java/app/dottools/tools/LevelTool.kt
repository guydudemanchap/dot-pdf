package app.dottools.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.sensors.Tilt
import app.dottools.sensors.rememberTilt
import app.dottools.ui.DotButton
import app.dottools.ui.DotLockShockwave
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Segmented
import app.dottools.ui.Touch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

private fun nearestRight(angle: Float): Float = (angle / 90f).roundToInt() * 90f

@Composable
fun LevelTool(env: ToolEnv) {
    val p = LocalPalette.current
    val view = LocalView.current
    val live by rememberTilt()
    var mode by rememberSaveable { mutableIntStateOf(0) } // 0 flat, 1 edge
    var held by remember { mutableStateOf<Tilt?>(null) }
    var zeroX by rememberSaveable { mutableFloatStateOf(0f) }
    var zeroY by rememberSaveable { mutableFloatStateOf(0f) }
    var zeroEdge by rememberSaveable { mutableFloatStateOf(0f) }
    var lockPulse by remember { mutableIntStateOf(0) }
    val t = held ?: live

    val x = (t?.x ?: 0f) - zeroX
    val y = (t?.y ?: 0f) - zeroY
    val flatTotal = hypot(x, y)
    val roll = t?.roll ?: 0f
    val ref = nearestRight(roll)
    val edgeDev = roll - ref - zeroEdge
    val value = if (mode == 0) flatTotal else abs(edgeDev)
    val isLevel = if (mode == 0) flatTotal < 0.4f else abs(edgeDev) < 0.3f
    val debouncedLevelPulse = app.dottools.ui.rememberDebouncedPulse(isLevel && held == null)

    // A clear click when it locks level, and a soft tick for each degree on the way.
    LaunchedEffect(debouncedLevelPulse) {
        if (debouncedLevelPulse > 0) {
            lockPulse = debouncedLevelPulse
            Haptics.play(view, Touch.CONFIRM)
        }
    }
    val degreeBucket = if (value < 10f) floor(value).toInt() else 10
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(degreeBucket) { if (first[0]) first[0] = false else if (held == null && !isLevel) Haptics.play(view, Touch.TICK) }

    val readout = "${one(value)}°"
    val detail = if (mode == 0) {
        "X ${signed(x)}° · Y ${signed(y)}°"
    } else {
        if (abs(ref) % 180f == 0f) "LEVEL" else "PLUMB"
    }
    val bx = x
    val by = -y

    if (env.compact) {
        Column(Modifier.fillMaxSize().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (mode == 0) BubbleLevel(bx, by, isLevel, Modifier.fillMaxSize()) else EdgeLevel(edgeDev, isLevel, Modifier.fillMaxSize())
                DotLockShockwave(trigger = lockPulse, modifier = Modifier.fillMaxSize(), color = p.accent)
            }
            Num(readout, 44.sp, color = if (isLevel) p.accent else p.fg)
            Segmented(listOf(0 to "Flat", 1 to "Edge"), mode, Modifier.fillMaxWidth()) { mode = it }
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Segmented(listOf(0 to "Flat", 1 to "Edge"), mode, Modifier.fillMaxWidth()) { mode = it }
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            if (mode == 0) {
                BubbleLevel(bx, by, isLevel, Modifier.fillMaxWidth())
            } else {
                EdgeLevel(edgeDev, isLevel, Modifier.fillMaxWidth())
            }
            DotLockShockwave(trigger = lockPulse, modifier = Modifier.matchParentSize(), color = p.accent)
        }
        Num(readout, 80.sp, color = if (isLevel) p.accent else p.fg)
        Label(if (held != null) "HELD · $detail" else detail)
        Row(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotButton(
                if (held == null) "Hold" else "Release",
                Modifier.weight(1f),
                primary = held != null,
                icon = Icons.Hold,
            ) { held = if (held == null) live else null }
            DotButton("Set zero", Modifier.weight(1f), touch = Touch.CONFIRM) {
                val cur = live
                if (cur != null) {
                    if (mode == 0) {
                        zeroX = cur.x
                        zeroY = cur.y
                    } else {
                        zeroEdge = cur.roll - nearestRight(cur.roll)
                    }
                }
            }
            DotButton("Clear", touch = Touch.CLICK) {
                zeroX = 0f
                zeroY = 0f
                zeroEdge = 0f
            }
        }
    }
}
