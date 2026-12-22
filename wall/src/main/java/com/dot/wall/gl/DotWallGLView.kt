package com.dot.wall.gl

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.view.Choreographer
import android.view.MotionEvent
import com.dot.wall.data.WallConfig
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import kotlin.math.abs

/**
 * Interactive MSAA 4x OpenGL ES 3.0 preview view for the Dot Wall companion app.
 * Uses `RENDERMODE_WHEN_DIRTY` + Choreographer scheduling so idle/frozen states sit at strict 0 FPS.
 */
@SuppressLint("ViewConstructor")
class DotWallGLView(
    context: Context,
    onTelemetry: (rpm: Float, yawDeg: Int, pitchDeg: Int, active: Boolean) -> Unit,
    private val onCameraSettled: (yaw: Float, pitch: Float) -> Unit,
) : GLSurfaceView(context) {

    val wallRenderer = DotWallRenderer(
        density = context.resources.displayMetrics.density,
        isLiveWallpaper = false,
        onTelemetry = onTelemetry,
    )

    private var frameScheduled = false
    private var attached = false
    private var lastX = 0f
    private var lastY = 0f
    private var totalDrag = 0f

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            if (!attached) return
            requestRender()
            if (wallRenderer.needsNextFrame()) {
                scheduleNextFrame()
            }
        }
    }

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(MsaaConfigChooser())
        setRenderer(wallRenderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        preserveEGLContextOnPause = true
    }

    fun updateConfig(cfg: WallConfig) {
        queueEvent {
            wallRenderer.applyConfig(cfg)
            post { wakeRenderer() }
        }
    }

    fun setDriveHeld(held: Boolean) {
        queueEvent {
            wallRenderer.setDriveHeld(held)
            post { wakeRenderer() }
        }
    }

    fun captureCurrentPose(onResult: (angle: Float, yaw: Float, pitch: Float) -> Unit) {
        queueEvent {
            val a = wallRenderer.currentPoseAngle()
            val (y, p) = wallRenderer.currentCameraAngles()
            post { onResult(a, y, p) }
        }
    }

    fun wakeRenderer() {
        if (!attached) return
        requestRender()
        if (!frameScheduled) {
            scheduleNextFrame()
        }
    }

    private fun scheduleNextFrame() {
        if (frameScheduled || !attached) return
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        wakeRenderer()
    }

    override fun onDetachedFromWindow() {
        attached = false
        frameScheduled = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        super.onDetachedFromWindow()
    }

    override fun onPause() {
        frameScheduled = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (attached) wakeRenderer()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                totalDrag = 0f
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastX
                val dy = event.y - lastY
                lastX = event.x
                lastY = event.y
                totalDrag += abs(dx) + abs(dy)
                val normX = (event.x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                queueEvent {
                    wallRenderer.onTouchDrag(normX, dx, dy, isWallpaperTouch = false)
                }
                wakeRenderer()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val normX = (event.x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                if (totalDrag < 18f) {
                    queueEvent { wallRenderer.onTapImpulse(normX, isWallpaperTouch = false) }
                    wakeRenderer()
                } else {
                    queueEvent {
                        val (y, p) = wallRenderer.currentCameraAngles()
                        post { onCameraSettled(y, p) }
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** MSAA 4x EGL10 config chooser with graceful fallback if 4x multisampling is unavailable. */
    private class MsaaConfigChooser : EGLConfigChooser {
        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
            val msaaAttribs = intArrayOf(
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 0,
                EGL10.EGL_DEPTH_SIZE, 24,
                EGL10.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT
                EGL10.EGL_SAMPLE_BUFFERS, 1,
                EGL10.EGL_SAMPLES, 4,
                EGL10.EGL_NONE,
            )
            val fallbackAttribs = intArrayOf(
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 0,
                EGL10.EGL_DEPTH_SIZE, 16,
                EGL10.EGL_RENDERABLE_TYPE, 0x0004, // EGL_OPENGL_ES2_BIT
                EGL10.EGL_NONE,
            )
            return pick(egl, display, msaaAttribs) ?: pick(egl, display, fallbackAttribs)
                ?: error("No compatible OpenGL ES 3.0 EGLConfig found")
        }

        private fun pick(egl: EGL10, display: EGLDisplay, attribs: IntArray): EGLConfig? {
            val num = IntArray(1)
            if (!egl.eglChooseConfig(display, attribs, null, 0, num) || num[0] <= 0) return null
            val configs = arrayOfNulls<EGLConfig>(num[0])
            if (!egl.eglChooseConfig(display, attribs, configs, configs.size, num)) return null
            return configs.firstOrNull()
        }
    }
}
