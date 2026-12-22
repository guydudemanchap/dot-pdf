package app.dottools.pill

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import app.dottools.data.Settings
import app.dottools.panel.PanelService

/**
 * Lightweight transparent Activity for Android's text selection menu ("→ Dot Stash").
 * Stashes selected text from any app into PillStashRepository, pulses the Side Capsule handle,
 * and finishes immediately.
 */
class ProcessTextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PillStashRepository.init(applicationContext)

        val raw = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        if (!raw.isNullOrBlank()) {
            val stashed = PillStashRepository.stashText(raw, source = "process_text")
            if (stashed != null) {
                Log.i(
                    PillStashRepository.TAG,
                    "PROCESS_TEXT stashed kind=${stashed.kind} preview=\"${stashed.content.take(40).replace('\n', ' ')}\" count=${PillStashRepository.count}",
                )
                if (!PanelService.notifyStashUpdated() && Settings.canDrawOverlays(this) && Settings.panel.value.enabled) {
                    PanelService.start(this, fromApp = false, pulseStash = true)
                }
            }
        } else {
            Log.d(PillStashRepository.TAG, "PROCESS_TEXT invoked with empty EXTRA_PROCESS_TEXT")
        }

        finish()
        disableTransitions()
    }

    private fun disableTransitions() {
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
