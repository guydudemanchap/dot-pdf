package app.dottools.ui

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import app.dottools.data.Feel
import app.dottools.data.Settings

/** The kinds of touch the app can give back. */
enum class Touch { TICK, DETENT, CLICK, CONFIRM, REJECT, PRESS }

@Composable
fun haptics(): (Touch) -> Unit {
    val view = LocalView.current
    return remember(view) { { t -> Haptics.play(view, t) } }
}

/**
 * Soft uses the system's tuned effects. Full uses the motor's own primitives where the phone
 * supports them, so ticks feel crisp and detents feel like a dial clicking into place.
 */
object Haptics {
    private var lastTick = 0L
    private var vibrator: Vibrator? = null

    fun play(view: View, t: Touch) {
        val feel = Settings.style.value.feel
        if (feel == Feel.OFF) return
        if (t == Touch.TICK) {
            val now = SystemClock.uptimeMillis()
            if (now - lastTick < 22) return
            lastTick = now
        }
        if (feel == Feel.FULL && composition(view.context, t)) return
        view.performHapticFeedback(constant(t))
    }

    private fun constant(t: Touch): Int = when (t) {
        Touch.TICK -> if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK
        Touch.DETENT -> if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK
        Touch.CLICK -> HapticFeedbackConstants.CONTEXT_CLICK
        Touch.CONFIRM -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        Touch.REJECT -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        Touch.PRESS -> HapticFeedbackConstants.LONG_PRESS
    }

    @android.annotation.SuppressLint("WrongConstant")
    private fun composition(context: Context, t: Touch): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val vib = vibrator(context) ?: return false
        val tick = VibrationEffect.Composition.PRIMITIVE_TICK
        val click = VibrationEffect.Composition.PRIMITIVE_CLICK
        val low = if (Build.VERSION.SDK_INT >= 31) VibrationEffect.Composition.PRIMITIVE_LOW_TICK else tick
        val thud = if (Build.VERSION.SDK_INT >= 31) VibrationEffect.Composition.PRIMITIVE_THUD else click
        val parts: List<Triple<Int, Float, Int>> = when (t) {
            Touch.TICK -> listOf(Triple(tick, 0.42f, 0))
            Touch.DETENT -> listOf(Triple(low, 1f, 0), Triple(tick, 0.55f, 12))
            Touch.CLICK -> listOf(Triple(click, 0.55f, 0))
            Touch.CONFIRM -> listOf(Triple(tick, 0.6f, 0), Triple(click, 0.9f, 60))
            Touch.REJECT -> listOf(Triple(click, 0.8f, 0), Triple(click, 0.8f, 80))
            Touch.PRESS -> listOf(Triple(thud, 0.85f, 0))
        }
        val ids = parts.map { it.first }.distinct().toIntArray()
        return try {
            if (!vib.hasVibrator() || !vib.areAllPrimitivesSupported(*ids)) return false
            val comp = VibrationEffect.startComposition()
            parts.forEach { (id, scale, delay) -> comp.addPrimitive(id, scale, delay) }
            vib.vibrate(comp.compose())
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun vibrator(context: Context): Vibrator? {
        vibrator?.let { return it }
        val v = try {
            if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (_: Exception) {
            null
        }
        vibrator = v
        return v
    }
}
