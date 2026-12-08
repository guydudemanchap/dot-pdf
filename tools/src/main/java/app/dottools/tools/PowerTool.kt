package app.dottools.tools

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.DotLockShockwave
import app.dottools.ui.DotOscilloscope
import app.dottools.ui.DotRing
import app.dottools.ui.Haptics
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Touch
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class PowerSample(
    val watts: Float,
    val milliamps: Float,
    val volts: Float,
    val tempC: Float,
    val levelPct: Int,
    val charging: Boolean,
    val reverseWired: Boolean,
)

/** Hardware telemetry sampler shared by PowerTool, HomeScreen tile, and Edge Shelf. */
object PowerTelemetry {
    fun computeWatts(voltageMv: Int, currentUa: Int): Float {
        // W = (mV * mA) / 1,000,000 = (mV * uA) / 1,000,000,000
        return (voltageMv.toDouble() * (currentUa / 1000.0) / 1_000_000.0).toFloat()
    }

    fun sample(context: Context): PowerSample {
        val bm = context.getSystemService(BatteryManager::class.java)
        val sticky = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val voltageMv = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 3900) ?: 3900
        val tempTenths = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pct = if (level >= 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else 0

        val rawUa = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
        val validUa = if (rawUa == Int.MIN_VALUE) 0 else rawUa
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged != 0

        // Normalize sign: positive when charging, negative when discharging
        val absMa = abs(validUa) / 1000f
        val signedMa = if (charging) absMa else -absMa
        val watts = (voltageMv / 1000f) * (signedMa / 1000f)
        // Phone (4a) 7.5W reverse wired charging appears as heavy discharge (> 4.5 W) while not plugged into a charger
        val reverseWired = !charging && abs(watts) >= 4.5f

        return PowerSample(
            watts = watts,
            milliamps = signedMa,
            volts = voltageMv / 1000f,
            tempC = tempTenths / 10f,
            levelPct = pct,
            charging = charging,
            reverseWired = reverseWired,
        )
    }
}

/**
 * Battery & Power Meter for Phone (4a) (5,400 mAh / 7.5 W reverse wired).
 * 2 Hz DotOscilloscope, 24-dot circular thermal DotRing, tabular W / mA / V, and Peak Hold.
 */
@Composable
fun PowerTool(env: ToolEnv) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current

    var sample by remember { mutableStateOf(PowerTelemetry.sample(context)) }
    val history = remember { mutableStateListOf<Float>() }
    var peakHold by remember { mutableStateOf(false) }
    var peakWatts by remember { mutableFloatStateOf(0f) }
    var peakPulse by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (true) {
            val s = PowerTelemetry.sample(context)
            sample = s
            val absW = abs(s.watts)
            if (absW > peakWatts) {
                peakWatts = absW
            }
            history.add((absW / 50f).coerceIn(0.02f, 1f))
            if (history.size > 40) history.removeAt(0)
            delay(500L) // 2 Hz sampling
        }
    }

    val absW = abs(sample.watts)
    val displayW = if (peakHold) peakWatts else absW
    val isHighDraw = displayW > 8f || sample.reverseWired
    val traceColor = when {
        isHighDraw -> p.accent
        sample.charging -> p.fg
        else -> p.muted
    }
    val thermalHot = sample.tempC > 40f
    val thermalFrac = ((sample.tempC - 20f) / 30f).coerceIn(0f, 1f)

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Primary wattage & state
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Column {
                val stateLabel = when {
                    peakHold -> "PEAK W"
                    sample.reverseWired -> "REVERSE OUT"
                    sample.charging -> "CHARGE"
                    else -> "DRAW"
                }
                Label(stateLabel, color = if (isHighDraw || peakHold) p.accent else p.muted)
                Row(verticalAlignment = Alignment.Bottom) {
                    Num(
                        String.format(Locale.US, "%.1f", displayW),
                        if (env.compact) 48.sp else 64.sp,
                        color = if (isHighDraw || peakHold) p.accent else p.fg,
                    )
                    Label(" W", Modifier.padding(bottom = 10.dp), color = p.muted)
                }
            }
            Box(Modifier.size(if (env.compact) 78.dp else 96.dp), contentAlignment = Alignment.Center) {
                DotRing(
                    fraction = thermalFrac,
                    modifier = Modifier.fillMaxSize(),
                    dotCount = 24,
                    activeColor = if (thermalHot) p.accent else p.fg,
                    headColor = p.accent,
                    accentIndex = if (thermalHot) (thermalFrac * 24f).roundToInt().coerceIn(0, 23) else -1,
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Num("${one(sample.tempC)}°", if (env.compact) 16.sp else 18.sp, color = if (thermalHot) p.accent else p.fg)
                    Label("C", size = 9.sp)
                }
                DotLockShockwave(trigger = peakPulse, modifier = Modifier.fillMaxSize(), color = p.accent)
            }
        }

        // 2 Hz Live Dot Oscilloscope
        Card {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label("2 HZ TRACE")
                Label("${sample.levelPct}%", color = p.fg)
            }
            Spacer(Modifier.height(8.dp))
            DotOscilloscope(
                samples = history.toList(),
                maxAbs = 1f,
                modifier = Modifier.fillMaxWidth().height(if (env.compact) 86.dp else 118.dp),
                bipolar = false,
                positiveColor = traceColor,
                alertColor = p.accent,
                isAlert = { it >= 8f / 50f },
            )
        }

        // mA / V / Peak telemetry row
        Card {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Label("CURRENT")
                    Num("${sample.milliamps.roundToInt()}", 24.sp, color = p.fg)
                    Label("MA", size = 9.sp)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Label("VOLTAGE")
                    Num(String.format(Locale.US, "%.2f", sample.volts), 24.sp, color = p.fg)
                    Label("V", size = 9.sp)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Label("PEAK")
                    Num(String.format(Locale.US, "%.1f", peakWatts), 24.sp, color = p.accent)
                    Label("W", size = 9.sp)
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotButton(
                if (peakHold) "PEAK HELD" else "PEAK HOLD",
                Modifier.weight(1f),
                primary = peakHold,
                touch = Touch.CONFIRM,
            ) {
                peakHold = !peakHold
                if (peakHold) {
                    peakPulse++
                    Haptics.play(view, Touch.CONFIRM)
                }
            }
            DotButton("ZERO", Modifier.weight(0.6f), touch = Touch.DETENT) {
                peakWatts = absW
                history.clear()
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
