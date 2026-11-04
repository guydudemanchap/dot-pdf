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
                        tracker.addPosition(down.uptimeMillis, down.position)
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
                                tracker.addPosition(c.uptimeMillis, c.position)
                                if (!c.pressed) {
                                    when {
                                        dragging -> actions.release(tracker.calculateVelocity().x * inward)
                                        !held && !wandered -> actions.tap()
                                    }
                                    break
                                }
                                actions.handleMove(c.position.y)
                                val dx = (c.position.x - down.position.x) * inward
                                val dy = c.position.y - down.position.y
                                if (!dragging && !held) {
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
            val a = rest * (1f - open)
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
                val grow = 1f + swell * (0.2f + 0.75f * near) + bump * 0.6f
                drawCircle(tint, base * taper * grow, Offset(cx + dir * swell * near * 5.dp.toPx(), y), alpha = a)
            }
        }
    }
}

/** The panel window: a dimmed backdrop and one card that slides out of the edge. */
@Composable
fun PanelUi(state: PanelState, actions: PanelActions) {
    DotToolsTheme {
        val p = LocalPalette.current
        val cfg by Settings.panel.collectAsState()
        val density = LocalDensity.current
        val right = cfg.side == Side.RIGHT
        val safe = WindowInsets.safeDrawing.asPaddingValues()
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
                        tracker.addPosition(down.uptimeMillis, down.position)
                        val slop = viewConfiguration.touchSlop
                        var dragging = false
                        var gaveUp = false
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            tracker.addPosition(c.uptimeMillis, c.position)
                            if (!c.pressed) {
                                when {
                                    dragging -> actions.panelRelease(tracker.calculateVelocity().x * outward)
                                    !inCard && !gaveUp -> actions.close()
                                }
                                break
                            }
                            if (!dragging && !gaveUp) {
                                val dx = c.position.x - down.position.x
                                val dy = c.position.y - down.position.y
                                when {
                                    // A tool (a slider, the ruler) took this touch. Leave it alone.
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
            val topGap = maxOf(safe.calculateTopPadding(), 28.dp) + 8.dp
            val bottomGap = maxOf(safe.calculateBottomPadding(), 20.dp) + 8.dp
            val w = minOf(cfg.width.dp, maxWidth - 20.dp).coerceAtLeast(200.dp)
            val h = minOf(cfg.height.dp, maxHeight - topGap - bottomGap).coerceAtLeast(220.dp)
            val y = clampDp(maxHeight * cfg.handleY - h / 2, topGap, maxHeight - bottomGap - h)
            val x = if (right) maxWidth - w - 10.dp else 10.dp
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
                    .clip(PanelShape)
                    .background(p.bg)
                    .border(1.dp, p.line, PanelShape),
            ) {
                TopBar(state, cfg.tools, actions)
                Hairline()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Crossfade(state.tool, animationSpec = tween(200), label = "tool") { t ->
                        PanelTool(t, right, actions)
                    }
                    SwitcherOverlay(state, cfg.tools, actions)
                }
            }
        }
    }
}

private fun clampDp(v: Dp, lo: Dp, hi: Dp): Dp = if (hi < lo) lo else v.coerceIn(lo, hi)

/**
 * The one button at the top. Tap it to pick a tool; swipe along it to step through them,
 * one detent per tool. The dots show where you are in your list.
 */
@Composable
private fun TopBar(state: PanelState, tools: List<ToolId>, actions: PanelActions) {
    val p = LocalPalette.current
    val rot by animateFloatAsState(if (state.switcherOpen) 180f else 0f, spring(dampingRatio = 0.7f, stiffness = 600f), label = "chev")
    Row(
        Modifier.fillMaxWidth().height(62.dp).padding(start = 10.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .height(42.dp)
                .clip(Pill)
                .background(p.raise)
                .border(1.dp, if (state.switcherOpen) p.accent else p.line, Pill)
                .pointerInput(tools) {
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
                .semantics(mergeDescendants = true) { contentDescription = "${state.tool.title}. Choose another tool." }
                .clickable { actions.toggleSwitcher() }
                .padding(horizontal = 12.dp),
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
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Chevron, null, tint = p.muted, modifier = Modifier.size(16.dp).rotate(rot))
        }
        Spacer(Modifier.width(8.dp))
        IconTap(Icons.OpenOut, "Open ${state.tool.title} in Dot Tools") { actions.openTool(state.tool) }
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

/** Drops over the tool, so choosing never pushes the tool around or takes room of its own. */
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
        val cells: List<ToolId?> = tools + listOf(null)
        cells.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t ->
                    Tile(t, t == state.tool, Modifier.weight(1f)) {
                        if (t == null) actions.openSettings() else actions.pick(t)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Tile(t: ToolId?, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val fg = when {
        selected -> p.onAccent
        t == null -> p.muted
        else -> p.fg
    }
    Column(
        modifier
            .height(64.dp)
            .clip(SmallCorner)
            .background(if (selected) p.accent else p.surface)
            .border(1.dp, if (selected) p.accent else p.line, SmallCorner)
            .clickable(onClick = onClick)
            .padding(6.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(if (t == null) Icons.Panel else Icons.of(t), null, tint = fg, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(6.dp))
        Label(t?.title ?: "Edit", color = fg, size = 9.sp)
    }
}

/** One tool, compact. GPS and sound can need the app opened once after a restart before they run here. */
@Composable
private fun PanelTool(t: ToolId, right: Boolean, actions: PanelActions) {
    val live by PanelService.liveTypes.collectAsState()
    val location = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    val mic = rememberGranted(Manifest.permission.RECORD_AUDIO)
    val asleep = Build.VERSION.SDK_INT >= 30 && when (t) {
        ToolId.GPS -> location && (live and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) == 0
        ToolId.SOUND -> mic && (live and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) == 0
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
                "Open Dot Tools once since the phone restarted, and ${if (t == ToolId.GPS) "the GPS" else "the sound meter"} will work here too.",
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
    ToolContent(t, env)
}
