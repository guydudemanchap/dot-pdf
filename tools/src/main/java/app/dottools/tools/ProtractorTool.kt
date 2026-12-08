package app.dottools.tools

import android.Manifest
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.dottools.sensors.rememberGranted
import app.dottools.sensors.rememberTilt
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.DotLockShockwave
import app.dottools.ui.Haptics
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.SlidingDotSegmented
import app.dottools.ui.Touch
import app.dottools.ui.cardShape
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

private enum class ProtractorMode(val label: String) {
    CONTACT("Contact"),
    CAMERA("Camera"),
}

internal object ProtractorMath {
    /** Smallest interior angle [0..180] between two angles in degrees. */
    fun interiorAngle(degA: Float, degB: Float): Float {
        var diff = ((degB - degA) % 360f + 360f) % 360f
        if (diff > 180f) diff = 360f - diff
        return diff.coerceIn(0f, 180f)
    }

    /** Slope grade percentage and 1:N ratio for an acute tilt angle [0..90). */
    fun gradeAndRatio(angleDeg: Float): Pair<String, String> {
        val acute = if (angleDeg > 90f) 180f - angleDeg else angleDeg
        if (acute < 0.05f) return "0.0%" to "FLAT"
        if (acute >= 89.5f) return "∞%" to "PLUMB"
        val slope = tan(Math.toRadians(acute.toDouble()))
        val pct = String.format(Locale.US, "%.1f%%", slope * 100.0)
        val n = (1.0 / slope)
        val ratio = if (n >= 100.0) "1:${n.roundToInt()}" else String.format(Locale.US, "1:%.1f", n)
        return pct to ratio
    }
}

/**
 * Optical & Contact Angle Finder (0°–180° + slope grade % & 1:N).
 *  - Contact Mode: rest edge on surface A, tap ZERO to set 0.0°, rotate to surface B.
 *  - Camera Mode: align two draggable dotted reticle rays over live CameraX preview.
 */
@Composable
fun ProtractorTool(env: ToolEnv) {
    val p = LocalPalette.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current

    var mode by remember { mutableStateOf(ProtractorMode.CONTACT) }
    val tilt by rememberTilt()
    var zeroRoll by remember { mutableFloatStateOf(0f) }
    var heldAngle by remember { mutableStateOf<Float?>(null) }

    // Camera mode ray angles in degrees (0° = right, -90° = up, 180° = left)
    var rayA by remember { mutableFloatStateOf(-150f) }
    var rayB by remember { mutableFloatStateOf(-30f) }

    val liveAngle = when (mode) {
        ProtractorMode.CONTACT -> ProtractorMath.interiorAngle(zeroRoll, tilt?.roll ?: 0f)
        ProtractorMode.CAMERA -> ProtractorMath.interiorAngle(rayA, rayB)
    }
    val angle = heldAngle ?: liveAngle
    val (gradePct, gradeRatio) = ProtractorMath.gradeAndRatio(angle)
    val snap90Pulse = app.dottools.ui.rememberDebouncedPulse(abs(angle - 90f) < 0.45f && heldAngle == null, rearmMs = 350L)

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SlidingDotSegmented(
            options = ProtractorMode.entries.map { it to it.label },
            selected = mode,
            modifier = Modifier.fillMaxWidth(),
        ) {
            mode = it
            heldAngle = null
        }

        // Primary interior angle + slope grade telemetry
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Column {
                Label(if (heldAngle != null) "LOCKED" else "ANGLE", color = if (heldAngle != null) p.accent else p.muted)
                Num("${one(angle)}°", if (env.compact) 46.sp else 62.sp, color = if (heldAngle != null) p.accent else p.fg)
            }
            Column(horizontalAlignment = Alignment.End) {
                Label("SLOPE")
                Num(gradePct, if (env.compact) 22.sp else 28.sp, color = p.fg)
                Label(gradeRatio, color = p.accent)
            }
        }

        if (mode == ProtractorMode.CONTACT) {
            // Contact 180° semicircular dot protractor
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (env.compact) 1.55f else 1.45f)
                    .clip(cardShape())
                    .background(p.surface),
                contentAlignment = Alignment.Center,
            ) {
                ContactProtractorCanvas(angle = angle, modifier = Modifier.fillMaxSize())
                DotLockShockwave(trigger = snap90Pulse, modifier = Modifier.fillMaxSize(), color = p.accent)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DotButton("ZERO 0.0°", Modifier.weight(1.2f), primary = true, touch = Touch.CONFIRM) {
                    zeroRoll = tilt?.roll ?: 0f
                    heldAngle = null
                    Haptics.play(view, Touch.CONFIRM)
                }
                DotButton(
                    if (heldAngle != null) "LIVE" else "HOLD",
                    Modifier.weight(1f),
                    primary = heldAngle != null,
                    touch = Touch.DETENT,
                ) {
                    heldAngle = if (heldAngle == null) liveAngle else null
                }
            }
        } else {
            if (env.compact) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.15f)
                        .clip(cardShape())
                        .background(p.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Label("CAMERA", color = p.muted)
                        DotButton("OPEN", primary = true, touch = Touch.CONFIRM) { env.openInApp() }
                    }
                }
                Spacer(Modifier.height(16.dp))
                return
            }
            val camGranted = rememberGranted(Manifest.permission.CAMERA)
            if (!camGranted) {
                NeedsPermission("CAMERA", env, arrayOf(Manifest.permission.CAMERA))
                return
            }
            var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
            val activeRef = remember { booleanArrayOf(true) }
            DisposableEffect(Unit) {
                activeRef[0] = true
                onDispose {
                    activeRef[0] = false
                    runCatching { cameraProvider?.unbindAll() }
                    cameraProvider = null
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (env.compact) 1.05f else 0.92f)
                    .clip(cardShape())
                    .background(Color.Black),
            ) {
                AndroidView(
                    factory = { ctx ->
                        PreviewView(ctx).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            val future = ProcessCameraProvider.getInstance(ctx)
                            future.addListener({
                                runCatching {
                                    val provider = future.get()
                                    if (!activeRef[0]) {
                                        provider.unbindAll()
                                        return@addListener
                                    }
                                    cameraProvider = provider
                                    val preview = Preview.Builder().build().also { it.surfaceProvider = surfaceProvider }
                                    provider.unbindAll()
                                    provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                                }
                            }, ContextCompat.getMainExecutor(ctx))
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                CameraRaysOverlay(
                    rayA = rayA,
                    rayB = rayB,
                    modifier = Modifier.fillMaxSize(),
                    onRays = { a, b ->
                        val prevInt = ProtractorMath.interiorAngle(rayA, rayB).roundToInt()
                        val nextInt = ProtractorMath.interiorAngle(a, b).roundToInt()
                        if (prevInt != nextInt) Haptics.play(view, Touch.TICK)
                        rayA = a
                        rayB = b
                        heldAngle = null
                    },
                )
                DotLockShockwave(trigger = snap90Pulse, modifier = Modifier.fillMaxSize(), color = p.accent)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DotButton(
                    if (heldAngle != null) "LIVE" else "LOCK",
                    Modifier.weight(1.2f),
                    primary = heldAngle != null,
                    touch = Touch.CONFIRM,
                ) {
                    heldAngle = if (heldAngle == null) liveAngle else null
                }
                DotButton("90°", Modifier.weight(0.8f), touch = Touch.DETENT) {
                    rayA = -135f
                    rayB = -45f
                    heldAngle = null
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ContactProtractorCanvas(angle: Float, modifier: Modifier) {
    val p = LocalPalette.current
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height * 0.80f
        val r = minOf(size.width * 0.42f, size.height * 0.66f)
        val clamped = angle.coerceIn(0f, 180f)
        val ticks = 36 // every 5 degrees across 180°
        for (i in 0..ticks) {
            val deg = i * 5f
            val rad = Math.toRadians(180.0 + deg)
            val pt = Offset(cx + cos(rad).toFloat() * r, cy + sin(rad).toFloat() * r)
            val lit = deg <= clamped + 0.5f
            val major = i % 9 == 0
            drawCircle(
                color = if (lit) p.accent else p.dim,
                radius = if (major) 3.4.dp.toPx() else 2.dp.toPx(),
                center = pt,
            )
        }
        // Baseline dots
        for (k in 0..10) {
            val x = (cx - r) + (2f * r) * (k / 10f)
            drawCircle(p.dim, 1.8.dp.toPx(), Offset(x, cy))
        }
        // Active dotted ray
        val rayRad = Math.toRadians(180.0 + clamped)
        val steps = 12
        for (s in 1..steps) {
            val frac = s / steps.toFloat()
            val pt = Offset(cx + cos(rayRad).toFloat() * r * frac, cy + sin(rayRad).toFloat() * r * frac)
            drawCircle(if (s == steps) p.accent else p.fg, if (s == steps) 5.dp.toPx() else 2.2.dp.toPx(), pt)
        }
        drawCircle(p.accent, 4.dp.toPx(), Offset(cx, cy))
    }
}

@Composable
private fun CameraRaysOverlay(
    rayA: Float,
    rayB: Float,
    modifier: Modifier,
    onRays: (Float, Float) -> Unit,
) {
    val p = LocalPalette.current
    var activeRay by remember { mutableIntStateOf(0) } // 1 = A, 2 = B
    val curA by rememberUpdatedState(rayA)
    val curB by rememberUpdatedState(rayB)
    val curOnRays by rememberUpdatedState(onRays)

    Canvas(
        modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { pos ->
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val r = minOf(size.width, size.height) * 0.38f
                    val ax = cx + cos(Math.toRadians(curA.toDouble())).toFloat() * r
                    val ay = cy + sin(Math.toRadians(curA.toDouble())).toFloat() * r
                    val bx = cx + cos(Math.toRadians(curB.toDouble())).toFloat() * r
                    val by = cy + sin(Math.toRadians(curB.toDouble())).toFloat() * r
                    activeRay = if (hypot(pos.x - ax, pos.y - ay) <= hypot(pos.x - bx, pos.y - by)) 1 else 2
                },
                onDrag = { change, _ ->
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val deg = Math.toDegrees(atan2((change.position.y - cy).toDouble(), (change.position.x - cx).toDouble())).toFloat()
                    if (activeRay == 1) curOnRays(deg, curB) else curOnRays(curA, deg)
                },
            )
        },
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.38f

        fun drawDottedRay(deg: Float) {
            val rad = Math.toRadians(deg.toDouble())
            val dots = 11
            for (i in 1..dots) {
                val f = i / dots.toFloat()
                val pt = Offset(cx + cos(rad).toFloat() * r * f, cy + sin(rad).toFloat() * r * f)
                val isTip = i == dots
                drawCircle(
                    color = if (isTip) p.accent else Color.White.copy(alpha = 0.9f),
                    radius = if (isTip) 7.5.dp.toPx() else 2.2.dp.toPx(),
                    center = pt,
                )
            }
        }
        drawDottedRay(rayA)
        drawDottedRay(rayB)
        drawCircle(p.accent, 4.5.dp.toPx(), Offset(cx, cy))
    }
}
