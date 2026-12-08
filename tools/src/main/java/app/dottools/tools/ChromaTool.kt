package app.dottools.tools

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.dottools.hardware.GlyphBridge
import app.dottools.sensors.rememberGranted
import app.dottools.ui.Card
import app.dottools.ui.DotBar
import app.dottools.ui.DotButton
import app.dottools.ui.DotLockShockwave
import app.dottools.ui.DotRing
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Touch
import app.dottools.ui.cardShape
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

data class ChromaSample(
    val r: Int,
    val g: Int,
    val b: Int,
) {
    val hex: String get() = String.format(Locale.US, "#%02X%02X%02X", r, g, b)
    val color: Color get() = Color(r, g, b)

    val hsl: Triple<Int, Int, Int>
        get() {
            val rf = r / 255f
            val gf = g / 255f
            val bf = b / 255f
            val mx = max(rf, max(gf, bf))
            val mn = min(rf, min(gf, bf))
            val l = (mx + mn) / 2f
            val d = mx - mn
            val s = if (d == 0f) 0f else d / (1f - kotlin.math.abs(2f * l - 1f))
            val h = when {
                d == 0f -> 0f
                mx == rf -> ((gf - bf) / d + (if (gf < bf) 6f else 0f)) * 60f
                mx == gf -> ((bf - rf) / d + 2f) * 60f
                else -> ((rf - gf) / d + 4f) * 60f
            }
            return Triple(h.roundToInt() % 360, (s * 100f).roundToInt(), (l * 100f).roundToInt())
        }

    /** Approximate correlated color temperature (McCamy's formula, 1800K..12000K). */
    val cctKelvin: Int
        get() {
            fun lin(c: Int): Double {
                val v = c / 255.0
                return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
            }
            val rl = lin(r); val gl = lin(g); val bl = lin(b)
            val x = 0.4124 * rl + 0.3576 * gl + 0.1805 * bl
            val y = 0.2126 * rl + 0.7152 * gl + 0.0722 * bl
            val z = 0.0193 * rl + 0.1192 * gl + 0.9505 * bl
            val sum = x + y + z
            if (sum < 1e-6) return 6500
            val xc = x / sum
            val yc = y / sum
            val n = (xc - 0.3320) / (0.1858 - yc)
            val k = 449.0 * n * n * n + 3525.0 * n * n + 6823.3 * n + 5520.33
            return k.roundToInt().coerceIn(1800, 12_000)
        }
}

/**
 * Autonomous Surprise Tool: **Chroma** — Optical Color & Diffused Glyph Bar Swatch Meter.
 * Pairs Phone (4a)'s camera with its diffused A1–A6 white Glyph Bar as glare-free soft-fill
 * lighting to sample #HEX, RGB, HSL, and CCT Kelvin in real time.
 */
@Composable
fun ChromaTool(env: ToolEnv) {
    val granted = rememberGranted(Manifest.permission.CAMERA)
    if (!granted) {
        NeedsPermission("CAMERA", env, arrayOf(Manifest.permission.CAMERA))
        return
    }

    val p = LocalPalette.current
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val view = LocalView.current

    var sample by remember { mutableStateOf(ChromaSample(215, 25, 33)) }
    var frozen by remember { mutableStateOf(false) }
    var glyphFill by remember { mutableStateOf(false) }
    var copyPulse by remember { mutableIntStateOf(0) }
    val swatches = remember { mutableStateListOf<ChromaSample>() }

    val frozenRef = remember { booleanArrayOf(false) }
    frozenRef[0] = frozen

    DisposableEffect(glyphFill) {
        if (glyphFill) GlyphBridge.fillZones(6) else GlyphBridge.off()
        onDispose {
            if (glyphFill) GlyphBridge.off()
        }
    }

    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val activeRef = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) {
        activeRef[0] = true
        onDispose {
            activeRef[0] = false
            runCatching { cameraProvider?.unbindAll() }
            cameraProvider = null
            GlyphBridge.off()
            analyzerExecutor.shutdown()
        }
    }

    val (h, s, l) = sample.hsl
    val hueIdx = ((h / 360f) * 24f).roundToInt().coerceIn(0, 23)

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Live viewfinder with 9×9 optical target dot reticle
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(if (env.compact) 1.35f else 1.25f)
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
                                val analysis = ImageAnalysis.Builder()
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()
                                analysis.setAnalyzer(analyzerExecutor) { img ->
                                    try {
                                        if (!frozenRef[0]) {
                                            val sampled = sampleCenterRgb(img)
                                            if (sampled != null) sample = sampled
                                        }
                                    } finally {
                                        img.close()
                                    }
                                }
                                provider.unbindAll()
                                provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            // Center optical sampling target
            Canvas(Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val r = 18.dp.toPx()
                for (i in 0 until 12) {
                    val a = Math.toRadians(i * 30.0)
                    drawCircle(
                        Color.White.copy(alpha = 0.85f),
                        1.7.dp.toPx(),
                        Offset(cx + kotlin.math.cos(a).toFloat() * r, cy + kotlin.math.sin(a).toFloat() * r),
                    )
                }
                drawCircle(sample.color, 5.dp.toPx(), Offset(cx, cy))
            }
            DotLockShockwave(trigger = copyPulse, modifier = Modifier.fillMaxSize(), color = p.accent)
        }

        // Giant Swatch + #HEX + Hue DotRing
        Card {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.clickable {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Chroma HEX", sample.hex))
                        copyPulse++
                        Haptics.play(view, Touch.CONFIRM)
                    },
                ) {
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(sample.color)
                            .border(2.dp, p.fg, CircleShape),
                    )
                    Column {
                        Num(sample.hex, if (env.compact) 24.sp else 30.sp)
                        Label("H $h° · S $s% · L $l% · ${sample.cctKelvin}K")
                    }
                }
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    DotRing(
                        fraction = 1f,
                        modifier = Modifier.fillMaxSize(),
                        dotCount = 24,
                        activeColor = p.dim,
                        headColor = p.accent,
                        accentIndex = hueIdx,
                    )
                    Label("$h°", size = 9.sp, color = p.fg)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("R", Modifier.width(18.dp))
                DotBar(fraction = sample.r / 255f, modifier = Modifier.weight(1f), dots = 12, highThreshold = 0.9f)
                Spacer(Modifier.width(8.dp))
                Label("${sample.r}", Modifier.width(28.dp), color = p.fg)
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("G", Modifier.width(18.dp))
                DotBar(fraction = sample.g / 255f, modifier = Modifier.weight(1f), dots = 12, highThreshold = 0.9f)
                Spacer(Modifier.width(8.dp))
                Label("${sample.g}", Modifier.width(28.dp), color = p.fg)
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("B", Modifier.width(18.dp))
                DotBar(fraction = sample.b / 255f, modifier = Modifier.weight(1f), dots = 12, highThreshold = 0.9f)
                Spacer(Modifier.width(8.dp))
                Label("${sample.b}", Modifier.width(28.dp), color = p.fg)
            }
        }

        // Controls: Freeze + Diffused Glyph Fill + Copy
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotButton(
                if (frozen) "LIVE" else "HOLD",
                Modifier.weight(1f),
                primary = frozen,
                icon = if (frozen) Icons.Play else Icons.Hold,
                touch = Touch.CONFIRM,
            ) {
                frozen = !frozen
                if (frozen) {
                    swatches.add(0, sample)
                    if (swatches.size > 6) swatches.removeAt(swatches.lastIndex)
                    copyPulse++
                }
            }
            DotButton(
                if (glyphFill) "FILL ON" else "GLYPH FILL",
                Modifier.weight(1.1f),
                primary = glyphFill,
                icon = Icons.Glyph,
                touch = Touch.DETENT,
            ) {
                glyphFill = !glyphFill
            }
            DotButton("COPY", Modifier.weight(0.85f), icon = Icons.Copy, touch = Touch.CONFIRM) {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("Chroma HEX", sample.hex))
                if (swatches.firstOrNull() != sample) {
                    swatches.add(0, sample)
                    if (swatches.size > 6) swatches.removeAt(swatches.lastIndex)
                }
                copyPulse++
            }
        }

        // 6-swatch history strip
        if (swatches.isNotEmpty()) {
            Card {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    swatches.forEach { sw ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.clickable {
                                sample = sw
                                frozen = true
                                Haptics.play(view, Touch.TICK)
                            },
                        ) {
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(sw.color)
                                    .border(1.5.dp, if (sw == sample) p.accent else p.line, CircleShape),
                            )
                            Label(sw.hex.drop(1), size = 8.sp)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

private fun sampleCenterRgb(image: androidx.camera.core.ImageProxy): ChromaSample? {
    val planes = image.planes
    if (planes.size < 3) return null
    val w = image.width
    val h = image.height
    val cx = w / 2
    val cy = h / 2
    val yBuf = planes[0].buffer
    val uBuf = planes[1].buffer
    val vBuf = planes[2].buffer
    val yRow = planes[0].rowStride
    val yPix = planes[0].pixelStride
    val uvRow = planes[1].rowStride
    val uvPix = planes[1].pixelStride

    var rSum = 0L; var gSum = 0L; var bSum = 0L; var n = 0
    for (dy in -4..4) {
        val py = (cy + dy).coerceIn(0, h - 1)
        for (dx in -4..4) {
            val px = (cx + dx).coerceIn(0, w - 1)
            val yIdx = py * yRow + px * yPix
            val uvIdx = (py / 2) * uvRow + (px / 2) * uvPix
            if (yIdx >= yBuf.limit() || uvIdx >= uBuf.limit() || uvIdx >= vBuf.limit()) continue
            val y = (yBuf.get(yIdx).toInt() and 0xFF)
            val u = (uBuf.get(uvIdx).toInt() and 0xFF) - 128
            val v = (vBuf.get(uvIdx).toInt() and 0xFF) - 128
            val r = (y + 1.370705 * v).roundToInt().coerceIn(0, 255)
            val g = (y - 0.337633 * u - 0.698001 * v).roundToInt().coerceIn(0, 255)
            val b = (y + 1.732446 * u).roundToInt().coerceIn(0, 255)
            rSum += r; gSum += g; bSum += b; n++
        }
    }
    if (n == 0) return null
    return ChromaSample((rSum / n).toInt(), (gSum / n).toInt(), (bSum / n).toInt())
}
