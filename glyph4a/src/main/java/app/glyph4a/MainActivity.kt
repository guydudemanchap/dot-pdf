package app.glyph4a

import android.Manifest
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.hardware.GlyphAudio
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphOwner
import app.glyph4a.screens.GlyphRoute
import app.glyph4a.screens.HomeScreen
import app.glyph4a.service.GlyphMonitorService
import app.glyph4a.sheets.ArcadeSheet
import app.glyph4a.sheets.ChargeCeilingSheet
import app.glyph4a.sheets.ComposerSheet
import app.glyph4a.sheets.FocusBreathSheet
import app.glyph4a.sheets.LevelTunerSheet
import app.glyph4a.sheets.LowBatterySheet
import app.glyph4a.sheets.MetronomeDbSheet
import app.glyph4a.sheets.ReverseShareSheet
import app.glyph4a.sheets.SettingsSheet
import app.glyph4a.sheets.ShakePeekSheet
import app.glyph4a.sheets.SoundRoomSheet
import app.glyph4a.sheets.VolumeProgressSheet
import app.glyph4a.ui.Glyph4aTheme
import app.glyph4a.ui.GlyphTokens
import app.glyph4a.ui.PersistentHardwareBar

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK),
        )
        GlyphMonitorService.refreshSnapshot(this)
        GlyphMonitorService.sync(this)

        setContent {
            Glyph4aTheme {
                val config by GlyphPrefs.config.collectAsState()
                val levels by GlyphEngine.levels.collectAsState()
                val hwLevels by GlyphEngine.hwLevels.collectAsState()
                val owner by GlyphEngine.owner.collectAsState()
                val statusText by GlyphEngine.statusText.collectAsState()
                val hardwareLink by GlyphEngine.hardwareLink.collectAsState()

                var route by rememberSaveable { mutableStateOf(GlyphRoute.HOME) }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions(),
                ) {}

                fun requestMicAndNotif() {
                    val req = buildList {
                        add(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    permissionLauncher.launch(req.toTypedArray())
                }

                fun navigateBackHome() {
                    val cur = GlyphEngine.owner.value
                    if (cur != GlyphOwner.CHARGE && cur != GlyphOwner.REVERSE_SHARE && cur != GlyphOwner.PROGRESS) {
                        GlyphEngine.stopAll()
                    }
                    route = GlyphRoute.HOME
                }

                BackHandler(enabled = route != GlyphRoute.HOME) {
                    navigateBackHome()
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(GlyphTokens.Bg)
                        .statusBarsPadding()
                        .navigationBarsPadding(),
                ) {
                    PersistentHardwareBar(
                        levels = levels,
                        hwLevels = hwLevels,
                        owner = owner,
                        statusText = statusText,
                        hardwareLink = hardwareLink,
                        sfxMuted = config.sfxMuted,
                        onToggleMute = {
                            val nextMuted = !config.sfxMuted
                            GlyphPrefs.update { it.copy(sfxMuted = nextMuted) }
                            if (nextMuted) GlyphAudio.stopAllPlayback()
                        },
                        onOff = { GlyphEngine.stopAll() },
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 16.dp),
                    ) {
                        AnimatedContent(
                            targetState = route,
                            transitionSpec = {
                                fadeIn(animationSpec = tween(160)) togetherWith fadeOut(animationSpec = tween(130))
                            },
                            label = "glyph4a_route",
                        ) { target ->
                            when (target) {
                                GlyphRoute.HOME -> HomeScreen(
                                    config = config,
                                    activeOwner = owner,
                                    onOpen = { dest ->
                                        if (GlyphEngine.owner.value == GlyphOwner.PREVIEW) {
                                            GlyphEngine.stopAll()
                                        }
                                        route = dest
                                    },
                                )
                                GlyphRoute.SETTINGS -> SettingsSheet(config, ::navigateBackHome)
                                GlyphRoute.CHARGE_CEILING -> ChargeCeilingSheet(config, levels, hwLevels, ::navigateBackHome)
                                GlyphRoute.LOW_BATTERY -> LowBatterySheet(config, levels, hwLevels, ::navigateBackHome)
                                GlyphRoute.REVERSE_SHARE -> ReverseShareSheet(config, levels, hwLevels, ::navigateBackHome)
                                GlyphRoute.VOLUME_PROGRESS -> VolumeProgressSheet(config, levels, hwLevels, ::navigateBackHome)
                                GlyphRoute.SOUND_ROOM -> SoundRoomSheet(config, levels, hwLevels, ::requestMicAndNotif, ::navigateBackHome)
                                GlyphRoute.SHAKE_PEEK -> ShakePeekSheet(config, levels, hwLevels, ::navigateBackHome)
                                GlyphRoute.LEVEL_TUNER -> LevelTunerSheet(levels, hwLevels, ::requestMicAndNotif, ::navigateBackHome)
                                GlyphRoute.FOCUS_BREATH -> FocusBreathSheet(config, levels, hwLevels, ::navigateBackHome)
                                GlyphRoute.METRONOME_DB -> MetronomeDbSheet(config, levels, hwLevels, ::requestMicAndNotif, ::navigateBackHome)
                                GlyphRoute.ARCADE -> ArcadeSheet(config, levels, hwLevels, ::navigateBackHome)
                                GlyphRoute.COMPOSER -> ComposerSheet(config, levels, hwLevels, ::navigateBackHome)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        val cur = GlyphEngine.owner.value
        val isServiceOwned = cur == GlyphOwner.CHARGE ||
            cur == GlyphOwner.REVERSE_SHARE ||
            cur == GlyphOwner.VOLUME ||
            cur == GlyphOwner.PROGRESS ||
            cur == GlyphOwner.SHAKE_PEEK ||
            cur == GlyphOwner.LOW_BATTERY ||
            cur == GlyphOwner.CEILING_FINALE
        if (!isServiceOwned) {
            GlyphEngine.stopAll()
        }
    }
}
