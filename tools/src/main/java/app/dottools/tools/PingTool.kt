package app.dottools.tools

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.telephony.TelephonyManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import app.dottools.ui.DotBar
import app.dottools.ui.DotButton
import app.dottools.ui.DotOscilloscope
import app.dottools.ui.Haptics
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.SlidingDotSegmented
import app.dottools.ui.Touch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.roundToInt

private enum class PingHost(val label: String, val host: String, val port: Int) {
    CLOUDFLARE("1.1.1.1", "1.1.1.1", 443),
    GOOGLE("8.8.8.8", "8.8.8.8", 443),
    QUAD9("9.9.9.9", "9.9.9.9", 443),
}

private data class RfSnapshot(
    val wifiDbm: Int?,
    val cellDbm: Int?,
    val transport: String,
)

private fun readRf(context: Context): RfSnapshot {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val caps = runCatching { cm?.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
    val transport = when {
        caps == null -> "OFFLINE"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WI-FI"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELL"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETH"
        else -> "NET"
    }

    var wifiDbm: Int? = null
    if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
        if (Build.VERSION.SDK_INT >= 29) {
            val ss = caps.signalStrength
            if (ss != Int.MIN_VALUE && ss in -120..-15) wifiDbm = ss
        }
        if (wifiDbm == null) {
            @Suppress("DEPRECATION")
            val rssi = runCatching { context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.rssi }.getOrNull()
            if (rssi != null && rssi in -120..-15) wifiDbm = rssi
        }
    }

    val cellDbm: Int? = runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            val tm = context.getSystemService(TelephonyManager::class.java)
            tm?.signalStrength?.cellSignalStrengths?.firstOrNull()?.dbm?.takeIf { it in -140..-40 }
        } else {
            null
        }
    }.getOrNull()

    return RfSnapshot(wifiDbm = wifiDbm, cellDbm = cellDbm, transport = transport)
}

private suspend fun tcpPingMs(host: String, port: Int, timeoutMs: Int = 1200): Int = withContext(Dispatchers.IO) {
    val start = SystemClock.elapsedRealtime()
    runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), timeoutMs)
        }
        (SystemClock.elapsedRealtime() - start).toInt().coerceAtLeast(1)
    }.getOrDefault(-1)
}

/**
 * RF & Latency Oscilloscope:
 * Live dot-matrix Wi-Fi dBm + Cell dBm meters + real-time TCP latency oscilloscope (ms)
 * with Nothing Red dot spikes on timeouts / drops.
 */
@Composable
fun PingTool(env: ToolEnv) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current

    var target by remember { mutableStateOf(PingHost.CLOUDFLARE) }
    var running by remember { mutableStateOf(true) }
    var rf by remember { mutableStateOf(readRf(context)) }
    val samples = remember { mutableStateListOf<Int>() } // ms, or -1 for timeout/drop
    var sent by remember { mutableIntStateOf(0) }
    var lost by remember { mutableIntStateOf(0) }

    LaunchedEffect(target, running) {
        while (running) {
            rf = readRf(context)
            val ms = if (rf.transport == "OFFLINE") -1 else tcpPingMs(target.host, target.port)
            sent++
            if (ms < 0) {
                lost++
                if (rf.transport != "OFFLINE") Haptics.play(view, Touch.REJECT)
            }
            samples.add(ms)
            if (samples.size > 32) samples.removeAt(0)
            delay(800L)
        }
    }

    val latest = samples.lastOrNull()
    val valid = samples.filter { it > 0 }
    val minMs = valid.minOrNull()
    val avgMs = if (valid.isNotEmpty()) valid.average().roundToInt() else null
    val lossPct = if (sent > 0) ((lost * 100f) / sent).roundToInt() else 0

    // Plot drops as full-height alert spikes (250f) so they flash Nothing Red in DotOscilloscope
    val plotSamples = samples.map { if (it < 0) 250f else it.toFloat().coerceAtMost(250f) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Primary latency readout + transport
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Column {
                Label("${rf.transport} · ${target.label}", color = if (latest == -1) p.accent else p.muted)
                Row(verticalAlignment = Alignment.Bottom) {
                    val main = when {
                        latest == null -> "—"
                        latest < 0 -> "DROP"
                        else -> "$latest"
                    }
                    Num(main, if (env.compact) 44.sp else 58.sp, color = if (latest != null && (latest < 0 || latest > 150)) p.accent else p.fg)
                    if (latest != null && latest >= 0) {
                        Label(" MS", Modifier.padding(bottom = 8.dp), color = p.muted)
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Label("LOSS")
                Num("$lossPct%", 24.sp, color = if (lossPct > 0) p.accent else p.fg)
            }
        }

        // Live Latency Oscilloscope (Nothing Red spikes on timeouts/drops or >150ms)
        Card {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label("TCP RTT")
                Label("MIN ${minMs ?: "—"} · AVG ${avgMs ?: "—"} MS", color = p.fg)
            }
            Spacer(Modifier.height(8.dp))
            DotOscilloscope(
                samples = plotSamples,
                maxAbs = 250f,
                modifier = Modifier.fillMaxWidth().height(if (env.compact) 96.dp else 128.dp),
                columns = 32,
                rows = 10,
                bipolar = false,
                positiveColor = p.fg,
                alertColor = p.accent,
                isAlert = { it >= 160f },
            )
        }

        // Wi-Fi dBm + Cell dBm dot bars
        Card {
            val wifiFrac = rf.wifiDbm?.let { ((it + 100f) / 60f).coerceIn(0f, 1f) } ?: 0f
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("WI-FI", Modifier.width(44.dp))
                DotBar(fraction = wifiFrac, modifier = Modifier.weight(1f), dots = 12, highThreshold = 0.85f)
                Spacer(Modifier.width(8.dp))
                Label(rf.wifiDbm?.let { "$it DBM" } ?: "—", color = p.fg)
            }
            Spacer(Modifier.height(10.dp))
            val cellFrac = rf.cellDbm?.let { ((it + 125f) / 65f).coerceIn(0f, 1f) } ?: 0f
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("CELL", Modifier.width(44.dp))
                DotBar(fraction = cellFrac, modifier = Modifier.weight(1f), dots = 12, highThreshold = 0.85f)
                Spacer(Modifier.width(8.dp))
                Label(rf.cellDbm?.let { "$it DBM" } ?: "—", color = p.fg)
            }
        }

        // Target selector + Run/Clear controls
        SlidingDotSegmented(
            options = PingHost.entries.map { it to it.label },
            selected = target,
            modifier = Modifier.fillMaxWidth(),
        ) {
            target = it
            samples.clear()
            sent = 0
            lost = 0
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotButton(
                if (running) "PAUSE" else "PING",
                Modifier.weight(1f),
                primary = !running,
                touch = Touch.CONFIRM,
            ) { running = !running }
            DotButton("ZERO", Modifier.weight(0.7f), touch = Touch.DETENT) {
                samples.clear()
                sent = 0
                lost = 0
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
