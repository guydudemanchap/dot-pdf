package app.dottools.sensors

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.dottools.MainActivity
import app.dottools.R
import app.dottools.data.ToolId
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Keeps a torch signal flashing with the screen off or the phone in a pocket: a quiet foreground
 * notification and a wake lock so the timing doesn't freeze when the phone sleeps. Ends with the signal.
 */
class SignalService : LifecycleService() {
    private var wake: PowerManager.WakeLock? = null
    private var watch: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        try {
            ServiceCompat.startForeground(
                this, NOTE_ID, notification(),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        } catch (_: Exception) {
        }
        if (intent?.action == ACTION_STOP) Torch.stopSignal()
        if (!Torch.sos.value) {
            finish()
            return START_NOT_STICKY
        }
        if (wake == null) {
            wake = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DotTools:signal")
                ?.apply {
                    setReferenceCounted(false)
                    // A safety net: never hold the phone awake for more than three hours.
                    acquire(3 * 60 * 60 * 1000L)
                }
        }
        if (watch == null || watch?.isActive != true) {
            watch = lifecycleScope.launch {
                Torch.sos.collect { on -> if (!on) finish() }
            }
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        watch?.cancel()
        watch = null
        try {
            wake?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
        }
        wake = null
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    override fun onDestroy() {
        watch?.cancel()
        watch = null
        try {
            wake?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
        }
        wake = null
        super.onDestroy()
    }

    private fun notification() = NotificationCompat.Builder(this, ensureChannel(this))
        .setSmallIcon(R.drawable.ic_notif)
        .setContentTitle("Torch signal · ${Torch.signal.value ?: "SOS"}")
        .setContentText("Flashing until you stop it.")
        .setContentIntent(
            PendingIntent.getActivity(
                this, 41,
                Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TOOL, ToolId.TORCH.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .addAction(
            0, "Stop",
            PendingIntent.getService(
                this, 42, Intent(this, SignalService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .setOngoing(true)
        .setSilent(true)
        .setShowWhen(false)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .build()

    companion object {
        private const val NOTE_ID = 11
        private const val ACTION_STOP = "app.dottools.action.STOP_SIGNAL"

        private fun ensureChannel(context: Context): String {
            val id = "signal"
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm != null && nm.getNotificationChannel(id) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(id, "Torch signals", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Shown while the torch flashes SOS or a Morse message."
                        setShowBadge(false)
                    },
                )
            }
            return id
        }

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, SignalService::class.java))
            } catch (_: Exception) {
                // Not allowed right now; the signal still flashes while Dot Tools is open.
            }
        }
    }
}
