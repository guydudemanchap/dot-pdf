package app.dottools.panel

import android.Manifest
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Settings
import app.dottools.data.Side
import app.dottools.data.ToolId
import app.dottools.core.Tick
import app.dottools.engine.Metronome
import app.dottools.sensors.Torch
import app.dottools.sensors.rememberGranted
import app.dottools.tools.ToolContent
import app.dottools.tools.ToolEnv
import app.dottools.ui.Body
import app.dottools.ui.DotButton
import app.dottools.ui.DotToolsTheme
import app.dottools.ui.Hairline
import app.dottools.ui.IconTap
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.SmallCorner
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** What the two overlay windows can ask the service to do. */
interface PanelActions {
    fun handleDown(y: Float)
    fun handleMove(y: Float)
    fun handleUp()
    fun tap()
    fun dragStart()
    fun drag(dx: Float)
    fun release(velocity: Float)
    fun longPress()
    fun panelDragStart()
    fun panelDrag(dxOutward: Float)
    fun panelRelease(velocityOutward: Float)
    fun close()
    fun pick(tool: ToolId)
    fun toggleSwitcher()
    fun openTool(tool: ToolId)
    fun openSettings()
    fun leave()
}

private val PanelShape = RoundedCornerShape(26.dp)
private val Pill = RoundedCornerShape(21.dp)

/**
 * The handle: a short column of dots on the edge. It rests half-seen, wakes the moment you touch it,
 * swells under your finger, and follows you as you pull the panel out.
 */
@Composable
fun HandleUi(state: PanelState, actions: PanelActions) {
    DotToolsTheme {
        val p = LocalPalette.current
        val cfg by Settings.panel.collectAsState()
        val torchOn by Torch.on.collectAsState()
        val right = cfg.side == Side.RIGHT
        val active = state.pressed || state.awake
        val rest by animateFloatAsState(
            if (active) 1f else cfg.idleAlpha,
            tween(if (active) 140 else 900, easing = FastOutSlowInEasing),
            label = "rest",
        )
        val swell by animateFloatAsState(if (state.pressed) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 520f), label = "swell")
        val tint by animateColorAsState(if (state.pressed || torchOn) p.accent else p.fg, tween(220), label = "tint")
        val pulse = remember { Animatable(0f) }
        LaunchedEffect(state.flash) {
            if (state.flash > 0) {
                pulse.snapTo(1f)
                pulse.animateTo(0f, tween(650))
            }
        }
        // While the metronome plays, the handle beats with it: a quiet way to see it's still on.
        val ticking by Metronome.running.collectAsState()
        val beatPulse by Metronome.pulse.collectAsState()
        val beat = remember { Animatable(0f) }
        LaunchedEffect(beatPulse.count) {
            if (ticking && beatPulse.beatInBar >= 0) {
                beat.snapTo(if (beatPulse.tick == Tick.SUB) 0.35f else if (beatPulse.tick == Tick.ACCENT) 1f else 0.7f)
                beat.animateTo(0f, tween(240))
            } else {
                beat.snapTo(0f)
            }
        }
        // Stay awake a moment after you let go, then fade back to resting.
        LaunchedEffect(state.pressed, state.shown) {
            if (!state.pressed && !state.shown) {
                delay(1400)
                state.awake = false
            }
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = "Dot Tools edge panel"
                    onClick {
                        actions.tap()
                        true
                    }
                }
                .pointerInput(right, cfg.holdForTorch) {
                    val inward = if (right) -1f else 1f
                    val hold = cfg.holdForTorch
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        actions.handleDown(down.position.y)
                        val tracker = VelocityTracker()
                        tracker.addPointerInputChange(down)
                        val slop = viewConfiguration.touchSlop * 0.5f
                        val longMs = viewConfiguration.longPressTimeoutMillis
                        var dragging = false
                        var held = false
                        var wandered = false
                        try {
                            while (true) {
                                val waitMs = longMs - (SystemClock.uptimeMillis() - down.uptimeMillis)
                                val event = if (hold && !dragging && !held && !wandered) {
                                    if (waitMs <= 0L) null else withTimeoutOrNull(waitMs) { awaitPointerEvent() }
                                } else {
                                    awaitPointerEvent()
                                }
                                if (event == null) {
                                    held = true
                                    actions.longPress()
                                    continue
                                }
                                val c = event.changes.firstOrNull { it.id == down.id } ?: break
                                tracker.addPointerInputChange(c)
                                if (!c.pressed) {
                                    when {
                                        dragging -> {
                                            // Count where the finger actually lifted, then how fast it was going.
                                            val dxEnd = (c.position.x - down.position.x) * inward
                                            actions.drag(dxEnd)
                                            actions.release(flingSpeed(tracker.calculateVelocity().x * inward, dxEnd, c.uptimeMillis - down.uptimeMillis))
                                        }
                                        !held && !wandered -> actions.tap()
                                    }
                                    break
                                }
                                actions.handleMove(c.position.y)
                                val dx = (c.position.x - down.position.x) * inward
                                val dy = c.position.y - down.position.y
                                if (!dragging && !held && !wandered) {
                                    if (dx > slop) {
                                        dragging = true
                                        actions.dragStart()
                                    } else if (abs(dy) > slop * 6f) {
                                        wandered = true
                                    }
                                }
                                if (dragging) actions.drag(dx)
                                c.consume()
                            }
                        } finally {
                            actions.handleUp()
                        }
                    }
                },
        ) {
            val open = state.progress.floatValue.coerceIn(0f, 1f)
            val b = beat.value
            val a = maxOf(rest, b * 0.9f) * (1f - open)
            if (a <= 0.01f) return@Canvas
            val base = cfg.thickness.dp.dp.toPx() / 2f
            val gap = base * 2f + 3.dp.toPx()
            val inset = 5.dp.toPx()
            val cx = if (right) size.width - inset - base else inset + base
            val count = maxOf(3, ((size.height - 6.dp.toPx()) / gap).toInt() + 1)
            val top = (size.height - (count - 1) * gap) / 2f
            val fy = state.fingerY
            val sigma = 22.dp.toPx()
            val dir = if (right) -1f else 1f
            val bump = pulse.value
            for (i in 0 until count) {
                val y = top + i * gap
                val t = i / (count - 1f)
                val taper = 0.55f + 0.45f * sin(t * PI.toFloat()).pow(0.4f)
                val near = if (fy >= 0f) exp(-((y - fy) / sigma).pow(2)) else 0f
                val grow = 1f + swell * (0.2f + 0.75f * near) + bump * 0.6f + b * 0.45f
                val color = if (b > 0.05f && !state.pressed) p.accent else tint
                drawCircle(color, base * taper * grow, Offset(cx + dir * swell * near * 5.dp.toPx(), y), alpha = a)
            }
        }
    }
}

/**
 * The panel window: a dimmed backdrop and one card that slides out of the edge.
 * A tool set to full height (the scale, by default) gets the whole height of the screen instead:
 * the card hugs the edge, the top bar folds away, and a small switcher floats in the corner.
 */
@Composable
fun PanelUi(state: PanelState, actions: PanelActions) {
    DotToolsTheme {
        val p = LocalPalette.current
        val cfg by Settings.panel.collectAsState()
        val density = LocalDensity.current
        val right = cfg.side == Side.RIGHT
        val safe = WindowInsets.safeDrawing.asPaddingValues()
        val tall = state.tool in cfg.tall
        var card by remember { mutableStateOf(Rect.Zero) }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .pointerInput(right) {
                    val outward = if (right) 1f else -1f
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val inCard = card.contains(down.position)
                        val tracker = VelocityTracker()
                        tracker.addPointerInputChange(down)
                        val slop = viewConfiguration.touchSlop
                        var dragging = false
                        var gaveUp = false
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            tracker.addPointerInputChange(c)
                            if (!c.pressed) {
                                when {
                                    dragging -> {
                                        val dxEnd = (c.position.x - down.position.x) * outward
                                        actions.panelDrag(dxEnd)
                                        actions.panelRelease(flingSpeed(tracker.calculateVelocity().x * outward, dxEnd, c.uptimeMillis - down.uptimeMillis))
                                    }
                                    !inCard && !gaveUp -> actions.close()
                                }
                                break
                            }
                            if (!dragging && !gaveUp) {
                                val dx = c.position.x - down.position.x
                                val dy = c.position.y - down.position.y
                                when {
                                    // A tool (a slider, the scale) took this touch. Leave it alone.
                                    c.isConsumed -> gaveUp = true
                                    abs(dx) > slop && abs(dx) > abs(dy) * 1.2f -> {
                                        dragging = true
                                        state.switcherOpen = false
                                        actions.panelDragStart()
                                    }
                                    abs(dy) > slop && inCard -> gaveUp = true
                                }
                            }
                            if (dragging) {
                                actions.panelDrag((c.position.x - down.position.x) * outward)
                                c.consume()
                            }
                        }
                    }
                },
        ) {
            val safeTop = maxOf(safe.calculateTopPadding(), 28.dp)
            val safeBottom = maxOf(safe.calculateBottomPadding(), 20.dp)
            val topGap = safeTop + 8.dp
            val bottomGap = safeBottom + 8.dp
            val w = minOf(cfg.width.dp, maxWidth - 20.dp).coerceAtLeast(200.dp)
            val normalH = minOf(cfg.height.dp, maxHeight - topGap - bottomGap).coerceAtLeast(220.dp)
            val normalY = clampDp(maxHeight * cfg.handleY - normalH / 2, topGap, maxHeight - bottomGap - normalH)

            // Moving between a normal tool and a full-height one is one continuous motion.
            val grow = spring<Dp>(dampingRatio = 0.86f, stiffness = 420f)
            val h by animateDpAsState(if (tall) maxHeight else normalH, grow, label = "h")
            val y by animateDpAsState(if (tall) 0.dp else normalY, grow, label = "y")
            // Paddings and corners can't go below zero, so these settle without overshoot.
            val settle = spring<Dp>(dampingRatio = 1f, stiffness = 420f)
            val margin by animateDpAsState(if (tall) 0.dp else 10.dp, settle, label = "margin")
            val edgeCornerRaw by animateDpAsState(if (tall) 0.dp else 26.dp, settle, label = "corner")
            val padTopRaw by animateDpAsState(if (tall) safeTop else 0.dp, settle, label = "padTop")
            val padBottomRaw by animateDpAsState(if (tall) safeBottom else 0.dp, settle, label = "padBottom")
            val edgeCorner = edgeCornerRaw.coerceAtLeast(0.dp)
            val padTop = padTopRaw.coerceAtLeast(0.dp)
            val padBottom = padBottomRaw.coerceAtLeast(0.dp)
            val shape = if (right) {
                RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp, topEnd = edgeCorner, bottomEnd = edgeCorner)
            } else {
                RoundedCornerShape(topStart = edgeCorner, bottomStart = edgeCorner, topEnd = 26.dp, bottomEnd = 26.dp)
            }
            val x = if (right) maxWidth - w - margin else margin
            val shift = with(density) { (w + 14.dp).toPx() } * (if (right) 1f else -1f)

            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = state.progress.floatValue.coerceIn(0f, 1f) }
                    .background(Color.Black.copy(alpha = 0.45f)),
            )
            Column(
                Modifier
                    .offset(x, y)
                    .size(w, h)
                    .onGloballyPositioned { card = it.boundsInRoot() }
                    .graphicsLayer {
                        val pr = state.progress.floatValue
                        val c = pr.coerceIn(0f, 1f)
                        translationX = (1f - pr) * shift
                        alpha = (c * 1.7f).coerceAtMost(1f)
                        val s = 0.94f + 0.06f * c
                        scaleX = s
                        scaleY = s
                        transformOrigin = TransformOrigin(if (right) 1f else 0f, 0.5f)
                    }
                    .clip(shape)
                    .background(p.bg)
                    .border(1.dp, p.line, shape)
                    .padding(top = padTop, bottom = padBottom),
            ) {
                AnimatedVisibility(
                    !tall,
                    enter = expandVertically(barSpec) + fadeIn(tween(200, delayMillis = 60)),
                    exit = shrinkVertically(barSpec) + fadeOut(tween(120)),
                ) {
                    Column {
                        TopBar(state, cfg.tools, actions)
                        Hairline()
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Crossfade(state.tool, animationSpec = tween(200), label = "tool") { t ->
                        PanelTool(t, right, t in cfg.tall, actions)
                    }
                    FloatingSwitcher(tall, right, state, cfg.tools, actions)
                    SwitcherOverlay(state, cfg.tools, actions)
                }
            }
        }
    }
}

/** The top bar folds without overshoot, so its height never dips below zero. */
private val barSpec = spring<androidx.compose.ui.unit.IntSize>(dampingRatio = 1f, stiffness = 420f)

private fun clampDp(v: Dp, lo: Dp, hi: Dp): Dp = if (hi < lo) lo else v.coerceIn(lo, hi)

/**
 * The speed of a swipe in px/s. If touch samples arrived bunched together (a busy frame), the
 * tracker can read zero for a real flick; then a quick swipe's average speed stands in for it.
 */
private fun flingSpeed(tracked: Float, distance: Float, durationMs: Long): Float {
    if (abs(tracked) > 50f || durationMs <= 0L || durationMs > 350L) return tracked
    return distance / durationMs * 1000f
}

/** Swipe along a switcher to step through your tools, one detent per tool. */
private fun Modifier.stepThrough(state: PanelState, tools: List<ToolId>, actions: PanelActions): Modifier =
    pointerInput(tools) {
        var acc = 0f
        detectHorizontalDragGestures(onDragStart = { acc = 0f }) { change, amount ->
            change.consume()
            acc += amount
            if (abs(acc) >= 40.dp.toPx() && tools.size > 1) {
                val dir = if (acc < 0f) 1 else -1
                acc = 0f
                val i = tools.indexOf(state.tool).coerceAtLeast(0)
                actions.pick(tools[(i + dir + tools.size) % tools.size])
            }
        }
    }

/**
 * The one button at the top. Tap it to pick a tool; swipe along it to step through them.
 * The dots show where you are in your list.
 */
@Composable
private fun TopBar(state: PanelState, tools: List<ToolId>, actions: PanelActions) {
    val p = LocalPalette.current
    val rot by animateFloatAsState(if (state.switcherOpen) 180f else 0f, spring(dampingRatio = 0.7f, stiffness = 600f), label = "chev")
    Row(
        Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .height(42.dp)
                .clip(Pill)
                .background(p.raise)
                .border(1.dp, if (state.switcherOpen) p.accent else p.line, Pill)
                .stepThrough(state, tools, actions)
                .semantics(mergeDescendants = true) { contentDescription = "${state.tool.title}. Choose another tool." }
                .clickable { actions.toggleSwitcher() }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.of(state.tool), null, tint = p.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Label(state.tool.title, Modifier.weight(1f), color = p.fg)
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                tools.forEach { t ->
                    val on = t == state.tool
                    Box(Modifier.size(if (on) 5.dp else 3.dp).clip(CircleShape).background(if (on) p.accent else p.dim))
                }
            }
            Spacer(Modifier.width(10.dp))
            Icon(Icons.Chevron, null, tint = p.muted, modifier = Modifier.size(16.dp).rotate(rot))
        }
    }
}

/**
 * For full-height tools: the same switcher shrunk to a small pill in the inner top corner,
 * clear of the scale's markings, so the tool keeps the whole height.
 */
@Composable
private fun BoxScope.FloatingSwitcher(visible: Boolean, right: Boolean, state: PanelState, tools: List<ToolId>, actions: PanelActions) {
    val p = LocalPalette.current
    AnimatedVisibility(
        visible && !state.switcherOpen,
        modifier = Modifier.align(if (right) Alignment.TopStart else Alignment.TopEnd).padding(10.dp),
        enter = fadeIn(tween(220, delayMillis = 120)) + scaleIn(tween(220, delayMillis = 120), initialScale = 0.8f),
        exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.8f),
    ) {
        Row(
            Modifier
                .height(40.dp)
                .clip(Pill)
                .background(p.raise.copy(alpha = 0.92f))
                .border(1.dp, p.line, Pill)
                .stepThrough(state, tools, actions)
                .semantics(mergeDescendants = true) { contentDescription = "${state.tool.title}. Choose another tool." }
                .clickable { actions.toggleSwitcher() }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.of(state.tool), null, tint = p.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Chevron, null, tint = p.muted, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun SwitcherOverlay(state: PanelState, tools: List<ToolId>, actions: PanelActions) {
    AnimatedVisibility(
        state.switcherOpen,
        enter = fadeIn(tween(160)) + slideInVertically(tween(220)) { -it / 12 },
        exit = fadeOut(tween(130)) + slideOutVertically(tween(160)) { -it / 12 },
    ) {
        ToolGrid(state, tools, actions)
    }
}

private enum class Extra(val title: String) { APP("App"), EDIT("Edit") }

/**
 * Drops over the tool, so choosing never pushes the tool around or takes room of its own.
 * Under the tools: open this one in the app, or edit the panel. How tall each tool is lives in settings.
 */
@Composable
private fun ToolGrid(state: PanelState, tools: List<ToolId>, actions: PanelActions) {
    val p = LocalPalette.current
    Column(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .pointerInput(Unit) { detectTapGestures { state.switcherOpen = false } }
            .verticalScroll(rememberScrollState())
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tools.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t ->
                    Tile(Icons.of(t), t.title, t == state.tool, Modifier.weight(1f)) { actions.pick(t) }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Extra.entries.forEach { e ->
                val icon = when (e) {
                    Extra.APP -> Icons.OpenOut
                    Extra.EDIT -> Icons.Panel
                }
                Tile(icon, e.title, selected = false, modifier = Modifier.weight(1f), quiet = true) {
                    when (e) {
                        Extra.APP -> actions.openTool(state.tool)
                        Extra.EDIT -> actions.openSettings()
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    selected: Boolean,
    modifier: Modifier,
    quiet: Boolean = false,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val fg = when {
        selected -> p.onAccent
        quiet -> p.muted
        else -> p.fg
    }
    Column(
        modifier
            .height(if (quiet) 52.dp else 64.dp)
            .clip(SmallCorner)
            .background(if (selected) p.accent else if (quiet) p.bg else p.surface)
            .border(1.dp, if (selected) p.accent else p.line, SmallCorner)
            .clickable(onClick = onClick)
            .padding(6.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(if (quiet) 18.dp else 20.dp))
        Spacer(Modifier.height(if (quiet) 4.dp else 6.dp))
        Label(title, color = fg, size = 9.sp)
    }
}

/** One tool, compact. GPS and sound can need the app opened once after a restart before they run here. */
@Composable
private fun PanelTool(t: ToolId, right: Boolean, tall: Boolean, actions: PanelActions) {
    val live by PanelService.liveTypes.collectAsState()
    val location = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    val mic = rememberGranted(Manifest.permission.RECORD_AUDIO)
    val asleep = Build.VERSION.SDK_INT >= 30 && when (t) {
        ToolId.GPS -> location && (live and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) == 0
        ToolId.SOUND, ToolId.TUNER -> mic && (live and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) == 0
        else -> false
    }
    if (asleep) {
        val p = LocalPalette.current
        Column(
            Modifier.fillMaxSize().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Body(
                "Open Dot Tools once since the phone restarted, and ${when (t) {
                    ToolId.GPS -> "the GPS"
                    ToolId.TUNER -> "the tuner"
                    else -> "the sound meter"
                }} will work here too.",
                color = p.muted, size = 14.sp,
            )
            DotButton("Open Dot Tools", primary = true) { actions.openTool(t) }
        }
        return
    }
    val env = remember(right, t) {
        ToolEnv(
            compact = true,
            edgeOnRight = right,
            requestPermissions = null,
            openInApp = { actions.openTool(t) },
            onLeave = { actions.leave() },
        )
    }
    // Full height: the floating switcher sits in the top corner, so leave it room.
    // The scale is the exception: its markings start at the top and its grips sit clear of the button.
    val clearance = if (tall && t != ToolId.RULER) 56.dp else 0.dp
    ToolContent(t, env, Modifier.padding(top = clearance))
}
