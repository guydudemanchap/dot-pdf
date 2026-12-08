package app.glyph4a.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.glyph4a.core.GlyphMath
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class LiveProgressSnapshot(
    val title: String,
    val pct: Int,
)

/**
 * Progress-only NotificationListenerService (deliveries, downloads, timers).
 * Strictly honors the no-VIP-bar rule: mirrors ONLY numeric `EXTRA_PROGRESS` notifications via
 * 30-step linear math — zero per-contact or per-app bar assignment.
 */
class GlyphProgressListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        _connected.value = true
        scanActive()
    }

    override fun onListenerDisconnected() {
        _connected.value = false
        _progress.value = null
        GlyphEngine.releaseIfOwner(GlyphOwner.PROGRESS)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        scanActive()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        scanActive()
    }

    private fun scanActive() {
        val list = runCatching { activeNotifications }.getOrNull().orEmpty()
        var found: LiveProgressSnapshot? = null
        for (sbn in list) {
            val extras = sbn.notification?.extras ?: continue
            val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
            val indet = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
            if (max > 0 && !indet) {
                val cur = extras.getInt(Notification.EXTRA_PROGRESS, 0).coerceIn(0, max)
                val pct = ((cur * 100f) / max).toInt().coerceIn(0, 100)
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.take(24) ?: "Progress"
                found = LiveProgressSnapshot(title, pct)
                break
            }
        }
        _progress.value = found
        if (GlyphPrefs.config.value.progressMirrorEnabled) {
            if (found != null) {
                GlyphEngine.pushLiveFrame(
                    GlyphOwner.PROGRESS,
                    GlyphMath.linear30(found.pct.toFloat()),
                    "${found.title} · ${found.pct}%",
                )
            } else {
                GlyphEngine.releaseIfOwner(GlyphOwner.PROGRESS)
            }
        }
    }

    companion object {
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected

        private val _progress = MutableStateFlow<LiveProgressSnapshot?>(null)
        val progress: StateFlow<LiveProgressSnapshot?> = _progress
    }
}
