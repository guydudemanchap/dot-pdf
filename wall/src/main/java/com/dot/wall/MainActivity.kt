package com.dot.wall

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.dot.wall.data.WallPrefs
import com.dot.wall.hardware.WallHaptics
import com.dot.wall.ui.DotWallScreen
import com.dot.wall.ui.WallTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        WallPrefs.init(this)
        WallHaptics.init(this)
        setContent {
            WallTheme {
                DotWallScreen()
            }
        }
    }
}
