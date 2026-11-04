package app.dottools.sensors

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.Looper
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
    val sos = MutableStateFlow(false)
    var maxLevel = 1
        private set
    var available = false
        private set

    private var manager: CameraManager? = null
    private var cameraId: String? = null
    private var sosJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun init(context: Context) {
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

    fun startSos() {
        sosJob?.cancel()
        sos.value = true
        sosJob = scope.launch {
            val dot = 180L
            val dash = 540L
            val marks = listOf(dot, dot, dot, dash, dash, dash, dot, dot, dot)
            while (isActive) {
                marks.forEachIndexed { i, len ->
                    apply(true)
                    delay(len)
                    apply(false)
                    delay(if (i == 2 || i == 5) 540L else 180L)
                }
                delay(1260L)
            }
        }
    }

    fun stopSos() {
        sosJob?.cancel()
        sosJob = null
        if (sos.value) {
            sos.value = false
            apply(false)
        }
    }
}
