package app.glyph4a.hardware

import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import app.glyph4a.core.GlyphMath
import app.glyph4a.core.GlyphStep
import app.glyph4a.data.EventSlot
import app.glyph4a.data.EventTuning
import app.glyph4a.data.GlyphConfig
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.data.HapticPunch
import app.glyph4a.data.SoundSlotConfig
import app.glyph4a.data.SoundSourceType
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.roundToInt

enum class HardwareLink(val badge: String) {
    PHONE_4A_LIVE("4a LIVE"),
    SIMULATOR("SIM"),
    AUTH_REQUIRED("KEY"),
}

/**
 * Single-Owner priority hierarchy so only ONE module ever drives the 6-zone Glyph Bar at a time.
 */
enum class GlyphOwner(val priority: Int, val label: String) {
    IDLE(0, "Idle · Silent"),
    CHARGE(10, "Charge"),
    REVERSE_SHARE(15, "Reverse 7.5W"),
    PROGRESS(20, "Live Progress"),
    SOUND(30, "Sound & Room"),
    LEVEL_TUNER(35, "Level & Tuner"),
    FOCUS(35, "Focus & Breath"),
    METRONOME_DB(35, "Metronome / dB"),
    ARCADE(40, "Glyph Arcade"),
    COMPOSER(40, "6×16 Composer"),
    VOLUME(50, "Volume Mirror"),
    SHAKE_PEEK(55, "Shake Peek"),
    PREVIEW(60, "Preview"),
    LOW_BATTERY(70, "Low Battery"),
    CEILING_FINALE(80, "Ceiling Finale"),
}

/**
 * Single-owner deterministic 12-bit hardware driver for Nothing Phone (4a) (`DEVICE_25111`, indices `0..5`).
 *
 * - Drives native 12-bit hardware LED controller luminance (`0..4000`) via 2-arg
 *   `GlyphFrame.Builder().buildChannel(index, light)` + `toggle()`.
 * - Supports smooth 30 fps 12-bit snap-attack (15 ms) & exponential phosphor-melt decay
 *   (`4000 → 1800 → 700 → 220 → 0`) ONLY while animating, dropping to ZERO Binder calls when static/idle.
 * - Applies Master Brightness Cap, per-event Brightness Cap, and Night Dim Schedule automatically.
 * - Tracks Android Battery Saver (`PowerManager.isPowerSaveMode`) so UI warns clearly when OS mutes LEDs.
 * - Falls back cleanly to `SIMULATOR` mode on non-4a devices with zero crashes.
 */
object GlyphEngine {
    private const val TAG = "Glyph4aEngine"
    private const val ANIM_FRAME_MS = 33L // 30 fps ONLY while actively interpolating

    fun hardwareLuminance(level: Int): Int =
        GlyphMath.LEVEL_TO_HW_LIGHT[level.coerceIn(0, GlyphMath.MAX_LEVEL)]

    /**
     * Computes effective 12-bit hardware ceiling (`0..4000`) honoring Master Brightness Cap,
     * optional per-event Brightness Cap, and Night Dim Schedule (defaulting L5 cap to `900` during sleep hours).
     */
    fun effectiveMaxHwLight(
        cfg: GlyphConfig = GlyphPrefs.config.value,
        eventCapPct: Int = 100,
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
    ): Int {
        val master = (cfg.masterBrightnessCapPct.coerceIn(15, 100) / 100f)
        val event = (eventCapPct.coerceIn(15, 100) / 100f)
        var cap = (GlyphMath.MAX_HW_LIGHT * master * event).roundToInt().coerceIn(200, GlyphMath.MAX_HW_LIGHT)
        if (cfg.nightDimEnabled && isHourInSchedule(hourOfDay, cfg.nightDimStartHour, cfg.nightDimEndHour)) {
            cap = minOf(cap, cfg.nightDimMaxHwLight.coerceIn(280, GlyphMath.MAX_HW_LIGHT))
        }
        return cap
    }

    fun isHourInSchedule(hour: Int, startHour: Int, endHour: Int): Boolean {
        val h = ((hour % 24) + 24) % 24
        val s = ((startHour % 24) + 24) % 24
        val e = ((endHour % 24) + 24) % 24
        return if (s == e) false else if (s < e) h in s until e else (h >= s || h < e)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _levels = MutableStateFlow(GlyphMath.zero())
    val levels: StateFlow<IntArray> = _levels

    private val _hwLevels = MutableStateFlow(GlyphMath.zero())
    val hwLevels: StateFlow<IntArray> = _hwLevels

    private val _owner = MutableStateFlow(GlyphOwner.IDLE)
    val owner: StateFlow<GlyphOwner> = _owner

    private val _statusText = MutableStateFlow(GlyphOwner.IDLE.label)
    val statusText: StateFlow<String> = _statusText

    private val _hardwareLink = MutableStateFlow(HardwareLink.SIMULATOR)
    val hardwareLink: StateFlow<HardwareLink> = _hardwareLink

    private val _batterySaverActive = MutableStateFlow(false)
    val batterySaverActive: StateFlow<Boolean> = _batterySaverActive

    private val ownerLock = Any()
    private val engineGen = AtomicInteger(0)
    private var activeJob: Job? = null

    @Volatile private var initialized = false
    @Volatile private var manager: GlyphManager? = null
    @Volatile private var sessionOpen = false
    @Volatile private var lastWrittenHw: IntArray? = null

    fun refreshBatterySaver(context: Context): Boolean {
        val active = runCatching {
            context.applicationContext.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        }.getOrDefault(false)
        _batterySaverActive.value = active
        return active
    }

    fun setBatterySaverForTest(active: Boolean) {
        _batterySaverActive.value = active
    }

    @Synchronized
    fun init(context: Context) {
        refreshBatterySaver(context)
        if (initialized) return
        initialized = true
        try {
            val is4a = runCatching { Common.is25111() }.getOrDefault(false)
            if (!is4a) {
                _hardwareLink.value = HardwareLink.SIMULATOR
                return
            }
            val gm = GlyphManager.getInstance(context.applicationContext)
            manager = gm
            gm.init(object : GlyphManager.Callback {
                override fun onServiceConnected(componentName: ComponentName?) {
                    val ok = runCatching { gm.register(Glyph.DEVICE_25111) }.getOrDefault(false)
                    if (!ok) {
                        sessionOpen = false
                        lastWrittenHw = null
                        _hardwareLink.value = HardwareLink.AUTH_REQUIRED
                        Log.w(TAG, "Glyph.DEVICE_25111 register returned false")
                        return
                    }
                    runCatching {
                        gm.openSession()
                        sessionOpen = true
                        lastWrittenHw = GlyphMath.zero()
                        _hardwareLink.value = HardwareLink.PHONE_4A_LIVE
                        gm.turnOff()
                    }.onFailure { err ->
                        sessionOpen = false
                        lastWrittenHw = null
                        _hardwareLink.value = HardwareLink.SIMULATOR
                        Log.w(TAG, "openSession failed; using simulator", err)
                    }
                }

                override fun onServiceDisconnected(componentName: ComponentName?) {
                    sessionOpen = false
                    lastWrittenHw = null
                    _hardwareLink.value = HardwareLink.SIMULATOR
                    runCatching { gm.closeSession() }
                }
            })
        } catch (t: Throwable) {
            Log.w(TAG, "Glyph SDK unavailable; running in simulator mode", t)
            _hardwareLink.value = HardwareLink.SIMULATOR
            sessionOpen = false
            lastWrittenHw = null
            manager = null
        }
    }

    /**
     * Launch an exclusive coroutine job for [owner]. Cancels any lower-or-equal priority owner first.
     * When the block exits naturally or is cancelled while active, clears the Glyph Bar and returns to `Idle · Silent`.
     */
    fun runExclusive(
        owner: GlyphOwner,
        label: String = owner.label,
        force: Boolean = true,
        block: suspend () -> Unit,
    ): Boolean {
        synchronized(ownerLock) {
            if (!force && _owner.value != GlyphOwner.IDLE && _owner.value.priority > owner.priority) {
                return false
            }
            activeJob?.cancel()
            val myGen = engineGen.incrementAndGet()
            GlyphAudio.stopReferenceTone()
            _owner.value = owner
            _statusText.value = label
            activeJob = scope.launch {
                val me = coroutineContext[Job]
                try {
                    block()
                } finally {
                    synchronized(ownerLock) {
                        if (activeJob === me && engineGen.get() == myGen) {
                            activeJob = null
                            _owner.value = GlyphOwner.IDLE
                            _statusText.value = GlyphOwner.IDLE.label
                            applyHwInternal(GlyphMath.zero(), GlyphMath.zero())
                        }
                    }
                }
            }
            return true
        }
    }

    /**
     * Plays a finite 12-bit snap-attack + phosphor-melt choreography honoring per-event [tuning],
     * universal [soundSlot], repeat count, speed, brightness cap, haptic punch, and
     * "Sync Glyph to Imported Sound" when enabled on an imported audio file.
     */
    fun playEventSequence(
        owner: GlyphOwner,
        label: String,
        steps: List<GlyphStep>,
        slot: EventSlot? = null,
        soundOverride: SoundSlotConfig? = null,
        tuningOverride: EventTuning? = null,
        force: Boolean = true,
    ): Boolean {
        val cfg = GlyphPrefs.config.value
        val sound = soundOverride ?: slot?.let { cfg.soundFor(it) }
        val tuning = tuningOverride ?: slot?.let { cfg.tuningFor(it) } ?: EventTuning()

        // If user enabled "Sync Glyph to Imported Sound" on an imported/system audio source, drive A1-A6 directly from audio!
        if (sound != null && sound.syncGlyphToAudio && sound.sourceType != SoundSourceType.BUILT_IN && !sound.customUri.isNullOrBlank()) {
            return runExclusive(owner, label, force) {
                val myGen = engineGen.get()
                val cap = effectiveMaxHwLight(cfg, tuning.brightnessCapPct)
                val scale = cap / GlyphMath.MAX_HW_LIGHT.toFloat()
                val done = CompletableDeferred<Unit>()
                GlyphHaptics.play(HapticCue.CLICK, tuning.hapticPunch)
                try {
                    GlyphAudio.playSlot(
                        slot = sound,
                        onSyncHwFrame = { rawHw ->
                            if (engineGen.get() != myGen) return@playSlot
                            val scaled = IntArray(GlyphMath.ZONES) { i -> (rawHw[i] * scale).roundToInt().coerceIn(0, cap) }
                            applyHwInternal(scaled, GlyphMath.hwToLevels(scaled))
                        },
                        onFinished = { done.complete(Unit) },
                    )
                    done.await()
                } finally {
                    if (engineGen.get() == myGen) {
                        GlyphAudio.stopAllPlayback()
                        applyHwInternal(GlyphMath.zero(), GlyphMath.zero())
                    }
                }
            }
        }

        val speed = tuning.speed.coerceIn(0.5f, 2.0f)
        val repeats = tuning.repeatCount.coerceIn(1, 3)
        val capHw = effectiveMaxHwLight(cfg, tuning.brightnessCapPct)
        val punch = tuning.hapticPunch

        return runExclusive(owner, label, force) {
            var currentHw = _hwLevels.value.copyOf()
            repeat(repeats) { repIdx ->
                for (step in steps) {
                    if (!coroutineContext.isActive) break
                    val scaledDur = (step.durationMs / speed).toLong().coerceAtLeast(24L)
                    val targetLevels = GlyphMath.clampLevels(step.levels)
                    val targetHw = GlyphMath.levelsToHw(targetLevels, capHw)

                    // Trigger synced X-axis haptic + studio audio keyframe
                    triggerCue(step.cue, sound, punch, repIdx)

                    // 12-bit Snap-Attack (15 ms) + Phosphor-Melt interpolation ONLY while values are changing!
                    val startHw = currentHw.copyOf()
                    val hasRising = (0 until GlyphMath.ZONES).any { targetHw[it] > startHw[it] }
                    val hasFalling = (0 until GlyphMath.ZONES).any { targetHw[it] < startHw[it] } && step.meltTauMs > 1f
                    val stepStart = SystemClock.elapsedRealtime()

                    if (!hasRising && !hasFalling) {
                        applyHwInternal(targetHw, targetLevels)
                        currentHw = targetHw.copyOf()
                        delay(scaledDur)
                    } else {
                        val tau = (step.meltTauMs / speed).coerceAtLeast(18f)
                        while (coroutineContext.isActive) {
                            val elapsed = SystemClock.elapsedRealtime() - stepStart
                            if (elapsed >= scaledDur) break

                            val frameHw = IntArray(GlyphMath.ZONES) { i ->
                                val s = startHw[i]
                                val t = targetHw[i]
                                when {
                                    t > s -> GlyphMath.snapAttack12Bit(s, t, elapsed, attackMs = 15f)
                                    t < s && step.meltTauMs > 1f -> GlyphMath.phosphorMelt12Bit(s, t, elapsed, tauMs = tau)
                                    else -> t
                                }
                            }
                            applyHwInternal(frameHw, GlyphMath.hwToLevels(frameHw))
                            currentHw = frameHw

                            val settled = (0 until GlyphMath.ZONES).all { abs(frameHw[it] - targetHw[it]) <= 15 }
                            if (settled) {
                                // Settled cleanly: hold static target with ZERO Binder writes for remainder of step!
                                applyHwInternal(targetHw, targetLevels)
                                currentHw = targetHw.copyOf()
                                val remain = scaledDur - (SystemClock.elapsedRealtime() - stepStart)
                                if (remain > 0L) delay(remain)
                                break
                            }
                            val nextWait = minOf(ANIM_FRAME_MS, (scaledDur - elapsed).coerceAtLeast(1L))
                            delay(nextWait)
                        }
                    }
                }
                if (repIdx < repeats - 1) {
                    applyHwInternal(GlyphMath.zero(), GlyphMath.zero())
                    currentHw = GlyphMath.zero()
                    delay((220L / speed).toLong())
                }
            }
            applyHwInternal(GlyphMath.zero(), GlyphMath.zero())
        }
    }

    private fun triggerCue(cue: GlyphStep.Cue, sound: SoundSlotConfig?, punch: HapticPunch, repeatIdx: Int) {
        when (cue) {
            GlyphStep.Cue.NONE -> Unit
            GlyphStep.Cue.SLOT_SOUND -> {
                if (repeatIdx == 0 && sound != null) GlyphAudio.playSlot(sound)
            }
            GlyphStep.Cue.FINALE_SLAM -> {
                GlyphHaptics.play(HapticCue.FINALE_SLAM, punch)
                if (repeatIdx == 0 && sound != null) GlyphAudio.playSlot(sound)
            }
            GlyphStep.Cue.DESK_KNOCK -> {
                GlyphHaptics.play(HapticCue.DESK_KNOCK, punch)
                if (repeatIdx == 0 && sound != null) GlyphAudio.playSlot(sound)
            }
            GlyphStep.Cue.ASCEND_1 -> GlyphHaptics.play(HapticCue.ASCEND_1, punch)
            GlyphStep.Cue.ASCEND_2 -> GlyphHaptics.play(HapticCue.ASCEND_2, punch)
            GlyphStep.Cue.ASCEND_3 -> GlyphHaptics.play(HapticCue.ASCEND_3, punch)
            GlyphStep.Cue.LOW_TICK -> GlyphHaptics.play(HapticCue.LOW_TICK, punch)
            GlyphStep.Cue.HAPTIC_TICK -> GlyphHaptics.play(HapticCue.TICK, punch)
            GlyphStep.Cue.HAPTIC_CLICK -> GlyphHaptics.play(HapticCue.CLICK, punch)
            GlyphStep.Cue.SHAKE_PEEK -> {
                GlyphHaptics.play(HapticCue.SHAKE_PEEK, punch)
                if (repeatIdx == 0 && sound != null) GlyphAudio.playSlot(sound)
            }
        }
    }

    /** Push a live quantized 0..5 frame while [owner] holds ownership (applies global/event brightness cap & night dim). */
    fun pushLiveFrame(
        owner: GlyphOwner,
        levels: IntArray,
        label: String = owner.label,
        eventCapPct: Int = 100,
    ) {
        synchronized(ownerLock) {
            if (_owner.value != owner) {
                if (_owner.value != GlyphOwner.IDLE && _owner.value.priority > owner.priority) return
                activeJob?.cancel()
                activeJob = null
                engineGen.incrementAndGet()
                _owner.value = owner
            }
            _statusText.value = label
        }
        val clamped = GlyphMath.clampLevels(levels)
        val cap = effectiveMaxHwLight(GlyphPrefs.config.value, eventCapPct)
        applyHwInternal(GlyphMath.levelsToHw(clamped, cap), clamped)
    }

    /** Push a live 12-bit (`0..4000`) frame directly for smooth 30 fps kinetic modulators. */
    fun pushLiveHwFrame(
        owner: GlyphOwner,
        rawHw: IntArray,
        label: String = owner.label,
        eventCapPct: Int = 100,
    ) {
        synchronized(ownerLock) {
            if (_owner.value != owner) {
                if (_owner.value != GlyphOwner.IDLE && _owner.value.priority > owner.priority) return
                activeJob?.cancel()
                activeJob = null
                engineGen.incrementAndGet()
                _owner.value = owner
            }
            _statusText.value = label
        }
        val cap = effectiveMaxHwLight(GlyphPrefs.config.value, eventCapPct)
        val scale = cap / GlyphMath.MAX_HW_LIGHT.toFloat()
        val scaled = IntArray(GlyphMath.ZONES) { i ->
            val v = (rawHw.getOrNull(i) ?: 0).coerceIn(0, GlyphMath.MAX_HW_LIGHT)
            if (v <= 0) 0 else (v * scale).roundToInt().coerceIn(80, cap)
        }
        applyHwInternal(scaled, GlyphMath.hwToLevels(scaled))
    }

    /** Release ownership only if [owner] is currently the active owner. */
    fun releaseIfOwner(owner: GlyphOwner) {
        synchronized(ownerLock) {
            if (_owner.value != owner) return
            engineGen.incrementAndGet()
            activeJob?.cancel()
            activeJob = null
            _owner.value = GlyphOwner.IDLE
            _statusText.value = GlyphOwner.IDLE.label
        }
        GlyphAudio.stopAllPlayback()
        applyHwInternal(GlyphMath.zero(), GlyphMath.zero())
    }

    /** Guaranteed LED shutoff alias for lifecycle teardown (`onDestroy`). */
    fun allOff() = stopAll()

    /** Hard stop: cancels every active loop, silences all audio, calls `turnOff()`, returns to `Idle · Silent`. */
    fun stopAll() {
        synchronized(ownerLock) {
            engineGen.incrementAndGet()
            activeJob?.cancel()
            activeJob = null
            _owner.value = GlyphOwner.IDLE
            _statusText.value = GlyphOwner.IDLE.label
        }
        GlyphAudio.stopAllPlayback()
        applyHwInternal(GlyphMath.zero(), GlyphMath.zero())
    }

    @Synchronized
    fun shutdown() {
        stopAll()
        val gm = manager
        if (gm != null) {
            runCatching {
                gm.turnOff()
                gm.closeSession()
                gm.unInit()
            }
        }
        sessionOpen = false
        lastWrittenHw = null
        initialized = false
        manager = null
    }

    private fun applyHwInternal(hw: IntArray, quantized: IntArray) {
        _hwLevels.value = hw
        _levels.value = quantized
        writeHardwareHw(hw)
    }

    /**
     * Drives Phone (4a)'s LED controller natively in a single Binder IPC call via 2-arg
     * `buildChannel(index, light)` (`0..4000`) ONLY when the 6-zone hardware vector changes.
     */
    private fun writeHardwareHw(hw: IntArray) {
        val prev = lastWrittenHw
        if (prev != null && prev.contentEquals(hw)) return
        lastWrittenHw = hw.copyOf()

        val gm = manager ?: return
        if (!sessionOpen) return
        runCatching {
            val allOff = hw.all { it <= 0 }
            if (allOff) {
                gm.turnOff()
            } else {
                val builder = gm.glyphFrameBuilder
                for (i in 0 until GlyphMath.ZONES) {
                    val v = hw[i].coerceIn(0, GlyphMath.MAX_HW_LIGHT)
                    if (v > 0) {
                        builder.buildChannel(i, v)
                    }
                }
                gm.toggle(builder.build())
            }
        }.onFailure { err ->
            Log.w(TAG, "Hardware Glyph write failed", err)
        }
    }
}
