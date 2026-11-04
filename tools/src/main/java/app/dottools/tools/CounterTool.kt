package app.dottools.tools

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Settings
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Segmented
import app.dottools.ui.Touch
import kotlinx.coroutines.launch

/** A tally counter that feels like a clicker. Tap anywhere on the number to count. */
@Composable
fun CounterTool(env: ToolEnv) {
    val p = LocalPalette.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val count by Settings.counter.collectAsState()
    val step by Settings.counterStep.collectAsState()
    val bump = remember { Animatable(1f) }
    val resetProgress = remember { Animatable(0f) }

    fun add(delta: Int) {
        val next = (count + delta).coerceAtLeast(0)
        if (next == count) {
            Haptics.play(view, Touch.REJECT)
            return
        }
        Settings.setCounter(next)
        Haptics.play(
            view,
            when {
                next % 100 == 0 -> Touch.CONFIRM
                next % 10 == 0 -> Touch.DETENT
                else -> Touch.TICK
            },
        )
        scope.launch {
            bump.snapTo(if (delta > 0) 1.06f else 0.95f)
            bump.animateTo(1f, tween(160))
        }
    }

    Column(
        Modifier.fillMaxSize().padding(if (env.compact) 12.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(p.surface)
                .border(1.dp, p.line, RoundedCornerShape(20.dp))
                .semantics {
                    contentDescription = "Count $count. Tap to add $step."
                    onClick { add(step); true }
                }
                .pointerInput(step) {
                    awaitEachGesture {
                        awaitFirstDown()
                        val up = waitForUpOrCancellation()
                        if (up != null) add(step)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Num("$count", if (env.compact) 72.sp else 140.sp, Modifier.scale(bump.value))
            Label("TAP TO ADD $step", Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp))
        }
        Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(p.raise)
                    .border(1.dp, p.line, RoundedCornerShape(12.dp))
                    .semantics { contentDescription = "Take away $step"; onClick { add(-step); true } }
                    .pointerInput(step) {
                        awaitEachGesture {
                            awaitFirstDown()
                            if (waitForUpOrCancellation() != null) add(-step)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Minus, null, tint = p.fg, modifier = Modifier.size(22.dp)) }
            if (!env.compact) {
                Segmented(listOf(1 to "+1", 5 to "+5", 10 to "+10"), step, Modifier.weight(1f)) { Settings.setCounterStep(it) }
            } else {
                Box(Modifier.weight(1f))
            }
            // Hold to reset: the ring fills, then it clears. No "are you sure?".
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(p.raise)
                    .border(1.dp, p.line, RoundedCornerShape(12.dp))
                    .semantics { contentDescription = "Hold to reset" }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown()
                            Haptics.play(view, Touch.TICK)
                            val job = scope.launch {
                                resetProgress.snapTo(0f)
                                resetProgress.animateTo(1f, tween(700))
                                Settings.setCounter(0)
                                Haptics.play(view, Touch.PRESS)
                            }
                            waitForUpOrCancellation()
                            if (resetProgress.value < 1f) job.cancel()
                            scope.launch { resetProgress.animateTo(0f, tween(200)) }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Reset, null, tint = p.fg, modifier = Modifier.size(20.dp))
                val prog = resetProgress.value
                Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                    if (prog > 0f) {
                        drawArc(p.accent, -90f, 360f * prog, false, style = Stroke(3.dp.toPx()), size = Size(size.width, size.height), topLeft = Offset.Zero)
                    }
                }
            }
        }
        if (!env.compact) Label("HOLD THE ROUND ARROW TO RESET", Modifier.align(Alignment.CenterHorizontally))
    }
}
