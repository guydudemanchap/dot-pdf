package app.glyph4a.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.glyph4a.MainActivity
import app.glyph4a.R
import app.glyph4a.core.GlyphMath
import app.glyph4a.core.GlyphPatterns
import app.glyph4a.core.GlyphStep
import app.glyph4a.data.EventSlot
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.data.LowCooldown
import app.glyph4a.hardware.GlyphAudio
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphHaptics
import app.glyph4a.hardware.GlyphOwner
import app.glyph4a.hardware.HapticCue
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

data class BatteryTelemetry(
    val pct: Int = 78,
    val charging: Boolean = false,
    val watts: Float = 0f,
    val outgoingWatts: Float = 0f,
    val tempC: Float = 31.0f,
)

/**
 * Foreground hardware service driving background Phone (4a) Glyph Bar mirrors:
 *  - Charge & Ceiling Finale (silent climb with 0–100% clamped or 0%→Ceiling exact scale, one-shot finale, then Idle · Silent)
 *  - Low Battery expression with configurable repeat cooldown (Once / 5m / 15m) & custom Composer slots
 *  - Reverse Share (7.5 W USB-C OTG donor monitor + safety floor cutoff)
 *  - Volume Mirror (exact 2 levels/click, optional 14 ms tick, ZERO end-chime at 0% or 100%)
 *  - Face-Down Shake Peek (built-in or saved custom Composer slot)
 */
class GlyphMonitorService : LifecycleService() {

    private var batteryManager: BatteryManager? = null
    private var audioManager: AudioManager? = null
    private var sensorManager: SensorManager? = null

    private var lastVolume = -1
    private var ceilingFired = false
    private var lowBatteryFired = false
    private var lastLowAlertMs = 0L
    private var reverseCutoffFired = false
    private var lastShakeMs = 0L

    private var chargeLoopJob: Job? = null
    private var volumeHideJob: Job? = null

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handleBatteryUpdate(intent)
        }
    }

    private val powerSaveReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            GlyphEngine.refreshBatterySaver(context)
        }
    }

    private val volumeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            checkVolumeChange()
        }
    }

    private val shakeListener = object : SensorEventListener {
        private var gravZ = 0f
        override fun onSensorChanged(event: SensorEvent) {
            val cfg = GlyphPrefs.config.value
            if (!cfg.shakePeekEnabled) return
            val x = event.values[0]
            val y = event.values[1]
            val z = event.values[2]
            gravZ = gravZ * 0.8f + z * 0.2f
            // Only trigger Shake Peek when Phone (4a) is face-down (Glyph Bar facing up)
            if (gravZ > -6.5f) return
            val mag = sqrt(x * x + y * y + z * z)
            val threshold = 13.5f + (1f - cfg.shakeSensitivity) * 10f
            val now = SystemClock.elapsedRealtime()
            if (mag > threshold && now - lastShakeMs > cfg.shakeHoldMs + 1200L) {
                lastShakeMs = now
                val b = telemetry.value
                val custom = cfg.savedCustomSlotFor(EventSlot.SHAKE_PEEK)
                val seq = if (custom != null) {
                    GlyphPatterns.composerSlotToSteps(custom, GlyphStep.Cue.SHAKE_PEEK)
                } else {
                    GlyphPatterns.shakePeekSequence(cfg.shakePeekStyle, b.pct, b.tempC, cfg.shakeHoldMs)
                }
                GlyphEngine.playEventSequence(
                    owner = GlyphOwner.SHAKE_PEEK,
                    label = "Shake Peek · ${b.pct}%",
                    steps = seq,
                    slot = EventSlot.SHAKE_PEEK,
                    force = false,
                )
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    override fun onCreate() {
        super.onCreate()
        batteryManager = getSystemService(BatteryManager::class.java)
        audioManager = getSystemService(AudioManager::class.java)
        sensorManager = getSystemService(SensorManager::class.java)
        lastVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
        GlyphEngine.refreshBatterySaver(this)

        createChannel()
        startForegroundSafe()

        val sticky = ContextCompat.registerReceiver(
            this,
            batteryReceiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        sticky?.let { handleBatteryUpdate(it) }

        ContextCompat.registerReceiver(
            this,
            powerSaveReceiver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        runCatching {
            contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver)
        }
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { acc ->
            sensorManager?.registerListener(shakeListener, acc, SensorManager.SENSOR_DELAY_UI)
        }

        lifecycleScope.launch {
            GlyphPrefs.config.collect { cfg ->
                if (!cfg.needsBackgroundMonitor) {
                    stopSelf()
                } else {
                    syncPassivePowerLoop()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_OFF) {
            GlyphEngine.allOff()
            return START_STICKY
        }
        if (!GlyphPrefs.config.value.needsBackgroundMonitor) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundSafe()
        syncPassivePowerLoop()
        return START_STICKY
    }

    override fun onDestroy() {
        chargeLoopJob?.cancel()
        chargeLoopJob = null
        volumeHideJob?.cancel()
        volumeHideJob = null
        runCatching { unregisterReceiver(batteryReceiver) }
        runCatching { unregisterReceiver(powerSaveReceiver) }
        runCatching { contentResolver.unregisterContentObserver(volumeObserver) }
        runCatching { sensorManager?.unregisterListener(shakeListener) }
        GlyphEngine.allOff()
        super.onDestroy()
    }

    private fun handleBatteryUpdate(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else telemetry.value.pct
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val charging = plugged != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val tempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) / 10f
        val voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 4000)
        val currentUa = runCatching { batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0 }.getOrDefault(0)
        val rawWatts = (voltageMv / 1000f) * (abs(currentUa) / 1_000_000f)
        val outgoingW = if (!charging && currentUa < -350_000) rawWatts.coerceIn(0f, 7.5f) else 0f

        _telemetry.value = BatteryTelemetry(
            pct = pct,
            charging = charging,
            watts = if (charging) rawWatts else 0f,
            outgoingWatts = outgoingW,
            tempC = tempC,
        )

        val cfg = GlyphPrefs.config.value
        val now = SystemClock.elapsedRealtime()

        // 1. Charge Ceiling one-shot finale (built-in or saved custom Composer slot)
        if (cfg.chargeEnabled && charging) {
            if (pct >= cfg.chargeCeilingPct && !ceilingFired) {
                ceilingFired = true
                chargeLoopJob?.cancel()
                val custom = cfg.savedCustomSlotFor(EventSlot.CEILING_FINALE)
                val seq = if (custom != null) {
                    GlyphPatterns.composerSlotToSteps(custom, GlyphStep.Cue.FINALE_SLAM)
                } else {
                    GlyphPatterns.ceilingFinaleSequence(cfg.ceilingFinalePattern)
                }
                GlyphEngine.playEventSequence(
                    owner = GlyphOwner.CEILING_FINALE,
                    label = "Ceiling ${cfg.chargeCeilingPct}%",
                    steps = seq,
                    slot = EventSlot.CEILING_FINALE,
                    force = true,
                )
            } else if (pct <= cfg.chargeCeilingPct - 2) {
                ceilingFired = false
            }
        } else {
            ceilingFired = false
        }

        // 2. Low Battery expression with configurable Repeat Cooldown (Once / 5m / 15m)
        if (cfg.lowBatteryEnabled && !charging) {
            if (pct <= cfg.lowBatteryThresholdPct) {
                val canRepeat = cfg.lowBatteryCooldown != LowCooldown.ONCE &&
                    (now - lastLowAlertMs) >= cfg.lowBatteryCooldown.ms
                if (!lowBatteryFired || canRepeat) {
                    lowBatteryFired = true
                    lastLowAlertMs = now
                    val custom = cfg.savedCustomSlotFor(EventSlot.LOW_BATTERY)
                    val seq = if (custom != null) {
                        GlyphPatterns.composerSlotToSteps(custom, GlyphStep.Cue.DESK_KNOCK)
                    } else {
                        GlyphPatterns.lowBatterySequence(cfg.lowBatteryPattern)
                    }
                    GlyphEngine.playEventSequence(
                        owner = GlyphOwner.LOW_BATTERY,
                        label = "Low Battery ${pct}%",
                        steps = seq,
                        slot = EventSlot.LOW_BATTERY,
                        force = false,
                    )
                }
            } else if (pct >= cfg.lowBatteryThresholdPct + 3) {
                lowBatteryFired = false
                lastLowAlertMs = 0L
            }
        } else {
            lowBatteryFired = false
            lastLowAlertMs = 0L
        }

        // 3. Reverse Share 7.5 W cutoff guard
        if (cfg.reverseShareEnabled && outgoingW > 0.35f) {
            if (pct <= cfg.reverseFloorPct && !reverseCutoffFired) {
                reverseCutoffFired = true
                chargeLoopJob?.cancel()
                GlyphEngine.playEventSequence(
                    owner = GlyphOwner.LOW_BATTERY,
                    label = "Share Floor ${cfg.reverseFloorPct}%",
                    steps = GlyphPatterns.reverseShareCutoffSequence(),
                    slot = EventSlot.REVERSE_FLOOR,
                    force = true,
                )
            } else if (pct > cfg.reverseFloorPct + 2) {
                reverseCutoffFired = false
            }
        } else {
            reverseCutoffFired = false
        }

        syncPassivePowerLoop()
    }

    private fun syncPassivePowerLoop() {
        val cfg = GlyphPrefs.config.value
        val b = _telemetry.value
        val showCharge = cfg.chargeEnabled && b.charging && !ceilingFired && b.pct < cfg.chargeCeilingPct
        val showReverse = cfg.reverseShareEnabled && !b.charging && b.outgoingWatts > 0.35f && !reverseCutoffFired

        if (!showCharge && !showReverse) {
            chargeLoopJob?.cancel()
            chargeLoopJob = null
            GlyphEngine.releaseIfOwner(GlyphOwner.CHARGE)
            GlyphEngine.releaseIfOwner(GlyphOwner.REVERSE_SHARE)
            return
        }

        if (chargeLoopJob?.isActive == true) return
        chargeLoopJob = lifecycleScope.launch {
            val start = SystemClock.elapsedRealtime()
            while (isActive) {
                val c = GlyphPrefs.config.value
                val t = _telemetry.value
                val sec = (SystemClock.elapsedRealtime() - start) / 1000f
                when {
                    c.chargeEnabled && t.charging && !ceilingFired && t.pct < c.chargeCeilingPct -> {
                        // Passive charging climb is 100% SILENT — smooth 30 fps 12-bit kinetic modulator
                        val hwFrame = GlyphPatterns.chargeFillHwFrame(
                            pattern = c.chargeFillPattern,
                            batteryPct = t.pct.toFloat(),
                            watts = t.watts,
                            tempC = t.tempC,
                            timeSec = sec,
                            ceilingPct = c.chargeCeilingPct,
                            scaleMode = c.chargeScaleMode,
                        )
                        GlyphEngine.pushLiveHwFrame(
                            owner = GlyphOwner.CHARGE,
                            rawHw = hwFrame,
                            label = "Charge · ${t.pct}%",
                            eventCapPct = c.tuningFor(EventSlot.CEILING_FINALE).brightnessCapPct,
                        )
                    }
                    c.reverseShareEnabled && !t.charging && t.outgoingWatts > 0.35f && !reverseCutoffFired -> {
                        val frame = GlyphMath.reverseShareFrame(t.pct, c.reverseFloorPct, t.outgoingWatts, sec)
                        GlyphEngine.pushLiveFrame(
                            owner = GlyphOwner.REVERSE_SHARE,
                            levels = frame,
                            label = "Reverse · ${String.format(Locale.US, "%.1fW", t.outgoingWatts)}",
                            eventCapPct = c.tuningFor(EventSlot.REVERSE_FLOOR).brightnessCapPct,
                        )
                    }
                    else -> break
                }
                delay(33L)
            }
            GlyphEngine.releaseIfOwner(GlyphOwner.CHARGE)
            GlyphEngine.releaseIfOwner(GlyphOwner.REVERSE_SHARE)
        }
    }

    /**
     * Real AudioManager volume observer: exact 2 levels/click via 30-step math.
     * STRICT INVARIANT: NEVER plays an end-chime at 100% or 0% — optional 14 ms dry tick only.
     */
    private fun checkVolumeChange() {
        val cfg = GlyphPrefs.config.value
        if (!cfg.volumeMirrorEnabled) return
        val am = audioManager ?: return
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        if (cur == lastVolume) return
        lastVolume = cur

        val levels = GlyphMath.volumeSteps(cur, max)
        GlyphEngine.pushLiveFrame(GlyphOwner.VOLUME, levels, "Volume · $cur/$max")
        GlyphHaptics.play(HapticCue.TICK)
        if (cfg.volumeMechanicalTick) {
            GlyphAudio.playMechanicalTick()
        }
        volumeHideJob?.cancel()
        volumeHideJob = lifecycleScope.launch {
            delay(1600L)
            GlyphEngine.releaseIfOwner(GlyphOwner.VOLUME)
        }
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL_ID, "Glyph (4a) Monitor", NotificationManager.IMPORTANCE_MIN).apply {
            setShowBadge(false)
            description = "Keeps Phone (4a) Charge, Volume, Reverse Share, and Shake Peek monitors active."
        }
        nm.createNotificationChannel(ch)
    }

    private fun startForegroundSafe() {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
        }
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), flags)
        val off = PendingIntent.getService(this, 2, Intent(this, GlyphMonitorService::class.java).setAction(ACTION_OFF), flags)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Glyph (4a)")
            .setContentText("Hardware monitor active")
            .setContentIntent(open)
            .addAction(0, "Off", off)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "glyph4a_monitor"
        private const val NOTIF_ID = 41
        private const val ACTION_OFF = "app.glyph4a.ACTION_OFF"

        private val _telemetry = MutableStateFlow(BatteryTelemetry())
        val telemetry: StateFlow<BatteryTelemetry> = _telemetry

        fun sync(context: Context) {
            if (GlyphPrefs.config.value.needsBackgroundMonitor) {
                runCatching {
                    ContextCompat.startForegroundService(context, Intent(context, GlyphMonitorService::class.java))
                }
            } else {
                runCatching {
                    context.stopService(Intent(context, GlyphMonitorService::class.java))
                }
            }
        }

        fun refreshSnapshot(context: Context) {
            val intent = runCatching {
                ContextCompat.registerReceiver(context.applicationContext, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
            }.getOrNull() ?: return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else _telemetry.value.pct
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val charging = plugged != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            val tempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) / 10f
            val voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 4000)
            val bm = context.applicationContext.getSystemService(BatteryManager::class.java)
            val currentUa = runCatching { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0 }.getOrDefault(0)
            val rawW = (voltageMv / 1000f) * (abs(currentUa) / 1_000_000f)
            val outW = if (!charging && currentUa < -350_000) rawW.coerceIn(0f, 7.5f) else 0f
            _telemetry.value = BatteryTelemetry(pct, charging, if (charging) rawW else 0f, outW, tempC)
        }
    }
}
