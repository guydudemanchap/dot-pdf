package app.dottools.tools

import android.Manifest
import android.graphics.Bitmap
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.dottools.sensors.rememberGranted
import app.dottools.ui.DotButton
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.SlidingDotSegmented
import app.dottools.ui.Touch
import app.dottools.ui.cardShape

private enum class LoupeFilter(val label: String) {
    NORMAL("RAW"),
    MONO("MONO"),
    INVERT("INV"),
}

private val ZoomSteps = listOf(1.0f to "1×", 3.5f to "3.5×", 7.0f to "7×", 10.0f to "10×")

/**
 * Optical Telephoto Macro Loupe for Phone (4a)'s 50 MP 3.5× OIS periscope camera.
 * Live CameraX preview, optical zoom steps, dot-crosshair reticle, Freeze-Frame, torch fill, and Mono/Invert filters.
 */
@Composable
fun LoupeTool(env: ToolEnv) {
    val granted = rememberGranted(Manifest.permission.CAMERA)
    if (!granted) {
        NeedsPermission("CAMERA", env, arrayOf(Manifest.permission.CAMERA))
        return
    }

    val p = LocalPalette.current
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val view = LocalView.current

    var zoom by remember { mutableFloatStateOf(3.5f) }
    var filter by remember { mutableStateOf(LoupeFilter.NORMAL) }
    var torchOn by remember { mutableStateOf(false) }
    var frozen by remember { mutableStateOf<Bitmap?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    val activeRef = remember { booleanArrayOf(true) }

    LaunchedEffect(camera, zoom) {
        val c = camera ?: return@LaunchedEffect
        val state = c.cameraInfo.zoomState.value
        val clamped = zoom.coerceIn(state?.minZoomRatio ?: 1f, state?.maxZoomRatio ?: 10f)
        c.cameraControl.setZoomRatio(clamped)
    }

    LaunchedEffect(camera, torchOn) {
        camera?.cameraControl?.enableTorch(torchOn)
    }

    DisposableEffect(Unit) {
        activeRef[0] = true
        onDispose {
            activeRef[0] = false
            runCatching { camera?.cameraControl?.enableTorch(false) }
            runCatching { cameraProvider?.unbindAll() }
            camera = null
            cameraProvider = null
        }
    }

    val colorFilter = remember(filter) {
        when (filter) {
            LoupeFilter.NORMAL -> null
            LoupeFilter.MONO -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
            LoupeFilter.INVERT -> ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        -1f, 0f, 0f, 0f, 255f,
                        0f, -1f, 0f, 0f, 255f,
                        0f, 0f, -1f, 0f, 255f,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            )
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Viewfinder frame with dot-crosshair reticle
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(if (env.compact) 1.0f else 0.86f)
                .clip(cardShape())
                .background(Color.Black),
        ) {
            val snap = frozen
            if (snap != null) {
                Image(
                    bitmap = snap.asImageBitmap(),
                    contentDescription = "Frozen frame",
                    contentScale = ContentScale.Crop,
                    colorFilter = colorFilter,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                AndroidView(
                    factory = { ctx ->
                        PreviewView(ctx).apply {
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            previewView = this
                            val future = ProcessCameraProvider.getInstance(ctx)
                            future.addListener({
                                runCatching {
                                    val provider = future.get()
                                    if (!activeRef[0]) {
                                        provider.unbindAll()
                                        return@addListener
                                    }
                                    cameraProvider = provider
                                    val preview = Preview.Builder().build().also {
                                        it.surfaceProvider = surfaceProvider
                                    }
                                    provider.unbindAll()
                                    camera = provider.bindToLifecycle(
                                        lifecycle,
                                        CameraSelector.DEFAULT_BACK_CAMERA,
                                        preview,
                                    )
                                }
                            }, ContextCompat.getMainExecutor(ctx))
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                // Live preview color-filter overlay tint for MONO/INVERT feedback
                if (filter == LoupeFilter.MONO) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f)))
                } else if (filter == LoupeFilter.INVERT) {
                    Box(Modifier.fillMaxSize().background(p.accent.copy(alpha = 0.14f)))
                }
            }

            // Crisp dot-crosshair reticle
            Canvas(Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val step = 10.dp.toPx()
                for (k in 1..4) {
                    val alpha = 0.85f - k * 0.14f
                    val col = Color.White.copy(alpha = alpha)
                    val r = 1.6.dp.toPx()
                    drawCircle(col, r, Offset(cx + k * step, cy))
                    drawCircle(col, r, Offset(cx - k * step, cy))
                    drawCircle(col, r, Offset(cx, cy + k * step))
                    drawCircle(col, r, Offset(cx, cy - k * step))
                }
                drawCircle(p.accent, 2.6.dp.toPx(), Offset(cx, cy))
            }

            // Minimal badge overlay
            Row(
                Modifier.align(Alignment.TopStart).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Label("${one(zoom)}×", color = Color.White)
                if (snap != null) Label("FROZEN", color = p.accent)
            }
        }

        // Optical zoom steps
        SlidingDotSegmented(
            options = ZoomSteps,
            selected = zoom,
            modifier = Modifier.fillMaxWidth(),
        ) { zoom = it }

        // Filter selector
        SlidingDotSegmented(
            options = LoupeFilter.entries.map { it to it.label },
            selected = filter,
            modifier = Modifier.fillMaxWidth(),
        ) { filter = it }

        // Freeze & Torch fill controls
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotButton(
                if (frozen != null) "LIVE" else "FREEZE",
                Modifier.weight(1.2f),
                primary = frozen != null,
                icon = if (frozen != null) Icons.Play else Icons.Hold,
                touch = Touch.CONFIRM,
            ) {
                if (frozen != null) {
                    frozen = null
                } else {
                    frozen = previewView?.bitmap
                    Haptics.play(view, Touch.CONFIRM)
                }
            }
            DotButton(
                if (torchOn) "FLASH ON" else "FLASH",
                Modifier.weight(1f),
                primary = torchOn,
                icon = Icons.Torch,
                touch = Touch.DETENT,
            ) {
                torchOn = !torchOn
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
