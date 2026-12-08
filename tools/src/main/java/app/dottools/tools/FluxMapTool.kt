package app.dottools.tools

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.hardware.GlyphBridge
import app.dottools.ui.DotButton
import app.dottools.ui.DotLockShockwave
import app.dottools.ui.Haptics
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Touch
import app.dottools.ui.cardShape
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin 2D spatial flux heatmap engine for [FluxMapTool].
 * Fuses relative handheld sweep motion (linear accel + gyro yaw/pitch) with 3-axis magnetometer
 * delta (µT) and high-frequency 50 Hz AC hum variance into a normalized [cols] × [rows] dot grid.
 */
internal class FluxGrid(
    val cols: Int = 24,
    val rows: Int = 24,
) {
    val cells = FloatArray(cols * rows)
    val acCells = FloatArray(cols * rows)
    var cx: Float = 0.5f
        private set
    var cy: Float = 0.5f
        private set
    private var vx: Float = 0f
    private var vy: Float = 0f

    fun reset() {
        cells.fill(0f)
        acCells.fill(0f)
        cx = 0.5f
        cy = 0.5f
        vx = 0f
        vy = 0f
    }

    /**
     * Advance relative sweep cursor using damped linear acceleration (m/s²) and gyroscope
     * angular rate (rad/s) so both flat translational sweeps and wrist arcs paint smoothly.
     */
    fun stepMotion(
        ax: Float,
        ay: Float,
        gx: Float,
        gy: Float,
        dtSec: Float,
    ) {
        val dt = dtSec.coerceIn(0.001f, 0.08f)
        // Soft deadband suppresses stationary sensor noise
        val linX = if (abs(ax) > 0.14f) ax else 0f
        val linY = if (abs(ay) > 0.14f) ay else 0f
        val damp = exp(-5.2f * dt)
        vx = (vx + linX * dt * 0.42f) * damp
        vy = (vy - linY * dt * 0.42f) * damp

        // Combine damped translational velocity with direct gyro pan sweep
        val dx = vx * dt * 1.45f + (-gy * dt * 0.18f)
        val dy = vy * dt * 1.45f + (gx * dt * 0.18f)

        cx = (cx + dx).coerceIn(0.04f, 0.96f)
        cy = (cy + dy).coerceIn(0.04f, 0.96f)
    }

    /**
     * Paint current magnetic delta (µT) and 50 Hz AC hum RMS variance onto the 2D dot-matrix
     * at [(cx, cy)] using a soft radial Gaussian kernel with peak-hold persistence.
     */
    fun paint(deltaUt: Float, acVariance: Float): Float {
        val magNorm = (deltaUt / 110f).coerceIn(0f, 1f)
        val acNorm = (acVariance / 12f).coerceIn(0f, 1f)
        val heat = max(magNorm, acNorm * 0.94f).coerceIn(0f, 1f)

        val gx = cx * (cols - 1)
        val gy = cy * (rows - 1)
        val x0 = (gx.toInt() - 2).coerceAtLeast(0)
        val x1 = (gx.toInt() + 2).coerceAtMost(cols - 1)
        val y0 = (gy.toInt() - 2).coerceAtLeast(0)
        val y1 = (gy.toInt() + 2).coerceAtMost(rows - 1)

        for (y in y0..y1) {
            for (x in x0..x1) {
                val dx = x - gx
                val dy = y - gy
                val d2 = dx * dx + dy * dy
                val weight = exp(-d2 / 2.2f)
                val idx = y * cols + x
                val stamp = heat * weight
                if (stamp > cells[idx]) {
                    cells[idx] = cells[idx] + (stamp - cells[idx]) * 0.88f
                }
                val acStamp = acNorm * weight
                if (acStamp > acCells[idx]) {
                    acCells[idx] = acCells[idx] + (acStamp - acCells[idx]) * 0.88f
                }
            }
        }
        return heat
    }
}

/**
 * Handheld 2D Dot-Matrix X-Ray Metal & Live-Wire Painter (`FluxMapTool`).
 * Hold the Nothing Red SCAN dot and sweep across a wall, desk, or enclosure to map hidden
 * studs, nails, magnets, and 50 Hz AC live wires onto a live `#000000` dot-matrix heatmap.
 */
@Composable
fun FluxMapTool(env: ToolEnv) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val view = LocalView.current

    val grid = remember { FluxGrid(cols = 24, rows = 24) }
    var scanning by remember { mutableStateOf(false) }
    var hasSensor by remember { mutableStateOf(true) }
    var liveDelta by remember { mutableFloatStateOf(0f) }
    var liveAc by remember { mutableFloatStateOf(0f) }
    var peakDelta by remember { mutableFloatStateOf(0f) }
    var rawMag by remember { mutableFloatStateOf(45f) }
    var baselineMag by remember { mutableFloatStateOf(45f) }
    var frameTick by remember { mutableIntStateOf(0) }
    var resetPulse by remember { mutableIntStateOf(0) }

    val scanningRef = remember { booleanArrayOf(false) }
    val baselineRef = remember { floatArrayOf(45f) }
    val baselineInitRef = remember { booleanArrayOf(false) }
    scanningRef[0] = scanning

    DisposableEffect(Unit) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        val linAcc = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val rawAcc = if (linAcc == null) sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null
        val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

        if (mag == null) {
            hasSensor = false
            onDispose {}
        } else {
            var lastMotionNs = 0L
            var ax = 0f
            var ay = 0f
            var gx = 0f
            var gy = 0f
            val gravity = FloatArray(3)
            var magEma = 0f
            var acEma = 0f
            var lastHapticMs = 0L
            var prevBucket = 0

            val listener = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    when (e.sensor.type) {
                        Sensor.TYPE_LINEAR_ACCELERATION -> {
                            ax = e.values[0]
                            ay = e.values[1]
                            if (scanningRef[0]) {
                                val now = e.timestamp
                                if (lastMotionNs != 0L) {
                                    grid.stepMotion(ax, ay, gx, gy, (now - lastMotionNs) / 1_000_000_000f)
                                }
                                lastMotionNs = now
                            } else {
                                lastMotionNs = 0L
                            }
                        }
                        Sensor.TYPE_ACCELEROMETER -> {
                            // High-pass fallback if device lacks hardware linear acceleration
                            val alpha = 0.85f
                            gravity[0] = alpha * gravity[0] + (1f - alpha) * e.values[0]
                            gravity[1] = alpha * gravity[1] + (1f - alpha) * e.values[1]
                            ax = e.values[0] - gravity[0]
                            ay = e.values[1] - gravity[1]
                            if (scanningRef[0]) {
                                val now = e.timestamp
                                if (lastMotionNs != 0L) {
                                    grid.stepMotion(ax, ay, gx, gy, (now - lastMotionNs) / 1_000_000_000f)
                                }
                                lastMotionNs = now
                            } else {
                                lastMotionNs = 0L
                            }
                        }
                        Sensor.TYPE_GYROSCOPE -> {
                            gx = e.values[0]
                            gy = e.values[1]
                            if (scanningRef[0] && linAcc == null && rawAcc == null) {
                                val now = e.timestamp
                                if (lastMotionNs != 0L) {
                                    grid.stepMotion(0f, 0f, gx, gy, (now - lastMotionNs) / 1_000_000_000f)
                                }
                                lastMotionNs = now
                            }
                        }
                        Sensor.TYPE_MAGNETIC_FIELD -> {
                            val total = sqrt(
                                e.values[0] * e.values[0] +
                                    e.values[1] * e.values[1] +
                                    e.values[2] * e.values[2],
                            )
                            rawMag = total
                            if (!baselineInitRef[0]) {
                                baselineRef[0] = total
                                baselineMag = total
                                magEma = total
                                baselineInitRef[0] = true
                            }
                            // High-frequency 50 Hz AC hum estimator via fast residual variance
                            val hp = abs(total - magEma)
                            magEma += (total - magEma) * 0.22f
                            acEma += (hp - acEma) * 0.28f

                            val delta = abs(total - baselineRef[0])
                            liveDelta = delta
                            liveAc = acEma
                            if (delta > peakDelta) peakDelta = delta

                            if (scanningRef[0]) {
                                val heat = grid.paint(delta, acEma)
                                frameTick++
                                GlyphBridge.meter(heat)
                                val bucket = (heat * 6f).toInt()
                                val nowMs = android.os.SystemClock.elapsedRealtime()
                                if (heat >= 0.62f && nowMs - lastHapticMs > 95L) {
                                    lastHapticMs = nowMs
                                    Haptics.play(view, if (heat >= 0.80f) Touch.DETENT else Touch.TICK)
                                } else if (bucket > prevBucket && bucket >= 3 && nowMs - lastHapticMs > 110L) {
                                    lastHapticMs = nowMs
                                    Haptics.play(view, Touch.TICK)
                                }
                                prevBucket = bucket
                            } else {
                                prevBucket = 0
                            }
                        }
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }

            sm.registerListener(listener, mag, SensorManager.SENSOR_DELAY_FASTEST)
            linAcc?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }
            rawAcc?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }
            gyro?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }

            onDispose {
                sm.unregisterListener(listener)
                GlyphBridge.off()
            }
        }
    }

    val hot = liveDelta >= 45f || liveAc >= 6f
    val scanScale by animateFloatAsState(
        targetValue = if (scanning) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 540f),
        label = "scanPress",
    )

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Top live flux + AC hum telemetry
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Column {
                Label(
                    if (!hasSensor) "NO MAGNETOMETER" else if (scanning) "X-RAY SCAN" else "FLUX MAP",
                    color = if (scanning || hot) p.accent else p.muted,
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Num(
                        if (hasSensor) "${liveDelta.roundToInt()}" else "—",
                        if (env.compact) 40.sp else 54.sp,
                        color = if (hot) p.accent else p.fg,
                    )
                    Label(" ΔµT", Modifier.padding(bottom = 8.dp), color = p.muted)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Label("AC 50HZ", color = if (liveAc >= 5f) p.accent else p.muted)
                Num(one(liveAc), if (env.compact) 20.sp else 26.sp, color = if (liveAc >= 5f) p.accent else p.fg)
                Label("PK ${peakDelta.roundToInt()} µT", color = p.muted, size = 10.sp)
            }
        }

        // 24 × 24 OLED #000000 2D dot-matrix X-Ray heatmap
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(cardShape())
                .background(Color.Black)
                .border(1.dp, if (scanning) p.accent.copy(alpha = 0.65f) else p.line, cardShape()),
        ) {
            val tick = frameTick // subscribe Canvas to live grid updates
            Canvas(Modifier.fillMaxSize().padding(10.dp)) {
                @Suppress("UNUSED_EXPRESSION")
                tick
                val cols = grid.cols
                val rows = grid.rows
                val cellW = size.width / cols
                val cellH = size.height / rows
                val baseDot = minOf(cellW, cellH) * 0.16f
                val maxDot = minOf(cellW, cellH) * 0.44f
                val graphite = Color(0xFF1F2026)
                val crispWhite = Color(0xFFF0F0F2)
                val nothingRed = Color(0xFFD71921)

                for (y in 0 until rows) {
                    val py = (y + 0.5f) * cellH
                    for (x in 0 until cols) {
                        val idx = y * cols + x
                        val v = grid.cells[idx]
                        val ac = grid.acCells[idx]
                        val px = (x + 0.5f) * cellW
                        val pt = Offset(px, py)
                        when {
                            v < 0.08f -> {
                                drawCircle(graphite, baseDot, pt)
                            }
                            v < 0.55f -> {
                                val t = ((v - 0.08f) / 0.47f).coerceIn(0f, 1f)
                                val col = lerp(graphite, crispWhite, t)
                                drawCircle(col, baseDot + (maxDot - baseDot) * 0.6f * t, pt)
                            }
                            else -> {
                                val t = ((v - 0.55f) / 0.45f).coerceIn(0f, 1f)
                                val col = lerp(crispWhite, nothingRed, t)
                                val r = baseDot + (maxDot - baseDot) * (0.6f + 0.4f * t)
                                // Glowing cluster halo over studs/nails/live wires
                                drawCircle(nothingRed.copy(alpha = 0.24f * t), r * 1.85f, pt)
                                drawCircle(col, r, pt)
                                if (ac > 0.55f) {
                                    drawCircle(crispWhite, r * 0.34f, pt)
                                }
                            }
                        }
                    }
                }

                // Active sweep cursor reticle
                val cursor = Offset(grid.cx * size.width, grid.cy * size.height)
                val reticleColor = if (scanning) nothingRed else crispWhite.copy(alpha = 0.45f)
                val ringR = minOf(cellW, cellH) * (if (scanning) 1.35f else 0.95f)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val pt = Offset(
                        cursor.x + kotlin.math.cos(a).toFloat() * ringR,
                        cursor.y + kotlin.math.sin(a).toFloat() * ringR,
                    )
                    drawCircle(reticleColor, 1.8.dp.toPx(), pt)
                }
                drawCircle(reticleColor, if (scanning) 3.2.dp.toPx() else 2.2.dp.toPx(), cursor)
            }
            DotLockShockwave(trigger = resetPulse, modifier = Modifier.fillMaxSize(), color = p.accent)
        }

        // Tactile Hold-to-Scan Nothing Red Dot + One-Tap Zero/Reset Dot
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .weight(1.4f)
                    .height(58.dp)
                    .scale(scanScale)
                    .clip(CircleShape)
                    .background(if (scanning) p.accent else p.accent.copy(alpha = 0.92f))
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            scanning = true
                            Haptics.play(view, Touch.CONFIRM)
                            waitForUpOrCancellation()
                            scanning = false
                            GlyphBridge.off()
                            Haptics.play(view, Touch.CLICK)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(if (scanning) 9.dp else 7.dp)
                            .clip(CircleShape)
                            .background(p.onAccent),
                    )
                    Label(
                        if (scanning) "SWEEP WALL" else "HOLD TO SCAN",
                        color = p.onAccent,
                        size = 11.sp,
                    )
                }
            }

            DotButton(
                text = "ZERO",
                modifier = Modifier.weight(0.8f).height(58.dp),
                touch = Touch.DETENT,
            ) {
                baselineRef[0] = rawMag
                baselineMag = rawMag
                peakDelta = 0f
                grid.reset()
                frameTick++
                resetPulse++
                GlyphBridge.off()
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
