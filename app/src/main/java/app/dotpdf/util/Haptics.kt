package app.dotpdf.util

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import app.dotpdf.data.Feel
import app.dotpdf.data.Look

/**
 * The app's sense of touch. Each moment gets the system's own tuned effect,
 * so it feels like the rest of the phone; Save gets a small signature of its own.
 */
object Haptics {
    val enabled: Boolean get() = Look.style.feel != Feel.OFF

    private fun fire(view: View, constant: Int) {
        if (enabled) view.performHapticFeedback(constant)
    }

    /** The busy ones: pages passing, handles moving. Only at Full. */
    private fun fine(view: View, constant: Int) {
        if (Look.style.feel == Feel.FULL) view.performHapticFeedback(constant)
    }

    /** Buttons in the bars. */
    fun tap(view: View) = fire(view, HapticFeedbackConstants.CONTEXT_CLICK)

    /** A page passing under your thumb while scrolling. */
    fun tick(view: View) = fine(
        view,
        if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK,
    )

    /** A detent: scrubber page, reorder slot. */
    fun segment(view: View) = fire(
        view,
        if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK,
    )

    fun press(view: View) = fire(view, HapticFeedbackConstants.LONG_PRESS)

    /** Selection handles moving over letters. */
    fun handle(view: View) = fine(view, HapticFeedbackConstants.TEXT_HANDLE_MOVE)

    /** Picking a page up to drag it. */
    fun lift(view: View) = fire(
        view,
        if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.DRAG_START else HapticFeedbackConstants.LONG_PRESS,
    )

    /** Putting it down. */
    fun drop(view: View) = fire(
        view,
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CLOCK_TICK,
    )

    fun confirm(view: View) = fire(
        view,
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY,
    )

    fun reject(view: View) = fire(
        view,
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS,
    )

    fun toggle(view: View, on: Boolean) = fire(
        view,
        when {
            Build.VERSION.SDK_INT < 34 -> HapticFeedbackConstants.CLOCK_TICK
            on -> HapticFeedbackConstants.TOGGLE_ON
            else -> HapticFeedbackConstants.TOGGLE_OFF
        },
    )

    /** Dot, dot, click: the Save signature. Falls back to the system confirm. */
    fun saved(view: View) {
        if (!enabled) return
        val vib = vibrator(view.context)
        if (Build.VERSION.SDK_INT >= 30 && vib != null && vib.hasVibrator() &&
            vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK, VibrationEffect.Composition.PRIMITIVE_CLICK)
        ) {
            try {
                vib.vibrate(
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.5f)
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.75f, 70)
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 90)
                        .compose(),
                )
                return
            } catch (_: Exception) {
                // fall through to the system effect
            }
        }
        confirm(view)
    }

    private fun vibrator(context: Context): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    } catch (_: Exception) {
        null
    }
}
