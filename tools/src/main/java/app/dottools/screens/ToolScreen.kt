package app.dottools.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.dottools.data.ToolId
import app.dottools.tools.ToolContent
import app.dottools.tools.ToolEnv
import app.dottools.ui.FullScreenOverlayHost
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.ImmersiveSystemBars
import app.dottools.ui.LocalFullScreenOverlay
import app.dottools.ui.LocalPalette
import app.dottools.ui.LocalStyle
import app.dottools.ui.ScreenHeader
import app.dottools.ui.SmallCorner
import app.dottools.ui.Touch
import app.dottools.ui.isTonal
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val ImmersiveTools = setOf(ToolId.RULER, ToolId.LEVEL, ToolId.COMPASS, ToolId.SUN, ToolId.TRAIL)

@Composable
fun ToolScreen(id: ToolId, onBack: () -> Unit, requestPermissions: (Array<String>) -> Unit) {
    val p = LocalPalette.current
    val style = LocalStyle.current
    val view = LocalView.current
    val immersive = style.fullScreenTools && id in ImmersiveTools
    val overlayHost = remember(id) { FullScreenOverlayHost() }
    var touchLocked by remember(id) { mutableStateOf(false) }

    if (immersive) ImmersiveSystemBars(active = true)
    // Intercept accidental Back gesture while Instrument Touch Lock is engaged.
    BackHandler(enabled = touchLocked) {
        Haptics.play(view, Touch.REJECT)
    }

    CompositionLocalProvider(LocalFullScreenOverlay provides overlayHost) {
        Box(Modifier.fillMaxSize().background(p.bg)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (immersive) Modifier.displayCutoutPadding()
                        else Modifier.statusBarsPadding().navigationBarsPadding(),
                    ),
            ) {
                ScreenHeader(
                    title = id.title,
                    onBack = onBack,
                    dimLeading = touchLocked,
                    trailing = {
                        InstrumentLockDot(
                            locked = touchLocked,
                            onLock = {
                                Haptics.play(view, Touch.CONFIRM)
                                touchLocked = true
                            },
                            onUnlock = {
                                Haptics.play(view, Touch.CONFIRM)
                                touchLocked = false
                            },
                        )
                    },
                )
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    ToolContent(id, ToolEnv(compact = false, edgeOnRight = false, requestPermissions = requestPermissions))
                    if (touchLocked) {
                        // Transparent pointer-consuming guard: keeps sensors/flash/strobe live while blocking stray touches.
                        Box(
                            Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        while (true) {
                                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                                            ev.changes.forEach { it.consume() }
                                            if (ev.changes.none { it.pressed }) break
                                        }
                                    }
                                },
                        )
                    }
                }
            }
            overlayHost.content?.invoke()
        }
    }
}

/**
 * Quiet 44.dp Lock dot in ScreenHeader's trailing slot.
 * - Tap when unlocked -> engages Instrument Touch Lock immediately (Feel.FULL).
 * - Hold 600 ms when locked -> fills a 12-dot circular progress ring and snaps open (Feel.FULL).
 */
@Composable
private fun InstrumentLockDot(
    locked: Boolean,
    onLock: () -> Unit,
    onUnlock: () -> Unit,
) {
    val p = LocalPalette.current
    val view = LocalView.current
    val tonal = isTonal()
    val shape = if (tonal) CircleShape else SmallCorner
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    val curLocked by rememberUpdatedState(locked)
    val curOnLock by rememberUpdatedState(onLock)
    val curOnUnlock by rememberUpdatedState(onUnlock)

    val nothingRed = Color(0xFFD71921)
    val tint by animateColorAsState(
        targetValue = if (locked) nothingRed else Color(0xFF6E6E74),
        animationSpec = tween(180),
        label = "lockTint",
    )
    val bg by animateColorAsState(
        targetValue = if (locked) nothingRed.copy(alpha = 0.14f) else if (tonal) p.raise else p.surface,
        animationSpec = tween(180),
        label = "lockBg",
    )

    Box(
        Modifier
            .size(44.dp)
            .clip(shape)
            .background(bg)
            .then(if (tonal) Modifier else Modifier.border(1.dp, if (locked) nothingRed.copy(alpha = 0.55f) else p.line, shape))
            .semantics {
                contentDescription = if (locked) "Touch locked. Hold to unlock" else "Lock instrument touch"
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    if (!curLocked) {
                        val up = waitForUpOrCancellation()
                        if (up != null) {
                            curOnLock()
                        }
                    } else {
                        Haptics.play(view, Touch.TICK)
                        val holdJob = scope.launch {
                            progress.snapTo(0f)
                            progress.animateTo(1f, tween(durationMillis = 600, easing = LinearEasing))
                            curOnUnlock()
                            progress.snapTo(0f)
                        }
                        waitForUpOrCancellation()
                        if (holdJob.isActive) {
                            holdJob.cancel()
                            scope.launch { progress.animateTo(0f, tween(140)) }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val frac = progress.value
        if (locked && frac > 0.01f) {
            Canvas(Modifier.fillMaxSize()) {
                val dots = 12
                val lit = (frac * dots).roundToInt().coerceIn(0, dots)
                val r = size.minDimension * 0.41f
                val c = center
                for (i in 0 until dots) {
                    val a = (i * 360.0 / dots - 90.0) * (PI / 180.0)
                    val pt = Offset(c.x + (cos(a) * r).toFloat(), c.y + (sin(a) * r).toFloat())
                    val on = i < lit
                    drawCircle(
                        color = if (on) nothingRed else nothingRed.copy(alpha = 0.22f),
                        radius = if (on) 1.7.dp.toPx() else 1.1.dp.toPx(),
                        center = pt,
                    )
                }
            }
        }
        Icon(
            imageVector = if (locked) Icons.Lock else Icons.Unlock,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}
