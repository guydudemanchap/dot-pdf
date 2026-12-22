package app.glyph4a.hardware

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.data.HapticPunch

enum class HapticCue {
    TICK,
    LOW_TICK,
    CLICK,
    LOCK,
    ASCEND_1,
    ASCEND_2,
    ASCEND_3,
    FINALE_SLAM,
    DESK_KNOCK,
    DOUBLE_LOW_TICK,
    SHAKE_PEEK,
    ARCADE_HIT,
    ARCADE_MISS,
}

/**
 * Tri-sensory X-axis linear motor haptic choreographer calibrated for Nothing Phone (4a).
 *
 * Uses `VibrationEffect.Composition` primitives (`PRIMITIVE_TICK`, `PRIMITIVE_LOW_TICK`,
 * `PRIMITIVE_CLICK`, `PRIMITIVE_THUD`) with graceful waveform fallback and respects global +
 * per-event [HapticPunch] (`Off / Subtle / Crisp / Heavy`) and Do Not Disturb settings.
 */
object GlyphHaptics {
    private var vibrator: Vibrator? = null
    private var notifManager: NotificationManager? = null

    fun init(context: Context) {
        val app = context.applicationContext
        notifManager = app.getSystemService(NotificationManager::class.java)
        vibrator = runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                app.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                app.getSystemService(Vibrator::class.java)
            }
        }.getOrNull()
    }

    fun effectiveScale(eventPunch: HapticPunch? = null): Float {
        val cfg = GlyphPrefs.config.value
        val global = cfg.globalHapticPunch
        if (global == HapticPunch.OFF) return 0f
        if (eventPunch == HapticPunch.OFF) return 0f
        if (cfg.respectDnd && isDndActive()) return 0f
        return if (eventPunch != null) {
            (global.scale * 0.45f + eventPunch.scale * 0.55f).coerceIn(0.15f, 1.0f)
        } else {
            global.scale
        }
    }

    fun isDndActive(): Boolean {
        val nm = notifManager ?: return false
        val filter = runCatching { nm.currentInterruptionFilter }.getOrDefault(NotificationManager.INTERRUPTION_FILTER_ALL)
        return filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    @SuppressLint("WrongConstant")
    fun play(cue: HapticCue, punch: HapticPunch? = null) {
        val v = vibrator ?: return
        val scale = effectiveScale(punch)
        if (scale <= 0.01f) return
        if (!runCatching { v.hasVibrator() }.getOrDefault(false)) return

        val tick = VibrationEffect.Composition.PRIMITIVE_TICK
        val click = VibrationEffect.Composition.PRIMITIVE_CLICK
        val low = VibrationEffect.Composition.PRIMITIVE_LOW_TICK
        val thud = VibrationEffect.Composition.PRIMITIVE_THUD

        fun s(base: Float): Float = (base * scale).coerceIn(0.08f, 1.0f)

        val parts: List<Triple<Int, Float, Int>> = when (cue) {
            HapticCue.TICK -> listOf(Triple(tick, s(0.45f), 0))
            HapticCue.LOW_TICK -> listOf(Triple(low, s(0.62f), 0))
            HapticCue.CLICK -> listOf(Triple(click, s(0.75f), 0))
            HapticCue.LOCK -> listOf(Triple(low, s(0.88f), 0), Triple(click, s(0.90f), 32))
            // Ascending 1-2-3 tick crescendo
            HapticCue.ASCEND_1 -> listOf(Triple(tick, s(0.42f), 0))
            HapticCue.ASCEND_2 -> listOf(Triple(tick, s(0.68f), 0))
            HapticCue.ASCEND_3 -> listOf(Triple(tick, s(0.94f), 0))
            // Heavy PRIMITIVE_THUD + PRIMITIVE_LOW_TICK slam for 4000 full-bar bloom
            HapticCue.FINALE_SLAM -> listOf(
                Triple(thud, s(1.00f), 0),
                Triple(low, s(0.88f), 26),
                Triple(click, s(0.70f), 58),
            )
            // Sharp PRIMITIVE_THUD desk-knock for A6 = 4000 low-battery tap
            HapticCue.DESK_KNOCK -> listOf(
                Triple(thud, s(1.00f), 0),
                Triple(click, s(0.82f), 22),
            )
            // Taut double PRIMITIVE_LOW_TICK for 1-2 cadence
            HapticCue.DOUBLE_LOW_TICK -> listOf(
                Triple(low, s(0.65f), 0),
                Triple(low, s(0.80f), 78),
            )
            HapticCue.SHAKE_PEEK -> listOf(Triple(low, s(0.72f), 0), Triple(tick, s(0.55f), 42))
            HapticCue.ARCADE_HIT -> listOf(Triple(click, s(0.86f), 0), Triple(tick, s(0.60f), 28))
            HapticCue.ARCADE_MISS -> listOf(Triple(thud, s(0.95f), 0), Triple(thud, s(0.75f), 90))
        }

        val ids = parts.map { it.first }.distinct().toIntArray()
        val played = runCatching {
            if (v.areAllPrimitivesSupported(*ids)) {
                val comp = VibrationEffect.startComposition()
                parts.forEach { (id, amp, delayMs) -> comp.addPrimitive(id, amp, delayMs) }
                v.vibrate(comp.compose())
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (played) return

        // Graceful one-shot fallback if a primitive is unsupported
        runCatching {
            val ms = when (cue) {
                HapticCue.TICK, HapticCue.ASCEND_1 -> 10L
                HapticCue.LOW_TICK, HapticCue.ASCEND_2 -> 14L
                HapticCue.CLICK, HapticCue.ASCEND_3, HapticCue.SHAKE_PEEK -> 18L
                HapticCue.LOCK, HapticCue.ARCADE_HIT, HapticCue.DOUBLE_LOW_TICK -> 24L
                HapticCue.DESK_KNOCK, HapticCue.ARCADE_MISS -> 34L
                HapticCue.FINALE_SLAM -> 45L
            }
            val amp = (255 * scale).toInt().coerceIn(28, 255)
            v.vibrate(VibrationEffect.createOneShot(ms, amp))
        }
    }
}
