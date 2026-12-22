package com.dot.wall

import android.app.Application
import com.dot.wall.data.WallPrefs
import com.dot.wall.hardware.WallHaptics

class DotWallApp : Application() {
    override fun onCreate() {
        super.onCreate()
        WallPrefs.init(this)
        WallHaptics.init(this)
    }
}
