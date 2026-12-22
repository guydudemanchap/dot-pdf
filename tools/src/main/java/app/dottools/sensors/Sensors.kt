package app.dottools.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.location.GnssStatusCompat
import androidx.core.location.LocationManagerCompat
import app.dottools.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Bumped when the app comes back to the front, so permission checks run again. */
object PermissionTick {
    var value by mutableIntStateOf(0)
    fun bump() { value++ }
}

@Composable
fun rememberGranted(vararg permissions: String): Boolean {
    val context = LocalContext.current
    val tick = PermissionTick.value
    val key = permissions.joinToString()
    return remember(tick, key) {
        permissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    }
}

private fun deg(r: Float) = Math.toDegrees(r.toDouble()).toFloat()

// ---------------------------------------------------------------- heading

data class Heading(val degrees: Float, val accuracy: Int)

/** Compass heading, smoothed, and steady whether the phone lies flat or stands upright. */
@Composable
fun rememberHeading(): State<Heading?> {
    val context = LocalContext.current
    val out = remember { mutableStateOf<Heading?>(null) }
    DisposableEffect(Unit) {
        val sm = context.getSystemService(SensorManager::class.java)
        if (sm == null) return@DisposableEffect onDispose { }
        val rotation = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val magnet = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        val r = FloatArray(9)
        val remapped = FloatArray(9)
        val angles = FloatArray(3)
        val grav = FloatArray(3)
        val geo = FloatArray(3)
        var haveGeo = false
        var sx = 0f
        var cx = 1f
        var started = false
        var magAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
        fun publish() {
            val upright = abs(r[8]) < 0.55f
            if (upright) {
                SensorManager.remapCoordinateSystem(r, SensorManager.AXIS_X, SensorManager.AXIS_Z, remapped)
                SensorManager.getOrientation(remapped, angles)
            } else {
                SensorManager.getOrientation(r, angles)
            }
            val s = sin(angles[0])
            val c = cos(angles[0])
            if (!started) {
                sx = s; cx = c; started = true
            } else {
                sx += (s - sx) * 0.16f
                cx += (c - cx) * 0.16f
            }
            val d = ((deg(atan2(sx, cx)) + 360f) % 360f)
            out.value = Heading(d, magAccuracy)
        }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                when (e.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(r, e.values)
                        publish()
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        System.arraycopy(e.values, 0, grav, 0, 3)
                        if (rotation == null && haveGeo && SensorManager.getRotationMatrix(r, null, grav, geo)) publish()
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        System.arraycopy(e.values, 0, geo, 0, 3)
                        haveGeo = true
                        magAccuracy = e.accuracy
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
                if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD) magAccuracy = accuracy
            }
        }
        if (rotation != null) {
            sm.registerListener(listener, rotation, SensorManager.SENSOR_DELAY_GAME)
        } else if (accel != null) {
            sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_GAME)
        }
        if (magnet != null) sm.registerListener(listener, magnet, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }
    return out
}

// ---------------------------------------------------------------- tilt

/** Gravity in phone axes. Angles in degrees. */
data class Tilt(val gx: Float, val gy: Float, val gz: Float) {
    private val g: Float get() = sqrt(gx * gx + gy * gy + gz * gz).coerceAtLeast(0.1f)
    /** Left–right, flat on a table. Negative when the right side is low. */
    val x: Float get() = deg(asin((gx / g).coerceIn(-1f, 1f)))
    /** Front–back, flat on a table. Negative when the top is low. */
    val y: Float get() = deg(asin((gy / g).coerceIn(-1f, 1f)))
    /** How far from perfectly flat. */
    val total: Float get() = deg(acos((abs(gz) / g).coerceIn(-1f, 1f)))
    /** Rotation of the screen around its own centre, for standing on an edge. */
    val roll: Float get() = deg(atan2(gx, gy))
}

@Composable
fun rememberTilt(): State<Tilt?> {
    val context = LocalContext.current
    val out = remember { mutableStateOf<Tilt?>(null) }
    DisposableEffect(Unit) {
        val sm = context.getSystemService(SensorManager::class.java)
        if (sm == null) return@DisposableEffect onDispose { }
        val sensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val v = FloatArray(3)
        var started = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                if (!started) {
                    System.arraycopy(e.values, 0, v, 0, 3)
                    started = true
                } else {
                    for (i in 0..2) v[i] += (e.values[i] - v[i]) * 0.18f
                }
                out.value = Tilt(v[0], v[1], v[2])
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (sensor != null) sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { sm.unregisterListener(listener) }
    }
    return out
}

// ---------------------------------------------------------------- light

@Composable
fun rememberLux(): State<Float?> {
    val context = LocalContext.current
    val out = remember { mutableStateOf<Float?>(null) }
    DisposableEffect(Unit) {
        val sm = context.getSystemService(SensorManager::class.java)
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_LIGHT)
        if (sm == null || sensor == null) return@DisposableEffect onDispose { }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val prev = out.value
                out.value = if (prev == null) e.values[0] else prev + (e.values[0] - prev) * 0.35f
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }
    return out
}

// ---------------------------------------------------------------- location

@SuppressLint("MissingPermission")
@Composable
fun rememberLocation(active: Boolean): State<Location?> {
    val context = LocalContext.current
    val fine = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    val coarse = rememberGranted(Manifest.permission.ACCESS_COARSE_LOCATION)
    val granted = fine || coarse
    val out = remember { mutableStateOf<Location?>(null) }
    DisposableEffect(active, granted) {
        val lm = context.getSystemService(LocationManager::class.java)
        if (!active || !granted || lm == null) return@DisposableEffect onDispose { }
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
            try { lm.isProviderEnabled(it) } catch (_: Exception) { false }
        }
        if (out.value == null) {
            out.value = providers.mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: Exception) { null } }.maxByOrNull { it.time }
        }
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                val cur = out.value
                if (cur == null || loc.provider == LocationManager.GPS_PROVIDER || loc.accuracy <= cur.accuracy || loc.time - cur.time > 10_000) {
                    out.value = loc
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        providers.forEach {
            try { lm.requestLocationUpdates(it, 1000L, 0f, listener, Looper.getMainLooper()) } catch (_: Exception) { }
        }
        onDispose { lm.removeUpdates(listener) }
    }
    return out
}

data class Sat(val azimuth: Float, val elevation: Float, val used: Boolean, val cn0: Float)

@SuppressLint("MissingPermission")
@Composable
fun rememberSky(active: Boolean): State<List<Sat>> {
    val context = LocalContext.current
    val fine = rememberGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    val out = remember { mutableStateOf<List<Sat>>(emptyList()) }
    DisposableEffect(active, fine) {
        val lm = context.getSystemService(LocationManager::class.java)
        if (!active || !fine || lm == null) return@DisposableEffect onDispose { }
        val callback = object : GnssStatusCompat.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatusCompat) {
                out.value = (0 until status.satelliteCount).map { i ->
                    Sat(status.getAzimuthDegrees(i), status.getElevationDegrees(i), status.usedInFix(i), status.getCn0DbHz(i))
                }
            }
        }
        val ok = try {
            LocationManagerCompat.registerGnssStatusCallback(lm, ContextCompat.getMainExecutor(context), callback)
        } catch (_: Exception) {
            false
        }
        onDispose { if (ok) LocationManagerCompat.unregisterGnssStatusCallback(lm, callback) }
    }
    return out
}

// ---------------------------------------------------------------- sound

data class SoundReading(val db: Float, val peak: Float, val average: Float, val history: List<Float>)

/**
 * Sound level from the microphone. Android asks phones to calibrate the voice-recognition
 * input so a 90 dB tone reads 2500 RMS, which gives a fair dB estimate without tuning.
 * [resetKey] restarts the reading, clearing peak and average.
 */
@SuppressLint("MissingPermission")
@Composable
fun rememberSound(active: Boolean, resetKey: Int): State<SoundReading?> {
    val granted = rememberGranted(Manifest.permission.RECORD_AUDIO)
    val out = remember { mutableStateOf<SoundReading?>(null) }
    LaunchedEffect(active, granted, resetKey) {
        out.value = null
        if (!active || !granted) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val rate = 44_100
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) return@withContext
            val rec = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, rate / 5 * 2))
            } catch (_: Exception) {
                null
            } ?: return@withContext
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return@withContext
            }
            val buf = ShortArray(rate / 10)
            var peak = 0f
            var sum = 0.0
            var n = 0
            val history = ArrayDeque<Float>()
            try {
                rec.startRecording()
                while (isActive) {
                    val read = rec.read(buf, 0, buf.size)
                    if (read < 0) break
                    if (read == 0) continue
                    var acc = 0.0
                    for (i in 0 until read) {
                        val s = buf[i].toDouble()
                        acc += s * s
                    }
                    val rms = sqrt(acc / read).coerceAtLeast(1.0)
                    val db = (20.0 * log10(rms / 2500.0) + 90.0).toFloat() + Settings.soundOffset.value
                    val v = db.coerceIn(20f, 130f)
                    peak = max(peak, v)
                    sum += v
                    n++
                    history.addLast(v)
                    while (history.size > 36) history.removeFirst()
                    val reading = SoundReading(v, peak, (sum / n).toFloat(), history.toList())
                    withContext(Dispatchers.Main) { out.value = reading }
                }
            } catch (_: Exception) {
                // microphone taken by another app; stop quietly
            } finally {
                try { rec.stop() } catch (_: Exception) { }
                rec.release()
            }
        }
    }
    return out
}
