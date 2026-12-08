package app.glyph4a.hardware

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

enum class HapticCue { TICK, CLICK, LOCK, DOUBLE_KNOCK }

/** X-axis linear motor haptics calibrated for Nothing Phone (4a). */
object GlyphHaptics {
    private var vibrator: Vibrator? = null

    fun init(context: Context) {
        val app = context.applicationContext
        vibrator = runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                app.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                app.getSystemService(Vibrator::class.java)
            }
        }.getOrNull()
    }

    @SuppressLint("WrongConstant")
    fun play(cue: HapticCue) {
        val v = vibrator ?: return
        if (!runCatching { v.hasVibrator() }.getOrDefault(false)) return
        if (Build.VERSION.SDK_INT >= 30) {
            val tick = VibrationEffect.Composition.PRIMITIVE_TICK
            val click = VibrationEffect.Composition.PRIMITIVE_CLICK
            val low = if (Build.VERSION.SDK_INT >= 31) VibrationEffect.Composition.PRIMITIVE_LOW_TICK else tick
            val parts = when (cue) {
                HapticCue.TICK -> listOf(Triple(tick, 0.40f, 0))
                HapticCue.CLICK -> listOf(Triple(click, 0.72f, 0))
                HapticCue.LOCK -> listOf(Triple(low, 0.90f, 0), Triple(click, 0.85f, 36))
                HapticCue.DOUBLE_KNOCK -> listOf(Triple(click, 0.82f, 0), Triple(click, 0.92f, 88))
            }
            val ids = parts.map { it.first }.distinct().toIntArray()
            val played = runCatching {
                if (v.areAllPrimitivesSupported(*ids)) {
                    val comp = VibrationEffect.startComposition()
                    parts.forEach { (id, scale, delay) -> comp.addPrimitive(id, scale, delay) }
                    v.vibrate(comp.compose())
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (played) return
        }
        runCatching {
            val ms = when (cue) {
                HapticCue.TICK -> 10L
                HapticCue.CLICK -> 18L
                HapticCue.LOCK -> 24L
                HapticCue.DOUBLE_KNOCK -> 32L
            }
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
}
