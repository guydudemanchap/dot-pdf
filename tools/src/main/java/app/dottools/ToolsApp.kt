package app.dottools

import android.app.Application
import app.dottools.chamber.Chamber
import app.dottools.data.CrashLog
import app.dottools.data.Settings
import app.dottools.engine.CountdownTimer
import app.dottools.engine.Metronome
import app.dottools.engine.SignalAudio
import app.dottools.engine.Stopwatch
import app.dottools.engine.Trail
import app.dottools.hardware.GlyphBridge
import app.dottools.pill.PillStashRepository
import app.dottools.sensors.Torch

class ToolsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        Settings.init(this)
        PillStashRepository.init(this)
        GlyphBridge.init(this)
        Torch.init(this)
        SignalAudio.init(this)
        Metronome.init(this)
        CountdownTimer.init(this)
        Stopwatch.init(this)
        Chamber.init(this)
        Trail.init(this)
    }
}
