package app.dottools.tools

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntOffset
import app.dottools.chamber.Chamber
import app.dottools.data.Settings
import app.dottools.ui.PrivateField
import app.dottools.ui.SmallCorner
import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.delay
import app.dottools.core.Morse
import app.dottools.core.Signal
import app.dottools.ui.Card
import app.dottools.ui.DotSwitch
import app.dottools.ui.GeistFamily
import app.dottools.ui.Hairline
import app.dottools.ui.Segmented
import app.dottools.ui.SettingRow
import app.dottools.ui.numStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.clickable
import app.dottools.data.Rings
import app.dottools.engine.SignalAudio
import app.dottools.hardware.GlyphBridge
import app.dottools.hardware.GlyphStatus
import app.dottools.sensors.LightOutput
import app.dottools.sensors.Torch
import app.dottools.ui.Body
import app.dottools.ui.DotButton
import app.dottools.ui.DotSlider
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.ImmersiveSystemBars
import app.dottools.ui.Label
import app.dottools.ui.LocalFullScreenOverlay
import app.dottools.ui.LocalPalette
import app.dottools.ui.LocalStyle
import app.dottools.ui.Num
import app.dottools.ui.Touch
import app.dottools.ui.findActivity
import app.dottools.ui.isTonal
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun TorchTool(env: ToolEnv) {
    val p = LocalPalette.current
    val s = LocalStyle.current
    val view = LocalView.current
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        if (!Torch.available) Torch.init(context)
    }
    val on by Torch.on.collectAsState()
    val glyphOn by Torch.glyphOn.collectAsState()
    val output by Torch.output.collectAsState()
    val level by Torch.level.collectAsState()
    val sos by Torch.sos.collectAsState()
    val flashError by Torch.flashError.collectAsState()

    if (!env.compact) {
        TorchFull()
        return
    }

    if (!Torch.available && output == LightOutput.FLASH) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Label(flashError ?: "FLASH BUSY", color = p.accent)
        }
        return
    }

    val lit = on || glyphOn || sos
    val glow by animateColorAsState(if (lit) p.accent else p.raise, label = "glow")
    val press by animateFloatAsState(if (lit) 1f else 0.94f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "press")
    val ringColor = if (lit) p.accent else p.dim

    Column(
        Modifier.fillMaxSize().padding(horizontal = if (env.compact) 16.dp else 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(if (env.compact) 14.dp else 24.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .widthIn(max = if (env.compact) 170.dp else 280.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .scale(press)
                .clip(CircleShape)
                .toggleable(value = lit, role = Role.Switch) {
                    Haptics.play(view, if (lit) Touch.CLICK else Touch.CONFIRM)
                    if (sos) Torch.stopSos() else Torch.toggle()
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val c = center
                val r = size.minDimension / 2f
                drawCircle(glow.copy(alpha = if (lit) 0.18f else 1f), r * 0.86f, c)
                val count = 48
                for (i in 0 until count) {
                    val a = Math.toRadians(i * 360.0 / count - 90)
                    val pt = Offset(c.x + r * 0.95f * cos(a).toFloat(), c.y + r * 0.95f * sin(a).toFloat())
                    if (s.rings == Rings.DOTS) {
                        drawCircle(ringColor, r * 0.018f, pt)
                    } else {
                        val inner = Offset(c.x + r * 0.9f * cos(a).toFloat(), c.y + r * 0.9f * sin(a).toFloat())
                        drawLine(ringColor, inner, pt, strokeWidth = r * 0.012f)
                    }
                }
                drawCircle(if (lit) p.accent else p.surface, r * 0.62f, c)
            }
            Icon(Icons.Power, if (lit) "Turn torch off" else "Turn torch on", tint = if (lit) p.onAccent else p.fg, modifier = Modifier.size(if (env.compact) 34.dp else 48.dp))
        }
        Label(
            when {
                sos -> "SOS · TAP TO STOP"
                on || glyphOn -> "ON · ${output.label.uppercase()}"
                flashError != null && output != LightOutput.GLYPH -> flashError!!
                else -> "OFF"
            },
            color = if (lit || (flashError != null && output != LightOutput.GLYPH)) p.accent else p.muted,
            size = 13.sp,
        )
        if (Torch.maxLevel > 1) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("BRIGHTNESS · ${level} OF ${Torch.maxLevel}")
                val steps = (Torch.maxLevel - 1).coerceAtLeast(1)
                DotSlider(
                    value = (level - 1f) / steps,
                    onChange = { f -> Torch.setLevel(1 + (f * steps).roundToInt()) },
                    steps = steps,
                    description = "Torch brightness",
                )
            }
        }
        DotButton(
            if (sos) "Stop SOS" else "SOS signal",
            Modifier.fillMaxWidth(),
            primary = sos,
            touch = Touch.PRESS,
        ) { if (sos) Torch.stopSos() else Torch.startSos() }
    }
}


private const val MORSE = "Morse message"

/** The full torch: power, light output (Flash / Glyph / Both), brightness/zones, screen light, SOS, emergency buzzer, and Morse. */
@Composable
private fun TorchFull() {
    val p = LocalPalette.current
    val view = LocalView.current
    val context = LocalContext.current
    val overlayHost = LocalFullScreenOverlay.current
    LaunchedEffect(Unit) {
        if (!Torch.available) Torch.init(context)
    }
    val on by Torch.on.collectAsState()
    val glyphOn by Torch.glyphOn.collectAsState()
    val output by Torch.output.collectAsState()
    val zones by Torch.glyphZones.collectAsState()
    val level by Torch.level.collectAsState()
    val signal by Torch.signal.collectAsState()
    val pos by Torch.position.collectAsState()
    val flashError by Torch.flashError.collectAsState()
    val activeAudio by SignalAudio.activeMode.collectAsState()
    val buzzerActive = activeAudio == SignalAudio.Mode.BUZZER
    var screenLight by remember { mutableStateOf<ScreenLightColor?>(null) }
    val lit = on || glyphOn || signal != null
    val usesGlyph = output == LightOutput.GLYPH || output == LightOutput.BOTH
    val usesFlash = output == LightOutput.FLASH || output == LightOutput.BOTH

    if (overlayHost != null) {
        DisposableEffect(overlayHost, screenLight, buzzerActive) {
            overlayHost.content = when {
                buzzerActive -> {
                    {
                        BackHandler { SignalAudio.stop() }
                        BuzzerActiveOverlay {
                            Haptics.play(view, Touch.DETENT)
                            SignalAudio.stop()
                        }
                    }
                }
                screenLight != null -> {
                    val initial = screenLight!!
                    {
                        BackHandler { screenLight = null }
                        ScreenLightOverlay(initialColor = initial, onClose = { screenLight = null })
                    }
                }
                else -> null
            }
            onDispose { overlayHost.content = null }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(4.dp))
            PowerButton(lit, Modifier.widthIn(max = 210.dp).fillMaxWidth()) {
                Haptics.play(view, if (lit) Touch.CLICK else Touch.CONFIRM)
                if (signal != null) Torch.stopSignal() else Torch.toggle()
            }
            Label(
                when {
                    signal != null -> "${signal!!.uppercase()} · ${output.label.uppercase()}"
                    on || glyphOn -> "ON · ${output.label.uppercase()}"
                    else -> "OFF"
                },
                color = if (lit) p.accent else p.muted, size = 13.sp,
            )

            val glyphStatus by GlyphBridge.status.collectAsState()
            val statusDot = when (glyphStatus) {
                GlyphStatus.READY -> Color(0xFF4FD1A1)
                GlyphStatus.DEBUG_KEY_REQUIRED, GlyphStatus.SESSION_ERROR -> p.accent
                GlyphStatus.UNAVAILABLE -> p.dim
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Label("LIGHT OUTPUT")
                    Box(Modifier.size(7.dp).clip(CircleShape).background(statusDot))
                }
                val err = if (usesFlash) (flashError ?: if (!Torch.available) "FLASH BUSY" else null) else null
                if (err != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(p.accent))
                        Label(err, color = p.accent, size = 9.sp)
                    }
                }
            }
            Segmented(
                options = listOf(
                    LightOutput.FLASH to "Flash",
                    LightOutput.GLYPH to "Glyph",
                    LightOutput.BOTH to "Both",
                ),
                selected = output,
                modifier = Modifier.fillMaxWidth(),
                onSelect = { Torch.setOutput(it) },
            )
            if (usesGlyph) {
                GlyphZoneStrip(
                    zones = zones,
                    live = glyphOn,
                    onToggle = { Torch.toggleGlyphZone(it) },
                )
                val activeCount = zones.count { it }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Label("GLYPH ZONES · $activeCount OF 6")
                    DotSlider(
                        value = (activeCount - 1).coerceAtLeast(0) / 5f,
                        onChange = { f -> Torch.setGlyphZoneCount(1 + (f * 5).roundToInt()) },
                        steps = 5,
                        description = "Glyph zones brightness",
                    )
                }
            }
            if (usesFlash && Torch.maxLevel > 1) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Label("FLASH BRIGHTNESS · $level OF ${Torch.maxLevel}")
                    val steps = (Torch.maxLevel - 1).coerceAtLeast(1)
                    DotSlider((level - 1f) / steps, { f -> Torch.setLevel(1 + (f * steps).roundToInt()) }, steps = steps, description = "Torch brightness")
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DotButton("Screen White", Modifier.weight(1f)) { screenLight = ScreenLightColor.WHITE }
                DotButton("Screen Red", Modifier.weight(1f)) { screenLight = ScreenLightColor.RED }
            }

            Label("EMERGENCY", Modifier.fillMaxWidth().padding(top = 8.dp))
            SlideForSos(active = signal == Signal.SOS.title, onActivate = { Torch.startSos() }, onStop = { Torch.stopSignal() })
            val others = listOf(Signal.ALPINE, Signal.BEACON, Signal.STROBE, Signal.HELP, Signal.OK)
            others.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { sig ->
                        val active = signal == sig.title
                        PressKey(Modifier.weight(1f), if (active) "Stop ${sig.title}" else "Flash ${sig.title}", height = 48.dp, filled = active, onClick = {
                            if (Torch.signal.value == sig.title) Torch.stopSignal() else Torch.play(sig.title, sig.steps(), repeat = true)
                        }) { Label(sig.title, color = if (active) p.onAccent else p.fg, size = 10.sp) }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }

            Label("EMERGENCY BUZZER", Modifier.fillMaxWidth().padding(top = 8.dp))
            SlideForBuzzer(
                active = buzzerActive,
                onActivate = {
                    Torch.stopSignal()
                    SignalAudio.startBuzzer()
                },
                onStop = { SignalAudio.stop() },
            )

            Label("MORSE", Modifier.fillMaxWidth().padding(top = 8.dp))
            MorseCard(sending = signal == MORSE, pos = pos)
            Spacer(Modifier.height(24.dp))
        }

        if (overlayHost == null) {
            screenLight?.let { initial ->
                BackHandler { screenLight = null }
                ScreenLightOverlay(initialColor = initial, onClose = { screenLight = null })
            }
            if (buzzerActive) {
                BackHandler { SignalAudio.stop() }
                BuzzerActiveOverlay {
                    Haptics.play(view, Touch.DETENT)
                    SignalAudio.stop()
                }
            }
        }
    }
}

/** Compact 6-square A1–A6 strip for Phone (4a)'s Glyph Bar zones. */
@Composable
private fun GlyphZoneStrip(
    zones: List<Boolean>,
    live: Boolean,
    onToggle: (Int) -> Unit,
) {
    val p = LocalPalette.current
    val view = LocalView.current
    val tonal = isTonal()
    val shape = if (tonal) RoundedCornerShape(12.dp) else SmallCorner
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (i in 0 until 6) {
            val selected = zones.getOrElse(i) { false }
            val litNow = selected && live
            val bg = when {
                litNow -> p.accent
                selected -> p.accent.copy(alpha = 0.2f)
                tonal -> p.raise
                else -> p.surface
            }
            val borderMod = when {
                selected -> Modifier.border(1.5.dp, p.accent, shape)
                tonal -> Modifier
                else -> Modifier.border(1.dp, p.line, shape)
            }
            Box(
                Modifier
                    .weight(1f)
                    .aspectRatio(1f)
                    .clip(shape)
                    .background(bg)
                    .then(borderMod)
                    .semantics { contentDescription = "Glyph zone A${i + 1}, ${if (selected) "on" else "off"}" }
                    .clickable {
                        Haptics.play(view, Touch.DETENT)
                        onToggle(i)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Label(
                    "A${i + 1}",
                    color = when {
                        litNow -> p.onAccent
                        selected -> p.fg
                        else -> p.muted
                    },
                    size = 11.sp,
                )
            }
        }
    }
}

@Composable
private fun PowerButton(lit: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val s = LocalStyle.current
    val glow by animateColorAsState(if (lit) p.accent else p.raise, label = "glow")
    val press by animateFloatAsState(if (lit) 1f else 0.94f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "press")
    val ringColor = if (lit) p.accent else p.dim
    Box(
        modifier.aspectRatio(1f).scale(press).clip(CircleShape).toggleable(value = lit, role = Role.Switch) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val r = size.minDimension / 2f
            drawCircle(glow.copy(alpha = if (lit) 0.18f else 1f), r * 0.86f, c)
            for (i in 0 until 48) {
                val a = Math.toRadians(i * 7.5 - 90)
                val pt = Offset(c.x + r * 0.95f * cos(a).toFloat(), c.y + r * 0.95f * sin(a).toFloat())
                if (s.rings == Rings.DOTS) {
                    drawCircle(ringColor, r * 0.018f, pt)
                } else {
                    val inner = Offset(c.x + r * 0.9f * cos(a).toFloat(), c.y + r * 0.9f * sin(a).toFloat())
                    drawLine(ringColor, inner, pt, strokeWidth = r * 0.012f)
                }
            }
            drawCircle(if (lit) p.accent else p.surface, r * 0.62f, c)
        }
        Icon(Icons.Power, if (lit) "Turn torch off" else "Turn torch on", tint = if (lit) p.onAccent else p.fg, modifier = Modifier.size(44.dp))
    }
}

/**
 * SOS starts only when you drag the knob all the way across, so it can't go off in a pocket.
 * Each dot you pass ticks; reaching the end clicks and the signal starts. Tap to stop.
 */
@Composable
private fun SlideForSos(active: Boolean, onActivate: () -> Unit, onStop: () -> Unit) {
    SlideTrigger(
        active = active,
        knobLabel = "SOS",
        idleLabel = "SLIDE FOR SOS",
        activeLabel = "SENDING SOS · TAP TO STOP",
        idleDescription = "Slide right to start SOS",
        activeDescription = "SOS is flashing. Tap to stop.",
        onActivate = onActivate,
        onStop = onStop,
    )
}

@Composable
private fun SlideForBuzzer(active: Boolean, onActivate: () -> Unit, onStop: () -> Unit) {
    SlideTrigger(
        active = active,
        knobLabel = "BUZZ",
        idleLabel = "SLIDE FOR BUZZER",
        activeLabel = "BUZZER ACTIVE · TAP TO STOP",
        idleDescription = "Slide right to arm emergency buzzer",
        activeDescription = "Emergency buzzer is sounding. Tap to stop.",
        onActivate = onActivate,
        onStop = onStop,
    )
}

@Composable
private fun SlideTrigger(
    active: Boolean,
    knobLabel: String,
    idleLabel: String,
    activeLabel: String,
    idleDescription: String,
    activeDescription: String,
    onActivate: () -> Unit,
    onStop: () -> Unit,
) {
    val p = LocalPalette.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val knob = remember { Animatable(if (active) 1f else 0f) }
    var armPulse by remember { mutableIntStateOf(0) }
    val curActive by rememberUpdatedState(active)
    val curOnActivate by rememberUpdatedState(onActivate)
    val curOnStop by rememberUpdatedState(onStop)
    LaunchedEffect(active) { knob.animateTo(if (active) 1f else 0f, spring(dampingRatio = 0.8f, stiffness = 500f)) }
    val shape = RoundedCornerShape(32.dp)
    val marks = 12
    val threshold = 0.78f
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .systemGestureExclusion()
            .clip(shape)
            .background(p.surface)
            .border(1.dp, if (active) p.accent else p.line, shape)
            .semantics { contentDescription = if (active) activeDescription else idleDescription }
            .pointerInput(active) {
                if (active) {
                    detectTapGestures {
                        Haptics.play(view, Touch.DETENT)
                        curOnStop()
                    }
                    return@pointerInput
                }
                val knobPx = 56.dp.toPx()
                val pad = 4.dp.toPx()
                val travel = (size.width - knobPx - 2 * pad).coerceAtLeast(1f)
                var at = 0f
                var lastMark = 0
                var fired = false
                detectHorizontalDragGestures(
                    onDragStart = {
                        at = knob.value
                        lastMark = (at * marks).toInt()
                        fired = false
                        Haptics.play(view, Touch.TICK)
                    },
                    onDragEnd = {
                        if (!fired || !curActive) {
                            scope.launch {
                                knob.animateTo(
                                    if (curActive) 1f else 0f,
                                    spring(dampingRatio = 0.7f, stiffness = 600f),
                                )
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch {
                            knob.animateTo(
                                if (curActive) 1f else 0f,
                                spring(dampingRatio = 0.7f, stiffness = 600f),
                            )
                        }
                    },
                ) { change, dx ->
                    change.consume()
                    if (fired) return@detectHorizontalDragGestures
                    at = (at + dx / travel).coerceIn(0f, 1f)
                    scope.launch { knob.snapTo(at) }
                    val mark = (at * marks).toInt()
                    if (mark != lastMark) {
                        lastMark = mark
                        Haptics.play(view, if (at >= threshold) Touch.DETENT else Touch.TICK)
                    }
                    if (at >= threshold) {
                        fired = true
                        armPulse++
                        Haptics.play(view, Touch.CONFIRM)
                        curOnActivate()
                        scope.launch {
                            knob.animateTo(
                                if (curActive) 1f else 0f,
                                spring(dampingRatio = 0.8f, stiffness = 520f),
                            )
                        }
                    }
                }
            },
    ) {
        val knobSize = 56.dp
        val travel = maxWidth - knobSize - 8.dp
        Canvas(Modifier.fillMaxSize()) {
            val pad = 4.dp.toPx()
            val k = knob.value
            val fillW = pad + 56.dp.toPx() + (size.width - 56.dp.toPx() - 2 * pad) * k
            drawRoundRect(p.accent.copy(alpha = 0.10f + 0.12f * k), size = androidx.compose.ui.geometry.Size(fillW, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
            val left = pad + 56.dp.toPx() + 10.dp.toPx()
            val right = size.width - pad - 12.dp.toPx()
            // Leave the words in the middle clear of dots.
            val labelMid = size.width / 2f + 20.dp.toPx()
            val labelHalf = 72.dp.toPx()
            for (i in 0 until marks) {
                val x = left + (right - left) * i / (marks - 1)
                if (!active && kotlin.math.abs(x - labelMid) < labelHalf) continue
                val passed = x < fillW
                drawCircle(if (passed) p.accent else p.dim, if (i == marks - 1) 3.dp.toPx() else 2.dp.toPx(), Offset(x, size.height / 2))
            }
        }
        Label(
            if (active) activeLabel else idleLabel,
            Modifier.align(Alignment.Center).padding(start = 40.dp),
            color = if (active) p.accent else p.muted,
        )
        Box(
            Modifier
                .padding(4.dp)
                .offset { IntOffset((travel.toPx() * knob.value).roundToInt(), 0) }
                .size(knobSize)
                .clip(CircleShape)
                .background(if (active || knob.value >= threshold) p.accent else p.raise)
                .border(1.dp, if (active) p.accent else p.line, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            app.dottools.ui.DotLockShockwave(trigger = armPulse, modifier = Modifier.matchParentSize(), color = p.onAccent)
            Text(
                knobLabel,
                style = numStyle(if (knobLabel.length > 3) 12.sp else 14.sp, if (active || knob.value >= threshold) p.onAccent else p.fg),
            )
        }
    }
}

@Composable
private fun BuzzerActiveOverlay(onStop: () -> Unit) {
    val context = LocalContext.current
    val strobeOn by SignalAudio.buzzerStrobePhase.collectAsState()
    val output by Torch.output.collectAsState()
    val outputText = when (output) {
        LightOutput.FLASH -> "FLASH"
        LightOutput.GLYPH -> "GLYPH WEAVE"
        LightOutput.BOTH -> "FLASH + GLYPH WEAVE"
    }

    ImmersiveSystemBars(active = true)
    DisposableEffect(Unit) {
        val window = context.findActivity()?.window
        val prevBrightness = window?.attributes?.screenBrightness ?: -1f
        window?.let {
            it.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val lp = it.attributes
            lp.screenBrightness = 1f
            it.attributes = lp
        }
        onDispose {
            window?.let {
                it.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val lp = it.attributes
                lp.screenBrightness = prevBrightness
                it.attributes = lp
            }
        }
    }

    val nothingRed = Color(0xFFD71921)
    val bg = if (strobeOn) nothingRed else Color.White
    val primaryInk = if (strobeOn) Color.White else nothingRed
    val secondaryInk = if (strobeOn) Color.White.copy(alpha = 0.85f) else Color.Black

    Box(
        Modifier
            .fillMaxSize()
            .background(bg)
            .semantics { contentDescription = "Emergency buzzer active. Tap anywhere to stop." }
            .pointerInput(Unit) { detectTapGestures { onStop() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(24.dp),
        ) {
            Num("BUZZER", 40.sp, color = primaryInk)
            Label("200 MS ALARM · $outputText", color = secondaryInk, size = 12.sp)
            Label("TAP ANYWHERE TO STOP", color = primaryInk, size = 13.sp)
        }
    }
}

/**
 * Type in English, or tap it in Morse on a key; either way it becomes light. The letter being
 * sent lights up as it goes. The box is private: the keyboard learns nothing typed into it.
 */
@Composable
private fun MorseCard(sending: Boolean, pos: Int) {
    val p = LocalPalette.current
    var message by rememberSaveable { mutableStateOf("") }
    var wpm by rememberSaveable { mutableIntStateOf(8) }
    var loop by rememberSaveable { mutableStateOf(false) }
    val tapping by Settings.morseTap.collectAsState()
    val injected by Chamber.qaMessage.collectAsState()
    LaunchedEffect(injected) {
        injected?.let {
            message = it
            Chamber.qaMessage.value = null
        }
    }
    val text = Morse.normalize(message)
    val level by Torch.level.collectAsState()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    // A message is checked against what the torch is keeping before it is flashed. Phones that
    // keep nothing skip the check entirely, so an ordinary message starts at once.
    var checking by remember { mutableStateOf(false) }
    fun flash() = Torch.play(MORSE, Morse.timeline(message, Morse.unitMs(wpm)), repeat = loop)
    // Pressed or held, the button does the same thing: open what this key opens, or flash the message.
    fun send() {
        if (checking || text.isEmpty()) return
        if (!Chamber.any) {
            flash()
            return
        }
        val typed = message
        val at = level
        val speed = wpm
        checking = true
        scope.launch {
            val opened = withContext(Dispatchers.IO) { Chamber.knock(typed, at, speed) }
            checking = false
            if (opened) {
                message = ""
                focus.clearFocus(force = true)
                keyboard?.hide()
            } else {
                flash()
            }
        }
    }
    val skipped = message.isNotBlank() && message.uppercase().count { !it.isWhitespace() } > text.count { it != ' ' }
    val list = rememberLazyListState()
    LaunchedEffect(pos, sending) { if (sending && pos >= 0) list.animateScrollToItem(maxOf(0, pos - 2)) }
    LaunchedEffect(text.length, sending) { if (!sending && text.isNotEmpty()) list.animateScrollToItem(text.length - 1) }

    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (tapping) {
                    Text(
                        message.ifEmpty { " " },
                        style = TextStyle(fontFamily = GeistFamily, fontSize = 18.sp, color = p.fg),
                        maxLines = 3,
                    )
                    if (message.isEmpty()) Body("Tap a message", color = p.muted, size = 18.sp)
                } else {
                    PrivateField(message, { message = it }, Modifier.fillMaxWidth(), hint = "Type a message")
                }
            }
            Spacer(Modifier.width(10.dp))
            Segmented(listOf(false to "Type", true to "Tap"), tapping, Modifier.width(132.dp)) { on ->
                if (on) {
                    focus.clearFocus(force = true)
                    keyboard?.hide()
                }
                Settings.setMorseTap(on)
            }
        }
        Hairline(Modifier.padding(vertical = 10.dp))
        if (text.isEmpty()) {
            Label(if (tapping) "SHORT TAP · LONG PRESS –" else "THE CODE APPEARS HERE AS YOU TYPE")
        } else {
            LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(text.toList()) { i, c ->
                    val now = sending && i == pos
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (c == ' ') "/" else c.toString(), style = numStyle(20.sp, if (now) p.accent else if (c == ' ') p.dim else p.fg))
                        Label(
                            (Morse.code(c) ?: " ").replace('.', '·').replace('-', '–'),
                            color = if (now) p.accent else p.muted, size = 12.sp,
                        )
                    }
                }
            }
        }
        if (skipped) Label("SOME CHARACTERS CAN'T BE SENT AND ARE SKIPPED", Modifier.padding(top = 8.dp), color = p.accent, size = 9.sp)
        if (tapping) {
            Spacer(Modifier.height(14.dp))
            MorseKey(
                onLetter = { c -> if (message.length < 120) message += c },
                onSpace = { if (message.isNotEmpty() && !message.endsWith(" ")) message += " " },
                onDelete = { message = message.dropLast(1) },
            )
        }
        Spacer(Modifier.height(14.dp))
        Segmented(listOf(5 to "Slow", 8 to "Normal", 12 to "Fast"), wpm, Modifier.fillMaxWidth()) { wpm = it }
        SettingRow("Repeat until stopped") { DotSwitch(loop, "Repeat until stopped") { loop = it } }
        Spacer(Modifier.height(6.dp))
        DotButton(
            if (sending) "Stop" else "Flash message",
            Modifier.fillMaxWidth(),
            primary = !sending,
            enabled = sending || text.isNotEmpty(),
            touch = if (sending) Touch.DETENT else Touch.CONFIRM,
        ) {
            if (sending) Torch.stopSignal() else send()
        }
    }
}

/** Longer than this is a dash. Generous, for people still learning. */
private const val DASH_MS = 240L

/** A pause this long ends the letter. */
private const val LETTER_GAP_MS = 850L

/**
 * A Morse key: tap for a dot, press longer for a dash. The pattern so far shows above the key;
 * after a short pause it becomes a letter. The torch stays dark while you tap, so nobody watching
 * the light can read along.
 */
@Composable
private fun MorseKey(onLetter: (Char) -> Unit, onSpace: () -> Unit, onDelete: () -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    var pending by remember { mutableStateOf("") }
    var pressedAt by remember { mutableLongStateOf(0L) }
    var held by remember { mutableLongStateOf(0L) }
    var chart by rememberSaveable { mutableStateOf(false) }
    val letter by rememberUpdatedState(onLetter)

    fun commit() {
        if (pending.isEmpty()) return
        val c = Morse.letter(pending)
        if (c != null) {
            Haptics.play(view, Touch.CLICK)
            letter(c)
        } else {
            Haptics.play(view, Touch.REJECT)
        }
        pending = ""
    }
    // A pause after the last mark closes the letter.
    LaunchedEffect(pending, pressedAt) {
        if (pending.isNotEmpty() && pressedAt == 0L) {
            delay(LETTER_GAP_MS)
            commit()
        }
    }
    // While pressed, show whether letting go now would make a dot or a dash.
    LaunchedEffect(pressedAt) {
        while (pressedAt != 0L) {
            held = SystemClock.uptimeMillis() - pressedAt
            delay(16)
        }
        held = 0L
    }
    val down = pressedAt != 0L
    val dashSoFar = down && held >= DASH_MS

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) {
            val shown = (pending + if (down) (if (dashSoFar) "-" else ".") else "")
                .replace('.', '·').replace('-', '–')
            val guess = Morse.letter(pending)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(shown.ifEmpty { " " }, style = numStyle(24.sp, p.accent))
                if (!down && guess != null) {
                    Spacer(Modifier.width(12.dp))
                    Text(guess.toString(), style = numStyle(20.sp, p.muted))
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(SmallCorner)
                .background(if (down) p.accent.copy(alpha = 0.16f) else p.raise)
                .border(1.dp, if (down) p.accent else p.line, SmallCorner)
                .semantics { contentDescription = "Morse key. Tap for a dot, press longer for a dash." }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        pressedAt = SystemClock.uptimeMillis()
                        do {
                            val ev = awaitPointerEvent()
                            ev.changes.forEach { it.consume() }
                        } while (ev.changes.any { it.pressed })
                        val length = SystemClock.uptimeMillis() - pressedAt
                        pressedAt = 0L
                        val dash = length >= DASH_MS
                        Haptics.play(view, if (dash) Touch.DETENT else Touch.TICK)
                        if (pending.length < 7) pending += if (dash) "-" else "."
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // A dot that stretches into a dash as you hold.
            val w = if (dashSoFar) 44.dp else 14.dp
            Box(Modifier.size(width = w, height = 14.dp).clip(CircleShape).background(if (down) p.accent else p.dim))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotButton("Space", Modifier.weight(1f)) {
                commit()
                onSpace()
            }
            DotButton("Delete", Modifier.weight(1f)) {
                if (pending.isNotEmpty()) pending = "" else onDelete()
            }
            DotButton(if (chart) "Hide" else "Codes", Modifier.weight(1f)) { chart = !chart }
        }
        if (chart) MorseChart()
    }
}

/** Every letter and digit with its code, six to a row. */
@Composable
private fun MorseChart() {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        Morse.chart.chunked(6).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { (c, code) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(c.toString(), style = numStyle(15.sp, p.fg))
                        Label(code.replace('.', '·').replace('-', '–'), color = p.muted, size = 10.sp)
                    }
                }
                repeat(6 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
