package app.dottools

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import app.dottools.chamber.Chamber
import app.dottools.chamber.ChamberHost
import app.dottools.chamber.NewChamberScreen
import app.dottools.data.Settings
import app.dottools.data.ToolId
import app.dottools.engine.Trail
import app.dottools.panel.PanelService
import app.dottools.screens.HomeScreen
import app.dottools.screens.PanelSettingsScreen
import app.dottools.screens.StyleScreen
import app.dottools.screens.ToolScreen
import app.dottools.sensors.PermissionTick
import app.dottools.ui.DotToolsTheme
import app.dottools.ui.LocalPalette

internal sealed interface Route {
    data object Home : Route
    data class Tool(val id: ToolId) : Route
    data object Panel : Route
    data object Style : Route
}

class MainActivity : ComponentActivity() {
    private val route = mutableStateOf<Route>(Route.Home)
    private val awayGuard = Handler(Looper.getMainLooper())
    private val lockIfStillAway = Runnable { Chamber.lock() }

    // Android's own prompt, nothing of ours on top. Afterwards the panel picks up what was allowed.
    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        PermissionTick.bump()
        syncPanel()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) open(intent) else restore(savedInstanceState.getString(STATE_ROUTE))
        Log.d(TAG, "created, saved=${savedInstanceState?.getString(STATE_ROUTE)} route=${route.value}")
        setContent { DotToolsTheme { App() } }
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
                Route.Panel -> SCREEN_PANEL
                Route.Style -> SCREEN_STYLE
            },
        )
    }

    /** After Android rebuilds the screen (a keyboard plugged in, memory reclaimed), back to where you were. */
    private fun restore(saved: String?) {
        route.value = when (saved) {
            null -> Route.Home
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

    private fun open(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(EXTRA_TOOL)?.let { name ->
            ToolId.entries.firstOrNull { it.name == name }?.let { route.value = Route.Tool(it) }
        }
        if (intent.getStringExtra(EXTRA_SCREEN) == SCREEN_PANEL) route.value = Route.Panel
        intent.removeExtra(EXTRA_TOOL)
        intent.removeExtra(EXTRA_SCREEN)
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
        val home = {
            Log.d(TAG, "home from ${route.value}", Throwable("who"))
            route.value = Route.Home
        }
        val session by Chamber.session.collectAsState()
        val offer by Chamber.offer.collectAsState()
        val pending = offer
        if (session != null) {
            ChamberHost()
            return
        }
        if (pending != null) {
            NewChamberScreen(pending)
            return
        }
        BackHandler(enabled = current != Route.Home) { home() }
        Box(Modifier.fillMaxSize().background(LocalPalette.current.bg)) {
            AnimatedContent(
                current,
                transitionSpec = {
                    val forward = targetState != Route.Home
                    (fadeIn(tween(220)) + slideInHorizontally(tween(260)) { if (forward) it / 14 else -it / 14 }) togetherWith fadeOut(tween(140))
                },
                label = "route",
            ) { r ->
                when (r) {
                    Route.Home -> HomeScreen(
                        onTool = { route.value = Route.Tool(it) },
                        onPanel = { route.value = Route.Panel },
                        onStyle = { route.value = Route.Style },
                        onPanelToggle = ::togglePanel,
                    )
                    is Route.Tool -> ToolScreen(r.id, onBack = home, requestPermissions = { ask.launch(it) })
                    Route.Panel -> PanelSettingsScreen(onBack = home, requestPermissions = { ask.launch(it) }, onPanelToggle = ::togglePanel)
                    Route.Style -> StyleScreen(onBack = home)
                }
            }
        }
    }

    companion object {
        const val EXTRA_TOOL = "tool"
        const val EXTRA_SCREEN = "screen"
        const val SCREEN_PANEL = "panel"
        private const val SCREEN_STYLE = "style"
        private const val STATE_ROUTE = "route"
        private const val TAG = "DotRoute"
    }
}
