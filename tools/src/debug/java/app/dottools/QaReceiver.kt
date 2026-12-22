package app.dottools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.dottools.data.Settings
import app.dottools.data.ToolId
import app.dottools.engine.CountdownTimer
import app.dottools.engine.Metronome
import app.dottools.engine.Stopwatch
import app.dottools.panel.PanelService

/**
 * Only in the debug build. The CI emulator script sends these to open the panel,
 * switch tools and start things, then screenshots the result:
 *   adb shell am broadcast -n app.dottools/.QaReceiver --es tool RULER
 */
class QaReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra("panel")?.let { v -> Settings.updatePanel { it.copy(enabled = v == "on") } }
        intent.getStringExtra("pill")?.let { v ->
            val on = v == "on"
            Settings.updatePill { it.copy(enabled = on) }
            if (on) PanelService.start(context, fromApp = false)
        }
        when (intent.getStringExtra("pill_tray")) {
            "toggle" -> PanelService.qaPillToggleTray()
            "close" -> PanelService.qaPillCloseTray()
        }
        if (intent.getStringExtra("pill_catch") == "1") PanelService.qaPillCatchClipboard()
        intent.getStringExtra("tool")?.let { name -> ToolId.entries.firstOrNull { it.name == name }?.let { PanelService.qaPick(it) } }
        if (intent.getStringExtra("open") == "1") PanelService.qaOpen()
        if (intent.getStringExtra("close") == "1") PanelService.qaClose()
        when (intent.getStringExtra("metronome")) {
            "on" -> Metronome.start(context)
            "off" -> Metronome.stop()
        }
        intent.getStringExtra("timer")?.let { v ->
            CountdownTimer.cancel(context)
            val secs = v.toLongOrNull()
            if (secs != null) {
                CountdownTimer.setDuration(context, secs * 1000)
                CountdownTimer.start(context)
            }
        }
        when (intent.getStringExtra("stopwatch")) {
            "start" -> Stopwatch.start()
            "lap" -> Stopwatch.lap()
            "pause" -> Stopwatch.pause()
            "reset" -> Stopwatch.reset()
        }
    }
}
