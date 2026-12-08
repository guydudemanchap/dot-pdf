package app.dottools.panel

import android.Manifest
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.core.Tick
import app.dottools.data.PanelConfig
import app.dottools.data.QuickAction
import app.dottools.data.QuickSlot
import app.dottools.data.Settings
import app.dottools.data.Side
import app.dottools.data.ToolId
import app.dottools.engine.Metronome
import app.dottools.engine.SignalAudio
import app.dottools.sensors.LightOutput
import app.dottools.sensors.Torch
import app.dottools.sensors.rememberGranted
import app.dottools.tools.PowerTelemetry
import app.dottools.tools.ToolContent
import app.dottools.tools.ToolEnv
import app.dottools.tools.WeatherCache
import app.dottools.ui.DotButton
import app.dottools.ui.DotLockShockwave
import app.dottools.ui.DotToolsTheme
import app.dottools.ui.Hairline
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.SmallCorner
import app.dottools.ui.Touch
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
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
    fun setShelfMode(mode: ShelfMode)
    fun pick(tool: ToolId)
    fun toggleSwitcher()
    fun openTool(tool: ToolId)
    fun openSettings()
    fun launchDotPdfScan()
    fun leave()
}

private val Pill = RoundedCornerShape(21.dp)
private val CompactPillShape = RoundedCornerShape(30.dp)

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
                    contentDescription = "Dot Tools edge shelf"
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
 * Tasteful Two-State Nothing Side Edge Shelf with In-Place Customization.
 */
@Composable
fun PanelUi(state: PanelState, actions: PanelActions) {
    DotToolsTheme {
        val p = LocalPalette.current
        val cfg by Settings.panel.collectAsState()
        val density = LocalDensity.current
        val right = cfg.side == Side.RIGHT
        val safe = WindowInsets.safeDrawing.asPaddingValues()
        val tall = state.shelfMode == ShelfMode.TOOL && state.tool in cfg.tall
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

            val isCompact = state.shelfMode == ShelfMode.COMPACT
            val compactPicking = isCompact && state.editMode && state.editingSlotIndex != null
            val targetW = when {
                compactPicking -> minOf(248.dp, maxWidth - 20.dp)
                isCompact -> 62.dp
                else -> minOf(cfg.width.dp, maxWidth - 20.dp).coerceAtLeast(220.dp)
            }
            val compactSlotsH = (cfg.quickSlots.size.coerceIn(2, 5) * 54 + if (state.editMode) 96 else 56).dp
            val targetH = when {
                compactPicking -> minOf(350.dp, maxHeight - topGap - bottomGap)
                isCompact -> minOf(compactSlotsH, maxHeight - topGap - bottomGap)
                tall -> maxHeight
                else -> minOf(maxOf(cfg.height.dp, 400.dp), maxHeight - topGap - bottomGap).coerceAtLeast(240.dp)
            }
            val normalY = clampDp(maxHeight * cfg.handleY - targetH / 2, topGap, maxHeight - bottomGap - targetH)

            val grow = spring<Dp>(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
            val settle = spring<Dp>(dampingRatio = 1f, stiffness = 420f)
            val w by animateDpAsState(targetW, grow, label = "w")
            val h by animateDpAsState(targetH, grow, label = "h")
            val y by animateDpAsState(if (tall) 0.dp else normalY, grow, label = "y")
            val margin by animateDpAsState(if (tall) 0.dp else 10.dp, settle, label = "margin")
            val edgeCornerRaw by animateDpAsState(if (tall) 0.dp else if (isCompact && !compactPicking) 30.dp else 26.dp, settle, label = "corner")
            val padTopRaw by animateDpAsState(if (tall) safeTop else 0.dp, settle, label = "padTop")
            val padBottomRaw by animateDpAsState(if (tall) safeBottom else 0.dp, settle, label = "padBottom")
            val edgeCorner = edgeCornerRaw.coerceAtLeast(0.dp)
            val padTop = padTopRaw.coerceAtLeast(0.dp)
            val padBottom = padBottomRaw.coerceAtLeast(0.dp)

            val shape = if (isCompact && !compactPicking) {
                CompactPillShape
            } else if (right) {
                RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp, topEnd = edgeCorner, bottomEnd = edgeCorner)
            } else {
                RoundedCornerShape(topStart = edgeCorner, bottomStart = edgeCorner, topEnd = 26.dp, bottomEnd = 26.dp)
            }
            val x = if (right) maxWidth - w - margin else margin
            val shift = with(density) { (w + 16.dp).toPx() } * (if (right) 1f else -1f)

            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = state.progress.floatValue.coerceIn(0f, 1f) * if (isCompact && !compactPicking) 0.24f else 0.48f }
                    .background(Color.Black),
            )

            Box(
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
                    .background(if (isCompact && !compactPicking) Color.Black else p.bg)
                    .border(1.dp, if (state.editMode) p.accent.copy(alpha = 0.6f) else p.line.copy(alpha = 0.7f), shape)
                    .padding(top = padTop, bottom = padBottom),
            ) {
                AnimatedContent(
                    targetState = state.shelfMode,
                    transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                    label = "shelfMode",
                ) { mode ->
                    when (mode) {
                        ShelfMode.COMPACT -> CompactShelfPill(state, cfg, actions)
                        ShelfMode.EXPANDED -> ExpandedShelfDrawer(state, cfg, actions)
                        ShelfMode.TOOL -> ToolShelfView(state, cfg.tools, cfg.tall, right, actions)
                    }
                }
                DotLockShockwave(trigger = state.editSavedPulse, modifier = Modifier.fillMaxSize(), color = p.accent)
            }
        }
    }
}

@Composable
private fun rememberEditPulseAlpha(active: Boolean): Float {
    if (!active) return 0f
    val inf = rememberInfiniteTransition(label = "editPulse")
    val a by inf.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(580), RepeatMode.Reverse),
        label = "pulseAlpha",
    )
    return a
}

/**
 * State 1: Configurable 2..5 slot floating #000000 pill with long-press inline Edit Mode.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CompactShelfPill(state: PanelState, cfg: PanelConfig, actions: PanelActions) {
    val p = LocalPalette.current
    val view = LocalView.current
    val torchOn by Torch.on.collectAsState()
    val glyphOn by Torch.glyphOn.collectAsState()
    val lit = torchOn || glyphOn
    val audioMode by SignalAudio.activeMode.collectAsState()
    val pulseAlpha = rememberEditPulseAlpha(state.editMode)

    val scanMiss = remember { Animatable(0f) }
    LaunchedEffect(state.scanMissPulse) {
        if (state.scanMissPulse > 0) {
            scanMiss.snapTo(1f)
            scanMiss.animateTo(0f, tween(700))
        }
    }

    // Inline icon-only replacement picker when editing a compact slot
    val pickingIdx = state.editingSlotIndex
    if (state.editMode && pickingIdx != null) {
        SlotIconPicker(
            choices = QuickSlot.allChoices,
            selected = cfg.quickSlots.getOrNull(pickingIdx),
            canRemove = cfg.quickSlots.size > 2,
            onPick = { chosen ->
                Haptics.play(view, Touch.DETENT)
                Settings.updatePanel { c ->
                    val next = c.quickSlots.toMutableList()
                    if (pickingIdx in next.indices) next[pickingIdx] = chosen
                    c.copy(quickSlots = next)
                }
                state.editingSlotIndex = null
            },
            onRemove = {
                Haptics.play(view, Touch.TICK)
                Settings.updatePanel { c ->
                    val next = c.quickSlots.toMutableList()
                    if (pickingIdx in next.indices && next.size > 2) next.removeAt(pickingIdx)
                    c.copy(quickSlots = next)
                }
                state.editingSlotIndex = null
            },
            onCancel = { state.editingSlotIndex = null },
        )
        return
    }

    Column(
        Modifier.fillMaxSize().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        cfg.quickSlots.forEachIndexed { idx, slot ->
            val isActive = when (slot) {
                is QuickSlot.Tool -> when (slot.id) {
                    ToolId.TORCH -> lit
                    ToolId.WHISTLE -> audioMode == SignalAudio.Mode.RESCUE
                    else -> false
                }
                is QuickSlot.Action -> when (slot.action) {
                    QuickAction.BUZZER -> audioMode == SignalAudio.Mode.BUZZER
                    QuickAction.GLYPH -> glyphOn
                    QuickAction.SCAN -> scanMiss.value > 0.1f
                }
            }

            if (slot is QuickSlot.Tool && slot.id == ToolId.WHISTLE && !state.editMode) {
                // Dedicated Whistle: hold-to-blast, quick tap opens Whistle, long-press in edit mode swaps
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(if (isActive) p.accent else Color(0xFF141416))
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                val start = SystemClock.uptimeMillis()
                                Haptics.play(view, Touch.PRESS)
                                SignalAudio.startWhistle(SignalAudio.Mode.RESCUE)
                                waitForUpOrCancellation()
                                SignalAudio.stop()
                                if (SystemClock.uptimeMillis() - start < 240L) {
                                    actions.pick(ToolId.WHISTLE)
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Whistle, "Whistle", tint = if (isActive) Color.White else Color(0xFFF0F0F2), modifier = Modifier.size(20.dp))
                }
            } else {
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(if (isActive) p.accent else Color(0xFF141416))
                        .combinedClickable(
                            onLongClick = {
                                Haptics.play(view, Touch.PRESS)
                                state.editMode = true
                                state.editingSlotIndex = idx
                            },
                            onClick = {
                                if (state.editMode) {
                                    Haptics.play(view, Touch.TICK)
                                    state.editingSlotIndex = idx
                                } else {
                                    triggerQuickSlot(slot, view, actions)
                                }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.ofSlot(slot),
                        slot.title,
                        tint = if (isActive) Color.White else Color(0xFFF0F0F2),
                        modifier = Modifier.size(20.dp),
                    )
                    if (state.editMode) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(5.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(p.accent.copy(alpha = pulseAlpha)),
                        )
                    }
                }
            }
        }

        if (state.editMode) {
            // Minimal + / - / Save Check dots
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (cfg.quickSlots.size < 5) {
                    MiniCircleDot(Icons.Plus, Color(0xFF141416), Color(0xFFF0F0F2)) {
                        Haptics.play(view, Touch.DETENT)
                        val unused = QuickSlot.allChoices.firstOrNull { it !in cfg.quickSlots } ?: QuickSlot.Tool(ToolId.COMPASS)
                        Settings.updatePanel { c -> c.copy(quickSlots = (c.quickSlots + unused).take(5)) }
                    }
                }
                if (cfg.quickSlots.size > 2) {
                    MiniCircleDot(Icons.Minus, Color(0xFF141416), Color(0xFFF0F0F2)) {
                        Haptics.play(view, Touch.TICK)
                        Settings.updatePanel { c -> c.copy(quickSlots = c.quickSlots.dropLast(1)) }
                    }
                }
            }
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(p.accent)
                    .clickable {
                        Haptics.play(view, Touch.CONFIRM)
                        state.editMode = false
                        state.editingSlotIndex = null
                        state.editSavedPulse++
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Check, "Done", tint = Color.White, modifier = Modifier.size(16.dp))
            }
        } else {
            // Tactile Nothing Red expand dot (long-press also enters Edit Mode)
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .combinedClickable(
                        onLongClick = {
                            Haptics.play(view, Touch.PRESS)
                            state.editMode = true
                        },
                        onClick = { actions.setShelfMode(ShelfMode.EXPANDED) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(p.accent))
            }
        }
    }
}

private fun triggerQuickSlot(slot: QuickSlot, view: android.view.View, actions: PanelActions) {
    when (slot) {
        is QuickSlot.Tool -> when (slot.id) {
            ToolId.TORCH -> {
                Haptics.play(view, Touch.CLICK)
                Torch.toggle()
            }
            else -> {
                Haptics.play(view, Touch.DETENT)
                actions.pick(slot.id)
            }
        }
        is QuickSlot.Action -> when (slot.action) {
            QuickAction.SCAN -> actions.launchDotPdfScan()
            QuickAction.BUZZER -> {
                Haptics.play(view, Touch.CONFIRM)
                if (SignalAudio.activeMode.value == SignalAudio.Mode.BUZZER) SignalAudio.stop() else SignalAudio.startBuzzer()
            }
            QuickAction.GLYPH -> {
                Haptics.play(view, Touch.DETENT)
                if (Torch.output.value == LightOutput.FLASH) Torch.setOutput(LightOutput.GLYPH)
                Torch.toggle()
            }
        }
    }
}

@Composable
private fun MiniCircleDot(icon: ImageVector, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(13.dp))
    }
}

/**
 * Icon-only dot grid for replacing a Compact QuickSlot in place (zero prose).
 */
@Composable
private fun SlotIconPicker(
    choices: List<QuickSlot>,
    selected: QuickSlot?,
    canRemove: Boolean,
    onPick: (QuickSlot) -> Unit,
    onRemove: () -> Unit,
    onCancel: () -> Unit,
) {
    val p = LocalPalette.current
    Column(
        Modifier.fillMaxSize().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            if (canRemove) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(p.surface)
                        .clickable(onClick = onRemove),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Minus, "Remove", tint = p.accent, modifier = Modifier.size(14.dp))
                }
            } else {
                Spacer(Modifier.size(28.dp))
            }
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(p.accent)
                    .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Check, "Close", tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            choices.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { slot ->
                        val on = slot == selected
                        Box(
                            Modifier
                                .weight(1f)
                                .height(46.dp)
                                .clip(CircleShape)
                                .background(if (on) p.accent else p.surface)
                                .clickable { onPick(slot) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.ofSlot(slot), slot.title, tint = if (on) Color.White else p.fg, modifier = Modifier.size(19.dp))
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * State 2: Sleek Nothing hardware-module 2xN drawer with inline Edit Mode.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExpandedShelfDrawer(state: PanelState, cfg: PanelConfig, actions: PanelActions) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val pulseAlpha = rememberEditPulseAlpha(state.editMode)

    val zones by Torch.glyphZones.collectAsState()
    val glyphOn by Torch.glyphOn.collectAsState()
    val audioMode by SignalAudio.activeMode.collectAsState()
    val buzzerOn = audioMode == SignalAudio.Mode.BUZZER

    val powerW by produceState<Float?>(null) {
        while (true) {
            value = PowerTelemetry.sample(context).watts
            delay(1500L)
        }
    }
    val weather = remember { WeatherCache.load(context) }

    // Inline icon-only picker when swapping a pinned tool slot in Expanded Edit Mode
    val pickingToolIdx = state.editingSlotIndex
    if (state.editMode && pickingToolIdx != null) {
        ToolIconPicker(
            selected = cfg.tools.getOrNull(pickingToolIdx),
            canRemove = cfg.tools.size > 1,
            onPick = { chosen ->
                Haptics.play(view, Touch.DETENT)
                Settings.updatePanel { c ->
                    val next = c.tools.toMutableList()
                    if (pickingToolIdx in next.indices) {
                        val dup = next.indexOf(chosen)
                        if (dup >= 0 && dup != pickingToolIdx) {
                            next[dup] = next[pickingToolIdx]
                        }
                        next[pickingToolIdx] = chosen
                    } else if (chosen !in next) {
                        next.add(chosen)
                    }
                    c.copy(tools = next)
                }
                state.editingSlotIndex = null
            },
            onRemove = {
                Haptics.play(view, Touch.TICK)
                Settings.updatePanel { c ->
                    val next = c.tools.toMutableList()
                    if (pickingToolIdx in next.indices && next.size > 1) next.removeAt(pickingToolIdx)
                    c.copy(tools = next)
                }
                state.editingSlotIndex = null
            },
            onCancel = { state.editingSlotIndex = null },
        )
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header: Telemetry (if enabled) + Edit / Settings / Compact controls
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (cfg.showTelemetry) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val wText = powerW?.let { "${String.format(Locale.US, "%.1f", abs(it))}W" } ?: "—W"
                    Label(wText, color = p.fg, size = 11.sp)
                    Box(Modifier.size(4.dp).clip(CircleShape).background(p.accent))
                    val tText = weather?.let { "${it.tempC.roundToInt()}°C" } ?: "—°C"
                    Label(tText, color = p.muted, size = 11.sp)
                }
            } else {
                Box(Modifier.size(6.dp).clip(CircleShape).background(p.accent))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.editMode) {
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(p.accent)
                            .clickable {
                                Haptics.play(view, Touch.CONFIRM)
                                state.editMode = false
                                state.editingSlotIndex = null
                                state.editSavedPulse++
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Check, "Save", tint = Color.White, modifier = Modifier.size(14.dp))
                    }
                } else {
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(p.surface)
                            .clickable {
                                Haptics.play(view, Touch.PRESS)
                                state.editMode = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Edit, "Edit shelf", tint = p.muted, modifier = Modifier.size(13.dp))
                    }
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(p.surface)
                            .clickable { actions.openSettings() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Settings, "Shelf settings", tint = p.muted, modifier = Modifier.size(14.dp))
                    }
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(p.surface)
                            .clickable { actions.setShelfMode(ShelfMode.COMPACT) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Close, "Compact", tint = p.fg, modifier = Modifier.size(13.dp))
                    }
                }
            }
        }

        // 3 tiny live module pill-dots in Edit Mode (Telemetry / Glyph / Action Row)
        if (state.editMode) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ModulePillDot("TEL", cfg.showTelemetry, Modifier.weight(1f)) {
                    Haptics.play(view, Touch.DETENT)
                    Settings.updatePanel { it.copy(showTelemetry = !it.showTelemetry) }
                }
                ModulePillDot("GLYPH", cfg.showGlyphStrip, Modifier.weight(1f)) {
                    Haptics.play(view, Touch.DETENT)
                    Settings.updatePanel { it.copy(showGlyphStrip = !it.showGlyphStrip) }
                }
                ModulePillDot("ACT", cfg.showActionRow, Modifier.weight(1f)) {
                    Haptics.play(view, Touch.DETENT)
                    Settings.updatePanel { it.copy(showActionRow = !it.showActionRow) }
                }
            }
        }

        // Optional A1–A6 Phone (4a) Glyph Bar strip
        if (cfg.showGlyphStrip) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (i in 0 until 6) {
                    val lit = glyphOn && zones.getOrElse(i) { false }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (lit) p.fg else p.surface)
                            .clickable {
                                Haptics.play(view, Touch.DETENT)
                                if (Torch.output.value == LightOutput.FLASH) Torch.setOutput(LightOutput.GLYPH)
                                if (!glyphOn) Torch.set(true) else Torch.toggleGlyphZone(i)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Label("A${i + 1}", color = if (lit) p.bg else p.muted, size = 9.sp)
                    }
                }
            }
        }

        // Optional Instant 200 ms Emergency Buzzer + Scan row
        if (cfg.showActionRow) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DotButton(
                    if (buzzerOn) "STOP" else "BUZZER",
                    Modifier.weight(1.25f),
                    primary = buzzerOn,
                    icon = Icons.Buzzer,
                    touch = Touch.CONFIRM,
                ) {
                    if (buzzerOn) SignalAudio.stop() else SignalAudio.startBuzzer()
                }
                DotButton("SCAN", Modifier.weight(1f), icon = Icons.Scan, touch = Touch.CONFIRM) {
                    actions.launchDotPdfScan()
                }
            }
        }

        // 2xN Pinned Tools Grid (hardware module look, long-press enters Edit Mode)
        cfg.tools.chunked(2).forEachIndexed { rowIdx, row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEachIndexed { colIdx, t ->
                    val idx = rowIdx * 2 + colIdx
                    ShelfToolTile(
                        tool = t,
                        editing = state.editMode,
                        pulseAlpha = pulseAlpha,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (state.editMode) {
                                Haptics.play(view, Touch.TICK)
                                state.editingSlotIndex = idx
                            } else {
                                actions.pick(t)
                            }
                        },
                        onLongClick = {
                            Haptics.play(view, Touch.PRESS)
                            state.editMode = true
                            state.editingSlotIndex = idx
                        },
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        // Add pinned tool dot in Edit Mode
        if (state.editMode && cfg.tools.size < ToolId.entries.size) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clip(CircleShape)
                    .background(p.surface)
                    .clickable {
                        Haptics.play(view, Touch.DETENT)
                        state.editingSlotIndex = cfg.tools.size
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Plus, "Add tool", tint = p.accent, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun ModulePillDot(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        modifier
            .height(28.dp)
            .clip(CircleShape)
            .background(if (on) p.accent.copy(alpha = 0.18f) else p.surface)
            .border(1.dp, if (on) p.accent else p.line, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(if (on) p.accent else p.dim))
        Spacer(Modifier.width(5.dp))
        Label(label, color = if (on) p.fg else p.muted, size = 9.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfToolTile(
    tool: ToolId,
    editing: Boolean,
    pulseAlpha: Float,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val p = LocalPalette.current
    Box(
        modifier
            .height(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(p.surface)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 11.dp),
    ) {
        Row(
            Modifier.align(Alignment.CenterStart),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.of(tool), null, tint = p.fg, modifier = Modifier.size(17.dp))
            Label(tool.title, color = p.fg, size = 10.sp)
        }
        if (editing) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(p.accent.copy(alpha = pulseAlpha)),
            )
        }
    }
}

@Composable
private fun ToolIconPicker(
    selected: ToolId?,
    canRemove: Boolean,
    onPick: (ToolId) -> Unit,
    onRemove: () -> Unit,
    onCancel: () -> Unit,
) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            if (canRemove && selected != null) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(p.surface)
                        .clickable(onClick = onRemove),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Minus, "Remove", tint = p.accent, modifier = Modifier.size(14.dp))
                }
            } else {
                Spacer(Modifier.size(28.dp))
            }
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(p.accent)
                    .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Check, "Done", tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ToolId.entries.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { t ->
                        val on = t == selected
                        Box(
                            Modifier
                                .weight(1f)
                                .height(46.dp)
                                .clip(CircleShape)
                                .background(if (on) p.accent else p.surface)
                                .clickable { onPick(t) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.of(t), t.title, tint = if (on) Color.White else p.fg, modifier = Modifier.size(19.dp))
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * State 3: Active compact tool inside the Edge Shelf with top switcher + back-to-drawer pill.
 */
@Composable
private fun ToolShelfView(
    state: PanelState,
    tools: List<ToolId>,
    tallSet: Set<ToolId>,
    right: Boolean,
    actions: PanelActions,
) {
    val tall = state.tool in tallSet
    Column(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            !tall,
            enter = expandVertically(barSpec) + fadeIn(tween(180)),
            exit = shrinkVertically(barSpec) + fadeOut(tween(120)),
        ) {
            Column {
                TopBar(state, tools, actions)
                Hairline()
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Crossfade(state.tool, animationSpec = tween(180), label = "tool") { t ->
                PanelTool(t, right, t in tallSet, actions)
            }
            FloatingSwitcher(tall, right, state, tools, actions)
            SwitcherOverlay(state, tools, actions)
        }
    }
}

private val barSpec = spring<androidx.compose.ui.unit.IntSize>(dampingRatio = 1f, stiffness = 420f)

private fun clampDp(v: Dp, lo: Dp, hi: Dp): Dp = if (hi < lo) lo else v.coerceIn(lo, hi)

private fun flingSpeed(tracked: Float, distance: Float, durationMs: Long): Float {
    if (abs(tracked) > 50f || durationMs <= 0L || durationMs > 350L) return tracked
    return distance / durationMs * 1000f
}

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

@Composable
private fun TopBar(state: PanelState, tools: List<ToolId>, actions: PanelActions) {
    val p = LocalPalette.current
    val rot by animateFloatAsState(if (state.switcherOpen) 180f else 0f, spring(dampingRatio = 0.7f, stiffness = 600f), label = "chev")
    Row(
        Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(p.raise)
                .clickable { actions.setShelfMode(ShelfMode.EXPANDED) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Back, "Shelf", tint = p.fg, modifier = Modifier.size(16.dp))
        }
        Row(
            Modifier
                .weight(1f)
                .height(36.dp)
                .clip(Pill)
                .background(p.raise)
                .stepThrough(state, tools, actions)
                .clickable { actions.toggleSwitcher() }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.of(state.tool), null, tint = p.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Label(state.tool.title, Modifier.weight(1f), color = p.fg)
            Icon(Icons.Chevron, null, tint = p.muted, modifier = Modifier.size(14.dp).rotate(rot))
        }
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(p.raise)
                .clickable { actions.openTool(state.tool) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.OpenOut, "Open in app", tint = p.muted, modifier = Modifier.size(16.dp))
        }
    }
}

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
                .height(36.dp)
                .clip(Pill)
                .background(p.raise.copy(alpha = 0.92f))
                .stepThrough(state, tools, actions)
                .clickable { actions.setShelfMode(ShelfMode.EXPANDED) }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.of(state.tool), null, tint = p.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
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
        val p = LocalPalette.current
        Column(
            Modifier
                .fillMaxSize()
                .background(p.bg)
                .pointerInput(Unit) { detectTapGestures { state.switcherOpen = false } }
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            tools.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { t ->
                        ShelfToolTile(t, editing = false, pulseAlpha = 0f, modifier = Modifier.weight(1f), onClick = { actions.pick(t) }, onLongClick = {})
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PanelTool(t: ToolId, right: Boolean, tall: Boolean, actions: PanelActions) {
    val live by PanelService.liveTypes.collectAsState()
    val location = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    val mic = rememberGranted(Manifest.permission.RECORD_AUDIO)
    val asleep = Build.VERSION.SDK_INT >= 30 && when (t) {
        ToolId.GPS -> location && (live and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) == 0
        ToolId.SOUND, ToolId.TUNER, ToolId.SPECTRUM -> mic && (live and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) == 0
        else -> false
    }
    if (asleep) {
        Column(
            Modifier.fillMaxSize().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Label(t.title)
            DotButton("OPEN APP", primary = true) { actions.openTool(t) }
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
    val clearance = if (tall && t != ToolId.RULER) 54.dp else 0.dp
    ToolContent(t, env, Modifier.padding(top = clearance))
}
