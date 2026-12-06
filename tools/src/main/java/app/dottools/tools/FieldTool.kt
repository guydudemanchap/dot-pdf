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
import androidx.compose.runtime.LaunchedEffect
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
import app.dottools.ui.Touch
import app.dottools.ui.haptics
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Innovative Tool 1: EMF / Metal & Stud Finder (`FieldTool`).
 * Uses the 3-axis magnetometer (`TYPE_MAGNETIC_FIELD`, µT) with one-tap Earth-field zeroing,
 * rolling dot-matrix flux history, Geiger-style proximity haptics, and eyes-free Phone (4a)
 * Glyph Bar `A6 -> A1` meter so you can scan behind walls or desks.
 */
@Composable
fun FieldTool(env: ToolEnv) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val haptic = haptics()

    var rawUt by remember { mutableFloatStateOf(45f) }
    var baseline by remember { mutableFloatStateOf(45f) }
    var peak by remember { mutableFloatStateOf(0f) }
    var hasSensor by remember { mutableStateOf(true) }
    val history = remember { mutableStateListOf<Float>() }

    DisposableEffect(Unit) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        if (mag == null) {
            hasSensor = false
            onDispose {}
        } else {
            var initialized = false
            val listener = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    val magVal = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                    rawUt = magVal
                    if (!initialized) {
                        baseline = magVal
                        initialized = true
                    }
                    val delta = abs(magVal - baseline)
                    if (delta > peak) peak = delta
                    history.add(delta)
                    if (history.size > 28) history.removeAt(0)
                    GlyphBridge.meter((delta / 120f).coerceIn(0f, 1f))
                }
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }
            sm.registerListener(listener, mag, SensorManager.SENSOR_DELAY_UI)
            onDispose {
                sm.unregisterListener(listener)
                GlyphBridge.off()
            }
        }
    }

    val delta = abs(rawUt - baseline)
    val hot = delta >= 45f
    val bucket = (delta / 15f).toInt()
    LaunchedEffect(bucket) {
        if (bucket >= 3) haptic(if (bucket >= 6) Touch.DETENT else Touch.TICK)
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = if (env.compact) 14.dp else 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Num(
                text = if (hasSensor) "${delta.toInt()}" else "—",
                size = if (env.compact) 56.sp else 92.sp,
                color = if (hot) p.accent else p.fg,
            )
            Label(
                text = if (!hasSensor) "NO MAGNETOMETER" else "Δ µT · TOTAL ${rawUt.toInt()} µT · PEAK ${peak.toInt()}",
                color = if (hot) p.accent else p.muted,
            )
        }

        // Dot-matrix flux history
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(if (env.compact) 120.dp else 170.dp),
        ) {
            val cols = 28
            val rows = 8
            val gx = size.width / (cols - 1).coerceAtLeast(1)
            val gy = size.height / (rows - 1).coerceAtLeast(1)
            for (c in 0 until cols) {
                val sample = history.getOrNull(c) ?: 0f
                val lit = ((sample / 120f).coerceIn(0f, 1f) * rows).toInt()
                for (r in 0 until rows) {
                    val fromBot = rows - 1 - r
                    val on = fromBot < lit
                    drawCircle(
                        color = when {
                            on && fromBot >= rows - 2 -> p.accent
                            on -> p.fg
                            else -> p.dim
                        },
                        radius = if (on) 3.4.dp.toPx() else 1.7.dp.toPx(),
                        center = Offset(c * gx, r * gy),
                    )
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DotButton(
                text = "Zero",
                primary = true,
                modifier = Modifier.weight(1f),
                onClick = {
                    baseline = rawUt
                    peak = 0f
                },
            )
            DotButton(
                text = "Reset peak",
                modifier = Modifier.weight(1f),
                onClick = { peak = 0f },
            )
        }
    }
}
