package app.dottools.tools

import android.Manifest
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.core.SpectrumFft
import app.dottools.data.Settings
import app.dottools.sensors.rememberGranted
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Touch
import kotlin.math.roundToInt

/**
 * 32-Band Logarithmic Audio Spectrum Analyzer (40 Hz – 16 kHz).
 * 2048-point Hann-windowed Radix-2 FFT with gravity-falling Nothing Red peak-hold dots.
 */
@SuppressLint("MissingPermission")
@Composable
fun SpectrumTool(env: ToolEnv) {
    val granted = rememberGranted(Manifest.permission.RECORD_AUDIO)
    if (!granted) {
        NeedsPermission("MICROPHONE", env, arrayOf(Manifest.permission.RECORD_AUDIO))
        return
    }

    val p = LocalPalette.current
    val view = LocalView.current
    val a4 by Settings.a4.collectAsState()

    var frozen by remember { mutableStateOf(false) }
    var bands by remember { mutableStateOf(FloatArray(SpectrumFft.BANDS)) }
    var peaks by remember { mutableStateOf(FloatArray(SpectrumFft.BANDS)) }
    var peakHz by remember { mutableFloatStateOf(0f) }
    var peakNote by remember { mutableStateOf("—") }

    val frozenRef = remember { booleanArrayOf(false) }
    val a4Ref = remember { floatArrayOf(440f) }
    frozenRef[0] = frozen
    a4Ref[0] = a4.toFloat()

    DisposableEffect(Unit) {
        val sampleRate = 44_100
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(SpectrumFft.SIZE * 2)

        val recorder = run {
            val first = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.UNPROCESSED,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                )
            }.getOrNull()
            if (first != null && first.state == AudioRecord.STATE_INITIALIZED) {
                first
            } else {
                runCatching { first?.release() }
                val fallback = runCatching {
                    AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2,
                    )
                }.getOrNull()
                if (fallback != null && fallback.state == AudioRecord.STATE_INITIALIZED) {
                    fallback
                } else {
                    runCatching { fallback?.release() }
                    null
                }
            }
        }

        var alive = true
        val thread = recorder?.let { rec ->
            Thread({
                val pcm = ShortArray(SpectrumFft.SIZE)
                val smooth = FloatArray(SpectrumFft.BANDS)
                val peakArr = FloatArray(SpectrumFft.BANDS)
                val peakVel = FloatArray(SpectrumFft.BANDS)
                try {
                    rec.startRecording()
                    while (alive) {
                        val read = rec.read(pcm, 0, pcm.size)
                        if (read < SpectrumFft.SIZE / 2) continue
                        if (frozenRef[0]) continue
                        val frame = SpectrumFft.analyze(pcm, sampleRate, a4Ref[0])
                        for (i in 0 until SpectrumFft.BANDS) {
                            val target = frame.bands[i]
                            smooth[i] = if (target > smooth[i]) {
                                smooth[i] * 0.35f + target * 0.65f
                            } else {
                                smooth[i] * 0.72f + target * 0.28f
                            }
                            if (smooth[i] >= peakArr[i]) {
                                peakArr[i] = smooth[i]
                                peakVel[i] = 0f
                            } else {
                                peakVel[i] += 0.0045f
                                peakArr[i] = (peakArr[i] - peakVel[i]).coerceAtLeast(smooth[i])
                            }
                        }
                        bands = smooth.copyOf()
                        peaks = peakArr.copyOf()
                        peakHz = frame.peakHz
                        peakNote = frame.peakNote
                    }
                } finally {
                    runCatching { rec.stop(); rec.release() }
                }
            }, "dot-spectrum-fft").apply { isDaemon = true; start() }
        }

        onDispose {
            alive = false
            runCatching { recorder?.stop() }
            runCatching { thread?.join(150) }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Dominant Peak Hz + Musical Note
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Column {
                Label("PEAK")
                Row(verticalAlignment = Alignment.Bottom) {
                    Num(
                        if (peakHz > 25f) "${peakHz.roundToInt()}" else "—",
                        if (env.compact) 42.sp else 56.sp,
                        color = if (peakHz > 25f) p.fg else p.muted,
                    )
                    Label(" HZ", Modifier.padding(bottom = 8.dp), color = p.muted)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Label("NOTE")
                Num(peakNote, if (env.compact) 34.sp else 44.sp, color = p.accent)
            }
        }

        // 32-column dot-matrix analyzer with gravity-falling Nothing Red peak dots
        Card {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(if (env.compact) 150.dp else 210.dp),
            ) {
                val cols = SpectrumFft.BANDS
                val rows = 14
                val colStep = size.width / cols
                val rowStep = size.height / rows
                val dotR = (minOf(colStep, rowStep) * 0.30f).coerceAtLeast(1.4.dp.toPx())

                for (c in 0 until cols) {
                    val cx = colStep * (c + 0.5f)
                    val litRows = (bands[c].coerceIn(0f, 1f) * rows).roundToInt()
                    val peakRow = (peaks[c].coerceIn(0f, 1f) * (rows - 1)).roundToInt()
                    for (r in 0 until rows) {
                        val cy = size.height - rowStep * (r + 0.5f)
                        val isPeak = peaks[c] > 0.04f && r == peakRow
                        val isLit = r < litRows
                        val color = when {
                            isPeak -> p.accent
                            isLit -> p.fg
                            else -> p.dim.copy(alpha = 0.45f)
                        }
                        drawCircle(color, if (isPeak) dotR * 1.15f else dotR, Offset(cx, cy))
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label("40", size = 9.sp)
                Label("250", size = 9.sp)
                Label("1K", size = 9.sp)
                Label("4K", size = 9.sp)
                Label("16K", size = 9.sp)
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotButton(
                if (frozen) "LIVE" else "FREEZE",
                Modifier.weight(1f),
                primary = frozen,
                icon = if (frozen) Icons.Play else Icons.Hold,
                touch = Touch.CONFIRM,
            ) {
                frozen = !frozen
                Haptics.play(view, Touch.CONFIRM)
            }
            DotButton("PEAK ZERO", Modifier.weight(0.8f), touch = Touch.DETENT) {
                peaks = FloatArray(SpectrumFft.BANDS)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
