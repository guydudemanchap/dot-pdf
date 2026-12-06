package app.dottools.hardware

import android.content.ComponentName
import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

/**
 * Safe wrapper around Nothing Glyph Developer Kit (`com.nothing.ketchum`) for Nothing Phone (4a).
 *
 * Phone (4a) (`DEVICE_25111`) exposes 6 vertically stacked diffused white mini-LED zones:
 *   A1 (index 0, top) .. A6 (index 5, bottom)
 *
 * Uses reflection so the project compiles and runs cleanly even without the proprietary AAR
 * dropped into `tools/libs/GlyphMatrixSDK.aar`, and safely no-ops on non-Nothing devices.
 */
object GlyphBridge {
    private const val TAG = "GlyphBridge"

    private val _supported = MutableStateFlow(false)
    val supported: StateFlow<Boolean> = _supported

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled

    private val _brightness = MutableStateFlow(0.85f) // 0.15f..1.0f
    val brightness: StateFlow<Float> = _brightness

    private var manager: Any? = null
    private var sessionOpen = false

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        if (!on) off()
    }

    fun setBrightness(fraction: Float) {
        _brightness.value = fraction.coerceIn(0.15f, 1f)
    }

    /**
     * Call once from Application/Activity onCreate. Connects to Nothing's GlyphManager if the
     * SDK AAR is present and the device is Nothing Phone (4a) (`Common.is25111()`).
     */
    fun init(context: Context) {
        try {
            val commonCls = Class.forName("com.nothing.ketchum.Common")
            val is4a = (commonCls.getMethod("is25111").invoke(null) as? Boolean) == true
            if (!is4a) {
                _supported.value = false
                return
            }
            _supported.value = true

            val gmCls = Class.forName("com.nothing.ketchum.GlyphManager")
            val cbCls = Class.forName("com.nothing.ketchum.GlyphManager\$Callback")
            val glyphCls = Class.forName("com.nothing.ketchum.Glyph")
            val device4a = glyphCls.getField("DEVICE_25111").get(null) as String

            val gm = gmCls.getMethod("getInstance", Context::class.java)
                .invoke(null, context.applicationContext)
            manager = gm

            val proxy = java.lang.reflect.Proxy.newProxyInstance(
                cbCls.classLoader,
                arrayOf(cbCls),
            ) { _, method, _ ->
                when (method.name) {
                    "onServiceConnected" -> {
                        runCatching {
                            gmCls.getMethod("register", String::class.java).invoke(gm, device4a)
                            gmCls.getMethod("openSession").invoke(gm)
                            sessionOpen = true
                        }.onFailure { Log.w(TAG, "openSession failed", it) }
                    }
                    "onServiceDisconnected" -> {
                        sessionOpen = false
                        runCatching { gmCls.getMethod("closeSession").invoke(gm) }
                    }
                }
                null
            }
            gmCls.getMethod("init", cbCls).invoke(gm, proxy)
        } catch (_: Throwable) {
            // SDK AAR not bundled or non-Nothing OS — degrade cleanly to no-op.
            _supported.value = false
            manager = null
        }
    }

    fun release() {
        val gm = manager ?: return
        runCatching {
            off()
            gm.javaClass.getMethod("closeSession").invoke(gm)
            gm.javaClass.getMethod("unInit").invoke(gm)
        }
        sessionOpen = false
    }

    /** Turn all 6 Glyph Bar zones off. */
    fun off() {
        val gm = manager ?: return
        if (!sessionOpen) return
        runCatching { gm.javaClass.getMethod("turnOff").invoke(gm) }
    }

    /**
     * Drive the 6 vertical zones `A1` (index 0, top) .. `A6` (index 5, bottom).
     * Each entry is `0f..1f` normalized brightness.
     */
    fun setZones(levels: FloatArray) {
        if (!_enabled.value || !_supported.value || !sessionOpen) return
        val gm = manager ?: return
        val scale = _brightness.value
        runCatching {
            val builder = gm.javaClass.getMethod("getGlyphFrameBuilder").invoke(gm)
            val bCls = builder.javaClass
            val buildChannel = bCls.getMethod("buildChannel", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            var anyLit = false
            for (i in 0 until 6) {
                val raw = levels.getOrElse(i) { 0f }.coerceIn(0f, 1f) * scale
                val pwm = (raw * 4095f).toInt().coerceIn(0, 4095)
                if (pwm > 20) {
                    buildChannel.invoke(builder, i, pwm)
                    anyLit = true
                }
            }
            if (!anyLit) {
                off()
            } else {
                val frame = bCls.getMethod("build").invoke(builder)
                gm.javaClass.getMethod("toggle", frame.javaClass).invoke(gm, frame)
            }
        }
    }

    /** Light `count` zones from bottom (`A6`) upward (`A1`), e.g. for Torch / Fill Light. */
    fun fillZones(count: Int) {
        val n = count.coerceIn(0, 6)
        val arr = FloatArray(6)
        for (i in 0 until n) arr[5 - i] = 1f
        setZones(arr)
    }

    /** Vertical VU / flux / vibration meter filling from `A6` (bottom) to `A1` (top). */
    fun meter(fraction: Float) {
        val lit = fraction.coerceIn(0f, 1f) * 6f
        val arr = FloatArray(6)
        for (i in 0 until 6) {
            arr[5 - i] = (lit - i).coerceIn(0f, 1f)
        }
        setZones(arr)
    }

    /**
     * Center-balanced lock indicator (Level, Tuner):
     * `A3 + A4` lock solid when `|offset| <= tolerance`; shifts up (`A1..A2`) or down (`A5..A6`) when off.
     */
    fun centerLock(offset: Float, tolerance: Float, maxRange: Float) {
        val arr = FloatArray(6)
        if (abs(offset) <= tolerance) {
            arr[2] = 1f
            arr[3] = 1f
        } else {
            val pos = 2.5f - (offset / maxRange).coerceIn(-1f, 1f) * 2.5f
            for (i in 0 until 6) {
                arr[i] = (1f - abs(i - pos) * 0.85f).coerceIn(0f, 1f)
            }
        }
        setZones(arr)
    }

    /** Compass North / target lock (`A1 + A2` solid within `toleranceDeg`). */
    fun northLock(distanceDeg: Float, toleranceDeg: Float = 4f) {
        val arr = FloatArray(6)
        if (distanceDeg <= toleranceDeg) {
            arr[0] = 1f
            arr[1] = 1f
        } else {
            val prox = (1f - distanceDeg / 90f).coerceIn(0f, 1f)
            arr[0] = prox
            arr[1] = prox * 0.35f
        }
        setZones(arr)
    }

    /** Metronome beat pulse: accent = all 6, regular = A3+A4, sub = A3 dim. */
    fun beatPulse(accent: Boolean, sub: Boolean) {
        val arr = when {
            accent -> FloatArray(6) { 1f }
            sub -> floatArrayOf(0f, 0f, 0.35f, 0f, 0f, 0f)
            else -> floatArrayOf(0f, 0f, 1f, 1f, 0f, 0f)
        }
        setZones(arr)
    }
}
