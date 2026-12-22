package app.dottools

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import app.dottools.chamber.Chamber
import app.dottools.chamber.ChamberHost
import app.dottools.chamber.ChamberSetup
import app.dottools.data.Settings
import app.dottools.data.ThemeMode
import app.dottools.data.ToolId
import app.dottools.engine.SignalAudio
import app.dottools.engine.Trail
import app.dottools.hardware.GlyphBridge
import app.dottools.panel.PanelService
import app.dottools.screens.HomeScreen
import app.dottools.screens.PanelSettingsScreen
import app.dottools.screens.SettingsScreen
import app.dottools.screens.StyleScreen
import app.dottools.screens.ToolScreen
import app.dottools.sensors.PermissionTick
import app.dottools.ui.DotToolsTheme
import app.dottools.ui.LocalPalette

internal sealed interface Route {
    data object Home : Route
    data class Tool(val id: ToolId) : Route
    data object Settings : Route
    data object Panel : Route
    data object Style : Route
}

class MainActivity : ComponentActivity() {
    private val route = mutableStateOf<Route>(Route.Home)
    private val backToSettings = mutableStateOf(false)
    private val openedFromShelf = mutableStateOf(false)
    private val awayGuard = Handler(Looper.getMainLooper())
    private val lockIfStillAway = Runnable { Chamber.lock() }

    // Android's own prompt, nothing of ours on top. Afterwards the panel picks up what was allowed.
    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        PermissionTick.bump()
        syncPanel()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyEdgeToEdge(Settings.style.value.mode == ThemeMode.DAY)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (Build.VERSION.SDK_INT in 29..34) {
            @Suppress("DEPRECATION")
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        } else if (Build.VERSION.SDK_INT >= 35) {
            window.isNavigationBarContrastEnforced = false
        }
        if (savedInstanceState == null) open(intent) else restore(savedInstanceState.getString(STATE_ROUTE))
        setContent { DotToolsTheme { App() } }
    }

    private fun applyEdgeToEdge(day: Boolean) {
        val bar = if (day) {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        } else {
            SystemBarStyle.dark(Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = bar, navigationBarStyle = bar)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    override fun onResume() {
        super.onResume()
        // Back from Android's settings: the overlay switch or a permission may have changed.
        PermissionTick.bump()
        syncPanel()
        Trail.wake(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(
            STATE_ROUTE,
            when (val r = route.value) {
                Route.Home -> null
                is Route.Tool -> r.id.name
                Route.Settings -> SCREEN_SETTINGS
                Route.Panel -> SCREEN_PANEL
                Route.Style -> SCREEN_STYLE
            },
        )
    }

    /** After Android rebuilds the screen (a keyboard plugged in, memory reclaimed), back to where you were. */
    private fun restore(saved: String?) {
        route.value = when (saved) {
            null -> Route.Home
            SCREEN_SETTINGS -> Route.Settings
            SCREEN_PANEL -> Route.Panel
            SCREEN_STYLE -> Route.Style
            else -> ToolId.entries.firstOrNull { it.name == saved }?.let { Route.Tool(it) } ?: Route.Home
        }
    }

    override fun onStart() {
        super.onStart()
        awayGuard.removeCallbacks(lockIfStillAway)
    }

    override fun onStop() {
        super.onStop()
        // Whatever was open behind the torch closes when the app leaves the screen.
        Chamber.leaving()
        // Still open means one of Android's file pickers is in front. That is allowed, but not
        // for long: if the app isn't back in three minutes, it locks anyway.
        if (Chamber.session.value != null) awayGuard.postDelayed(lockIfStillAway, 3 * 60_000L)
    }

    override fun onDestroy() {
        awayGuard.removeCallbacksAndMessages(null)
        if (isFinishing) {
            SignalAudio.stop()
            GlyphBridge.release()
        }
        super.onDestroy()
    }

    private fun open(intent: Intent?) {
        intent ?: return
        openedFromShelf.value = intent.getBooleanExtra(EXTRA_FROM_SHELF, false)
        intent.getStringExtra(EXTRA_TOOL)?.let { name ->
            ToolId.entries.firstOrNull { it.name == name }?.let { route.value = Route.Tool(it) }
        }
        if (intent.getStringExtra(EXTRA_SCREEN) == SCREEN_PANEL) {
            backToSettings.value = false
            route.value = Route.Panel
        }
        intent.removeExtra(EXTRA_TOOL)
        intent.removeExtra(EXTRA_SCREEN)
        intent.removeExtra(EXTRA_FROM_SHELF)
    }

    /** Start or stop the panel to match the switch. Started from here, it can also use GPS and the mic. */
    private fun syncPanel() {
        if (Settings.panel.value.enabled && Settings.canDrawOverlays(this)) {
            PanelService.start(this, fromApp = true)
        } else {
            PanelService.stop(this)
        }
    }

    private fun togglePanel(on: Boolean) {
        Settings.updatePanel { it.copy(enabled = on) }
        if (on && !Settings.canDrawOverlays(this)) {
            // Straight to the one switch Android needs. When you come back, the handle appears.
            try {
                startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION))
            }
            return
        }
        syncPanel()
    }

    @Composable
    private fun App() {
        val current by route
        val style by Settings.style.collectAsState()
        val panelCfg by Settings.panel.collectAsState()
        val fromShelf by openedFromShelf
        LaunchedEffect(style.mode) { applyEdgeToEdge(style.mode == ThemeMode.DAY) }

        // Hoisted above AnimatedContent so Home restores its exact pixel scroll position on Back.
        val homeGridState = androidx.compose.runtime.saveable.rememberSaveable(
            saver = androidx.compose.foundation.lazy.grid.LazyGridState.Saver,
        ) { androidx.compose.foundation.lazy.grid.LazyGridState() }

        val home = {
            backToSettings.value = false
            openedFromShelf.value = false
            route.value = Route.Home
        }
        val backFromSubSettings = {
            if (backToSettings.value) {
                backToSettings.value = false
                route.value = Route.Settings
            } else {
                route.value = Route.Home
            }
        }
        val session by Chamber.session.collectAsState()
        val setup by Chamber.needsSetup.collectAsState()
        if (session != null) {
            ChamberHost()
            return
        }
        if (setup) {
            ChamberSetup()
            return
        }
        BackHandler(enabled = current != Route.Home) {
            if (current == Route.Panel || current == Route.Style) backFromSubSettings() else home()
        }
        Box(Modifier.fillMaxSize().background(LocalPalette.current.bg)) {
            AnimatedContent(
                current,
                transitionSpec = {
                    val forward = targetState != Route.Home && !(initialState != Route.Settings && targetState == Route.Settings)
                    val slide = spring<androidx.compose.ui.unit.IntOffset>(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    )
                    val offsetSign = when {
                        fromShelf && targetState is Route.Tool -> if (panelCfg.side == app.dottools.data.Side.RIGHT) 1 else -1
                        forward -> 1
                        else -> -1
                    }
                    val divisor = if (fromShelf && targetState is Route.Tool) 4 else 12
                    (fadeIn(tween(170)) + slideInHorizontally(slide) { offsetSign * (it / divisor) }) togetherWith fadeOut(tween(120))
                },
                label = "route",
            ) { r ->
                when (r) {
                    Route.Home -> HomeScreen(
                        gridState = homeGridState,
                        onTool = {
                            openedFromShelf.value = false
                            route.value = Route.Tool(it)
                        },
                        onSettings = {
                            openedFromShelf.value = false
                            route.value = Route.Settings
                        },
                    )
                    is Route.Tool -> ToolScreen(r.id, onBack = home, requestPermissions = { ask.launch(it) })
                    Route.Settings -> SettingsScreen(
                        onBack = home,
                        onStyle = {
                            backToSettings.value = true
                            route.value = Route.Style
                        },
                        onPanel = {
                            backToSettings.value = true
                            route.value = Route.Panel
                        },
                        requestPermissions = { ask.launch(it) },
                        onPanelToggle = ::togglePanel,
                    )
                    Route.Panel -> PanelSettingsScreen(
                        onBack = backFromSubSettings,
                        requestPermissions = { ask.launch(it) },
                        onPanelToggle = ::togglePanel,
                    )
                    Route.Style -> StyleScreen(onBack = backFromSubSettings)
                }
            }
        }
    }

    companion object {
        const val EXTRA_TOOL = "tool"
        const val EXTRA_SCREEN = "screen"
        const val EXTRA_FROM_SHELF = "fromShelf"
        const val SCREEN_PANEL = "panel"
        private const val SCREEN_SETTINGS = "settings"
        private const val SCREEN_STYLE = "style"
        private const val STATE_ROUTE = "route"
    }
}
