package app.dottools.hardware

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import kotlin.math.abs

enum class GlyphStatus {
    READY,
    UNAVAILABLE,
    SESSION_ERROR,
    DEBUG_KEY_REQUIRED,
}

/**
 * Verified wrapper around Nothing Glyph Developer Kit (`com.nothing.ketchum`) for Nothing Phone (4a).
 *
 * Verified against `tools/libs/GlyphMatrixSDK.aar` (`glyph-matrix-sdk-2.0.aar`):
 * - `Common.is25111()` -> Phone (4a) hardware check
 * - `Glyph.DEVICE_25111` + `Glyph$Code_25111` (`A_1 = 0 .. A_6 = 5`)
 * - `GlyphManager.getInstance(Context)`, `init(Callback)`, `register(String): Boolean`,
 *   `openSession()`, `closeSession()`, `unInit()`, `getGlyphFrameBuilder()`, `toggle(GlyphFrame)`, `turnOff()`
 * - `GlyphFrame$Builder.buildChannel(int)` (primary 1-arg), `buildChannel(int, int)` (optional PWM 2-arg),
 *   `buildChannelA()`, `build()`
 */
object GlyphBridge {
    private const val TAG = "GlyphBridge"
    private const val BRIGHTNESS_THROTTLE_MS = 40L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _status = MutableStateFlow(GlyphStatus.UNAVAILABLE)
    val status: StateFlow<GlyphStatus> = _status

    private val _supported = MutableStateFlow(false)
    val supported: StateFlow<Boolean> = _supported

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled

    private val _brightness = MutableStateFlow(0.85f) // 0.15f..1.0f
    val brightness: StateFlow<Float> = _brightness

    @Volatile private var initialized = false
    @Volatile private var manager: Any? = null
    @Volatile private var sessionOpen = false
    @Volatile private var lastLevels: FloatArray = FloatArray(6)
    @Volatile private var channels: IntArray = intArrayOf(0, 1, 2, 3, 4, 5)
    private var brightnessJob: Job? = null

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        if (!on) off()
    }

    /** Updates brightness and throttles hardware re-writes to ~40 ms during slider drags. */
    fun setBrightness(fraction: Float) {
        val clamped = fraction.coerceIn(0.15f, 1f)
        _brightness.value = clamped
        if (!_enabled.value || !sessionOpen) return
        if (lastLevels.none { it > 0.01f }) return
        brightnessJob?.cancel()
        brightnessJob = scope.launch {
            delay(BRIGHTNESS_THROTTLE_MS)
            setZones(lastLevels.copyOf())
        }
    }

    /**
     * Call once from `ToolsApp.onCreate()`. Connects to Nothing's `GlyphManager` on Phone (4a)
     * (`Common.is25111()`), checks `register(DEVICE_25111)` authorization, and opens a session.
     */
    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        try {
            val commonCls = Class.forName("com.nothing.ketchum.Common")
            val is4a = (commonCls.getMethod("is25111").invoke(null) as? Boolean) == true
            if (!is4a) {
                _supported.value = false
                _status.value = GlyphStatus.UNAVAILABLE
                return
            }
            _supported.value = true

            // Resolve A_1..A_6 indices from Glyph$Code_25111 when available (0..5).
            runCatching {
                val codeCls = Class.forName("com.nothing.ketchum.Glyph\$Code_25111")
                channels = intArrayOf(
                    codeCls.getField("A_1").getInt(null),
                    codeCls.getField("A_2").getInt(null),
                    codeCls.getField("A_3").getInt(null),
                    codeCls.getField("A_4").getInt(null),
                    codeCls.getField("A_5").getInt(null),
                    codeCls.getField("A_6").getInt(null),
                )
            }

            val gmCls = Class.forName("com.nothing.ketchum.GlyphManager")
            val cbCls = Class.forName("com.nothing.ketchum.GlyphManager\$Callback")
            val glyphCls = Class.forName("com.nothing.ketchum.Glyph")
            val device4a = glyphCls.getField("DEVICE_25111").get(null) as String

            val gm = gmCls.getMethod("getInstance", Context::class.java)
                .invoke(null, context.applicationContext)
            manager = gm

            val proxy = Proxy.newProxyInstance(
                cbCls.classLoader,
                arrayOf(cbCls),
            ) { _, method, _ ->
                when (method.name) {
                    "onServiceConnected" -> {
                        val registered = runCatching {
                            (gmCls.getMethod("register", String::class.java).invoke(gm, device4a) as? Boolean) == true
                        }.onFailure { Log.w(TAG, "register(DEVICE_25111) failed", it) }.getOrDefault(false)

                        if (!registered) {
                            sessionOpen = false
                            _status.value = GlyphStatus.DEBUG_KEY_REQUIRED
                            Log.w(TAG, "Glyph register returned false — NothingKey or debug flag required")
                        } else {
                            runCatching {
                                gmCls.getMethod("openSession").invoke(gm)
                                sessionOpen = true
                                _status.value = GlyphStatus.READY
                            }.onFailure { e ->
                                sessionOpen = false
                                _status.value = GlyphStatus.SESSION_ERROR
                                Log.w(TAG, "openSession failed", e)
                            }
                        }
                    }
                    "onServiceDisconnected" -> {
                        sessionOpen = false
                        _status.value = GlyphStatus.SESSION_ERROR
                        runCatching { gmCls.getMethod("closeSession").invoke(gm) }
                    }
                }
                null
            }
            gmCls.getMethod("init", cbCls).invoke(gm, proxy)
        } catch (t: Throwable) {
            Log.w(TAG, "Glyph SDK init unavailable", t)
            _supported.value = false
            _status.value = GlyphStatus.UNAVAILABLE
            manager = null
        }
    }

    @Synchronized
    fun release() {
        brightnessJob?.cancel()
        brightnessJob = null
        val gm = manager
        if (gm != null) {
            runCatching {
                off()
                gm.javaClass.getMethod("closeSession").invoke(gm)
                gm.javaClass.getMethod("unInit").invoke(gm)
            }.onFailure { Log.w(TAG, "release failed", it) }
        }
        sessionOpen = false
        initialized = false
        manager = null
        if (_supported.value) _status.value = GlyphStatus.SESSION_ERROR
    }

    /** Turn all 6 Glyph Bar zones off. */
    fun off() {
        lastLevels = FloatArray(6)
        val gm = manager ?: return
        if (!sessionOpen) return
        runCatching { gm.javaClass.getMethod("turnOff").invoke(gm) }
            .onFailure { Log.w(TAG, "turnOff failed", it) }
    }

    /**
     * Drive the 6 vertical zones `A1` (index 0, top) .. `A6` (index 5, bottom).
     * Each entry is `0f..1f` normalized brightness.
     * Uses 1-arg `buildChannel(int)` primarily (and `buildChannelA()` when all 6 zones are full),
     * falling back to 2-arg `buildChannel(int, int)` when partial PWM dimming is requested.
     */
    fun setZones(levels: FloatArray) {
        lastLevels = FloatArray(6) { i -> levels.getOrElse(i) { 0f }.coerceIn(0f, 1f) }
        if (!_enabled.value || !_supported.value || !sessionOpen) return
        val gm = manager ?: return
        val scale = _brightness.value
        runCatching {
            val builder = gm.javaClass.getMethod("getGlyphFrameBuilder").invoke(gm)
            val bCls = builder.javaClass
            val build1: Method? = runCatching { bCls.getMethod("buildChannel", Int::class.javaPrimitiveType) }.getOrNull()
            val build2: Method? = runCatching {
                bCls.getMethod("buildChannel", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            }.getOrNull()
            val buildA: Method? = runCatching { bCls.getMethod("buildChannelA") }.getOrNull()

            val pwms = IntArray(6) { i ->
                val raw = lastLevels[i] * scale
                (raw * 4095f).toInt().coerceIn(0, 4095)
            }
            val anyLit = pwms.any { it > 20 }
            if (!anyLit) {
                off()
                return
            }

            val allFull = pwms.all { it >= 3900 }
            if (allFull && buildA != null && build2 == null) {
                buildA.invoke(builder)
            } else {
                for (i in 0 until 6) {
                    val pwm = pwms[i]
                    if (pwm <= 20) continue
                    val ch = channels[i]
                    when {
                        pwm < 3950 && build2 != null -> build2.invoke(builder, ch, pwm)
                        build1 != null -> build1.invoke(builder, ch)
                        build2 != null -> build2.invoke(builder, ch, pwm)
                    }
                }
            }
            val frame = bCls.getMethod("build").invoke(builder)
            gm.javaClass.getMethod("toggle", frame.javaClass).invoke(gm, frame)
        }.onFailure { e ->
            Log.w(TAG, "setZones failed", e)
            _status.value = GlyphStatus.SESSION_ERROR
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
