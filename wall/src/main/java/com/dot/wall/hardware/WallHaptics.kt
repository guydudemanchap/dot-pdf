package com.dot.wall.hardware

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Throttled Phone (4a) X-axis linear motor haptics using `VibrationEffect.Composition`:
 * - `tick()` (`PRIMITIVE_TICK`) for subtle mechanical detents & pull-rod movement
 * - `click()` (`PRIMITIVE_CLICK`) for Geneva 60° index locks & crank impulses
 */
object WallHaptics {
    private var vibrator: Vibrator? = null
    @Volatile private var lastTickMs = 0L
    @Volatile private var lastClickMs = 0L

    fun init(context: Context) {
        val app = context.applicationContext
        vibrator = runCatching {
            app.getSystemService(VibratorManager::class.java)?.defaultVibrator
        }.getOrNull()
    }

    @SuppressLint("WrongConstant")
    fun detent(scale: Float = 0.28f, minIntervalMs: Long = 28L) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTickMs < minIntervalMs) return
        lastTickMs = now
        playPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, scale.coerceIn(0.10f, 0.70f), fallbackMs = 5L)
    }

    @SuppressLint("WrongConstant")
    fun tick(scale: Float = 0.42f, minIntervalMs: Long = 52L) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTickMs < minIntervalMs) return
        lastTickMs = now
        playPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, scale.coerceIn(0.12f, 0.85f), fallbackMs = 8L)
    }

    @SuppressLint("WrongConstant")
    fun click(scale: Float = 0.82f, minIntervalMs: Long = 70L) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastClickMs < minIntervalMs) return
        lastClickMs = now
        playPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, scale.coerceIn(0.20f, 1.0f), fallbackMs = 16L)
    }

    private fun playPrimitive(primitiveId: Int, scale: Float, fallbackMs: Long) {
        val v = vibrator ?: return
        if (!runCatching { v.hasVibrator() }.getOrDefault(false)) return
        val ok = runCatching {
            if (v.areAllPrimitivesSupported(primitiveId)) {
                val comp = VibrationEffect.startComposition().addPrimitive(primitiveId, scale, 0).compose()
                v.vibrate(comp)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (!ok) {
            runCatching {
                val amp = (255 * scale).toInt().coerceIn(24, 255)
                v.vibrate(VibrationEffect.createOneShot(fallbackMs, amp))
            }
        }
    }
}
