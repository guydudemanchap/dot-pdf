package app.dottools.sensors

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.dottools.core.Signal
import app.dottools.core.Step
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The camera flash as a torch, with brightness steps where the phone supports them. */
object Torch {
    val on = MutableStateFlow(false)
    val level = MutableStateFlow(1)
    /** True while any signal (SOS, Morse, beacon…) is flashing. */
    val sos = MutableStateFlow(false)

    /** What's flashing right now, or null. */
    val signal = MutableStateFlow<String?>(null)

    /** Which character of a Morse message is being sent, or −1. */
    val position = MutableStateFlow(-1)
    var maxLevel = 1
        private set
    var available = false
        private set

    private var manager: CameraManager? = null
    private var cameraId: String? = null
    private var sosJob: Job? = null
    private val signalGen = java.util.concurrent.atomic.AtomicInteger(0)
    private val timing = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        val m = context.getSystemService(CameraManager::class.java) ?: return
        manager = m
        try {
            val ids = m.cameraIdList
            cameraId = ids.firstOrNull { id ->
                val ch = m.getCameraCharacteristics(id)
                ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: ids.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            val id = cameraId ?: return
            available = true
            if (Build.VERSION.SDK_INT >= 33) {
                maxLevel = (m.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1).coerceAtLeast(1)
                level.value = maxLevel
            }
            m.registerTorchCallback(
                object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(changed: String, enabled: Boolean) {
                        if (changed == cameraId) on.value = enabled
                    }

                    override fun onTorchStrengthLevelChanged(changed: String, newStrengthLevel: Int) {
                        if (changed == cameraId && newStrengthLevel > 0) level.value = newStrengthLevel
                    }
                },
                Handler(Looper.getMainLooper()),
            )
        } catch (_: Exception) {
            available = false
        }
    }

    private fun apply(enabled: Boolean) {
        val id = cameraId ?: return
        val m = manager ?: return
        try {
            if (enabled && Build.VERSION.SDK_INT >= 33 && maxLevel > 1) {
                m.turnOnTorchWithStrengthLevel(id, level.value.coerceIn(1, maxLevel))
            } else {
                m.setTorchMode(id, enabled)
            }
        } catch (_: Exception) {
            // camera busy (another app is using it)
        }
    }

    fun set(enabled: Boolean) {
        stopSos()
        apply(enabled)
    }

    fun toggle() = set(!on.value)

    fun setLevel(l: Int) {
        level.value = l.coerceIn(1, maxLevel)
        if (on.value) apply(true)
    }

    /** Plays the international SOS. */
    fun startSos() = play("SOS", Signal.SOS.steps(), repeat = true)

    /**
     * Flashes a sequence of on/off steps. Timing runs off its own clock (not the screen), stays
     * exact over long repeats, and keeps going with the screen off thanks to [SignalService].
     */
    @Synchronized
    fun play(name: String, steps: List<Step>, repeat: Boolean) {
        stopSignal()
        if (steps.isEmpty() || cameraId == null) return
        val myGen = signalGen.incrementAndGet()
        signal.value = name
        position.value = -1
        sos.value = true
        appContext?.let { SignalService.start(it) }
        sosJob = timing.launch {
            var target = SystemClock.elapsedRealtime()
            try {
                do {
                    for (st in steps) {
                        if (!isActive || signalGen.get() != myGen) break
                        apply(st.on)
                        position.value = st.charIndex
                        target += st.ms
                        val wait = target - SystemClock.elapsedRealtime()
                        if (wait > 0) delay(wait)
                    }
                } while (repeat && isActive && signalGen.get() == myGen)
            } finally {
                // Only touch the hardware or state if this coroutine is still the active generation.
                if (signalGen.get() == myGen) {
                    apply(false)
                    signal.value = null
                    position.value = -1
                    sos.value = false
                }
            }
        }
    }

    @Synchronized
    fun stopSignal() {
        signalGen.incrementAndGet()
        sosJob?.cancel()
        sosJob = null
        val wasOn = sos.value
        sos.value = false
        signal.value = null
        position.value = -1
        if (wasOn) apply(false)
    }

    fun stopSos() = stopSignal()
}
