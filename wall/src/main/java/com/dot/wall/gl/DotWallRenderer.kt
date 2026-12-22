package com.dot.wall.gl

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import com.dot.wall.data.DotSpacing
import com.dot.wall.data.DotStyle
import com.dot.wall.data.MachineId
import com.dot.wall.data.MotionPolicy
import com.dot.wall.data.WallConfig
import com.dot.wall.hardware.WallHaptics
import com.dot.wall.physics.CeilingFanKinematics
import com.dot.wall.physics.DaVinciWheelPhysics
import com.dot.wall.physics.GenevaKinematics
import com.dot.wall.physics.JansenKinematics
import com.dot.wall.physics.V6Kinematics
import com.dot.wall.physics.Vec2
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shared OpenGL ES 3.0 Unlit 2-Pass Hidden-Line Renderer ("Red Crank Core") powering BOTH
 * the live companion preview AND `DotWallService` (`WallpaperService`).
 *
 * STRICT 3-COLOR PALETTE ONLY:
 * - `#000000` Pure OLED Black (Pass 1 solid hidden-line occluders)
 * - `#FFFFFF` Pure White (Pass 2 vector edges + background dot matrix)
 * - `#D71921` Surgical Nothing Red (kinetic crank core, spines, sparks, center crosshair)
 *
 * ZERO PBR shading, ZERO colored lights, ZERO brown/grey mud, ZERO per-frame heap allocations.
 */
class DotWallRenderer(
    private val density: Float,
    private val isLiveWallpaper: Boolean = false,
    private val onTelemetry: ((rpm: Float, yawDeg: Int, pitchDeg: Int, active: Boolean) -> Unit)? = null,
) : GLSurfaceView.Renderer {

    private class GlMesh(data: MeshData) {
        val triVbo: Int
        val triCount: Int
        val edgeVbo: Int
        val edgeCount: Int

        init {
            val bufs = IntArray(2)
            GLES30.glGenBuffers(2, bufs, 0)
            triVbo = bufs[0]
            edgeVbo = bufs[1]
            triCount = data.triVerts.size / 3
            edgeCount = data.edgeVerts.size / 3

            if (triCount > 0) {
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, triVbo)
                val fb = toFloatBuffer(data.triVerts)
                GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.triVerts.size * 4, fb, GLES30.GL_STATIC_DRAW)
            }
            if (edgeCount > 0) {
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, edgeVbo)
                val fb = toFloatBuffer(data.edgeVerts)
                GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.edgeVerts.size * 4, fb, GLES30.GL_STATIC_DRAW)
            }
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        }

        fun release() {
            GLES30.glDeleteBuffers(2, intArrayOf(triVbo, edgeVbo), 0)
        }
    }

    private class DrawCmd {
        var mesh: GlMesh? = null
        val model = FloatArray(16)
        var r = 1f; var g = 1f; var b = 1f; var a = 1f
        var solidRed = false
        var translucentEdgesOnly = false
    }

    // GL shaders
    private var prog3d = 0
    private var uMvpLoc = -1
    private var uColorLoc = -1

    private var progDots = 0
    private var uDotSizeLoc = -1
    private var uDotColorLoc = -1
    private var dotVbo = 0
    private var dotVertexCount = 0
    private var lastDotKey = -1

    private var crosshairVbo = 0

    // Pre-built GPU meshes (allocated once in onSurfaceCreated)
    private lateinit var unitBox: GlMesh
    private lateinit var unitLink: GlMesh
    private lateinit var cylZ: GlMesh
    private lateinit var cylY: GlMesh
    private lateinit var cylX: GlMesh
    private lateinit var openSleeveY: GlMesh
    private lateinit var pinSphere: GlMesh
    private lateinit var fanBlade: GlMesh
    private lateinit var fanSpine: GlMesh
    private lateinit var motorBell: GlMesh
    private lateinit var motorRing: GlMesh
    private lateinit var rimOuter: GlMesh
    private lateinit var rimInner: GlMesh
    private lateinit var hubDisc: GlMesh
    private lateinit var genevaWheel: GlMesh
    private lateinit var genevaDriveDisc: GlMesh
    private lateinit var crankWeb: GlMesh
    private lateinit var flywheelRing: GlMesh
    private lateinit var timingRing: GlMesh
    private lateinit var sparkTorus: GlMesh
    private lateinit var pistonRing: GlMesh
    private lateinit var camRing: GlMesh

    // Pre-allocated command pool (zero GC during 120 Hz frames)
    private val cmds = Array(180) { DrawCmd() }
    private var cmdCount = 0

    // Matrices (zero allocation)
    private val projM = FloatArray(16)
    private val viewM = FloatArray(16)
    private val vpM = FloatArray(16)
    private val mvpM = FloatArray(16)
    private val rootM = FloatArray(16)
    private val tmpM = FloatArray(16)

    // Viewport
    @Volatile private var viewW = 1080
    @Volatile private var viewH = 2400

    // Live configuration snapshot (thread-safe handoff from UI / DataStore)
    @Volatile private var config = WallConfig()
    @Volatile private var lowBatteryFrozen = false
    @Volatile private var driveHeld = false

    // Camera spherical orbit state (smoothly damped)
    private var curYaw = config.yaw
    private var curPitch = config.pitch
    private var targetYaw = config.yaw
    private var targetPitch = config.pitch

    // Physics state
    private var theta = 0f
    private var omega = 0f
    private val daVinci = DaVinciWheelPhysics()
    private var lastGenevaEngaged = false
    private var lastHapticSector = 0
    private var lastStepNs = 0L
    private var lastTelemetryMs = 0L
    private var glReady = false

    fun applyConfig(next: WallConfig) {
        val prev = config
        config = next
        if (next.machine != prev.machine) {
            theta = next.frozenAngle
            omega = if (next.motionPolicy == MotionPolicy.SLOW_IDLE) 1.0f else 0f
            daVinci.settleStatic(theta)
            lastGenevaEngaged = GenevaKinematics.solve(theta).engaged
        }
        if (next.yaw != prev.yaw || next.pitch != prev.pitch) {
            targetYaw = next.yaw
            targetPitch = next.pitch.coerceIn(-1.42f, 1.42f)
        }
        if (next.motionPolicy == MotionPolicy.LOCKED_STATIC && prev.motionPolicy != MotionPolicy.LOCKED_STATIC) {
            omega = 0f
        }
    }

    fun setLowBatteryFrozen(frozen: Boolean) {
        lowBatteryFrozen = frozen
        if (frozen) omega = 0f
    }

    fun setDriveHeld(held: Boolean) {
        driveHeld = held
        if (held) {
            WallHaptics.click(0.65f)
            if (omega < 2.2f) omega = 2.6f
        }
    }

    fun currentPoseAngle(): Float = theta
    fun currentCameraAngles(): Pair<Float, Float> = targetYaw to targetPitch

    /**
     * Touch-drag handler supporting:
     * - Left 36% vertical pull-rod drive on Machine 01 (Ceiling Fan)
     * - 360° spherical camera orbit + kinetic impulse on all 5 machines
     */
    fun onTouchDrag(normX: Float, dxPx: Float, dyPx: Float, isWallpaperTouch: Boolean) {
        val cfg = config
        if (isWallpaperTouch && cfg.lockAngleAndTouch) return
        if (isEffectiveFrozen(cfg)) return

        if (cfg.machine == MachineId.CEILING_FAN && normX < 0.36f) {
            // Direct playable pull-rod on left 36% of screen
            val dyWorld = -dyPx / (viewH.coerceAtLeast(1) * 0.25f)
            val impulse = CeilingFanKinematics.rodDeltaToAngularImpulse(theta, dyWorld)
            theta += impulse * 0.085f
            omega = (omega * 0.65f + impulse * 2.2f).coerceIn(-14f, 14f)
            WallHaptics.tick(0.38f, minIntervalMs = 55L)
            return
        }

        // 360° camera orbit + subtle kinetic nudge
        if (!cfg.lockAngleAndTouch) {
            val scale = 2.8f / viewW.coerceAtLeast(1)
            targetYaw += dxPx * scale
            targetPitch = (targetPitch + dyPx * scale).coerceIn(-1.40f, 1.40f)
        }
        val spinNudge = (dxPx - dyPx * 0.35f) / viewW.coerceAtLeast(1) * 5.2f
        omega = (omega + spinNudge).coerceIn(-12f, 12f)
    }

    fun onTapImpulse(normX: Float, isWallpaperTouch: Boolean) {
        val cfg = config
        if (isWallpaperTouch && cfg.lockAngleAndTouch) return
        if (isEffectiveFrozen(cfg)) return
        omega = (omega + if (cfg.machine == MachineId.CEILING_FAN && normX < 0.36f) 4.8f else 3.4f).coerceIn(-12f, 12f)
        WallHaptics.click(0.70f)
    }

    private fun isEffectiveFrozen(cfg: WallConfig): Boolean =
        cfg.motionPolicy == MotionPolicy.LOCKED_STATIC || (cfg.autoFreezeLowBattery && lowBatteryFrozen)

    /** True ONLY when physics or camera damping is still active — enables strict 0 FPS idle sleep! */
    fun needsNextFrame(): Boolean {
        val cfg = config
        if (isEffectiveFrozen(cfg)) {
            val camMoving = abs(targetYaw - curYaw) > 0.001f || abs(targetPitch - curPitch) > 0.001f
            return camMoving
        }
        if (driveHeld || cfg.motionPolicy == MotionPolicy.SLOW_IDLE) return true
        val camMoving = abs(targetYaw - curYaw) > 0.0008f || abs(targetPitch - curPitch) > 0.0008f
        val physMoving = abs(omega) > 0.004f
        val armMoving = cfg.machine == MachineId.DA_VINCI_WHEEL && daVinci.relVel.any { abs(it) > 0.02f }
        return camMoving || physMoving || armMoving
    }

    override fun onSurfaceCreated(gl: GL10?, eglConfig: EGLConfig?) {
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        prog3d = buildProgram(VS_3D, FS_3D)
        uMvpLoc = GLES30.glGetUniformLocation(prog3d, "uMvp")
        uColorLoc = GLES30.glGetUniformLocation(prog3d, "uColor")

        progDots = buildProgram(VS_DOTS, FS_DOTS)
        uDotSizeLoc = GLES30.glGetUniformLocation(progDots, "uPointSize")
        uDotColorLoc = GLES30.glGetUniformLocation(progDots, "uColor")

        val b = IntArray(2)
        GLES30.glGenBuffers(2, b, 0)
        dotVbo = b[0]
        crosshairVbo = b[1]

        // Build all 3D hardware meshes once
        unitBox = GlMesh(MeshBuilder.box(1f, 1f, 1f))
        unitLink = GlMesh(MeshBuilder.linkBar(1f, 1f, 1f))
        cylZ = GlMesh(MeshBuilder.cylinder(0.5f, 1f, segments = 20, axis = 'Z'))
        cylY = GlMesh(MeshBuilder.cylinder(0.5f, 1f, segments = 20, axis = 'Y'))
        cylX = GlMesh(MeshBuilder.cylinder(0.5f, 1f, segments = 20, axis = 'X'))
        openSleeveY = GlMesh(MeshBuilder.cylinder(0.5f, 1f, segments = 20, axis = 'Y', capped = false, addAxialGuides = 4))
        pinSphere = GlMesh(MeshBuilder.sphere(0.5f, latSeg = 8, lonSeg = 14))

        fanBlade = GlMesh(
            MeshBuilder.ceilingFanBlade(
                CeilingFanKinematics.BLADE_START,
                CeilingFanKinematics.BLADE_END,
                pitchRad = CeilingFanKinematics.BLADE_PITCH_RAD,
            ),
        )
        fanSpine = GlMesh(
            MeshBuilder.bladeSpineRib(
                CeilingFanKinematics.BLADE_START,
                CeilingFanKinematics.BLADE_END,
                pitchRad = CeilingFanKinematics.BLADE_PITCH_RAD,
            ),
        )
        motorBell = GlMesh(MeshBuilder.cylinder(0.56f, 0.42f, segments = 28, axis = 'Z'))
        motorRing = GlMesh(MeshBuilder.hollowRing(0.62f, 0.48f, 0.08f, segments = 32))

        rimOuter = GlMesh(MeshBuilder.hollowRing(DaVinciWheelPhysics.OUTER_R, DaVinciWheelPhysics.OUTER_R - 0.14f, 0.12f, segments = 48))
        rimInner = GlMesh(MeshBuilder.hollowRing(DaVinciWheelPhysics.INNER_R, DaVinciWheelPhysics.INNER_R - 0.12f, 0.12f, segments = 40))
        hubDisc = GlMesh(MeshBuilder.cylinder(0.36f, 0.48f, segments = 24, axis = 'Z'))

        genevaWheel = GlMesh(MeshBuilder.genevaWheel6Slot(GenevaKinematics.WHEEL_R, depth = 0.22f))
        genevaDriveDisc = GlMesh(MeshBuilder.hollowRing(GenevaKinematics.CRANK_R * 0.80f, 0.18f, 0.14f, segments = 32))

        crankWeb = GlMesh(MeshBuilder.crankCounterweight(radius = 0.72f, depth = 0.13f))
        flywheelRing = GlMesh(MeshBuilder.hollowRing(1.18f, 0.96f, 0.14f, segments = 40))
        timingRing = GlMesh(MeshBuilder.hollowRing(0.76f, 0.60f, 0.10f, segments = 32))
        sparkTorus = GlMesh(MeshBuilder.torus(majorR = 0.34f, minorR = 0.045f, majorSeg = 24, minorSeg = 6))
        pistonRing = GlMesh(MeshBuilder.hollowRing(0.42f, 0.36f, 0.05f, segments = 24))
        camRing = GlMesh(MeshBuilder.hollowRing(0.24f, 0.15f, 0.08f, segments = 20))

        curYaw = config.yaw
        curPitch = config.pitch
        targetYaw = config.yaw
        targetPitch = config.pitch
        theta = config.frozenAngle
        daVinci.settleStatic(theta)
        lastStepNs = System.nanoTime()
        glReady = true
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewW = width.coerceAtLeast(1)
        viewH = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewW, viewH)
        val aspect = viewW.toFloat() / viewH.toFloat()
        Matrix.perspectiveM(projM, 0, FOV_DEG, aspect, 0.5f, 60f)
        lastDotKey = -1 // Rebuild dot grid vertices for exact viewport pixel spacing
    }

    override fun onDrawFrame(gl: GL10?) {
        if (!glReady) return
        val nowNs = System.nanoTime()
        val dt = ((nowNs - lastStepNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastStepNs = nowNs

        stepSimulation(dt)
        renderFrame()
    }

    private fun stepSimulation(dt: Float) {
        val cfg = config
        // Smooth spherical camera damping
        val camAlpha = 1f - exp((-11f * dt).toDouble()).toFloat()
        curYaw += (targetYaw - curYaw) * camAlpha
        curPitch += (targetPitch - curPitch) * camAlpha
        if (abs(targetYaw - curYaw) < 0.0004f) curYaw = targetYaw
        if (abs(targetPitch - curPitch) < 0.0004f) curPitch = targetPitch

        val frozen = isEffectiveFrozen(cfg)
        if (!frozen) {
            if (driveHeld) {
                val targetSpeed = when (cfg.machine) {
                    MachineId.V6_ENGINE -> 8.2f
                    MachineId.CEILING_FAN -> 5.8f
                    MachineId.THEO_JANSEN -> 3.6f
                    MachineId.GENEVA_DRIVE -> 3.0f
                    MachineId.DA_VINCI_WHEEL -> 2.4f
                }
                omega += (targetSpeed - omega) * (1f - exp((-6.5f * dt).toDouble()).toFloat())
            } else if (cfg.motionPolicy == MotionPolicy.SLOW_IDLE) {
                val idleSpeed = when (cfg.machine) {
                    MachineId.V6_ENGINE -> 2.1f
                    MachineId.CEILING_FAN -> 1.15f
                    MachineId.THEO_JANSEN -> 1.25f
                    MachineId.GENEVA_DRIVE -> 1.05f
                    MachineId.DA_VINCI_WHEEL -> 0.85f
                }
                omega += (idleSpeed - omega) * (1f - exp((-2.4f * dt).toDouble()).toFloat())
            } else {
                // Interact Only: smooth coasting decay to 0 FPS sleep
                val damp = when (cfg.machine) {
                    MachineId.CEILING_FAN -> 0.72f
                    MachineId.DA_VINCI_WHEEL -> 0.85f
                    MachineId.V6_ENGINE -> 1.15f
                    else -> 1.05f
                }
                omega *= exp((-damp * dt).toDouble()).toFloat()
                if (abs(omega) < 0.004f) omega = 0f
            }

            theta += omega * dt

            if (cfg.machine == MachineId.DA_VINCI_WHEEL) {
                daVinci.step(theta, dt)
            }

            // Mechanical X-axis haptic detents (throttled cleanly, never buzzy)
            if (!isLiveWallpaper || !cfg.lockAngleAndTouch) {
                if (cfg.machine == MachineId.GENEVA_DRIVE && abs(omega) > 0.15f) {
                    val gp = GenevaKinematics.solve(theta)
                    if (gp.engaged != lastGenevaEngaged) {
                        lastGenevaEngaged = gp.engaged
                        WallHaptics.click(if (gp.engaged) 0.78f else 0.55f)
                    }
                } else if (abs(omega) > 0.6f && driveHeld) {
                    val sector = (theta / (PI.toFloat() / 3f)).toInt()
                    if (sector != lastHapticSector) {
                        lastHapticSector = sector
                        WallHaptics.tick(0.32f, minIntervalMs = 85L)
                    }
                }
            }
        }

        // Throttled telemetry callback (~12 Hz) for companion app header readout
        val cb = onTelemetry
        if (cb != null) {
            val nowMs = SystemClock.elapsedRealtime()
            if (nowMs - lastTelemetryMs > 85L) {
                lastTelemetryMs = nowMs
                val rpm = abs(omega) * 60f / (2f * PI.toFloat())
                cb(rpm, Math.toDegrees(curYaw.toDouble()).toInt(), Math.toDegrees(curPitch.toDouble()).toInt(), needsNextFrame())
            }
        }
    }

    private fun renderFrame() {
        val cfg = config
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        // 0. Background Dot Matrix Underlay (drawn FIRST with depth write OFF so 3D #000000 occluders mask dots cleanly!)
        if (cfg.dotGridEnabled) {
            drawBackgroundDotGrid(cfg)
        }

        // Compute Camera ViewProjection (`FOV = 34°`, portrait-adaptive spherical orbit camera)
        val aspect = viewW.toFloat() / viewH.coerceAtLeast(1).toFloat()
        val camDist = computeCameraDistance(cfg.machine, aspect)
        val cp = cos(curPitch)
        val eyeX = camDist * cp * sin(curYaw)
        val eyeY = camDist * sin(curPitch)
        val eyeZ = camDist * cp * cos(curYaw)
        Matrix.setLookAtM(viewM, 0, eyeX, eyeY, eyeZ, 0f, 0f, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(vpM, 0, projM, 0, viewM, 0)

        // World framing root transform: scalePct (52%..105%) + aspect-consistent verticalOffset
        val scaleFactor = (cfg.scalePct.coerceIn(52, 105) / 100f)
        val verticalSpanScale = camDist / BASE_CAM_DIST
        Matrix.setIdentityM(rootM, 0)
        Matrix.translateM(rootM, 0, 0f, cfg.verticalOffset * 3.8f * verticalSpanScale, 0f)
        Matrix.scaleM(rootM, 0, scaleFactor, scaleFactor, scaleFactor)

        // Populate pre-allocated 3D DrawCmd list for active machine
        cmdCount = 0
        when (cfg.machine) {
            MachineId.CEILING_FAN -> buildCeilingFan()
            MachineId.DA_VINCI_WHEEL -> buildDaVinciWheel()
            MachineId.THEO_JANSEN -> buildTheoJansen()
            MachineId.GENEVA_DRIVE -> buildGenevaDrive()
            MachineId.V6_ENGINE -> buildV6Engine()
        }

        GLES30.glUseProgram(prog3d)
        GLES30.glEnableVertexAttribArray(0)

        // PASS 1 — Pure Unlit `#000000` Hidden-Line Occluder (plus solid `#D71921` core accents)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glPolygonOffset(1.0f, 1.0f)

        for (i in 0 until cmdCount) {
            val c = cmds[i]
            val m = c.mesh ?: continue
            if (c.translucentEdgesOnly || m.triCount == 0) continue
            Matrix.multiplyMM(mvpM, 0, vpM, 0, c.model, 0)
            GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, mvpM, 0)
            if (c.solidRed) {
                GLES30.glUniform4f(uColorLoc, RED_R, RED_G, RED_B, 1f)
            } else {
                GLES30.glUniform4f(uColorLoc, 0f, 0f, 0f, 1f)
            }
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, m.triVbo)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, 0)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, m.triCount)
        }

        // PASS 2 — Crisp Anti-Aliased Unlit Vector Edges (`#FFFFFF` or `#D71921`)
        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glLineWidth((density * 1.15f).coerceIn(2.0f, 3.6f))

        for (i in 0 until cmdCount) {
            val c = cmds[i]
            val m = c.mesh ?: continue
            if (c.translucentEdgesOnly || m.edgeCount == 0) continue
            Matrix.multiplyMM(mvpM, 0, vpM, 0, c.model, 0)
            GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, mvpM, 0)
            GLES30.glUniform4f(uColorLoc, c.r, c.g, c.b, c.a)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, m.edgeVbo)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, 0)
            GLES30.glDrawArrays(GLES30.GL_LINES, 0, m.edgeCount)
        }

        // PASS 3 — Faint 22% Alpha Cylinder Sleeves (V6 Engine) with depth write off
        GLES30.glDepthMask(false)
        GLES30.glLineWidth((density * 0.85f).coerceIn(1.5f, 2.5f))
        for (i in 0 until cmdCount) {
            val c = cmds[i]
            val m = c.mesh ?: continue
            if (!c.translucentEdgesOnly || m.edgeCount == 0) continue
            Matrix.multiplyMM(mvpM, 0, vpM, 0, c.model, 0)
            GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, mvpM, 0)
            GLES30.glUniform4f(uColorLoc, c.r, c.g, c.b, c.a)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, m.edgeVbo)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, 0)
            GLES30.glDrawArrays(GLES30.GL_LINES, 0, m.edgeCount)
        }

        GLES30.glDepthMask(true)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDisableVertexAttribArray(0)
    }

    // ------------------------------------------------------------------ Background Dot Grid Underlay

    private fun drawBackgroundDotGrid(cfg: WallConfig) {
        val spacingPx = (cfg.dotSpacing.dp * density).coerceAtLeast(18f)
        val dotKey = viewW * 31 + viewH * 17 + cfg.dotSpacing.ordinal
        if (dotKey != lastDotKey) {
            lastDotKey = dotKey
            val cols = ((viewW / spacingPx).toInt() + 2).coerceAtLeast(2)
            val rows = ((viewH / spacingPx).toInt() + 2).coerceAtLeast(2)
            val offX = (viewW - (cols - 1) * spacingPx) * 0.5f
            val offY = (viewH - (rows - 1) * spacingPx) * 0.5f
            val pts = FloatArray(cols * rows * 2)
            var idx = 0
            for (r in 0 until rows) {
                val py = offY + r * spacingPx
                val ndcY = 1f - 2f * (py / viewH)
                for (c in 0 until cols) {
                    val px = offX + c * spacingPx
                    val ndcX = 2f * (px / viewW) - 1f
                    pts[idx++] = ndcX
                    pts[idx++] = ndcY
                }
            }
            dotVertexCount = cols * rows
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, dotVbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, pts.size * 4, toFloatBuffer(pts), GLES30.GL_STATIC_DRAW)

            // Micro center crosshair reticle in NDC
            val armX = (14f * density) / viewW
            val armY = (14f * density) / viewH
            val gapX = (4f * density) / viewW
            val gapY = (4f * density) / viewH
            val cross = floatArrayOf(
                -armX, 0f, -gapX, 0f,
                gapX, 0f, armX, 0f,
                0f, -armY, 0f, -gapY,
                0f, gapY, 0f, armY,
            )
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, crosshairVbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, cross.size * 4, toFloatBuffer(cross), GLES30.GL_STATIC_DRAW)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        }

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        val alpha = (cfg.dotOpacityPct.coerceIn(5, 35) / 100f)
        GLES30.glUseProgram(progDots)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glUniform1f(uDotSizeLoc, (density * 2.1f).coerceIn(3f, 7f))
        GLES30.glUniform4f(uDotColorLoc, 1f, 1f, 1f, alpha)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, dotVbo)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, dotVertexCount)

        if (cfg.dotStyle == DotStyle.RED_CROSSHAIR) {
            GLES30.glUseProgram(prog3d)
            val idM = tmpM
            Matrix.setIdentityM(idM, 0)
            GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, idM, 0)
            GLES30.glUniform4f(uColorLoc, RED_R, RED_G, RED_B, 0.72f)
            GLES30.glLineWidth((density * 1.0f).coerceIn(1.8f, 3.0f))
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, crosshairVbo)
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
            GLES30.glDrawArrays(GLES30.GL_LINES, 0, 8)
        }

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDisableVertexAttribArray(0)
    }

    // ------------------------------------------------------------------ DrawCmd Emit Helpers

    private fun push(
        mesh: GlMesh,
        x: Float = 0f,
        y: Float = 0f,
        z: Float = 0f,
        rxDeg: Float = 0f,
        ryDeg: Float = 0f,
        rzDeg: Float = 0f,
        sx: Float = 1f,
        sy: Float = 1f,
        sz: Float = 1f,
        red: Boolean = false,
        solidRed: Boolean = false,
        alpha: Float = 1f,
        translucentEdgesOnly: Boolean = false,
    ) {
        if (cmdCount >= cmds.size) return
        val c = cmds[cmdCount++]
        c.mesh = mesh
        c.r = if (red) RED_R else 1f
        c.g = if (red) RED_G else 1f
        c.b = if (red) RED_B else 1f
        c.a = alpha
        c.solidRed = solidRed
        c.translucentEdgesOnly = translucentEdgesOnly

        Matrix.setIdentityM(tmpM, 0)
        if (x != 0f || y != 0f || z != 0f) Matrix.translateM(tmpM, 0, x, y, z)
        if (rzDeg != 0f) Matrix.rotateM(tmpM, 0, rzDeg, 0f, 0f, 1f)
        if (ryDeg != 0f) Matrix.rotateM(tmpM, 0, ryDeg, 0f, 1f, 0f)
        if (rxDeg != 0f) Matrix.rotateM(tmpM, 0, rxDeg, 1f, 0f, 0f)
        if (sx != 1f || sy != 1f || sz != 1f) Matrix.scaleM(tmpM, 0, sx, sy, sz)
        Matrix.multiplyMM(c.model, 0, rootM, 0, tmpM, 0)
    }

    private fun pushBar2D(p0: Vec2, p1: Vec2, z: Float, width: Float, thickness: Float, red: Boolean) {
        val dx = p1.x - p0.x
        val dy = p1.y - p0.y
        val len = sqrt(dx * dx + dy * dy).coerceAtLeast(0.001f)
        val deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        push(unitLink, x = p0.x, y = p0.y, z = z, rzDeg = deg, sx = len, sy = width, sz = thickness, red = red)
    }

    // ------------------------------------------------------------------ 01 · 3D Side Ceiling Fan & Pull-Rod

    private fun buildCeilingFan() {
        val hx = CeilingFanKinematics.HUB_X
        val hy = CeilingFanKinematics.HUB_Y
        val pose = CeilingFanKinematics.solve(theta)
        val thetaDeg = Math.toDegrees(theta.toDouble()).toFloat()

        // Rear downrod & architectural ceiling canopy (#FFFFFF edges)
        push(cylZ, x = hx, y = hy, z = -0.68f, sx = 0.22f, sy = 0.22f, sz = 0.92f)
        push(cylZ, x = hx, y = hy, z = -1.16f, sx = 0.84f, sy = 0.84f, sz = 0.16f)

        // Tiered motor bell housing (#000000 occluder + #FFFFFF edges) + #D71921 front motor ring
        push(motorBell, x = hx, y = hy, z = -0.04f, sx = 1.0f, sy = 1.0f, sz = 1.0f)
        push(cylZ, x = hx, y = hy, z = 0.18f, sx = 0.82f, sy = 0.82f, sz = 0.18f)
        push(motorRing, x = hx, y = hy, z = 0.28f, red = true)

        // 3 long extruded tapered pitched airfoil blades + #D71921 spine rib
        for (i in 0..2) {
            val deg = thetaDeg + i * 120f
            push(fanBlade, x = hx, y = hy, z = 0.02f, rzDeg = deg)
            push(fanSpine, x = hx, y = hy, z = 0.02f, rzDeg = deg, red = true)
        }

        // Red eccentric crank + crankpin
        pushBar2D(Vec2(hx, hy), pose.crankPin, z = 0.36f, width = 0.11f, thickness = 0.09f, red = true)
        push(cylZ, x = pose.crankPin.x, y = pose.crankPin.y, z = 0.40f, sx = 0.16f, sy = 0.16f, sz = 0.18f, red = true, solidRed = true)

        // Red connecting link from crankpin to vertical left-side guide rail
        pushBar2D(pose.crankPin, pose.sleevePos, z = 0.40f, width = 0.075f, thickness = 0.07f, red = true)

        // Left architectural vertical guide rail (x = -1.55) + top/bottom brackets
        val rx = CeilingFanKinematics.RAIL_X
        push(cylY, x = rx, y = -0.35f, z = 0.26f, sx = 0.08f, sy = 5.4f, sz = 0.08f)
        push(unitBox, x = rx, y = 2.35f, z = 0.26f, sx = 0.34f, sy = 0.12f, sz = 0.22f)
        push(unitBox, x = rx, y = -3.05f, z = 0.26f, sx = 0.34f, sy = 0.12f, sz = 0.22f)

        // Reciprocating #FFFFFF weighted sleeve + #D71921 band
        val sy = pose.sleevePos.y
        push(cylY, x = rx, y = sy, z = 0.30f, sx = 0.34f, sy = 0.62f, sz = 0.34f)
        push(cylY, x = rx, y = sy, z = 0.30f, sx = 0.38f, sy = 0.14f, sz = 0.38f, red = true)

        // Hanging #D71921 pull shaft + bottom #FFFFFF counterweight
        val shaftLen = 1.45f
        push(cylY, x = rx, y = sy - 0.31f - shaftLen * 0.5f, z = 0.30f, sx = 0.065f, sy = shaftLen, sz = 0.065f, red = true)
        push(cylY, x = rx, y = sy - 0.31f - shaftLen - 0.24f, z = 0.30f, sx = 0.40f, sy = 0.48f, sz = 0.40f)
        push(cylY, x = rx, y = sy - 0.31f - shaftLen - 0.24f, z = 0.30f, sx = 0.43f, sy = 0.09f, sz = 0.43f, red = true)
    }

    // ------------------------------------------------------------------ 02 · 3D Da Vinci Overbalanced Wheel

    private fun buildDaVinciWheel() {
        val wheelDeg = Math.toDegrees(theta.toDouble()).toFloat()
        val hz = DaVinciWheelPhysics.RIM_HALF_Z

        // Minimal rear stand
        push(unitBox, x = 0f, y = -1.25f, z = -0.68f, sx = 0.24f, sy = 2.6f, sz = 0.18f)
        push(unitBox, x = 0f, y = -2.55f, z = -0.68f, sx = 1.80f, sy = 0.16f, sz = 0.52f)
        push(cylZ, x = 0f, y = 0f, z = -0.35f, sx = 0.22f, sy = 0.22f, sz = 0.72f)

        // Twin concentric #FFFFFF rims at z = ±0.18
        push(rimOuter, z = hz, rzDeg = wheelDeg)
        push(rimOuter, z = -hz, rzDeg = wheelDeg)
        push(rimInner, z = hz, rzDeg = wheelDeg)
        push(rimInner, z = -hz, rzDeg = wheelDeg)

        // Central #D71921 hub + front collar
        push(hubDisc, z = 0f, rzDeg = wheelDeg, red = true)
        push(cylZ, z = 0.28f, sx = 0.20f, sy = 0.20f, sz = 0.12f, red = true, solidRed = true)

        // 12 #FFFFFF spokes + 12 articulated gravity-hinged #D71921 weighted hammer arms
        val stepRad = (2.0 * PI / DaVinciWheelPhysics.ARM_COUNT).toFloat()
        for (i in 0 until DaVinciWheelPhysics.ARM_COUNT) {
            val phi = theta + i * stepRad
            val phiDeg = Math.toDegrees(phi.toDouble()).toFloat()
            // Spoke
            push(unitLink, z = 0f, rzDeg = phiDeg, sx = DaVinciWheelPhysics.OUTER_R - 0.10f, sy = 0.065f, sz = 0.065f)

            // Pivot pin at r = 1.74
            val px = DaVinciWheelPhysics.PIVOT_R * cos(phi)
            val py = DaVinciWheelPhysics.PIVOT_R * sin(phi)
            push(cylZ, x = px, y = py, z = 0f, sx = 0.11f, sy = 0.11f, sz = 0.44f, red = true)

            // Gravity-hinged #D71921 weighted hammer arm
            val armWorld = daVinci.worldArmAngle(theta, i)
            val armDeg = Math.toDegrees(armWorld.toDouble()).toFloat()
            push(unitLink, x = px, y = py, z = 0f, rzDeg = armDeg, sx = DaVinciWheelPhysics.ARM_LEN, sy = 0.08f, sz = 0.11f, red = true)

            // Cylindrical tip weight at arm end
            val tx = px + DaVinciWheelPhysics.ARM_LEN * cos(armWorld)
            val ty = py + DaVinciWheelPhysics.ARM_LEN * sin(armWorld)
            push(cylZ, x = tx, y = ty, z = 0f, sx = 0.26f, sy = 0.26f, sz = 0.26f, red = true)
        }
    }

    // ------------------------------------------------------------------ 03 · 3D Theo Jansen Walking Linkage

    private fun buildTheoJansen() {
        // Center the walking body cleanly in frame
        val ox = 0.55f
        val oy = 0.55f

        // Shared #D71921 crankshaft spine along Z
        push(cylZ, x = ox, y = oy, z = 0f, sx = 0.16f, sy = 0.16f, sz = 2.85f, red = true)

        // Shared #FFFFFF fixed frame spine at (-a, -l)
        val px = ox + JansenKinematics.FRAME_PIVOT.x
        val py = oy + JansenKinematics.FRAME_PIVOT.y
        push(cylZ, x = px, y = py, z = 0f, sx = 0.16f, sy = 0.16f, sz = 2.85f)

        // Structural white cross-braces connecting crank spine & frame spine at both ends
        pushBar2D(Vec2(ox, oy), Vec2(px, py), z = -1.35f, width = 0.11f, thickness = 0.10f, red = false)
        pushBar2D(Vec2(ox, oy), Vec2(px, py), z = 1.35f, width = 0.11f, thickness = 0.10f, red = false)

        // 3 phased parallel 11-bar legs at z = -1.15, 0, +1.15
        for (leg in 0..2) {
            val z = JansenKinematics.LEG_Z[leg]
            val pose = JansenKinematics.solveLeg(theta + JansenKinematics.LEG_PHASE[leg])
            val o = Vec2(ox + pose.o.x, oy + pose.o.y)
            val p = Vec2(ox + pose.p.x, oy + pose.p.y)
            val a = Vec2(ox + pose.a.x, oy + pose.a.y)
            val b = Vec2(ox + pose.b.x, oy + pose.b.y)
            val c = Vec2(ox + pose.c.x, oy + pose.c.y)
            val d = Vec2(ox + pose.d.x, oy + pose.d.y)
            val f = Vec2(ox + pose.f.x, oy + pose.f.y)
            val g = Vec2(ox + pose.g.x, oy + pose.g.y)

            // Red crank + primary crank links (OA, AB, AC)
            pushBar2D(o, a, z = z, width = 0.10f, thickness = 0.10f, red = true)
            pushBar2D(a, b, z = z + 0.07f, width = 0.075f, thickness = 0.065f, red = true)
            pushBar2D(a, c, z = z - 0.07f, width = 0.075f, thickness = 0.065f, red = true)

            // White structural truss bars (PB, PD, BD, PC, DF, CF, FG, CG)
            pushBar2D(p, b, z = z, width = 0.08f, thickness = 0.07f, red = false)
            pushBar2D(p, d, z = z, width = 0.08f, thickness = 0.07f, red = false)
            pushBar2D(b, d, z = z, width = 0.08f, thickness = 0.07f, red = false)
            pushBar2D(p, c, z = z, width = 0.08f, thickness = 0.07f, red = false)
            pushBar2D(d, f, z = z, width = 0.08f, thickness = 0.07f, red = false)
            pushBar2D(c, f, z = z, width = 0.08f, thickness = 0.07f, red = false)
            pushBar2D(f, g, z = z, width = 0.085f, thickness = 0.075f, red = false)
            pushBar2D(c, g, z = z, width = 0.085f, thickness = 0.075f, red = false)

            // Red crankpin & red walking foot sphere
            push(pinSphere, x = a.x, y = a.y, z = z, sx = 0.16f, sy = 0.16f, sz = 0.16f, red = true, solidRed = true)
            push(pinSphere, x = g.x, y = g.y, z = z, sx = 0.22f, sy = 0.22f, sz = 0.22f, red = true, solidRed = true)
        }
    }

    // ------------------------------------------------------------------ 04 · 3D Swiss Geneva Indexing Drive

    private fun buildGenevaDrive() {
        val pose = GenevaKinematics.solve(theta)
        val crankDeg = Math.toDegrees(pose.crankAngle.toDouble()).toFloat()
        val wheelDeg = Math.toDegrees(pose.wheelAngle.toDouble()).toFloat()

        // Architectural base bridge bar behind both axes
        push(unitBox, x = 0f, y = 0f, z = -0.44f, sx = GenevaKinematics.CENTER_DIST + 1.15f, sy = 0.56f, sz = 0.14f)

        // Left #D71921 drive crank assembly at (-d/2, 0)
        val cx = GenevaKinematics.CRANK_X
        push(cylZ, x = cx, y = 0f, z = -0.18f, sx = 0.34f, sy = 0.34f, sz = 0.52f, red = true)
        push(genevaDriveDisc, x = cx, y = 0f, z = -0.12f, rzDeg = crankDeg, red = true)
        pushBar2D(Vec2(cx, 0f), pose.crankPin, z = 0.08f, width = 0.22f, thickness = 0.14f, red = true)
        // Engagement drive pin projecting forward into Geneva slot
        push(cylZ, x = pose.crankPin.x, y = pose.crankPin.y, z = 0.24f, sx = 0.19f, sy = 0.19f, sz = 0.32f, red = true, solidRed = true)

        // Right #FFFFFF 6-slot Maltese Geneva Wheel at (+d/2, 0)
        val wx = GenevaKinematics.WHEEL_X
        push(genevaWheel, x = wx, y = 0f, z = 0.24f, rzDeg = wheelDeg)
        push(cylZ, x = wx, y = 0f, z = 0.02f, sx = 0.42f, sy = 0.42f, sz = 0.72f)
        // Red center index pin on the Maltese wheel
        push(cylZ, x = wx, y = 0f, z = 0.39f, sx = 0.18f, sy = 0.18f, sz = 0.10f, red = true, solidRed = true)
    }

    // ------------------------------------------------------------------ 05 · 3D 6-Piston V6 Engine (Red Crank Core)

    private fun buildV6Engine() {
        val crankDeg = Math.toDegrees(theta.toDouble()).toFloat()
        val camDeg = crankDeg * 0.5f // Dual half-speed overhead cams
        val cylinders = V6Kinematics.solveAll(theta)

        // Main #D71921 crankshaft spine
        push(cylZ, x = 0f, y = 0f, z = 0f, sx = 0.26f, sy = 0.26f, sz = 4.35f, red = true)

        // 3 shared #D71921 crankpins + counterweights at z = -1.55, 0, +1.55
        for (p in 0..2) {
            val z = V6Kinematics.PIN_Z[p]
            val pTheta = theta + V6Kinematics.PIN_PHASE[p]
            val pDeg = Math.toDegrees((-pTheta).toDouble()).toFloat()
            val px = V6Kinematics.CRANK_R * sin(pTheta)
            val py = V6Kinematics.CRANK_R * cos(pTheta)

            push(crankWeb, x = 0f, y = 0f, z = z - 0.32f, rzDeg = pDeg, red = true)
            push(crankWeb, x = 0f, y = 0f, z = z + 0.32f, rzDeg = pDeg, red = true)
            push(cylZ, x = px, y = py, z = z, sx = 0.19f, sy = 0.19f, sz = 0.62f, red = true, solidRed = true)
        }

        // Slim spoked #FFFFFF rear flywheel (z = -2.28)
        val fwZ = -2.28f
        push(flywheelRing, x = 0f, y = 0f, z = fwZ, rzDeg = -crankDeg)
        for (s in 0..2) {
            push(unitBox, x = 0f, y = 0f, z = fwZ, rzDeg = -crankDeg + s * 60f, sx = 1.92f, sy = 0.10f, sz = 0.08f)
        }

        // Slim #D71921 front timing ring (z = +2.22)
        push(timingRing, x = 0f, y = 0f, z = 2.22f, rzDeg = -crankDeg, red = true)

        // Dual half-speed overhead cams on ±30° banks (#FFFFFF shafts/rings + #D71921 index bars)
        val camDist = 3.18f
        for (bankSign in floatArrayOf(-1f, 1f)) {
            val bAngle = bankSign * V6Kinematics.BANK_ANGLE
            val cx = camDist * sin(bAngle)
            val cy = camDist * cos(bAngle)
            push(cylZ, x = cx, y = cy, z = 0f, sx = 0.12f, sy = 0.12f, sz = 4.10f)
            push(camRing, x = cx, y = cy, z = 2.12f, rzDeg = -camDeg)
            push(unitBox, x = cx, y = cy, z = 2.18f, rzDeg = -camDeg, sx = 0.40f, sy = 0.07f, sz = 0.06f, red = true)
        }

        // 6 cylinders: red conrods, black/white pistons + red compression rings, TDC red spark toruses, faint 22% sleeves
        for (cyl in cylinders) {
            val bankDeg = -Math.toDegrees((cyl.bankSign * V6Kinematics.BANK_ANGLE).toDouble()).toFloat()
            val sinB = sin(cyl.bankSign * V6Kinematics.BANK_ANGLE)
            val cosB = cos(cyl.bankSign * V6Kinematics.BANK_ANGLE)

            // Red connecting rod
            pushBar2D(cyl.crankPin, cyl.wristPin, z = cyl.z, width = 0.11f, thickness = 0.10f, red = true)

            // Piston body (#000000 occluder + #FFFFFF edges) + #D71921 compression ring
            push(cylY, x = cyl.wristPin.x, y = cyl.wristPin.y, z = cyl.z, rzDeg = bankDeg, sx = 0.78f, sy = 0.56f, sz = 0.78f)
            push(
                pistonRing,
                x = cyl.wristPin.x + 0.16f * sinB,
                y = cyl.wristPin.y + 0.16f * cosB,
                z = cyl.z,
                rxDeg = 90f,
                rzDeg = bankDeg,
                red = true,
            )

            // Unlit #D71921 TDC spark ring flashing cleanly in 4-stroke firing order
            if (cyl.sparkIntensity > 0.05f) {
                val sparkS = 2.74f
                val sc = 0.75f + 0.35f * cyl.sparkIntensity
                push(
                    sparkTorus,
                    x = sparkS * sinB,
                    y = sparkS * cosB,
                    z = cyl.z,
                    rxDeg = 90f,
                    rzDeg = bankDeg,
                    sx = sc,
                    sy = sc,
                    sz = sc,
                    red = true,
                    solidRed = true,
                )
            }

            // Faint 22% alpha #FFFFFF cylinder sleeve (rendered in Pass 3)
            val sleeveS = 2.02f
            push(
                openSleeveY,
                x = sleeveS * sinB,
                y = sleeveS * cosB,
                z = cyl.z,
                rzDeg = bankDeg,
                sx = 0.88f,
                sy = 1.56f,
                sz = 0.88f,
                alpha = 0.22f,
                translucentEdgesOnly = true,
            )
        }
    }

    fun release() {
        if (!glReady) return
        glReady = false
        val meshes = listOf(
            unitBox, unitLink, cylZ, cylY, cylX, openSleeveY, pinSphere,
            fanBlade, fanSpine, motorBell, motorRing, rimOuter, rimInner, hubDisc,
            genevaWheel, genevaDriveDisc, crankWeb, flywheelRing, timingRing,
            sparkTorus, pistonRing, camRing,
        )
        meshes.forEach { it.release() }
        GLES30.glDeleteBuffers(2, intArrayOf(dotVbo, crosshairVbo), 0)
        if (prog3d != 0) GLES30.glDeleteProgram(prog3d)
        if (progDots != 0) GLES30.glDeleteProgram(progDots)
    }

    companion object {
        // Surgical Nothing Red (#D71921)
        private const val RED_R = 0xD7 / 255f
        const val FOV_DEG = 34f
        const val BASE_CAM_DIST = 11.4f
        const val PORTRAIT_REF_ASPECT = 0.85f

        /**
         * Adapts camera distance for narrow portrait viewports (e.g. Nothing Phone 4a 1224×2720,
         * aspect = 0.45) so horizontal framing matches the preview box with generous #000000 margins.
         */
        fun computeCameraDistance(machine: MachineId, aspect: Float): Float {
            val safeAspect = aspect.coerceAtLeast(0.42f)
            val portraitScale = if (safeAspect < PORTRAIT_REF_ASPECT) {
                (PORTRAIT_REF_ASPECT / safeAspect).coerceIn(1f, 1.92f)
            } else {
                1f
            }
            val factor = when (machine) {
                // 01 Ceiling Fan: keep hub mounted dramatically to the right while left pull-rod stays inside left margin
                MachineId.CEILING_FAN -> 1f + (portraitScale - 1f) * 0.62f
                // 02 Da Vinci Wheel: full ±2.58 extended hammer span fits with clean OLED breathing room
                MachineId.DA_VINCI_WHEEL -> 1f + (portraitScale - 1f) * 0.92f
                // 03 Theo Jansen: 3 phased 11-bar legs centered cleanly
                MachineId.THEO_JANSEN -> 1f + (portraitScale - 1f) * 0.88f
                // 04 Swiss Geneva Drive: asymmetric -2.45..+3.35 span fits cleanly inside portrait frustum
                MachineId.GENEVA_DRIVE -> 1f + (portraitScale - 1f) * 1.12f
                // 05 6-Piston V6 Engine: angled 3D block fits with generous side margins
                MachineId.V6_ENGINE -> 1f + (portraitScale - 1f) * 0.88f
            }
            return BASE_CAM_DIST * factor
        }

        /** Visible horizontal half-width in world units at z = 0 for [camDist] and viewport [aspect]. */
        fun visibleHalfWidthAtOrigin(camDist: Float, aspect: Float): Float {
            val halfFovRad = Math.toRadians(FOV_DEG * 0.5)
            return (camDist * kotlin.math.tan(halfFovRad) * aspect).toFloat()
        }

        private const val RED_G = 0x19 / 255f
        private const val RED_B = 0x21 / 255f

        private const val VS_3D = """#version 300 es
            layout(location = 0) in vec3 aPos;
            uniform mat4 uMvp;
            void main() {
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        private const val FS_3D = """#version 300 es
            precision mediump float;
            uniform vec4 uColor;
            out vec4 oColor;
            void main() {
                oColor = uColor;
            }
        """

        private const val VS_DOTS = """#version 300 es
            layout(location = 0) in vec2 aPos;
            uniform float uPointSize;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                gl_PointSize = uPointSize;
            }
        """

        private const val FS_DOTS = """#version 300 es
            precision mediump float;
            uniform vec4 uColor;
            out vec4 oColor;
            void main() {
                vec2 d = gl_PointCoord - vec2(0.5);
                float r = length(d);
                float mask = 1.0 - smoothstep(0.36, 0.50, r);
                if (mask <= 0.01) discard;
                oColor = vec4(uColor.rgb, uColor.a * mask);
            }
        """

        private fun buildProgram(vsSrc: String, fsSrc: String): Int {
            fun compile(type: Int, src: String): Int {
                val s = GLES30.glCreateShader(type)
                GLES30.glShaderSource(s, src)
                GLES30.glCompileShader(s)
                return s
            }
            val vs = compile(GLES30.GL_VERTEX_SHADER, vsSrc)
            val fs = compile(GLES30.GL_FRAGMENT_SHADER, fsSrc)
            val prog = GLES30.glCreateProgram()
            GLES30.glAttachShader(prog, vs)
            GLES30.glAttachShader(prog, fs)
            GLES30.glLinkProgram(prog)
            GLES30.glDeleteShader(vs)
            GLES30.glDeleteShader(fs)
            return prog
        }

        private fun toFloatBuffer(arr: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(arr)
                position(0)
            }
    }
}
