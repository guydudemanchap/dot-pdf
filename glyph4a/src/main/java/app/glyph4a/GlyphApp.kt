package app.glyph4a

import android.app.Application
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.hardware.GlyphAudio
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphHaptics
import app.glyph4a.service.GlyphMonitorService

class GlyphApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Strictly silent initialization: zero audio emitted on launch
        GlyphPrefs.init(this)
        GlyphHaptics.init(this)
        GlyphAudio.init(this)
        GlyphEngine.init(this)
        GlyphMonitorService.refreshSnapshot(this)
        GlyphMonitorService.sync(this)
    }
}
