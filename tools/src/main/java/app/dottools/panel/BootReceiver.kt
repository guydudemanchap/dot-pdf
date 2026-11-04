package app.dottools.panel

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Brings the edge handle back after a restart or an update, if it was on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // Android forgets alarms on restart; set a running timer again.
                app.dottools.engine.CountdownTimer.reschedule(context)
                PanelService.start(context, fromApp = false)
            }
        }
    }
}
