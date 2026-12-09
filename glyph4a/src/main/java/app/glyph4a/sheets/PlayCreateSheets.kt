package app.glyph4a.sheets

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glyph4a.core.GlyphMath
import app.glyph4a.data.ComposerSlot
import app.glyph4a.data.EventSlot
import app.glyph4a.data.GlyphConfig
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.data.ProfileCodec
import app.glyph4a.hardware.GlyphAudio
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphHaptics
import app.glyph4a.hardware.GlyphOwner
import app.glyph4a.hardware.HapticCue
import app.glyph4a.ui.ChoiceChipsRow
import app.glyph4a.ui.GeistSans
import app.glyph4a.ui.GlyphIcons
import app.glyph4a.ui.GlyphTokens
import app.glyph4a.ui.HardwareTwinHero
import app.glyph4a.ui.MonoTelemetryStyle
import app.glyph4a.ui.SectionLabel
import app.glyph4a.ui.SheetHeader
import app.glyph4a.ui.SoundPickerRow
import app.glyph4a.ui.SwissButton
import app.glyph4a.ui.SwissCard
import app.glyph4a.ui.SwissSliderRow
import app.glyph4a.ui.SwissSwitchRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlin.random.Random

// ------------------------------------------------------------------ 10. Glyph Arcade

private enum class ArcadeGame(val label: String) {
    STOP_LIGHT("Stop the Light"),
    SIX_BAR_ECHO("6-Bar Echo"),
}

@Composable
fun ArcadeSheet(
    config: GlyphConfig,
    levels: IntArray,
    hwLevels: IntArray,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var game by remember { mutableStateOf(ArcadeGame.STOP_LIGHT) }

    var stopRunning by remember { mutableStateOf(false) }
    var dotPos by remember { mutableIntStateOf(0) }
    var streak by remember { mutableIntStateOf(0) }
    var stopFeedback by remember { mutableStateOf("Tap Start, then lock on A3 or A4") }

    var echoSequence by remember { mutableStateOf<List<Int>>(emptyList()) }
    var echoInputIdx by remember { mutableIntStateOf(0) }
    var echoShowing by remember { mutableStateOf(false) }
    var echoRound by remember { mutableIntStateOf(0) }
    var echoFeedback by remember { mutableStateOf("Memorize the A1–A6 melody") }

    fun launchStopLoop(curStreak: Int) {
        stopRunning = true
        val stepMs = (165L - curStreak * 12L).coerceAtLeast(52L)
        GlyphEngine.runExclusive(GlyphOwner.ARCADE, "Stop the Light · Streak $curStreak") {
            var pos = 0
            var dir = 1
            while (coroutineContext.isActive && stopRunning) {
                dotPos = pos
                val frame = IntArray(6) { i ->
                    when {
                        i == pos -> 5
                        i == 2 || i == 3 -> 1
                        else -> 0
                    }
                }
                GlyphEngine.pushLiveFrame(GlyphOwner.ARCADE, frame, "Stop · Streak $curStreak")
                delay(stepMs)
                pos += dir
                if (pos >= 5) { pos = 5; dir = -1 }
                if (pos <= 0) { pos = 0; dir = 1 }
            }
        }
    }

    fun playEchoRound(seq: List<Int>) {
        echoShowing = true
        echoInputIdx = 0
        echoFeedback = "Watch & listen (${seq.size} notes)"
        GlyphEngine.runExclusive(GlyphOwner.ARCADE, "Echo · Round ${seq.size}") {
            delay(300L)
            for (bar in seq) {
                if (!coroutineContext.isActive) break
                val frame = IntArray(6) { i -> if (i == bar) 5 else 0 }
                GlyphEngine.pushLiveFrame(GlyphOwner.ARCADE, frame, "Echo · A${bar + 1}")
                GlyphAudio.playPentatonicNote(bar, 0.22)
                GlyphHaptics.play(HapticCue.TICK)
                delay(320L)
                GlyphEngine.pushLiveFrame(GlyphOwner.ARCADE, GlyphMath.zero(), "Echo · Round ${seq.size}")
                delay(140L)
            }
            echoShowing = false
            echoFeedback = "Your turn — repeat ${seq.size} bars"
        }
    }

    fun startEcho() {
        stopRunning = false
        val first = listOf(Random.nextInt(0, 6))
        echoSequence = first
        echoRound = 1
        playEchoRound(first)
    }

    fun tapEchoPad(bar: Int) {
        if (echoShowing || echoSequence.isEmpty()) return
        GlyphAudio.playPentatonicNote(bar, 0.16)
        val expected = echoSequence[echoInputIdx]
        if (bar == expected) {
            GlyphHaptics.play(HapticCue.ARCADE_HIT)
            GlyphEngine.pushLiveFrame(GlyphOwner.ARCADE, IntArray(6) { if (it == bar) 5 else 0 }, "Echo · A${bar + 1}")
            echoInputIdx++
            if (echoInputIdx >= echoSequence.size) {
                val cleared = echoSequence.size
                if (cleared > config.echoBest) GlyphPrefs.update { it.copy(echoBest = cleared) }
                echoFeedback = "Round $cleared cleared"
                val next = echoSequence + Random.nextInt(0, 6)
                echoSequence = next
                echoRound = next.size
                scope.launch {
                    delay(450L)
                    playEchoRound(next)
                }
            }
        } else {
            GlyphHaptics.play(HapticCue.ARCADE_MISS)
            echoFeedback = "Missed on A${expected + 1} · Score ${(echoSequence.size - 1).coerceAtLeast(0)}"
            echoSequence = emptyList()
            GlyphEngine.releaseIfOwner(GlyphOwner.ARCADE)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stopRunning = false
            GlyphEngine.releaseIfOwner(GlyphOwner.ARCADE)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(
            title = "Glyph Arcade",
            subtitle = "Precision reflex and memory games built natively for Phone (4a)’s 6-bar Glyph array.",
            onBack = onBack,
        )

        HardwareTwinHero(
            levels = levels,
            hwLevels = hwLevels,
            subtitle = if (game == ArcadeGame.STOP_LIGHT) "Streak $streak · Best ${config.stopLightBest}" else "Round $echoRound · Best ${config.echoBest}",
        )

        ChoiceChipsRow(
            items = ArcadeGame.entries,
            selected = game,
            labelOf = { it.label },
            onSelect = { next ->
                game = next
                stopRunning = false
                echoSequence = emptyList()
                GlyphEngine.releaseIfOwner(GlyphOwner.ARCADE)
            },
        )

        if (game == ArcadeGame.STOP_LIGHT) {
            SwissCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Streak $streak",
                        color = GlyphTokens.Ink,
                        style = MonoTelemetryStyle.copy(fontSize = 22.sp, fontWeight = FontWeight.Medium),
                    )
                    Text(
                        text = "Best ${config.stopLightBest}",
                        color = GlyphTokens.Muted,
                        style = MonoTelemetryStyle.copy(fontSize = 14.sp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(text = stopFeedback, color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                if (!stopRunning) {
                    SwissButton(
                        text = "Start Round",
                        icon = GlyphIcons.Play,
                        primaryWhite = true,
                        onClick = {
                            streak = 0
                            stopFeedback = "Lock the bouncing L5 bar on A3 or A4"
                            launchStopLoop(0)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    SwissButton(
                        text = "STOP ON A3 / A4",
                        activeRed = true,
                        onClick = {
                            val hit = dotPos == 2 || dotPos == 3
                            if (hit) {
                                val nextStreak = streak + 1
                                streak = nextStreak
                                if (nextStreak > config.stopLightBest) GlyphPrefs.update { it.copy(stopLightBest = nextStreak) }
                                stopFeedback = "Locked on A${dotPos + 1} · Faster!"
                                GlyphHaptics.play(HapticCue.ARCADE_HIT)
                                GlyphAudio.playPentatonicNote(dotPos, 0.14)
                                launchStopLoop(nextStreak)
                            } else {
                                stopRunning = false
                                stopFeedback = "Missed on A${dotPos + 1} · Final streak $streak"
                                GlyphHaptics.play(HapticCue.ARCADE_MISS)
                                GlyphEngine.releaseIfOwner(GlyphOwner.ARCADE)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            SwissCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Round $echoRound",
                        color = GlyphTokens.Ink,
                        style = MonoTelemetryStyle.copy(fontSize = 22.sp, fontWeight = FontWeight.Medium),
                    )
                    Text(
                        text = "Best ${config.echoBest}",
                        color = GlyphTokens.Muted,
                        style = MonoTelemetryStyle.copy(fontSize = 14.sp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(text = echoFeedback, color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (bar in 0 until 6) {
                        val lit = (levels.getOrNull(bar) ?: 0) > 0
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(58.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (lit) GlyphTokens.Ink else GlyphTokens.Pill)
                                .border(1.dp, if (lit) GlyphTokens.Ink else GlyphTokens.PillBorder, RoundedCornerShape(14.dp))
                                .clickable { tapEchoPad(bar) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "A${bar + 1}",
                                color = if (lit) GlyphTokens.Bg else GlyphTokens.Ink,
                                style = MonoTelemetryStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                SwissButton(
                    text = if (echoSequence.isEmpty()) "Start 6-Bar Echo" else "Restart Echo",
                    icon = GlyphIcons.Play,
                    primaryWhite = true,
                    onClick = { startEcho() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

// ------------------------------------------------------------------ 11. 6×16 Multi-Level Composer (with 6 Persistent Named Slots)

private enum class ComposerPreset(val label: String) {
    FINALE_123("1-2-3 Finale"),
    TAP_1212("1-2, 1-2 TAP"),
    PHOSPHOR_RAIN("Phosphor Rain"),
    SPLIT_WAVE("Split Wave"),
    CLEAR("Clear"),
}

@Composable
fun ComposerSheet(
    config: GlyphConfig,
    levels: IntArray,
    hwLevels: IntArray,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var selectedSlotIdx by remember { mutableIntStateOf(0) }
    val savedSlot = config.composerSlots.getOrNull(selectedSlotIdx) ?: ComposerSlot(selectedSlotIdx, "Slot ${selectedSlotIdx + 1}")
    var slotName by remember(selectedSlotIdx) { mutableStateOf(savedSlot.name) }

    val grid = remember {
        mutableStateListOf<IntArray>().apply {
            repeat(16) { add(IntArray(6)) }
            val s0 = config.composerSlots.firstOrNull()
            if (s0 != null && s0.hasAnyLit()) {
                for (c in 0 until 16) this[c] = s0.steps[c].copyOf()
            } else {
                loadPreset(this, ComposerPreset.FINALE_123)
            }
        }
    }
    var bpm by remember { mutableIntStateOf(savedSlot.bpm) }
    var audioNotes by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(false) }
    var playhead by remember { mutableIntStateOf(-1) }
    var activePreset by remember { mutableStateOf(ComposerPreset.FINALE_123) }
    var notice by remember { mutableStateOf<String?>(null) }

    fun loadSavedSlot(idx: Int) {
        selectedSlotIdx = idx
        val target = config.composerSlots.getOrNull(idx) ?: ComposerSlot(idx, "Slot ${idx + 1}")
        slotName = target.name
        bpm = target.bpm
        for (c in 0 until 16) grid[c] = target.steps.getOrNull(c)?.copyOf() ?: IntArray(6)
        notice = if (target.hasAnyLit()) "Loaded ${target.name}" else "Selected empty ${target.name}"
    }

    fun saveCurrentSlot() {
        val cleanName = slotName.trim().ifBlank { "Slot ${selectedSlotIdx + 1}" }.take(24)
        slotName = cleanName
        val slot = ComposerSlot(
            index = selectedSlotIdx,
            name = cleanName,
            bpm = bpm,
            steps = List(16) { c -> grid[c].copyOf() },
        )
        GlyphPrefs.saveComposerSlot(slot)
        GlyphHaptics.play(HapticCue.LOCK)
        notice = "Saved \"$cleanName\" — selectable in Ceiling, Low Battery & Shake Peek"
    }

    fun stopComposer() {
        playing = false
        playhead = -1
        GlyphEngine.releaseIfOwner(GlyphOwner.COMPOSER)
    }

    fun startComposer() {
        playing = true
        val soundSlot = config.soundFor(EventSlot.COMPOSER)
        val capPct = config.tuningFor(EventSlot.COMPOSER).brightnessCapPct
        GlyphEngine.runExclusive(GlyphOwner.COMPOSER, "Composer · $bpm BPM") {
            var col = 0
            while (coroutineContext.isActive && playing) {
                playhead = col
                val frame = grid[col].copyOf()
                GlyphEngine.pushLiveFrame(GlyphOwner.COMPOSER, frame, "Composer · Step ${col + 1}/16", eventCapPct = capPct)
                if (audioNotes) {
                    val loudest = frame.indices.maxByOrNull { frame[it] } ?: -1
                    if (loudest in 0..5 && frame[loudest] > 0) {
                        GlyphAudio.playPentatonicNote(loudest, 0.14, gainPct = soundSlot.gainPct)
                    }
                }
                val stepMs = (60_000L / (bpm.coerceIn(60, 240) * 2)).coerceAtLeast(60L)
                delay(stepMs)
                col = (col + 1) % 16
            }
            playhead = -1
        }
    }

    fun exportJson(): String = ProfileCodec.encodeComposerSlot(
        ComposerSlot(selectedSlotIdx, slotName.ifBlank { "Slot ${selectedSlotIdx + 1}" }, bpm, List(16) { grid[it].copyOf() }),
    )

    fun exportKotlin(): String = buildString {
        appendLine("val sequence = listOf(")
        val stepMs = (60_000L / (bpm.coerceIn(60, 240) * 2)).coerceAtLeast(60L)
        for (c in 0 until 16) {
            appendLine("    GlyphStep(intArrayOf(${grid[c].joinToString(", ")}), ${stepMs}L),")
        }
        append(")")
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        notice = "Copied $label to clipboard"
    }

    fun importJsonFromClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val raw = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
        val parsed = raw?.let { ProfileCodec.decodeComposerSlot(it, selectedSlotIdx) }
        if (parsed != null) {
            slotName = parsed.name
            bpm = parsed.bpm
            for (c in 0 until 16) grid[c] = parsed.steps[c].copyOf()
            notice = "Imported \"${parsed.name}\" from clipboard"
        } else {
            notice = "Clipboard does not contain a valid Composer JSON"
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopComposer() }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(
            title = "6×16 Composer",
            subtitle = "Tap any cell to cycle L0→L5, save into 6 named slots, and reuse them inside Charge Ceiling, Low Battery & Shake Peek.",
            onBack = onBack,
        )

        HardwareTwinHero(
            levels = levels,
            hwLevels = hwLevels,
            subtitle = if (playing && playhead >= 0) "Playing step ${playhead + 1}/16 · $bpm BPM" else "$slotName · $bpm BPM",
        )

        SectionLabel("6 Persistent Named Slots")
        SwissCard {
            ChoiceChipsRow(
                items = (0..5).toList(),
                selected = selectedSlotIdx,
                labelOf = { i ->
                    val s = config.composerSlots.getOrNull(i)
                    val mark = if (s?.hasAnyLit() == true) " ●" else ""
                    "${s?.name ?: "Slot ${i + 1}"}$mark"
                },
                onSelect = { idx -> loadSavedSlot(idx) },
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(GlyphTokens.Bg)
                        .border(1.dp, GlyphTokens.PillBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                ) {
                    BasicTextField(
                        value = slotName,
                        onValueChange = { slotName = it.take(24) },
                        singleLine = true,
                        cursorBrush = SolidColor(GlyphTokens.Red),
                        textStyle = TextStyle(
                            color = GlyphTokens.Ink,
                            fontFamily = GeistSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                SwissButton(
                    text = "Save Slot",
                    primaryWhite = true,
                    onClick = { saveCurrentSlot() },
                )
            }
        }

        SwissCard {
            SwissButton(
                text = if (playing) "Stop Loop" else "Play Loop",
                icon = if (playing) GlyphIcons.Stop else GlyphIcons.Play,
                activeRed = playing,
                primaryWhite = !playing,
                onClick = { if (playing) stopComposer() else startComposer() },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            SwissSliderRow(
                label = "Sequencer BPM",
                valueText = "$bpm BPM",
                value = bpm.toFloat(),
                valueRange = 60f..240f,
                onValueChange = { bpm = it.roundToInt() },
            )
            Spacer(Modifier.height(8.dp))
            SwissSwitchRow(
                title = "Pentatonic audio preview",
                subtitle = "Plays each step’s peak zone note while looping.",
                checked = audioNotes,
                onCheckedChange = { audioNotes = it },
            )
            Spacer(Modifier.height(10.dp))
            SoundPickerRow(slot = EventSlot.COMPOSER, sound = config.soundFor(EventSlot.COMPOSER))
        }

        SectionLabel("Presets")
        ChoiceChipsRow(
            items = ComposerPreset.entries,
            selected = activePreset,
            labelOf = { it.label },
            onSelect = { preset ->
                activePreset = preset
                loadPreset(grid, preset)
                notice = "Loaded preset ${preset.label}"
            },
        )

        SectionLabel("6×16 Brightness Matrix (Tap 0→5)")
        SwissCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Spacer(Modifier.height(14.dp))
                    for (r in 0 until 6) {
                        Box(modifier = Modifier.height(30.dp), contentAlignment = Alignment.Center) {
                            Text(text = "A${r + 1}", color = GlyphTokens.Muted, style = MonoTelemetryStyle.copy(fontSize = 11.sp))
                        }
                    }
                }
                Spacer(Modifier.width(4.dp))
                for (c in 0 until 16) {
                    val isHead = c == playhead
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "${c + 1}",
                            color = if (isHead) GlyphTokens.Red else GlyphTokens.Subtle,
                            style = MonoTelemetryStyle.copy(fontSize = 10.sp),
                        )
                        for (r in 0 until 6) {
                            val lv = grid[c][r]
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(GlyphTokens.ledColor(lv))
                                    .border(
                                        width = if (isHead) 1.5.dp else 1.dp,
                                        color = if (isHead) GlyphTokens.Red else GlyphTokens.Hairline,
                                        shape = RoundedCornerShape(7.dp),
                                    )
                                    .clickable {
                                        val next = (lv + 1) % 6
                                        val updated = grid[c].copyOf()
                                        updated[r] = next
                                        grid[c] = updated
                                        GlyphHaptics.play(HapticCue.TICK)
                                        if (!playing) {
                                            GlyphEngine.pushLiveFrame(GlyphOwner.COMPOSER, updated, "Edit · Step ${c + 1}")
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (lv > 0) {
                                    Text(
                                        text = "$lv",
                                        color = if (lv >= 4) Color.Black else GlyphTokens.Ink,
                                        style = MonoTelemetryStyle.copy(fontSize = 10.sp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        SectionLabel("JSON / Kotlin Import & Export")
        SwissCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SwissButton(
                    text = "Copy JSON",
                    icon = GlyphIcons.Copy,
                    onClick = { copyToClipboard("JSON", exportJson()) },
                    modifier = Modifier.weight(1f),
                )
                SwissButton(
                    text = "Paste JSON",
                    onClick = { importJsonFromClipboard() },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            SwissButton(
                text = "Copy Kotlin Sequence",
                icon = GlyphIcons.Copy,
                onClick = { copyToClipboard("Kotlin", exportKotlin()) },
                modifier = Modifier.fillMaxWidth(),
            )
            notice?.let { msg ->
                Spacer(Modifier.height(10.dp))
                Text(text = msg, color = GlyphTokens.Muted, style = MonoTelemetryStyle.copy(fontSize = 11.sp))
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

private fun loadPreset(grid: MutableList<IntArray>, preset: ComposerPreset) {
    for (c in 0 until 16) grid[c] = IntArray(6)
    when (preset) {
        ComposerPreset.FINALE_123 -> {
            grid[0] = intArrayOf(0, 0, 0, 0, 0, 5)
            grid[1] = intArrayOf(0, 0, 0, 0, 5, 2)
            grid[2] = intArrayOf(0, 0, 0, 5, 2, 1)
            grid[4] = intArrayOf(0, 0, 0, 0, 0, 5)
            grid[5] = intArrayOf(0, 0, 0, 0, 5, 2)
            grid[6] = intArrayOf(0, 0, 0, 5, 2, 1)
            grid[8] = intArrayOf(5, 5, 5, 5, 5, 5)
            grid[9] = intArrayOf(5, 5, 5, 5, 5, 5)
            grid[10] = intArrayOf(4, 4, 4, 4, 4, 4)
            grid[11] = intArrayOf(3, 3, 3, 3, 3, 3)
            grid[12] = intArrayOf(2, 2, 2, 2, 2, 2)
            grid[13] = intArrayOf(1, 1, 1, 1, 1, 1)
        }
        ComposerPreset.TAP_1212 -> {
            grid[0] = intArrayOf(0, 0, 0, 0, 0, 4)
            grid[1] = intArrayOf(0, 0, 0, 0, 4, 1)
            grid[3] = intArrayOf(0, 0, 0, 0, 0, 4)
            grid[4] = intArrayOf(0, 0, 0, 0, 4, 1)
            grid[8] = intArrayOf(0, 0, 0, 0, 0, 5)
            grid[9] = intArrayOf(0, 0, 0, 0, 0, 2)
        }
        ComposerPreset.PHOSPHOR_RAIN -> {
            for (c in 0 until 16) {
                val head = c % 6
                val head2 = (c + 3) % 6
                grid[c] = IntArray(6) { r ->
                    val d1 = ((head - r) + 6) % 6
                    val d2 = ((head2 - r) + 6) % 6
                    maxOf(
                        if (d1 < 3) 5 - d1 * 2 else 0,
                        if (d2 < 2) 3 - d2 * 2 else 0,
                    ).coerceIn(0, 5)
                }
            }
        }
        ComposerPreset.SPLIT_WAVE -> {
            for (c in 0 until 16) {
                val t = c % 6
                val up = if (t < 3) t else 5 - t
                grid[c] = IntArray(6) { r ->
                    when {
                        r == 2 - up -> 5
                        r == 3 + up -> 5
                        else -> 1
                    }
                }
            }
        }
        ComposerPreset.CLEAR -> Unit
    }
}
