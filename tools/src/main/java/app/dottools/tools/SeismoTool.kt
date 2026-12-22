package app.dottools.tools

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.hardware.GlyphBridge
import app.dottools.ui.DotButton
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import java.util.Locale
import kotlin.math.sqrt

/**
 * Innovative Tool 2: Surface Vibrometer / Seismograph (`SeismoTool`).
 * Uses gravity-compensated `TYPE_LINEAR_ACCELERATION` (m/s²) to plot a live dot-matrix
 * vibration waveform for checking unbalanced appliances, bike/car engines, or table vibration,
 * mirroring shock peaks onto Phone (4a)'s Glyph Bar `A6 -> A1`.
 */
@Composable
fun SeismoTool(env: ToolEnv) {
    val context = LocalContext.current
    val p = LocalPalette.current

    var current by remember { mutableFloatStateOf(0f) }
    var peak by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    val samples = remember { mutableStateListOf<Float>() }

    DisposableEffect(held) {
        if (held) {
            onDispose {}
        } else {
            val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val acc = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
                ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val listener = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    val m = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                    val clean = if (acc?.type == Sensor.TYPE_ACCELEROMETER) kotlin.math.abs(m - 9.81f) else m
                    current = clean
                    if (clean > peak) peak = clean
                    samples.add(clean)
                    if (samples.size > 48) samples.removeAt(0)
                    GlyphBridge.meter((clean / 4.5f).coerceIn(0f, 1f))
                }
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }
            if (acc != null) sm.registerListener(listener, acc, SensorManager.SENSOR_DELAY_GAME)
            onDispose {
                sm.unregisterListener(listener)
                GlyphBridge.off()
            }
        }
    }

    val strong = current >= 2.0f

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = if (env.compact) 14.dp else 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Num(
                text = String.format(Locale.US, "%.2f", current),
                size = if (env.compact) 52.sp else 84.sp,
                color = if (strong) p.accent else p.fg,
            )
            Label(
                text = "M/S² · PEAK ${String.format(Locale.US, "%.2f", peak)} · ${if (held) "HELD" else "LIVE"}",
                color = if (strong) p.accent else p.muted,
            )
        }

        // Center-axis dot-matrix seismograph
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(if (env.compact) 130.dp else 185.dp),
        ) {
            val midY = size.height / 2f
            val cols = 48
            val dx = size.width / (cols - 1)
            for (i in 0 until cols) {
                val x = i * dx
                drawCircle(color = p.dim, radius = 1.4.dp.toPx(), center = Offset(x, midY))
                val v = samples.getOrNull(i) ?: 0f
                val amp = ((v / 4.5f).coerceIn(0f, 1f)) * (size.height * 0.44f)
                if (amp > 2f) {
                    val col = if (v >= 2.0f) p.accent else p.fg
                    drawCircle(color = col, radius = 2.6.dp.toPx(), center = Offset(x, midY - amp))
                    drawCircle(color = col, radius = 2.6.dp.toPx(), center = Offset(x, midY + amp))
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DotButton(
                text = if (held) "Resume" else "Hold",
                primary = held,
                modifier = Modifier.weight(1f),
                onClick = { held = !held },
            )
            DotButton(
                text = "Reset peak",
                modifier = Modifier.weight(1f),
                onClick = {
                    peak = 0f
                    samples.clear()
                },
            )
        }
    }
}
