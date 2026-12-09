package app.glyph4a.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.glyph4a.core.GlyphMath
import app.glyph4a.core.GlyphPatterns
import app.glyph4a.data.EventSlot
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
 * Fires `EventSlot.PROGRESS_COMPLETE` once upon transitioning from `<100%` to `100%`.
 */
class GlyphProgressListenerService : NotificationListenerService() {

    private var lastTitle: String? = null
    private var lastPct: Int = -1

    override fun onListenerConnected() {
        super.onListenerConnected()
        _connected.value = true
        scanActive()
    }

    override fun onListenerDisconnected() {
        _connected.value = false
        _progress.value = null
        lastTitle = null
        lastPct = -1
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
        val cfg = GlyphPrefs.config.value
        if (cfg.progressMirrorEnabled) {
            if (found != null) {
                val reachedComplete = found.pct >= 100 && lastPct in 0..99 && lastTitle == found.title
                lastTitle = found.title
                lastPct = found.pct
                if (reachedComplete) {
                    GlyphEngine.playEventSequence(
                        owner = GlyphOwner.PROGRESS,
                        label = "${found.title} · Done",
                        steps = GlyphPatterns.completionBloomSequence(),
                        slot = EventSlot.PROGRESS_COMPLETE,
                        force = false,
                    )
                } else {
                    GlyphEngine.pushLiveFrame(
                        owner = GlyphOwner.PROGRESS,
                        levels = GlyphMath.linear30Clamped(found.pct.toFloat()),
                        label = "${found.title} · ${found.pct}%",
                        eventCapPct = cfg.tuningFor(EventSlot.PROGRESS_COMPLETE).brightnessCapPct,
                    )
                }
            } else {
                lastTitle = null
                lastPct = -1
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
