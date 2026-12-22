package app.dottools.engine

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Vibrator
import android.os.VibratorManager
import android.os.VibrationEffect
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.dottools.MainActivity
import app.dottools.R
import app.dottools.core.TimeText
import app.dottools.data.ToolId
import app.dottools.data.enumOr
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A kitchen timer that rings even if Dot Tools is closed or the phone is asleep:
 * the end time is handed to Android's alarm clock, which wakes the phone exactly then.
 */
object CountdownTimer {
    enum class Phase { IDLE, RUNNING, PAUSED, RINGING }

    data class State(
        val phase: Phase = Phase.IDLE,
        /** What the dial is set to. */
        val duration: Long = 5 * 60_000L,
        /** Wall-clock end, while running or ringing. */
        val endAt: Long = 0L,
        /** Time left, while paused. */
        val remaining: Long = 0L,
        /** Length of the run in progress, including any added minutes. */
        val runLength: Long = 0L,
    ) {
        fun left(now: Long): Long = when (phase) {
            Phase.RUNNING -> maxOf(0L, endAt - now)
            Phase.PAUSED -> remaining
            Phase.RINGING -> 0L
            Phase.IDLE -> duration
        }

        /** The length of the run in progress, for drawing how much is left. */
        val total: Long get() = maxOf(1L, if (phase == Phase.IDLE) duration else runLength)
    }

    val state = MutableStateFlow(State())
    private var prefs: SharedPreferences? = null

    private const val CHANNEL = "timer2"
    private const val NOTE_ID = 9
    private const val MAX = 24 * 3_600_000L

    fun init(context: Context) {
        val p = context.getSharedPreferences("dottools", Context.MODE_PRIVATE)
        prefs = p
        var s = State(
            phase = enumOr(p.getString("t.phase", null), Phase.IDLE),
            duration = p.getLong("t.duration", 5 * 60_000L).coerceIn(0L, MAX),
            endAt = p.getLong("t.endAt", 0L),
            remaining = p.getLong("t.remaining", 0L),
            runLength = p.getLong("t.runLength", 0L),
        )
        val now = System.currentTimeMillis()
        // The alarm may be what started the app, so a run that only just ended stays as it is and rings.
        // One that ended more than a minute ago was missed (the phone was off): don't ring late.
        if (s.phase == Phase.RUNNING && s.endAt <= now - 60_000L) s = s.copy(phase = Phase.IDLE)
        if (s.phase == Phase.RINGING && now - s.endAt > 2 * 60_000L) s = s.copy(phase = Phase.IDLE)
        state.value = s
        ensureChannel(context)
    }

    private fun set(context: Context, s: State) {
        state.value = s
        (prefs ?: context.getSharedPreferences("dottools", Context.MODE_PRIVATE)).edit().apply {
            putString("t.phase", s.phase.name)
            putLong("t.duration", s.duration)
            putLong("t.endAt", s.endAt)
            putLong("t.remaining", s.remaining)
            putLong("t.runLength", s.runLength)
            apply()
        }
    }

    fun setDuration(context: Context, ms: Long) {
        val s = state.value
        if (s.phase != Phase.IDLE) return
        set(context, s.copy(duration = ms.coerceIn(0L, MAX)))
    }

    fun start(context: Context): Boolean {
        val s = state.value
        if (s.phase != Phase.IDLE || s.duration < 1000L) return false
        val end = System.currentTimeMillis() + s.duration
        set(context, s.copy(phase = Phase.RUNNING, endAt = end, runLength = s.duration))
        schedule(context, end)
        return true
    }

    fun pause(context: Context) {
        val s = state.value
        if (s.phase != Phase.RUNNING) return
        cancelAlarm(context)
        set(context, s.copy(phase = Phase.PAUSED, remaining = maxOf(0L, s.endAt - System.currentTimeMillis())))
    }

    fun resume(context: Context) {
        val s = state.value
        if (s.phase != Phase.PAUSED) return
        if (s.remaining <= 0L) {
            set(context, s.copy(phase = Phase.RUNNING, endAt = System.currentTimeMillis()))
            ring(context)
            return
        }
        val end = System.currentTimeMillis() + s.remaining
        set(context, s.copy(phase = Phase.RUNNING, endAt = end))
        schedule(context, end)
    }

    /** Back to the dial, keeping the last duration. */
    fun cancel(context: Context) {
        cancelAlarm(context)
        NotificationManagerCompat.from(context).cancel(NOTE_ID)
        set(context, state.value.copy(phase = Phase.IDLE, endAt = 0L, remaining = 0L))
    }

    fun addMinute(context: Context) {
        val s = state.value
        val now = System.currentTimeMillis()
        when (s.phase) {
            Phase.RUNNING -> {
                val end = minOf(s.endAt + 60_000L, now + MAX)
                val added = maxOf(0L, end - s.endAt)
                set(context, s.copy(endAt = end, runLength = minOf(MAX, s.runLength + added)))
                schedule(context, end)
            }
            Phase.PAUSED -> {
                val rem = minOf(MAX, s.remaining + 60_000L)
                val added = maxOf(0L, rem - s.remaining)
                set(context, s.copy(remaining = rem, runLength = minOf(MAX, s.runLength + added)))
            }
            Phase.RINGING -> {
                NotificationManagerCompat.from(context).cancel(NOTE_ID)
                val end = now + 60_000L
                set(context, s.copy(phase = Phase.RUNNING, endAt = end, runLength = 60_000L))
                schedule(context, end)
            }
            Phase.IDLE -> set(context, s.copy(duration = minOf(MAX, s.duration + 60_000L)))
        }
    }

    /** Called by the alarm, or by the screen if it sees the time run out first. Safe to call twice. */
    @android.annotation.SuppressLint("MissingPermission")
    fun ring(context: Context) {
        val s = state.value
        if (s.phase != Phase.RUNNING) return
        set(context, s.copy(phase = Phase.RINGING))
        if (notificationsAllowed(context)) {
            try {
                NotificationManagerCompat.from(context).notify(NOTE_ID, ringNotification(context, s.runLength))
            } catch (_: SecurityException) {
                buzz(context)
            }
        } else {
            // No notifications allowed: at least make the phone buzz.
            buzz(context)
        }
    }

    /** The notification prompt is shown once, the first time a timer is started, and never again. */
    fun shouldAskForNotifications(context: Context): Boolean =
        !context.getSharedPreferences("dottools", Context.MODE_PRIVATE).getBoolean("t.askedNotif", false)

    fun markAskedForNotifications(context: Context) {
        context.getSharedPreferences("dottools", Context.MODE_PRIVATE).edit().putBoolean("t.askedNotif", true).apply()
    }

    fun notificationsAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 31,
        Intent(context, TimerReceiver::class.java).setAction(TimerReceiver.ACTION_RING),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun schedule(context: Context, at: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = alarmIntent(context)
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun cancelAlarm(context: Context) {
        try {
            context.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(context))
        } catch (_: Exception) {
        }
    }

    /** After a restart: alarms are forgotten by Android, so set it again if it's still ahead. */
    fun reschedule(context: Context) {
        val s = state.value
        if (s.phase == Phase.RUNNING && s.endAt > System.currentTimeMillis()) schedule(context, s.endAt)
    }

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) != null) return
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Timer", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Rings when a timer ends."
                setSound(
                    sound,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 300, 500, 300, 500)
                setShowBadge(false)
            },
        )
    }

    private fun ringNotification(context: Context, duration: Long): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            context, 32,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TOOL, ToolId.TIMER.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            flags,
        )
        val stop = PendingIntent.getBroadcast(context, 33, Intent(context, TimerReceiver::class.java).setAction(TimerReceiver.ACTION_STOP), flags)
        val more = PendingIntent.getBroadcast(context, 34, Intent(context, TimerReceiver::class.java).setAction(TimerReceiver.ACTION_ADD), flags)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Time's up")
            .setContentText("${TimeText.short(duration)} timer")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentIntent(open)
            .setDeleteIntent(stop)
            .addAction(0, "Stop", stop)
            .addAction(0, "+1 min", more)
            .setAutoCancel(true)
            .setTimeoutAfter(2 * 60_000L)
            .build()
        // Keep ringing until it's dealt with (or two minutes pass).
        n.flags = n.flags or Notification.FLAG_INSISTENT
        return n
    }

    private fun buzz(context: Context) {
        try {
            val v = if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }
            v?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 300, 500, 300, 500, 300, 800), -1))
        } catch (_: Exception) {
        }
    }
}

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_RING -> CountdownTimer.ring(context)
            ACTION_STOP -> CountdownTimer.cancel(context)
            ACTION_ADD -> CountdownTimer.addMinute(context)
        }
    }

    companion object {
        const val ACTION_RING = "app.dottools.action.TIMER_RING"
        const val ACTION_STOP = "app.dottools.action.TIMER_STOP"
        const val ACTION_ADD = "app.dottools.action.TIMER_ADD"
    }
}

/**
 * A stopwatch kept as timestamps, not a ticking counter, so it stays exact while the app
 * is closed. Uses the phone's uptime clock, which can't jump when the time of day changes.
 */
object Stopwatch {
    data class State(
        val running: Boolean = false,
        /** Uptime when the current run started. */
        val startedAt: Long = 0L,
        /** Wall clock at the same moment, to carry the time across a restart. */
        val startedWall: Long = 0L,
        /** Time from earlier runs. */
        val banked: Long = 0L,
        /** Total elapsed at each lap. */
        val laps: List<Long> = emptyList(),
    ) {
        fun elapsed(uptime: Long): Long = banked + if (running) maxOf(0L, uptime - startedAt) else 0L

        /** Each lap's own length, newest last. */
        val lapLengths: List<Long> get() = laps.mapIndexed { i, t -> t - if (i == 0) 0L else laps[i - 1] }

        val idle: Boolean get() = !running && banked == 0L && laps.isEmpty()
    }

    val state = MutableStateFlow(State())
    private var prefs: SharedPreferences? = null
    private var currentBoot: Int = -1

    fun init(context: Context) {
        val p = context.getSharedPreferences("dottools", Context.MODE_PRIVATE)
        prefs = p
        currentBoot = runCatching {
            android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)
        val savedBoot = p.getInt("sw.bootCount", -1)
        var s = State(
            running = p.getBoolean("sw.running", false),
            startedAt = p.getLong("sw.startedAt", 0L),
            startedWall = p.getLong("sw.startedWall", 0L),
            banked = p.getLong("sw.banked", 0L),
            laps = p.getString("sw.laps", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() },
        )
        val up = android.os.SystemClock.elapsedRealtime()
        val now = System.currentTimeMillis()
        val bootChanged = savedBoot >= 0 && currentBoot >= 0 && savedBoot != currentBoot
        val wallVsUpGap = s.startedWall > 0L && (now - s.startedWall) - (up - s.startedAt) > 60_000L
        val rebooted = bootChanged || s.startedAt > up || (savedBoot < 0 && wallVsUpGap)
        if (s.running && rebooted) {
            // The phone restarted while it ran. Carry the elapsed time over using the wall clock and persist it.
            val extra = maxOf(0L, now - s.startedWall)
            s = s.copy(banked = s.banked + extra, startedAt = up, startedWall = now)
            set(s)
        } else {
            state.value = s
        }
    }

    private fun set(s: State) {
        state.value = s
        prefs?.edit()?.apply {
            putBoolean("sw.running", s.running)
            putLong("sw.startedAt", s.startedAt)
            putLong("sw.startedWall", s.startedWall)
            putLong("sw.banked", s.banked)
            putString("sw.laps", s.laps.joinToString(","))
            if (currentBoot >= 0) putInt("sw.bootCount", currentBoot)
            apply()
        }
    }

    fun start() {
        val s = state.value
        if (s.running) return
        set(s.copy(running = true, startedAt = android.os.SystemClock.elapsedRealtime(), startedWall = System.currentTimeMillis()))
    }

    fun pause() {
        val s = state.value
        if (!s.running) return
        set(s.copy(running = false, banked = s.elapsed(android.os.SystemClock.elapsedRealtime())))
    }

    fun lap() {
        val s = state.value
        if (!s.running || s.laps.size >= 99) return
        set(s.copy(laps = s.laps + s.elapsed(android.os.SystemClock.elapsedRealtime())))
    }

    fun reset() = set(State())
}
