package app.dottools.tools

import android.Manifest
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.sensors.rememberGranted
import app.dottools.sensors.rememberLocation
import app.dottools.ui.Card
import app.dottools.ui.DotBar
import app.dottools.ui.DotButton
import app.dottools.ui.DotMatrixGlyph
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.Touch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class HourlyPoint(
    val hourLabel: String,
    val tempC: Float,
    val precipPct: Int,
)

data class WeatherSnapshot(
    val place: String,
    val lat: Double,
    val lon: Double,
    val tempC: Float,
    val feelsLikeC: Float,
    val windKmh: Float,
    val windDeg: Float,
    val weatherCode: Int,
    val uvIndex: Float,
    val aqi: Int,
    val hourly: List<HourlyPoint>,
    val updatedMs: Long,
)

/** Offline local cache shared by WeatherTool, HomeScreen tile, and Edge Shelf telemetry strip. */
object WeatherCache {
    private const val PREF = "dottools_weather"
    private const val KEY = "snapshot"

    fun save(context: Context, s: WeatherSnapshot) {
        val arr = JSONArray()
        s.hourly.forEach { h ->
            arr.put(JSONObject().put("h", h.hourLabel).put("t", h.tempC.toDouble()).put("p", h.precipPct))
        }
        val obj = JSONObject()
            .put("place", s.place)
            .put("lat", s.lat)
            .put("lon", s.lon)
            .put("tempC", s.tempC.toDouble())
            .put("feels", s.feelsLikeC.toDouble())
            .put("wind", s.windKmh.toDouble())
            .put("wdeg", s.windDeg.toDouble())
            .put("code", s.weatherCode)
            .put("uv", s.uvIndex.toDouble())
            .put("aqi", s.aqi)
            .put("ts", s.updatedMs)
            .put("hourly", arr)
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, obj.toString()).apply()
    }

    fun load(context: Context): WeatherSnapshot? = runCatching {
        val raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        val o = JSONObject(raw)
        val arr = o.optJSONArray("hourly") ?: JSONArray()
        val list = (0 until arr.length()).map { i ->
            val h = arr.getJSONObject(i)
            HourlyPoint(h.optString("h", "--"), h.optDouble("t", 0.0).toFloat(), h.optInt("p", 0))
        }
        WeatherSnapshot(
            place = o.optString("place", "LOCAL"),
            lat = o.optDouble("lat", 0.0),
            lon = o.optDouble("lon", 0.0),
            tempC = o.optDouble("tempC", 0.0).toFloat(),
            feelsLikeC = o.optDouble("feels", 0.0).toFloat(),
            windKmh = o.optDouble("wind", 0.0).toFloat(),
            windDeg = o.optDouble("wdeg", 0.0).toFloat(),
            weatherCode = o.optInt("code", 0),
            uvIndex = o.optDouble("uv", 0.0).toFloat(),
            aqi = o.optInt("aqi", 0),
            hourly = list,
            updatedMs = o.optLong("ts", 0L),
        )
    }.getOrNull()
}

private object OpenMeteoClient {
    private fun getJson(urlStr: String): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
        }
        return try {
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    suspend fun fetch(lat: Double, lon: Double, label: String): WeatherSnapshot = withContext(Dispatchers.IO) {
        val fUrl = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,wind_direction_10m&hourly=temperature_2m,precipitation_probability,uv_index&forecast_days=2&timezone=auto",
            lat,
            lon,
        )
        val f = getJson(fUrl)
        val cur = f.getJSONObject("current")
        val hourlyObj = f.getJSONObject("hourly")
        val times = hourlyObj.getJSONArray("time")
        val temps = hourlyObj.getJSONArray("temperature_2m")
        val precs = hourlyObj.getJSONArray("precipitation_probability")
        val uvs = hourlyObj.optJSONArray("uv_index")

        val curTime = cur.optString("time", "")
        var startIdx = 0
        for (i in 0 until times.length()) {
            if (times.getString(i) >= curTime.take(13)) {
                startIdx = i
                break
            }
        }
        val hourly = mutableListOf<HourlyPoint>()
        for (k in 0 until 24) {
            val idx = startIdx + k
            if (idx >= times.length()) break
            val tStr = times.getString(idx)
            val hh = tStr.substringAfter('T', "00").take(2)
            hourly.add(
                HourlyPoint(
                    hourLabel = hh,
                    tempC = temps.optDouble(idx, 0.0).toFloat(),
                    precipPct = precs.optInt(idx, 0),
                ),
            )
        }
        val uvNow = uvs?.optDouble(startIdx, 0.0)?.toFloat() ?: 0f

        val aqiNow = runCatching {
            val aUrl = String.format(
                Locale.US,
                "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=%.4f&longitude=%.4f&current=us_aqi",
                lat,
                lon,
            )
            getJson(aUrl).getJSONObject("current").optInt("us_aqi", 0)
        }.getOrDefault(0)

        WeatherSnapshot(
            place = label.uppercase(),
            lat = lat,
            lon = lon,
            tempC = cur.optDouble("temperature_2m", 0.0).toFloat(),
            feelsLikeC = cur.optDouble("apparent_temperature", 0.0).toFloat(),
            windKmh = cur.optDouble("wind_speed_10m", 0.0).toFloat(),
            windDeg = cur.optDouble("wind_direction_10m", 0.0).toFloat(),
            weatherCode = cur.optInt("weather_code", 0),
            uvIndex = uvNow,
            aqi = aqiNow,
            hourly = hourly,
            updatedMs = System.currentTimeMillis(),
        )
    }

    suspend fun searchCity(query: String): Triple<String, Double, Double>? = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val obj = getJson("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=1&language=en&format=json")
        val results = obj.optJSONArray("results") ?: return@withContext null
        if (results.length() == 0) return@withContext null
        val r = results.getJSONObject(0)
        Triple(r.optString("name", query), r.getDouble("latitude"), r.getDouble("longitude"))
    }
}

private fun skyGlyph(code: Int, phase: Int): List<String> = when {
    code == 0 -> if (phase % 2 == 0) {
        listOf(
            "..#..",
            ".###.",
            "#####",
            ".###.",
            "..#..",
        )
    } else {
        listOf(
            "#.#.#",
            ".###.",
            "#####",
            ".###.",
            "#.#.#",
        )
    }
    code in 1..3 -> listOf(
        "..##.",
        ".####",
        "#####",
        ".####",
        ".....",
    )
    code in 51..67 || code in 80..82 -> if (phase % 2 == 0) {
        listOf(
            ".###.",
            "#####",
            ".....",
            ".#.#.",
            "#.#.#",
        )
    } else {
        listOf(
            ".###.",
            "#####",
            ".#.#.",
            "#.#.#",
            ".....",
        )
    }
    code in 95..99 -> listOf(
        ".###.",
        "#####",
        "..#..",
        ".##..",
        "..#..",
    )
    else -> listOf(
        ".....",
        ".###.",
        "#####",
        ".###.",
        ".....",
    )
}

/**
 * Nothing-style Dot-Matrix Weather Instrument powered by Open-Meteo (zero API key, offline cache).
 */
@Composable
fun WeatherTool(env: ToolEnv) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val locGranted = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    val loc by rememberLocation(locGranted)

    var snapshot by remember { mutableStateOf(WeatherCache.load(context)) }
    var loading by remember { mutableStateOf(false) }
    var errorDot by remember { mutableStateOf(false) }
    var cityQuery by remember { mutableStateOf("") }
    var animPhase by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(900L)
            animPhase++
        }
    }

    LaunchedEffect(loc) {
        val fix = loc ?: return@LaunchedEffect
        val existing = snapshot
        if (existing == null || System.currentTimeMillis() - existing.updatedMs > 15 * 60_000L) {
            loading = true
            errorDot = false
            runCatching {
                OpenMeteoClient.fetch(fix.latitude, fix.longitude, "GPS")
            }.onSuccess { s ->
                snapshot = s
                WeatherCache.save(context, s)
            }.onFailure {
                errorDot = true
            }
            loading = false
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // City search bar (full app only; compact overlay stays non-focusable and uses GPS/cache)
        if (!env.compact) {
            Card {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        if (cityQuery.isEmpty()) Label(snapshot?.place ?: "CITY", color = p.muted)
                        BasicTextField(
                            value = cityQuery,
                            onValueChange = { cityQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = p.fg, fontSize = 15.sp),
                            cursorBrush = SolidColor(p.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    DotButton("GO", touch = Touch.CONFIRM) {
                    val q = cityQuery.trim()
                    if (q.isNotEmpty()) {
                        scope.launch {
                            loading = true
                            errorDot = false
                            runCatching {
                                val hit = OpenMeteoClient.searchCity(q) ?: error("Not found")
                                OpenMeteoClient.fetch(hit.second, hit.third, hit.first)
                            }.onSuccess { s ->
                                snapshot = s
                                WeatherCache.save(context, s)
                                cityQuery = ""
                            }.onFailure { errorDot = true }
                            loading = false
                        }
                    } else if (loc != null) {
                        scope.launch {
                            loading = true
                            errorDot = false
                            runCatching {
                                OpenMeteoClient.fetch(loc!!.latitude, loc!!.longitude, "GPS")
                            }.onSuccess { s ->
                                snapshot = s
                                WeatherCache.save(context, s)
                            }.onFailure { errorDot = true }
                            loading = false
                        }
                    } else if (!locGranted) {
                        env.requestPermissions?.invoke(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }
                }
            }
        }
        }

        val s = snapshot
        if (s != null) {
            // Animated dot-matrix sky + giant °C + wind compass
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    DotMatrixGlyph(
                        grid = skyGlyph(s.weatherCode, animPhase),
                        modifier = Modifier.size(if (env.compact) 46.dp else 58.dp),
                        onColor = if (s.weatherCode == 0) p.accent else p.fg,
                        offColor = p.dim.copy(alpha = 0.35f),
                    )
                    Column {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Num("${s.tempC.roundToInt()}°", if (env.compact) 48.sp else 64.sp)
                            Label("C", Modifier.padding(bottom = 10.dp), color = p.muted)
                        }
                        Label("FEELS ${s.feelsLikeC.roundToInt()}° · ${s.place}")
                    }
                }
                // Mini dot-compass wind gauge
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    WindDotCompass(s.windDeg, Modifier.size(if (env.compact) 52.dp else 64.dp))
                    Spacer(Modifier.height(4.dp))
                    Label("${s.windKmh.roundToInt()} KM/H", color = p.fg, size = 10.sp)
                }
            }

            // 10-dot UV & AQI bars
            Card {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label("UV", Modifier.width(34.dp))
                    DotBar(
                        fraction = (s.uvIndex / 11f).coerceIn(0f, 1f),
                        modifier = Modifier.weight(1f),
                        dots = 10,
                        highThreshold = 0.65f,
                    )
                    Spacer(Modifier.width(8.dp))
                    Label(one(s.uvIndex), color = if (s.uvIndex >= 7f) p.accent else p.fg)
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label("AQI", Modifier.width(34.dp))
                    DotBar(
                        fraction = (s.aqi / 200f).coerceIn(0f, 1f),
                        modifier = Modifier.weight(1f),
                        dots = 10,
                        highThreshold = 0.50f,
                    )
                    Spacer(Modifier.width(8.dp))
                    Label("${s.aqi}", color = if (s.aqi >= 100) p.accent else p.fg)
                }
            }

            // 24-hour scrolling dot curve (temperature + precipitation %)
            if (s.hourly.isNotEmpty()) {
                Card {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Label("24H CURVE")
                        if (loading) Box(Modifier.size(7.dp).clip(CircleShape).background(p.accent))
                        else if (errorDot) Label("CACHE", color = p.accent)
                    }
                    Spacer(Modifier.height(8.dp))
                    HourlyDotCurve(s.hourly, Modifier.fillMaxWidth().height(if (env.compact) 96.dp else 118.dp))
                }
            }
        } else {
            Card {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Label(if (loading) "SYNC" else if (errorDot) "OFFLINE" else "READY", color = if (errorDot) p.accent else p.muted)
                    if (!locGranted) {
                        DotButton("GPS", icon = Icons.Gps) {
                            env.requestPermissions?.invoke(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun WindDotCompass(deg: Float, modifier: Modifier) {
    val p = LocalPalette.current
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.42f
        for (i in 0 until 12) {
            val a = Math.toRadians(i * 30.0 - 90.0)
            drawCircle(p.dim, 1.6.dp.toPx(), Offset(cx + cos(a).toFloat() * r, cy + sin(a).toFloat() * r))
        }
        val wa = Math.toRadians(deg.toDouble() - 90.0)
        val tip = Offset(cx + cos(wa).toFloat() * r, cy + sin(wa).toFloat() * r)
        drawLine(p.accent, Offset(cx, cy), tip, strokeWidth = 2.dp.toPx())
        drawCircle(p.accent, 3.2.dp.toPx(), tip)
    }
}

@Composable
private fun HourlyDotCurve(points: List<HourlyPoint>, modifier: Modifier) {
    val p = LocalPalette.current
    val minT = points.minOf { it.tempC }
    val maxT = points.maxOf { it.tempC }.coerceAtLeast(minT + 1f)
    Row(
        modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        points.forEach { pt ->
            val normT = ((pt.tempC - minT) / (maxT - minT)).coerceIn(0f, 1f)
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
                Label("${pt.tempC.roundToInt()}°", color = p.fg, size = 10.sp)
                Canvas(Modifier.width(18.dp).height(58.dp)) {
                    val y = size.height * (0.85f - normT * 0.72f)
                    // Vertical precip stem dots
                    val pDots = (pt.precipPct / 20).coerceIn(0, 5)
                    for (d in 0 until pDots) {
                        val py = size.height - 4.dp.toPx() - d * 6.dp.toPx()
                        drawCircle(p.accent.copy(alpha = 0.75f), 1.6.dp.toPx(), Offset(size.width / 2f, py))
                    }
                    drawCircle(p.fg, 3.2.dp.toPx(), Offset(size.width / 2f, y))
                }
                Label(pt.hourLabel, size = 9.sp)
            }
        }
    }
}
