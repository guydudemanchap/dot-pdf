package com.dot.wall.service

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.view.Choreographer
import android.view.MotionEvent
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import com.dot.wall.data.WallConfig
import com.dot.wall.data.WallPrefs
import com.dot.wall.gl.DotWallRenderer
import com.dot.wall.hardware.WallHaptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Hardware-disciplined OpenGL ES 3.0 MSAA 4x Live Wallpaper Service for Nothing Phone (4a).
 *
 * Strict Zero-Drain Battery Guarantee:
 * - On-demand Choreographer loop renders frames ONLY while `renderer.needsNextFrame()` is true.
 * - Drops to exact `0 FPS / 0% GPU` whenever angular velocity settles to `0`, whenever
 *   `onVisibilityChanged(false)`, when `Locked Static` is active, when battery < 20% with
 *   Auto-Freeze enabled, or on Lock Screen / AOD when `pauseOnLockAndAod` is enabled.
 */
class DotWallService : WallpaperService() {

    override fun onCreate() {
        super.onCreate()
        WallPrefs.init(this)
        WallHaptics.init(this)
    }

    override fun onCreateEngine(): Engine = DotWallEngine()

    inner class DotWallEngine : Engine() {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var configJob: Job? = null

        private var glThread: HandlerThread? = null
        private var glHandler: Handler? = null
        private var glChoreographer: Choreographer? = null

        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var eglConfig: EGLConfig? = null

        private lateinit var renderer: DotWallRenderer
        private var visible = false
        private var surfaceReady = false
        private var frameScheduled = false
        private var surfaceW = 1080
        private var surfaceH = 2400

        private var lastX = 0f
        private var lastY = 0f
        private var totalDrag = 0f

        private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
        private val power by lazy { getSystemService(PowerManager::class.java) }

        private val batteryReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val lv = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 50)
                val sc = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val pct = (lv * 100) / sc
                val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                val lowFrozen = !plugged && pct < 20
                glHandler?.post {
                    renderer.setLowBatteryFrozen(lowFrozen)
                    if (canRenderNow()) requestSingleOrLoopFrame()
                }
            }
        }

        private val screenStateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                glHandler?.post {
                    if (canRenderNow()) {
                        requestSingleOrLoopFrame()
                    } else {
                        cancelChoreographer()
                    }
                }
            }
        }

        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                frameScheduled = false
                if (!canRenderNow()) return
                drawOneFrame()
                if (renderer.needsNextFrame() && canRenderNow()) {
                    scheduleNextOnGlThread()
                }
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(true)
            renderer = DotWallRenderer(
                density = resources.displayMetrics.density,
                isLiveWallpaper = true,
            )
            renderer.applyConfig(WallPrefs.config.value)

            val thread = HandlerThread("DotWallGL").apply { start() }
            glThread = thread
            glHandler = Handler(thread.looper)
            glHandler?.post {
                glChoreographer = Choreographer.getInstance()
            }

            ContextCompat.registerReceiver(
                this@DotWallService,
                batteryReceiver,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            val screenFilter = IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            ContextCompat.registerReceiver(
                this@DotWallService,
                screenStateReceiver,
                screenFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )

            configJob = scope.launch {
                WallPrefs.config.collect { cfg ->
                    glHandler?.post {
                        renderer.applyConfig(cfg)
                        if (canRenderNow()) {
                            requestSingleOrLoopFrame()
                        } else {
                            cancelChoreographer()
                        }
                    }
                }
            }
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            glHandler?.post {
                initEgl(holder)
                surfaceReady = eglSurface != EGL14.EGL_NO_SURFACE
                if (surfaceReady) {
                    renderer.onSurfaceCreated(null, null)
                    if (canRenderNow()) requestSingleOrLoopFrame()
                }
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            surfaceW = width.coerceAtLeast(1)
            surfaceH = height.coerceAtLeast(1)
            glHandler?.post {
                if (surfaceReady) {
                    renderer.onSurfaceChanged(null, surfaceW, surfaceH)
                    if (canRenderNow()) requestSingleOrLoopFrame()
                }
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            this.visible = visible
            glHandler?.post {
                if (visible && canRenderNow()) {
                    requestSingleOrLoopFrame()
                } else {
                    cancelChoreographer()
                }
            }
        }

        override fun onTouchEvent(event: MotionEvent) {
            super.onTouchEvent(event)
            val cfg = WallPrefs.config.value
            if (cfg.lockAngleAndTouch) return
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.x
                    lastY = event.y
                    totalDrag = 0f
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    lastX = event.x
                    lastY = event.y
                    totalDrag += abs(dx) + abs(dy)
                    val normX = (event.x / surfaceW.coerceAtLeast(1)).coerceIn(0f, 1f)
                    glHandler?.post {
                        renderer.onTouchDrag(normX, dx, dy, isWallpaperTouch = true)
                        if (canRenderNow()) requestSingleOrLoopFrame()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (totalDrag < 20f) {
                        val normX = (event.x / surfaceW.coerceAtLeast(1)).coerceIn(0f, 1f)
                        glHandler?.post {
                            renderer.onTapImpulse(normX, isWallpaperTouch = true)
                            if (canRenderNow()) requestSingleOrLoopFrame()
                        }
                    }
                }
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            visible = false
            glHandler?.post {
                cancelChoreographer()
                surfaceReady = false
                renderer.release()
                destroyEgl()
            }
        }

        override fun onDestroy() {
            configJob?.cancel()
            scope.cancel()
            runCatching { unregisterReceiver(batteryReceiver) }
            runCatching { unregisterReceiver(screenStateReceiver) }
            glHandler?.post {
                cancelChoreographer()
                renderer.release()
                destroyEgl()
                glThread?.quitSafely()
            }
            super.onDestroy()
        }

        private fun canRenderNow(): Boolean {
            if (!visible || !surfaceReady || eglSurface == EGL14.EGL_NO_SURFACE) return false
            val cfg: WallConfig = WallPrefs.config.value
            if (cfg.pauseOnLockAndAod) {
                val interactive = runCatching { power?.isInteractive ?: true }.getOrDefault(true)
                if (!interactive) return false
                // In wallpaper preview picker, allow rendering; on actual lockscreen when keyguard locked, pause!
                if (!isPreview && runCatching { keyguard?.isKeyguardLocked ?: false }.getOrDefault(false)) {
                    return false
                }
            }
            return true
        }

        private fun requestSingleOrLoopFrame() {
            if (!canRenderNow()) return
            drawOneFrame()
            if (renderer.needsNextFrame()) {
                scheduleNextOnGlThread()
            }
        }

        private fun scheduleNextOnGlThread() {
            if (frameScheduled) return
            frameScheduled = true
            glChoreographer?.postFrameCallback(frameCallback)
        }

        private fun cancelChoreographer() {
            frameScheduled = false
            glChoreographer?.removeFrameCallback(frameCallback)
        }

        private fun drawOneFrame() {
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return
            if (EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                renderer.onDrawFrame(null)
                EGL14.eglSwapBuffers(eglDisplay, eglSurface)
            }
        }

        private fun initEgl(holder: SurfaceHolder) {
            destroyEgl()
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) return

            val msaaAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 0,
                EGL14.EGL_DEPTH_SIZE, 24,
                EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT
                EGL14.EGL_SAMPLE_BUFFERS, 1,
                EGL14.EGL_SAMPLES, 4,
                EGL14.EGL_NONE,
            )
            val fallbackAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 0,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE,
            )

            val configs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            val chosen = if (EGL14.eglChooseConfig(eglDisplay, msaaAttribs, 0, configs, 0, 1, num, 0) && num[0] > 0) {
                configs[0]
            } else if (EGL14.eglChooseConfig(eglDisplay, fallbackAttribs, 0, configs, 0, 1, num, 0) && num[0] > 0) {
                configs[0]
            } else {
                null
            } ?: return
            eglConfig = chosen

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, chosen, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            val surfAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, chosen, holder.surface, surfAttribs, 0)
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        }

        private fun destroyEgl() {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            eglSurface = EGL14.EGL_NO_SURFACE
        }
    }
}
