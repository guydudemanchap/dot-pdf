package app.dottools.chamber

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import app.dottools.core.Seal
import app.dottools.sensors.PermissionTick
import app.dottools.sensors.rememberGranted
import app.dottools.tools.DotHistory
import app.dottools.ui.Body
import app.dottools.ui.DotButton
import app.dottools.ui.Haptics
import app.dottools.ui.IconTap
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.ScreenHeader
import app.dottools.ui.Touch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

private fun Context.lifecycleOwner(): LifecycleOwner? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is LifecycleOwner) return c
        c = c.baseContext
    }
    return null
}

private fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

/** Shown in place of the camera or the microphone until it is allowed. */
@Composable
private fun Ask(text: String, permission: String) {
    val p = LocalPalette.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        Chamber.away = false
        PermissionTick.bump()
    }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Body(text, color = p.muted, size = 15.sp)
        DotButton("Allow", primary = true) {
            Chamber.away = true
            ask.launch(permission)
        }
    }
}

// ---------------------------------------------------------------- camera

/** Turns a JPEG upright when the camera says it was taken turned. Done in memory. */
private fun upright(jpeg: ByteArray, rotation: Int): ByteArray {
    if (rotation % 360 == 0) return jpeg
    val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return jpeg
    val turned = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
    if (turned !== bmp) bmp.recycle()
    return ByteArrayOutputStream(jpeg.size).also { turned.compress(Bitmap.CompressFormat.JPEG, 94, it) }.toByteArray().also { turned.recycle() }
}

/**
 * A camera that takes photos straight into the chamber. The picture goes from the camera to
 * memory to a sealed file; it is never saved anywhere readable, and the gallery never sees it.
 */
@Composable
internal fun CameraPage(onBack: () -> Unit) {
    if (!rememberGranted(Manifest.permission.CAMERA)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            ScreenHeader("CAMERA", onBack)
            Ask("Photos taken here go straight into the chamber and nowhere else.", Manifest.permission.CAMERA)
        }
        return
    }
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var back by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var taking by remember { mutableStateOf(false) }
    var count by remember { mutableIntStateOf(0) }
    var last by remember { mutableStateOf<ImageBitmap?>(null) }
    val flash = remember { Animatable(0f) }
    val capture = remember {
        ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
    }
    val preview = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    DisposableEffect(back) {
        val future = ProcessCameraProvider.getInstance(context)
        val owner = context.lifecycleOwner()
        future.addListener({
            try {
                val provider = future.get()
                provider.unbindAll()
                val use = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                val selector = if (back) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                if (owner == null || !provider.hasCamera(selector)) {
                    if (back && owner != null && provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) back = false else failed = true
                } else {
                    provider.bindToLifecycle(owner, selector, use, capture)
                    failed = false
                }
            } catch (_: Exception) {
                failed = true
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            try { if (future.isDone) future.get().unbindAll() } catch (_: Exception) { }
        }
    }

    fun shoot() {
        if (taking || failed) return
        taking = true
        Haptics.play(view, Touch.CONFIRM)
        scope.launch {
            flash.snapTo(0.85f)
            flash.animateTo(0f, tween(260))
        }
        capture.takePicture(
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val rotation = image.imageInfo.rotationDegrees
                    val buffer = image.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
                    image.close()
                    scope.launch {
                        val item = withContext(Dispatchers.IO) {
                            val upright = upright(bytes, rotation)
                            bytes.fill(0)
                            Chamber.addBytes("IMG_${stamp()}.jpg", "image/jpeg", upright).also { upright.fill(0) }
                        }
                        taking = false
                        if (item != null) {
                            count++
                            last = withContext(Dispatchers.IO) { Chamber.thumb(item)?.asImageBitmap() }
                        } else {
                            Chamber.notice.value = "That photo couldn't be sealed"
                        }
                    }
                }

                override fun onError(e: ImageCaptureException) {
                    taking = false
                    Chamber.notice.value = "The camera didn't take that one"
                }
            },
        )
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTap(Icons.Back, "Back", onClick = onBack)
                Spacer(Modifier.weight(1f))
                Num(count.toString().padStart(2, '0'), 18.sp, color = if (count > 0) p.accent else p.muted)
                Spacer(Modifier.width(8.dp))
                Label("SEALED")
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(p.surface),
                contentAlignment = Alignment.Center,
            ) {
                if (failed) {
                    Label("NO CAMERA AVAILABLE", color = p.muted)
                } else {
                    AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
                }
                Box(Modifier.fillMaxSize().alpha(flash.value).background(Color.White))
            }
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 28.dp, vertical = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(p.surface)
                        .border(1.dp, p.line, RoundedCornerShape(8.dp))
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    last?.let { Image(it, "Last photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Spacer(Modifier.weight(1f))
                Shutter(enabled = !failed && !taking, onClick = ::shoot)
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                    IconTap(Icons.Flip, "Switch camera") { back = !back }
                }
            }
        }
    }
}

/** A ring of dots around a solid centre, the app's own shutter. */
@Composable
private fun Shutter(enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier
            .size(84.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = "Take photo" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            for (i in 0 until 36) {
                val a = Math.toRadians(i * 10.0)
                drawCircle(p.fg, r * 0.035f, Offset(center.x + (r * 0.93f) * kotlin.math.sin(a).toFloat(), center.y - (r * 0.93f) * kotlin.math.cos(a).toFloat()))
            }
            drawCircle(if (enabled) p.fg else p.dim, r * 0.72f, center)
        }
    }
}

// ---------------------------------------------------------------- voice

/**
 * Records the microphone straight into a sealed file: sound is encoded to AAC and each piece is
 * sealed as it arrives, so no readable recording ever exists on the phone.
 */
internal class VoiceRecorder(private val sealing: Chamber.Sealing) {
    @Volatile var level = 0f
        private set
    @Volatile var elapsedMs = 0L
        private set
    @Volatile var failed = false
        private set
    @Volatile private var stopping = false
    private var thread: Thread? = null

    fun start() {
        thread = Thread({ run() }, "voice").apply { start() }
    }

    /** Stops, finishes the file, and returns how long it is. */
    fun stop(): Long {
        stopping = true
        thread?.join(4000)
        return elapsedMs
    }

    private fun run() {
        val rate = 44_100
        var rec: AudioRecord? = null
        var codec: MediaCodec? = null
        var out: Seal.Writer? = null
        try {
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) throw IllegalStateException("No microphone")
            @Suppress("MissingPermission")
            val r = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192) * 2)
            rec = r
            if (r.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("No microphone")
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec = c
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            val w = Seal.Writer(sealing.file.outputStream(), sealing.key)
            out = w
            r.startRecording()
            val shorts = ShortArray(2048)
            val info = MediaCodec.BufferInfo()
            var samples = 0L
            var ended = false
            while (true) {
                if (!ended) {
                    val inIdx = c.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = c.getInputBuffer(inIdx) ?: throw IllegalStateException("Encoder")
                        buf.clear()
                        val room = minOf(shorts.size, buf.remaining() / 2)
                        val n = r.read(shorts, 0, room)
                        if (n < 0) throw IllegalStateException("Microphone stopped")
                        var peak = 0
                        for (i in 0 until n) peak = maxOf(peak, abs(shorts[i].toInt()))
                        level = peak / 32768f
                        buf.order(ByteOrder.nativeOrder()).asShortBuffer().put(shorts, 0, n)
                        val end = stopping
                        c.queueInputBuffer(inIdx, 0, n * 2, samples * 1_000_000L / rate, if (end) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        samples += n
                        elapsedMs = samples * 1000L / rate
                        if (end) ended = true
                    }
                }
                var outIdx = c.dequeueOutputBuffer(info, if (ended) 10_000 else 0)
                var done = false
                while (outIdx >= 0) {
                    val ob = c.getOutputBuffer(outIdx)
                    if (ob != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val packet = ByteArray(info.size + 7)
                        adts(packet, info.size + 7)
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        ob.get(packet, 7, info.size)
                        w.write(packet)
                    }
                    c.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        done = true
                        break
                    }
                    outIdx = c.dequeueOutputBuffer(info, 0)
                }
                if (done) break
            }
        } catch (_: Exception) {
            failed = true
        } finally {
            try { rec?.stop() } catch (_: Exception) { }
            try { rec?.release() } catch (_: Exception) { }
            try { codec?.stop() } catch (_: Exception) { }
            try { codec?.release() } catch (_: Exception) { }
            try { out?.close() } catch (_: Exception) { failed = true }
        }
    }

    /** The 7-byte header in front of each AAC frame, so the file plays on its own. */
    private fun adts(p: ByteArray, len: Int) {
        val profile = 2 // AAC LC
        val freq = 4 // 44.1 kHz
        val chan = 1
        p[0] = 0xFF.toByte()
        p[1] = 0xF1.toByte()
        p[2] = (((profile - 1) shl 6) + (freq shl 2) + (chan shr 2)).toByte()
        p[3] = (((chan and 3) shl 6) + (len shr 11)).toByte()
        p[4] = ((len and 0x7FF) shr 3).toByte()
        p[5] = (((len and 7) shl 5) + 0x1F).toByte()
        p[6] = 0xFC.toByte()
    }
}

@Composable
internal fun VoicePage(onBack: () -> Unit) {
    if (!rememberGranted(Manifest.permission.RECORD_AUDIO)) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("VOICE NOTE", onBack)
            Ask("Recordings made here go straight into the chamber and nowhere else.", Manifest.permission.RECORD_AUDIO)
        }
        return
    }
    val p = LocalPalette.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var recorder by remember { mutableStateOf<VoiceRecorder?>(null) }
    var sealing by remember { mutableStateOf<Chamber.Sealing?>(null) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var saved by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    val levels = remember { mutableStateListOf<Float>() }
    val recording = recorder != null

    LaunchedEffect(recorder) {
        val r = recorder ?: return@LaunchedEffect
        while (true) {
            delay(80)
            elapsed = r.elapsedMs
            // Peak level as a rough loudness, onto the same 30–110 scale as the sound meter.
            levels.add(30f + 80f * sqrt(r.level))
            if (levels.size > 36) levels.removeAt(0)
            Chamber.touch()
            if (r.failed) {
                recorder = null
                sealing?.let { Chamber.abandon(it) }
                sealing = null
                problem = "The microphone isn't available"
                break
            }
        }
    }

    fun start() {
        val s = Chamber.startSealing() ?: return
        problem = null
        levels.clear()
        elapsed = 0L
        sealing = s
        recorder = VoiceRecorder(s).also { it.start() }
        Haptics.play(view, Touch.CONFIRM)
    }

    fun stop() {
        val r = recorder ?: return
        val s = sealing ?: return
        recorder = null
        sealing = null
        Haptics.play(view, Touch.DETENT)
        scope.launch {
            val item = withContext(Dispatchers.IO) {
                val length = r.stop()
                if (r.failed || length < 500) {
                    Chamber.abandon(s)
                    null
                } else {
                    val name = "Voice " + SimpleDateFormat("d MMM HH.mm", Locale.getDefault()).format(Date())
                    Chamber.finishSealing(s, Chamber.Kind.AUDIO, "$name.aac", "audio/aac", length)
                }
            }
            if (item != null) saved++ else problem = "Too short to keep"
        }
    }

    // Leaving the page (or the chamber locking) stops the recording; what was sealed is kept if it can be.
    DisposableEffect(Unit) {
        onDispose {
            val r = recorder
            val s = sealing
            if (r != null && s != null) {
                Thread {
                    val length = r.stop()
                    if (r.failed || length < 500) Chamber.abandon(s)
                    else Chamber.finishSealing(s, Chamber.Kind.AUDIO, "Voice ${stamp()}.aac", "audio/aac", length)
                }.start()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("VOICE NOTE", onBack)
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Label(if (recording) "RECORDING" else if (saved > 0) "$saved SEALED" else "READY", color = if (recording) p.accent else p.muted)
            Spacer(Modifier.height(10.dp))
            Num(clockText(elapsed), 64.sp, color = if (recording) p.fg else p.muted)
            Spacer(Modifier.height(28.dp))
            DotHistory(levels.toList(), Modifier.fillMaxWidth(), columns = 36, rows = 8, alarm = 999f)
            problem?.let {
                Spacer(Modifier.height(16.dp))
                Label(it, color = p.accent)
            }
        }
        Box(Modifier.fillMaxWidth().padding(bottom = 36.dp), contentAlignment = Alignment.Center) {
            RecordButton(recording) { if (recording) stop() else start() }
        }
    }
}

/** Solid circle to start, a square inside a dot ring to stop. */
@Composable
private fun RecordButton(recording: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier
            .size(88.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = if (recording) "Stop recording" else "Record" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            for (i in 0 until 36) {
                val a = Math.toRadians(i * 10.0)
                drawCircle(if (recording) p.accent else p.dim, r * 0.035f, Offset(center.x + (r * 0.93f) * kotlin.math.sin(a).toFloat(), center.y - (r * 0.93f) * kotlin.math.cos(a).toFloat()))
            }
            if (recording) {
                val s = r * 0.62f
                drawRoundRect(p.accent, topLeft = Offset(center.x - s / 2f, center.y - s / 2f), size = Size(s, s), cornerRadius = CornerRadius(r * 0.08f))
            } else {
                drawCircle(p.accent, r * 0.66f, center)
                drawCircle(p.bg, r * 0.66f, center, style = Stroke(r * 0.02f))
            }
        }
    }
}
