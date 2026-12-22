package app.dottools.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import android.os.Vibrator
import android.os.VibratorManager
import android.os.VibrationEffect
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.dottools.MainActivity
import app.dottools.R
import app.dottools.core.BeatClock
import app.dottools.core.ClickSound
import app.dottools.core.ClickSynth
import app.dottools.core.TapTempo
import app.dottools.core.Tick
import app.dottools.data.ToolId
import app.dottools.data.enumOr
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A metronome you can trust: every click is placed on an exact audio frame and written
 * straight to the speaker, so tempo never wanders. The beat you see and feel follows the
 * speaker's own clock, so the light and the click land together.
 */
object Metronome {
    data class Pulse(val count: Long, val beatInBar: Int, val tick: Tick)

    val running = MutableStateFlow(false)
    val bpm = MutableStateFlow(120)
    val beats = MutableStateFlow(4)
    val subdivision = MutableStateFlow(1)
    val sound = MutableStateFlow(ClickSound.CLICK)
    val vibrate = MutableStateFlow(false)
    val pulse = MutableStateFlow(Pulse(0, -1, Tick.BEAT))

    /** False when the phone wouldn't give us a speaker; the beat still shows and buzzes. */
    val audioOk = MutableStateFlow(true)

    private var prefs: SharedPreferences? = null
    private val generation = AtomicInteger(0)
    private val tapper = TapTempo()

    fun init(context: Context) {
        val p = context.getSharedPreferences("dottools", Context.MODE_PRIVATE)
        prefs = p
        bpm.value = p.getInt("m.bpm", 120).coerceIn(20, 300)
        beats.value = p.getInt("m.beats", 4).coerceIn(1, 12)
        subdivision.value = p.getInt("m.sub", 1).coerceIn(1, 4)
        sound.value = enumOr(p.getString("m.sound", null), ClickSound.CLICK)
        vibrate.value = p.getBoolean("m.vibrate", false)
    }

    private fun save() {
        prefs?.edit()?.apply {
            putInt("m.bpm", bpm.value)
            putInt("m.beats", beats.value)
            putInt("m.sub", subdivision.value)
            putString("m.sound", sound.value.name)
            putBoolean("m.vibrate", vibrate.value)
            apply()
        }
    }

    fun setBpm(v: Int) {
        bpm.value = v.coerceIn(20, 300)
        save()
    }

    fun setBeats(v: Int) {
        beats.value = v.coerceIn(1, 12)
        save()
    }

    fun setSubdivision(v: Int) {
        subdivision.value = v.coerceIn(1, 4)
        save()
    }

    fun setSound(s: ClickSound) {
        sound.value = s
        save()
    }

    fun setVibrate(v: Boolean) {
        vibrate.value = v
        save()
    }

    /** Returns true once there are enough taps to set a tempo. */
    fun tap(nowMs: Long): Boolean {
        val t = tapper.tap(nowMs) ?: return false
        setBpm(t.roundToInt())
        return true
    }

    fun toggle(context: Context) = if (running.value) stop() else start(context)

    @Synchronized
    fun start(context: Context) {
        if (running.value) return
        val g = generation.incrementAndGet()
        running.value = true
        val app = context.applicationContext
        Thread({ play(app, g) }, "dot-metronome").apply {
            isDaemon = true
            start()
        }
        MetronomeService.start(app)
    }

    @Synchronized
    fun stop() {
        generation.incrementAndGet()
        running.value = false
        pulse.value = Pulse(pulse.value.count + 1, -1, Tick.BEAT)
    }

    private class Voice(val samples: FloatArray, var pos: Int)

    private class Pending(val frame: Long, val beatInBar: Int, val tick: Tick)

    private fun play(context: Context, g: Int) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        } catch (_: Exception) {
        }
        val sr = outputRate(context)
        var track = openTrack(sr)
        audioOk.value = track != null
        val vib = vibrator(context)
        val block = 256
        val pcm = ShortArray(block)
        val mix = FloatArray(block)
        val clock = BeatClock(sr)
        var curBpm = bpm.value
        var curBeats = beats.value
        var curSub = subdivision.value
        var curSound = sound.value
        var clicks = render(curSound, sr)
        val voices = ArrayList<Voice>()
        val pending = ArrayDeque<Pending>()
        val ts = AudioTimestamp()
        var written = 0L
        var count = pulse.value.count
        var startNanos = System.nanoTime()
        clock.start((sr * 0.03).toLong(), curBpm.toDouble(), curBeats, curSub)
        try {
            track?.play()
            while (generation.get() == g) {
                if (bpm.value != curBpm) {
                    curBpm = bpm.value
                    clock.retempo(curBpm.toDouble(), written)
                }
                if (beats.value != curBeats || subdivision.value != curSub) {
                    curBeats = beats.value
                    curSub = subdivision.value
                    clock.repattern(curBeats, curSub)
                }
                if (sound.value != curSound) {
                    curSound = sound.value
                    clicks = render(curSound, sr)
                }

                java.util.Arrays.fill(mix, 0f)
                clock.ticksIn(written, block) { off, tick, inBar ->
                    voices.add(Voice(clicks[tick.ordinal], -off))
                    pending.addLast(Pending(written + off, inBar, tick))
                }
                for (v in voices) {
                    var i = 0
                    if (v.pos < 0) {
                        i = -v.pos
                        v.pos = 0
                    }
                    while (i < block && v.pos < v.samples.size) {
                        mix[i] += v.samples[v.pos]
                        v.pos++
                        i++
                    }
                }
                voices.removeAll { it.pos >= it.samples.size }

                val t = track
                if (t != null) {
                    for (i in 0 until block) pcm[i] = (mix[i].coerceIn(-1f, 1f) * 32_000f).toInt().toShort()
                    val n = t.write(pcm, 0, block)
                    if (n < 0) {
                        // The speaker went away. Keep the beat going silently from the system clock.
                        safeRelease(t)
                        track = null
                        audioOk.value = false
                        startNanos = System.nanoTime() - written * 1_000_000_000L / sr
                    }
                } else {
                    val target = startNanos + (written + block) * 1_000_000_000L / sr
                    val wait = target - System.nanoTime()
                    if (wait > 0) LockSupport.parkNanos(wait)
                }
                written += block

                // What the speaker has actually played so far, from its own timestamp.
                val tr = track
                val played: Long = if (tr != null) {
                    if (tr.getTimestamp(ts)) {
                        ts.framePosition + (System.nanoTime() - ts.nanoTime) * sr / 1_000_000_000L
                    } else {
                        tr.playbackHeadPosition.toLong() and 0xFFFF_FFFFL
                    }
                } else {
                    (System.nanoTime() - startNanos) * sr / 1_000_000_000L
                }
                while (pending.isNotEmpty() && pending.first().frame <= played) {
                    val p = pending.removeFirst()
                    count++
                    pulse.value = Pulse(count, p.beatInBar, p.tick)
                    if (vibrate.value) buzz(vib, p.tick)
                }
            }
        } catch (_: Throwable) {
            if (generation.get() == g) running.value = false
        } finally {
            track?.let { safeRelease(it) }
        }
    }

    private fun render(sound: ClickSound, sr: Int): Array<FloatArray> =
        Array(Tick.entries.size) { ClickSynth.render(sound, Tick.entries[it], sr) }

    private fun outputRate(context: Context): Int {
        val am = context.getSystemService(AudioManager::class.java)
        val r = am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 44_100
        return r.coerceIn(22_050, 96_000)
    }

    private fun openTrack(sr: Int): AudioTrack? = try {
        val min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) {
            null
        } else {
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sr)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(max(min * 2, sr / 10 * 2))
                .build()
            if (t.state != AudioTrack.STATE_INITIALIZED) {
                t.release()
                null
            } else {
                t
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun safeRelease(t: AudioTrack) {
        try {
            t.pause()
            t.flush()
        } catch (_: Exception) {
        }
        try {
            t.release()
        } catch (_: Exception) {
        }
    }

    private fun vibrator(context: Context): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    } catch (_: Exception) {
        null
    }

    private fun buzz(v: Vibrator?, tick: Tick) {
        if (v == null) return
        try {
            val effect = if (Build.VERSION.SDK_INT >= 29) {
                VibrationEffect.createPredefined(
                    when (tick) {
                        Tick.ACCENT -> VibrationEffect.EFFECT_HEAVY_CLICK
                        Tick.BEAT -> VibrationEffect.EFFECT_CLICK
                        Tick.SUB -> VibrationEffect.EFFECT_TICK
                    },
                )
            } else {
                VibrationEffect.createOneShot(if (tick == Tick.ACCENT) 30 else 14, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            v.vibrate(effect)
        } catch (_: Exception) {
        }
    }
}

/**
 * Keeps the metronome going with the screen off or another app open, with a quiet
 * notification to stop it. It ends itself as soon as the metronome stops.
 */
class MetronomeService : LifecycleService() {
    private var watch: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // Always go foreground first: Android requires it after startForegroundService.
        try {
            ServiceCompat.startForeground(
                this, NOTE_ID, notification(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
            )
        } catch (_: Exception) {
        }
        if (intent?.action == ACTION_STOP) Metronome.stop()
        if (!Metronome.running.value) {
            finish()
            return START_NOT_STICKY
        }
        if (watch == null) {
            watch = lifecycleScope.launch {
                combine(Metronome.running, Metronome.bpm, Metronome.beats) { r, _, _ -> r }.collect { on ->
                    if (!on) {
                        finish()
                    } else {
                        try {
                            getSystemService(NotificationManager::class.java)?.notify(NOTE_ID, notification())
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    override fun onDestroy() {
        watch?.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        ensureChannel(this)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            this, 21,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TOOL, ToolId.METRONOME.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            flags,
        )
        val stop = PendingIntent.getService(this, 22, Intent(this, MetronomeService::class.java).setAction(ACTION_STOP), flags)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Metronome · ${Metronome.bpm.value} BPM")
            .setContentText("${Metronome.beats.value} beats to a bar. Tap to open.")
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .build()
    }

    companion object {
        private const val CHANNEL = "metronome"
        private const val NOTE_ID = 8
        const val ACTION_STOP = "app.dottools.action.STOP_METRONOME"

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) != null) return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Metronome", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while the metronome plays, with a button to stop it."
                    setShowBadge(false)
                },
            )
        }

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, MetronomeService::class.java))
            } catch (_: Exception) {
                // Not allowed right now (rare). The metronome still plays while Dot Tools is on screen.
            }
        }
    }
}
