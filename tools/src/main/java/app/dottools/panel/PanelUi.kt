package app.dottools.panel

import android.Manifest
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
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
import app.dottools.pill.PillDragState
import app.dottools.pill.PillStashRepository
import app.dottools.pill.StashItem
import app.dottools.sensors.LightOutput
import app.dottools.sensors.Torch
import app.dottools.sensors.rememberGranted
import app.dottools.tools.PowerTelemetry
import app.dottools.tools.ToolContent
import app.dottools.tools.ToolEnv
import app.dottools.tools.WeatherCache
import app.dottools.ui.DotButton
import app.dottools.ui.DotToolsTheme
import app.dottools.ui.DotoFamily
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.MonoFamily
import app.dottools.ui.Touch
import androidx.compose.material3.Text
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** What the unified Side Edge Capsule windows can ask the service to do. */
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
    fun peekMiniTool(tool: ToolId, from: ShelfMode)
    fun pick(tool: ToolId)
    fun toggleSwitcher()
    fun setFocusable(focusable: Boolean)
    fun openTool(tool: ToolId)
    fun openSettings()
    fun launchDotPdfScan()
    fun leave()
    fun openStash(from: ShelfMode)
    fun catchClipboard()
    fun clearStash()
    fun startStashDragOut(item: StashItem)
    fun copyStashItem(item: StashItem)
    fun shareStashItem(item: StashItem)
    fun searchStashItem(item: StashItem)
    fun cleanStashUrl(item: StashItem)
    fun openStashItem(item: StashItem)
    fun removeStashItem(item: StashItem)
}

private val ShelfSurface = Color(0xFF000000)
private val ShelfTileBg = Color(0xFF121215)
private val ShelfBorder = Color(0xFF1E1E22)
private val ShelfInk = Color(0xFFF0F0F2)
private val ShelfMuted = Color(0xFF7A7A82)
private val Pill = RoundedCornerShape(18.dp)
private val CompactPillShape = RoundedCornerShape(30.dp)

@Composable
fun HandleUi(state: PanelState, actions: PanelActions) {
    DotToolsTheme {
        val p = LocalPalette.current
        val cfg by Settings.panel.collectAsState()
        val torchOn by Torch.on.collectAsState()
        val stashed by PillStashRepository.items.collectAsState()
        val right = cfg.side == Side.RIGHT

        if (state.dragState != PillDragState.IDLE) {
            EdgeDragDropZone(dragState = state.dragState, right = right)
            return@DotToolsTheme
        }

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
        val stashGlow = remember { Animatable(0f) }
        LaunchedEffect(state.stashPulse) {
            if (state.stashPulse > 0) {
                stashGlow.snapTo(1f)
                stashGlow.animateTo(0f, tween(700))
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
        LaunchedEffect(state.pressed, state.shown, state.stashPulse) {
            if (!state.pressed && !state.shown) {
                delay(1400)
                state.awake = false
            }
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = "Dot Tools edge shelf, ${stashed.size} stashed"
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
            val sg = stashGlow.value
            val a = maxOf(rest, b * 0.9f, sg) * (1f - open)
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
            val hasStash = stashed.isNotEmpty()
            for (i in 0 until count) {
                val y = top + i * gap
                val t = i / (count - 1f)
                val taper = 0.55f + 0.45f * sin(t * PI.toFloat()).pow(0.4f)
                val near = if (fy >= 0f) exp(-((y - fy) / sigma).pow(2)) else 0f
                val grow = 1f + swell * (0.2f + 0.75f * near) + bump * 0.6f + b * 0.45f + sg * 0.55f
                val color = when {
                    sg > 0.08f -> StashTokens.NothingRed
                    hasStash && i == 0 -> StashTokens.NothingRed
                    b > 0.05f && !state.pressed -> p.accent
                    else -> tint
                }
                val dotRadius = base * taper * grow * (if (hasStash && i == 0) 1.25f else 1f)
                drawCircle(color, dotRadius, Offset(cx + dir * swell * near * 5.dp.toPx(), y), alpha = if (hasStash && i == 0) maxOf(a, 0.85f) * (1f - open) else a)
            }
        }
    }
}

@Composable
private fun EdgeDragDropZone(dragState: PillDragState, right: Boolean) {
    val hovering = dragState == PillDragState.DRAG_HOVER
    val dropped = dragState == PillDragState.DROPPED
    val borderColor by animateColorAsState(
        if (hovering || dropped) StashTokens.NothingRed else StashTokens.WarmBone.copy(alpha = 0.4f),
        tween(130),
        label = "edgeDropBorder",
    )
    val bgColor by animateColorAsState(
        if (hovering) Color(0xEE221116) else Color(0xEE101014),
        tween(130),
        label = "edgeDropBg",
    )
    val scale by animateFloatAsState(
        if (hovering) 1.03f else 1f,
        spring(dampingRatio = 0.65f, stiffness = 420f),
        label = "edgeDropScale",
    )
    val shape = if (right) {
        RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp, topEnd = 6.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 24.dp, bottomEnd = 24.dp)
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 4.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bgColor)
            .border(if (hovering) 2.dp else 1.2.dp, borderColor, shape)
            .padding(horizontal = 6.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(if (hovering) 10.dp else 7.dp)
                .clip(CircleShape)
                .background(if (hovering || dropped) StashTokens.NothingRed else StashTokens.WarmBone),
        )
        Text(
            text = when (dragState) {
                PillDragState.DRAG_HOVER -> "DROP"
                PillDragState.DROPPED -> "SAVED"
                else -> "STASH"
            },
            style = TextStyle(
                fontFamily = DotoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                letterSpacing = 0.8.sp,
                color = StashTokens.WarmBone,
            ),
            maxLines = 1,
        )
        Text(
            text = if (hovering) "NOW" else "HERE",
            style = TextStyle(
                fontFamily = MonoFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 8.5.sp,
                letterSpacing = 1.0.sp,
                color = if (hovering) StashTokens.NothingRed else StashTokens.MutedBone,
            ),
            maxLines = 1,
        )
    }
}

/**
 * Non-modal Edge Shelf wrapped strictly to its own bounds (`WRAP_CONTENT x WRAP_CONTENT` window).
 * Zero full-screen scrim and zero global drag interceptor so sliders, dials, and buttons inside
 * compact mini-tools work with 100% precision. Taps outside pass straight through and dismiss.
 */
@Composable
fun PanelUi(state: PanelState, actions: PanelActions) {
    DotToolsTheme {
        val cfg by Settings.panel.collectAsState()
        val density = LocalDensity.current
        val right = cfg.side == Side.RIGHT
        val tall = state.shelfMode == ShelfMode.TOOL && state.tool in cfg.tall

        val maxAvailW = (state.screenWidthDp - 24f).coerceAtLeast(244f).dp
        val maxAvailH = (state.screenHeightDp - 80f).coerceAtLeast(260f).dp
        val isCompact = state.shelfMode == ShelfMode.COMPACT

        val targetW = if (isCompact) {
            62.dp
        } else {
            minOf(cfg.width.dp, maxAvailW).coerceAtLeast(244.dp)
        }
        val compactSlotsH = (cfg.quickSlots.size.coerceIn(2, 5) * 54 + 104).dp
        val targetH = when {
            isCompact -> minOf(compactSlotsH, maxAvailH)
            state.shelfMode == ShelfMode.STASH -> minOf(maxOf(cfg.height.dp, 416.dp), maxAvailH).coerceAtLeast(300.dp)
            tall -> maxAvailH
            else -> minOf(maxOf(cfg.height.dp, 416.dp), maxAvailH).coerceAtLeast(260.dp)
        }

        val grow = spring<Dp>(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
        val settle = spring<Dp>(dampingRatio = 1f, stiffness = 440f)
        val w by animateDpAsState(targetW, grow, label = "w")
        val h by animateDpAsState(targetH, grow, label = "h")
        val edgeCornerRaw by animateDpAsState(if (tall) 0.dp else if (isCompact) 30.dp else 22.dp, settle, label = "corner")
        val edgeCorner = edgeCornerRaw.coerceAtLeast(0.dp)

        val shape = if (isCompact) {
            CompactPillShape
        } else if (right) {
            RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp, topEnd = edgeCorner, bottomEnd = edgeCorner)
        } else {
            RoundedCornerShape(topStart = edgeCorner, bottomStart = edgeCorner, topEnd = 22.dp, bottomEnd = 22.dp)
        }
        val shift = with(density) { (w + 16.dp).toPx() } * (if (right) 1f else -1f)

        Box(
            Modifier
                .size(w, h)
                .graphicsLayer {
                    val pr = state.progress.floatValue
                    val c = pr.coerceIn(0f, 1f)
                    translationX = (1f - pr) * shift
                    alpha = (c * 1.7f).coerceAtMost(1f)
                    val s = 0.95f + 0.05f * c
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(if (right) 1f else 0f, 0.5f)
                }
                .clip(shape)
                .background(ShelfSurface)
                .border(1.dp, ShelfBorder, shape),
        ) {
            AnimatedContent(
                targetState = state.shelfMode,
                transitionSpec = {
                    (fadeIn(tween(150)) + scaleIn(tween(160), initialScale = 0.96f)) togetherWith
                        (fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.97f))
                },
                label = "shelfMode",
            ) { mode ->
                when (mode) {
                    ShelfMode.COMPACT -> CompactShelfPill(state, cfg, actions)
                    ShelfMode.EXPANDED -> ExpandedShelfDrawer(cfg, actions)
                    ShelfMode.TOOL -> ToolShelfView(state, cfg.tools, cfg.tall, right, actions)
                    ShelfMode.STASH -> StashShelfView(state, actions)
                }
            }
        }
    }
}

/**
 * State 1: Slim floating #000000 quick pill.
 * Single tap stays strictly inside the shelf (instant Torch/Buzzer/Glyph/Scan, Stash, or compact mini-tool).
 * NEVER launches the full app on a single tap.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CompactShelfPill(state: PanelState, cfg: PanelConfig, actions: PanelActions) {
    val p = LocalPalette.current
    val view = LocalView.current
    val torchOn by Torch.on.collectAsState()
    val glyphOn by Torch.glyphOn.collectAsState()
    val stashed by PillStashRepository.items.collectAsState()
    val lit = torchOn || glyphOn
    val audioMode by SignalAudio.activeMode.collectAsState()

    val scanMiss = remember { Animatable(0f) }
    LaunchedEffect(state.scanMissPulse) {
        if (state.scanMissPulse > 0) {
            scanMiss.snapTo(1f)
            scanMiss.animateTo(0f, tween(700))
        }
    }

    Column(
        Modifier.fillMaxSize().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Stash & Portal quick slot with live Nothing Red count badge.
        Box(
            Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(if (stashed.isNotEmpty()) StashTokens.NothingRed.copy(alpha = 0.22f) else ShelfTileBg)
                .border(
                    width = 1.dp,
                    color = if (stashed.isNotEmpty()) StashTokens.NothingRed else Color.Transparent,
                    shape = CircleShape,
                )
                .clickable { actions.openStash(ShelfMode.COMPACT) },
            contentAlignment = Alignment.Center,
        ) {
            if (stashed.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(StashTokens.NothingRed))
                    Text(
                        "${stashed.size}",
                        style = TextStyle(
                            fontFamily = MonoFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            color = StashTokens.WarmBone,
                        ),
                    )
                }
            } else {
                Icon(Icons.Copy, "Stash & Portal", tint = ShelfInk, modifier = Modifier.size(18.dp))
            }
        }

        cfg.quickSlots.forEach { slot ->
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

            Box(
                Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(if (isActive) p.accent else ShelfTileBg)
                    .combinedClickable(
                        onClick = { triggerQuickSlotTap(slot, view, actions) },
                        onLongClick = { triggerQuickSlotPeek(slot, actions) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.ofSlot(slot),
                    slot.title,
                    tint = if (isActive) Color.White else ShelfInk,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // Tactile Nothing Red expand dot
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .clickable { actions.setShelfMode(ShelfMode.EXPANDED) },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(p.accent))
        }
    }
}

private fun triggerQuickSlotTap(slot: QuickSlot, view: android.view.View, actions: PanelActions) {
    when (slot) {
        is QuickSlot.Tool -> when (slot.id) {
            ToolId.TORCH -> {
                Haptics.play(view, Touch.CLICK)
                Torch.toggle()
            }
            else -> actions.peekMiniTool(slot.id, ShelfMode.COMPACT)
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

private fun triggerQuickSlotPeek(slot: QuickSlot, actions: PanelActions) {
    when (slot) {
        is QuickSlot.Tool -> actions.peekMiniTool(slot.id, ShelfMode.COMPACT)
        is QuickSlot.Action -> when (slot.action) {
            QuickAction.SCAN -> actions.launchDotPdfScan()
            QuickAction.BUZZER, QuickAction.GLYPH -> actions.peekMiniTool(ToolId.TORCH, ShelfMode.COMPACT)
        }
    }
}

/**
 * State 2: Clean #000000 hardware drawer with symmetric breathing room.
 * Single tap (or long-press) on any tool stays inside the shelf by opening its compact mini-tool card.
 * Full app launches ONLY via the subtle Settings gear or the mini-tool header's Expand icon.
 */
@Composable
private fun ExpandedShelfDrawer(cfg: PanelConfig, actions: PanelActions) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current

    val zones by Torch.glyphZones.collectAsState()
    val glyphOn by Torch.glyphOn.collectAsState()
    val stashed by PillStashRepository.items.collectAsState()
    val audioMode by SignalAudio.activeMode.collectAsState()
    val buzzerOn = audioMode == SignalAudio.Mode.BUZZER

    val powerW by produceState<Float?>(null) {
        while (true) {
            value = PowerTelemetry.sample(context).watts
            delay(1500L)
        }
    }
    val weather = remember { WeatherCache.load(context) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Minimal header: optional telemetry + subtle Settings gear dot + Collapse dot
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (cfg.showTelemetry) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val wText = powerW?.let { "${String.format(Locale.US, "%.1f", abs(it))}W" } ?: "—W"
                    Label(wText, color = ShelfInk, size = 11.sp)
                    Box(Modifier.size(4.dp).clip(CircleShape).background(p.accent))
                    val tText = weather?.let { "${it.tempC.roundToInt()}°C" } ?: "—°C"
                    Label(tText, color = ShelfMuted, size = 11.sp)
                }
            } else {
                Box(Modifier.size(6.dp).clip(CircleShape).background(p.accent))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(ShelfTileBg)
                        .clickable { actions.openSettings() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Settings, "Shelf settings", tint = ShelfMuted, modifier = Modifier.size(14.dp))
                }
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(ShelfTileBg)
                        .clickable { actions.setShelfMode(ShelfMode.COMPACT) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Close, "Compact", tint = ShelfInk, modifier = Modifier.size(13.dp))
                }
            }
        }

        // Integrated Side-Capsule Stash & Portal entry bar.
        Row(
            Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(StashTokens.Obsidian)
                .border(
                    1.dp,
                    if (stashed.isNotEmpty()) StashTokens.NothingRed.copy(alpha = 0.7f) else ShelfBorder,
                    RoundedCornerShape(14.dp),
                )
                .clickable { actions.openStash(ShelfMode.EXPANDED) }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (stashed.isNotEmpty()) StashTokens.NothingRed else ShelfMuted),
            )
            Label("STASH & PORTAL", Modifier.weight(1f), color = StashTokens.WarmBone, size = 10.sp)
            if (stashed.isNotEmpty()) {
                Label("● ${stashed.size}", color = StashTokens.NothingRed, size = 10.sp)
            } else {
                Label("OPEN", color = ShelfMuted, size = 9.5.sp)
            }
        }

        // Optional A1–A6 Phone (4a) Glyph Bar strip
        if (cfg.showGlyphStrip) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (i in 0 until 6) {
                    val lit = glyphOn && zones.getOrElse(i) { false }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (lit) ShelfInk else ShelfTileBg)
                            .clickable {
                                Haptics.play(view, Touch.DETENT)
                                if (Torch.output.value == LightOutput.FLASH) Torch.setOutput(LightOutput.GLYPH)
                                if (!glyphOn) Torch.set(true) else Torch.toggleGlyphZone(i)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Label("A${i + 1}", color = if (lit) ShelfSurface else ShelfMuted, size = 9.sp)
                    }
                }
            }
        }

        // Optional Instant 200 ms Emergency Buzzer + Dot PDF Scan row
        if (cfg.showActionRow) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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

        if (cfg.showGlyphStrip || cfg.showActionRow) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(ShelfBorder))
        }

        // 2xN Pinned Tools Grid: tap or long-press opens Compact Mini-Tool Card inside the shelf
        cfg.tools.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t ->
                    ShelfToolTile(
                        tool = t,
                        modifier = Modifier.weight(1f),
                        onClick = { actions.peekMiniTool(t, ShelfMode.EXPANDED) },
                        onLongClick = { actions.peekMiniTool(t, ShelfMode.EXPANDED) },
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfToolTile(
    tool: ToolId,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        modifier
            .height(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(ShelfTileBg)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Icon(Icons.of(tool), null, tint = ShelfInk, modifier = Modifier.size(17.dp))
        Label(tool.title, color = ShelfInk, size = 10.sp)
    }
}

/**
 * State 3: Compact Mini-Tool Card anchored to the edge.
 * Uses direct `key(state.tool)` switching (no overlapping Crossfade) so hardware streams
 * (AudioRecord, AudioTrack, SensorManager, LocationManager) dispose IMMEDIATELY on tool change.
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
            enter = expandVertically(barSpec) + fadeIn(tween(160)),
            exit = shrinkVertically(barSpec) + fadeOut(tween(110)),
        ) {
            Column {
                MiniToolHeader(state, tools, actions)
                Box(Modifier.fillMaxWidth().height(1.dp).background(ShelfBorder))
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(state.tool) {
                PanelTool(state.tool, right, state.tool in tallSet, actions)
            }
            FloatingSwitcher(tall, right, state, tools, actions)
            SwitcherOverlay(state, tools, actions)
        }
    }
}

private val barSpec = spring<androidx.compose.ui.unit.IntSize>(dampingRatio = 1f, stiffness = 420f)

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
private fun MiniToolHeader(state: PanelState, tools: List<ToolId>, actions: PanelActions) {
    val p = LocalPalette.current
    val rot by animateFloatAsState(if (state.switcherOpen) 180f else 0f, spring(dampingRatio = 0.7f, stiffness = 600f), label = "chev")
    Row(
        Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Back-to-shelf micro-dot
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(ShelfTileBg)
                .clickable { actions.setShelfMode(state.returnMode) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Back, "Back to shelf", tint = ShelfInk, modifier = Modifier.size(15.dp))
        }
        // Compact tool pill + horizontal swipe switcher
        Row(
            Modifier
                .weight(1f)
                .height(34.dp)
                .clip(Pill)
                .background(ShelfTileBg)
                .stepThrough(state, tools, actions)
                .clickable { actions.toggleSwitcher() }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.of(state.tool), null, tint = p.accent, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
            Label(state.tool.title, Modifier.weight(1f), color = ShelfInk, size = 10.sp)
            Icon(Icons.Chevron, null, tint = ShelfMuted, modifier = Modifier.size(13.dp).rotate(rot))
        }
        // Expand-to-full-app micro-dot (ONLY explicit path to launch MainActivity from mini-tool)
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(ShelfTileBg)
                .clickable { actions.openTool(state.tool) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.OpenOut, "Open in app", tint = ShelfInk, modifier = Modifier.size(15.dp))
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
                .height(34.dp)
                .clip(Pill)
                .background(ShelfTileBg.copy(alpha = 0.94f))
                .border(1.dp, ShelfBorder, Pill)
                .stepThrough(state, tools, actions)
                .clickable { actions.setShelfMode(state.returnMode) }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.of(state.tool), null, tint = p.accent, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Chevron, null, tint = ShelfMuted, modifier = Modifier.size(13.dp))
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
        Column(
            Modifier
                .fillMaxSize()
                .background(ShelfSurface)
                .pointerInput(Unit) { detectTapGestures { state.switcherOpen = false } }
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tools.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { t ->
                        ShelfToolTile(
                            tool = t,
                            modifier = Modifier.weight(1f),
                            onClick = { actions.pick(t) },
                            onLongClick = { actions.pick(t) },
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Safe Overlay Guard for Service context (`env.compact == true`):
 *  - CameraX tools (`LOUPE`, `CHROMA`) render a clean compact dot-card with `OPEN` instead of
 *    binding CameraX inside a Service overlay.
 *  - Permission-gated tools (`GPS`, `TRAIL`, `SOUND`, `TUNER`, `SPECTRUM`, `SPEED`) verify
 *    runtime permissions + Android 11+ foreground service types BEFORE starting hardware streams.
 */
@Composable
private fun PanelTool(t: ToolId, right: Boolean, tall: Boolean, actions: PanelActions) {
    val live by PanelService.liveTypes.collectAsState()
    val locationGranted = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    val micGranted = rememberGranted(Manifest.permission.RECORD_AUDIO)

    // Never bind CameraX inside a Service overlay context
    if (t == ToolId.LOUPE || t == ToolId.CHROMA) {
        CompactOverlayGuardCard(
            tool = t,
            badge = "CAMERA",
            actionLabel = "OPEN",
            onAction = { actions.openTool(t) },
        )
        return
    }

    val needsLocation = t == ToolId.GPS || t == ToolId.TRAIL
    val needsMic = t == ToolId.SOUND || t == ToolId.TUNER || t == ToolId.SPECTRUM
    val locationAsleep = Build.VERSION.SDK_INT >= 30 && locationGranted && (live and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) == 0
    val micAsleep = Build.VERSION.SDK_INT >= 30 && micGranted && (live and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) == 0

    when {
        needsLocation && !locationGranted -> {
            CompactOverlayGuardCard(t, badge = "LOCATION", actionLabel = "GRANT") { actions.openTool(t) }
            return
        }
        needsLocation && locationAsleep -> {
            CompactOverlayGuardCard(t, badge = "GPS SLEEP", actionLabel = "OPEN") { actions.openTool(t) }
            return
        }
        needsMic && !micGranted -> {
            CompactOverlayGuardCard(t, badge = "MICROPHONE", actionLabel = "GRANT") { actions.openTool(t) }
            return
        }
        needsMic && micAsleep -> {
            CompactOverlayGuardCard(t, badge = "MIC SLEEP", actionLabel = "OPEN") { actions.openTool(t) }
            return
        }
        t == ToolId.SPEED && !locationGranted && !micGranted -> {
            CompactOverlayGuardCard(t, badge = "GPS · MIC", actionLabel = "GRANT") { actions.openTool(t) }
            return
        }
        t == ToolId.SPEED && locationAsleep && micAsleep -> {
            CompactOverlayGuardCard(t, badge = "SLEEP", actionLabel = "OPEN") { actions.openTool(t) }
            return
        }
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
    val clearance = if (tall && t != ToolId.RULER) 52.dp else 0.dp
    ToolContent(t, env, Modifier.padding(top = clearance))
}

@Composable
private fun CompactOverlayGuardCard(
    tool: ToolId,
    badge: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    val p = LocalPalette.current
    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(ShelfTileBg)
                .border(1.dp, ShelfBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.of(tool), tool.title, tint = p.accent, modifier = Modifier.size(22.dp))
        }
        Label(badge, color = ShelfMuted, size = 10.sp)
        DotButton(actionLabel, Modifier.fillMaxWidth(0.76f), primary = true, touch = Touch.CONFIRM, onClick = onAction)
    }
}
