package app.dottools

import android.app.Application
import app.dottools.data.Settings
import app.dottools.sensors.Torch

class ToolsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Settings.init(this)
        Torch.init(this)
    }
}
