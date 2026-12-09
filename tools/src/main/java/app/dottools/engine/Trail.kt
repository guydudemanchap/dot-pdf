package app.dottools.engine

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.dottools.MainActivity
import app.dottools.R
import app.dottools.core.Geo
import app.dottools.data.ToolId
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.Locale

/**
 * A trail of where you have walked, kept on the phone, so there is always a way back to where
 * you started. Needs GPS and nothing else: no signal, no map.
 */
object Trail {
    class Point(val lat: Double, val lon: Double, val time: Long)

    data class State(
        val recording: Boolean = false,
        val points: List<Point> = emptyList(),
        val startedAt: Long = 0L,
        val stoppedAt: Long = 0L,
        /** Metres along the trail. */
        val distance: Double = 0.0,
    ) {
        /** Time spent walking with the trail on. */
        fun elapsed(now: Long): Long = when {
            startedAt == 0L -> 0L
            recording -> now - startedAt
            else -> stoppedAt - startedAt
        }
    }

    val state = MutableStateFlow(State())

    /** Readings worse than this many metres are ignored: indoors and under trees GPS wanders. */
    private const val WORST = 40f
    private const val MAX_POINTS = 20_000

    private var prefs: SharedPreferences? = null
    private var file: File? = null

    fun init(context: Context) {
        val p = context.getSharedPreferences("dottools", Context.MODE_PRIVATE)
        prefs = p
        val f = File(context.filesDir, "trail.txt")
        file = f
        val points = ArrayList<Point>()
        try {
            if (f.exists()) f.forEachLine { line ->
                val parts = line.split(',')
                if (parts.size >= 3) {
                    val lat = parts[0].toDoubleOrNull()
                    val lon = parts[1].toDoubleOrNull()
                    val time = parts[2].toLongOrNull()
                    if (lat != null && lon != null && time != null) points.add(Point(lat, lon, time))
                }
            }
        } catch (_: Exception) {
        }
        var distance = 0.0
        for (i in 1 until points.size) distance += Geo.distance(points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon)
        state.value = State(
            recording = p.getBoolean("trail.on", false),
            points = points,
            startedAt = p.getLong("trail.started", 0L),
            stoppedAt = p.getLong("trail.stopped", 0L),
            distance = distance,
        )
    }

    private fun remember(s: State) {
        prefs?.edit()?.putBoolean("trail.on", s.recording)?.putLong("trail.started", s.startedAt)?.putLong("trail.stopped", s.stoppedAt)?.apply()
    }

    /** Starts a fresh trail from here. */
    fun start(context: Context) {
        try { file?.delete() } catch (_: Exception) { }
        val s = State(recording = true, startedAt = System.currentTimeMillis())
        state.value = s
        remember(s)
        TrailService.start(context)
    }

    /** Carries on with the trail that was stopped. The time stopped doesn't count as walking. */
    fun resume(context: Context) {
        val now = System.currentTimeMillis()
        val old = state.value
        val paused = if (old.stoppedAt > 0L) (now - old.stoppedAt).coerceAtLeast(0L) else 0L
        val s = old.copy(recording = true, startedAt = if (old.startedAt == 0L) now else old.startedAt + paused, stoppedAt = 0L)
        state.value = s
        remember(s)
        TrailService.start(context)
    }

    fun stop(context: Context) {
        val s = state.value.copy(recording = false, stoppedAt = System.currentTimeMillis())
        state.value = s
        remember(s)
        TrailService.stop(context)
    }

    fun clear(context: Context) {
        TrailService.stop(context)
        try { file?.delete() } catch (_: Exception) { }
        val s = State()
        state.value = s
        remember(s)
    }

    /** The app is in front again: if a trail should be recording but its service was stopped, restart it. */
    fun wake(context: Context) {
        if (state.value.recording && !TrailService.running) TrailService.start(context)
    }

    /** A new GPS reading while recording. Small wobbles on the spot are not steps. */
    fun offer(lat: Double, lon: Double, accuracy: Float, time: Long) {
        val s = state.value
        if (!s.recording || accuracy > WORST || s.points.size >= MAX_POINTS) return
        val last = s.points.lastOrNull()
        var step = 0.0
        if (last != null) {
            step = Geo.distance(last.lat, last.lon, lat, lon)
            if (step < maxOf(5.0, accuracy * 0.6)) return
        }
        state.value = s.copy(points = s.points + Point(lat, lon, time), distance = s.distance + step)
        try {
            file?.appendText(String.format(Locale.US, "%.6f,%.6f,%d\n", lat, lon, time))
        } catch (_: Exception) {
        }
    }
}

/** Keeps the trail recording with the screen off or another app in front. Ends when the trail stops. */
class TrailService : Service() {
    private var listener: LocationListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always first: a service started for the foreground must show its notification, even to stop.
        try {
            ServiceCompat.startForeground(
                this, NOTE_ID, notification(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } catch (_: Exception) {
            // Android won't let it run in the background right now; the trail still records while the app is open.
        }
        if (intent?.action == ACTION_STOP) Trail.stop(this)
        val allowed = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!Trail.state.value.recording || !allowed) {
            finish()
            return START_NOT_STICKY
        }
        running = true
        if (listener == null) {
            val lm = getSystemService(LocationManager::class.java)
            val l = object : LocationListener {
                override fun onLocationChanged(loc: Location) {
                    Trail.offer(loc.latitude, loc.longitude, if (loc.hasAccuracy()) loc.accuracy else 25f, loc.time)
                }

                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            try {
                lm?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 3f, l, Looper.getMainLooper())
                listener = l
            } catch (_: Exception) {
            }
        }
        return START_STICKY
    }

    private fun finish() {
        try { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) } catch (_: Exception) { }
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        listener?.let { l -> try { getSystemService(LocationManager::class.java)?.removeUpdates(l) } catch (_: Exception) { } }
        listener = null
        super.onDestroy()
    }

    private fun notification() = NotificationCompat.Builder(this, ensureChannel(this))
        .setSmallIcon(R.drawable.ic_notif)
        .setContentTitle("Trail is recording")
        .setContentText("Marking where you walk so you can find the way back.")
        .setContentIntent(
            PendingIntent.getActivity(
                this, 51,
                Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TOOL, ToolId.TRAIL.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .addAction(
            0, "Stop",
            PendingIntent.getService(
                this, 52, Intent(this, TrailService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .setOngoing(true)
        .setSilent(true)
        .setShowWhen(false)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .build()

    companion object {
        private const val NOTE_ID = 12
        private const val ACTION_STOP = "app.dottools.action.STOP_TRAIL"

        @Volatile var running = false
            private set

        private fun ensureChannel(context: Context): String {
            val id = "trail"
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm != null && nm.getNotificationChannel(id) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(id, "Trail", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Shown while a trail is recording."
                        setShowBadge(false)
                    },
                )
            }
            return id
        }

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, TrailService::class.java))
            } catch (_: Exception) {
                // Not allowed from the background; MainActivity tries again when the app is next opened.
            }
        }

        fun stop(context: Context) {
            try { context.stopService(Intent(context, TrailService::class.java)) } catch (_: Exception) { }
        }
    }
}
