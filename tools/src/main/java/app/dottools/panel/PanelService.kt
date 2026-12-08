package app.dottools.panel

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.dottools.MainActivity
import app.dottools.R
import app.dottools.data.PanelConfig
import app.dottools.data.Settings
import app.dottools.data.Side
import app.dottools.data.ToolId
import app.dottools.sensors.Torch
import app.dottools.ui.Haptics
import app.dottools.ui.Touch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

enum class ShelfMode { COMPACT, EXPANDED, TOOL }

/** Everything the two overlay windows share. Plain Compose state, so both redraw from it. */
class PanelState(first: ToolId) {
    /** 0 = tucked away, 1 = fully out. Goes a little past 1 when you pull further (rubber band). */
    val progress = mutableFloatStateOf(0f)
    var pressed by mutableStateOf(false)
    /** Where the finger is along the handle, in px, or -1. */
    var fingerY by mutableFloatStateOf(-1f)
    var awake by mutableStateOf(false)
    var shown by mutableStateOf(false)
    var shelfMode by mutableStateOf(ShelfMode.COMPACT)
    var switcherOpen by mutableStateOf(false)
    var editMode by mutableStateOf(false)
    var editingSlotIndex by mutableStateOf<Int?>(null)
    var editSavedPulse by mutableIntStateOf(0)
    var tool by mutableStateOf(first)
    var flash by mutableIntStateOf(0)
    var scanMissPulse by mutableIntStateOf(0)
}

/**
 * The edge panel. Two windows: a slim handle that lives on the screen edge, and a full-screen
 * window that exists only while the panel is out, so nothing covers other apps the rest of the time.
 */
class PanelService : LifecycleService(), SavedStateRegistryOwner {
    private val saved = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    private lateinit var windowContext: Context
    private lateinit var wm: WindowManager
    private val ui = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main)
    private val state = PanelState(firstTool(Settings.panel.value))
    private var handle: ComposeView? = null
    private var panel: BackFrame? = null
    private var anim: Job? = null
    private var types = 0
    private var dragBase = 0f
    private var armed = false
    private var landscape = false

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = closeNow()
    }

    override fun onCreate() {
        current = this
        saved.performAttach()
        saved.performRestore(null)
        super.onCreate()
        windowContext = if (Build.VERSION.SDK_INT >= 30) {
            val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else {
            this
        }
        wm = windowContext.getSystemService(WindowManager::class.java)
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        createChannel()
        ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        // Every change made in the app shows up on the handle straight away.
        lifecycleScope.launch { Settings.panel.collect { apply(it) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            Settings.updatePanel { it.copy(enabled = false) }
            stopSelf()
            return START_NOT_STICKY
        }
        goForeground(intent?.getBooleanExtra(EXTRA_FROM_APP, false) == true)
        if (!Settings.canDrawOverlays(this) || !Settings.panel.value.enabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        apply(Settings.panel.value)
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        Log.i(TAG, "configuration changed")
        closeNow()
        apply(Settings.panel.value)
    }

    override fun onDestroy() {
        if (current === this) current = null
        closeNow()
        removeHandle()
        try {
            unregisterReceiver(screenOff)
        } catch (_: Exception) {
        }
        ui.cancel()
        liveTypes.value = 0
        super.onDestroy()
    }

    // ---- Foreground ----

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    /**
     * Location and microphone may only be added while Dot Tools is open on screen, so after a restart the
     * panel runs with the basic type until the app is opened once. The panel says so where it matters.
     */
    private fun goForeground(fromApp: Boolean) {
        val base = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        var t = base
        if (Build.VERSION.SDK_INT >= 29) {
            val loc = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            val mic = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if ((fromApp || (types and loc) != 0) && granted(Manifest.permission.ACCESS_FINE_LOCATION)) t = t or loc
            if ((fromApp || (types and mic) != 0) && granted(Manifest.permission.RECORD_AUDIO)) t = t or mic
        }
        types = try {
            ServiceCompat.startForeground(this, NOTE_ID, notification(), t)
            t
        } catch (_: Exception) {
            try {
                ServiceCompat.startForeground(this, NOTE_ID, notification(), base)
                base
            } catch (_: Exception) {
                0
            }
        }
        liveTypes.value = types
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL, "Edge panel", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Keeps the edge handle on screen. Turn it off from Dot Tools or with the button here."
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun notification(): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_SCREEN, MainActivity.SCREEN_PANEL)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            flags,
        )
        val stop = PendingIntent.getService(this, 2, Intent(this, PanelService::class.java).setAction(ACTION_STOP), flags)
        val side = if (Settings.panel.value.side == Side.RIGHT) "right" else "left"
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Edge panel is on")
            .setContentText("Swipe in from the $side edge. Tap here to customise it.")
            .setContentIntent(open)
            .addAction(0, "Turn off", stop)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    // ---- Windows ----

    private fun screenSize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            return b.width() to b.height()
        }
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return dm.widthPixels to dm.heightPixels
    }

    private fun params(w: Int, h: Int, focusable: Boolean, name: String) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
        title = name
    }

    private fun handleParams(cfg: PanelConfig): WindowManager.LayoutParams {
        val d = resources.displayMetrics.density
        val (_, sh) = screenSize()
        val len = (cfg.handleLength * d).roundToInt()
        return params((HANDLE_WIDTH_DP * d).roundToInt(), len, focusable = false, name = "Dot Tools handle").apply {
            gravity = Gravity.TOP or if (cfg.side == Side.RIGHT) Gravity.RIGHT else Gravity.LEFT
            x = 0
            y = (cfg.handleY * sh - len / 2f).roundToInt().coerceIn(0, max(0, sh - len))
        }
    }

    private fun prepare(v: View) {
        v.setViewTreeLifecycleOwner(this)
        v.setViewTreeSavedStateRegistryOwner(this)
    }

    private fun apply(cfg: PanelConfig) {
        if (state.tool !in cfg.tools) state.tool = firstTool(cfg)
        if (!cfg.enabled || !Settings.canDrawOverlays(this) || (cfg.hideInLandscape && landscape)) {
            closeNow()
            removeHandle()
            return
        }
        val lp = handleParams(cfg)
        val existing = handle
        if (existing != null) {
            try {
                wm.updateViewLayout(existing, lp)
            } catch (_: Exception) {
            }
            return
        }
        val v = ComposeView(windowContext)
        prepare(v)
        v.setContent { HandleUi(state, actions) }
        // Keep Back from firing on the handle itself while closed. Android allows up to 200 dp per edge.
        v.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            syncHandleExclusion(view)
        }
        try {
            wm.addView(v, lp)
            handle = v
        } catch (_: Exception) {
            v.disposeComposition()
        }
    }

    private fun syncHandleExclusion(v: View? = handle) {
        v ?: return
        val rects = if (state.shown) emptyList() else listOf(Rect(0, 0, v.width, v.height))
        ViewCompat.setSystemGestureExclusionRects(v, rects)
    }

    private fun removeHandle() {
        val v = handle ?: return
        handle = null
        try {
            wm.removeViewImmediate(v)
        } catch (_: Exception) {
        }
        v.disposeComposition()
    }

    private fun ensurePanel(): Boolean {
        if (panel != null) return true
        val root = BackFrame(
            windowContext,
            isOpen = { state.progress.floatValue > 0f },
            onBack = {
                Log.i(TAG, "closed by Back")
                settle(0f)
            },
        ).apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }
        prepare(root)
        val compose = ComposeView(windowContext)
        compose.setContent { PanelUi(state, actions) }
        root.addView(compose, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val lp = params(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, focusable = true, name = "Dot Tools panel").apply {
            gravity = Gravity.TOP or Gravity.LEFT
            windowAnimations = 0
        }
        return try {
            wm.addView(root, lp)
            panel = root
            state.shown = true
            syncHandleExclusion()
            root.requestFocus()
            true
        } catch (_: Exception) {
            compose.disposeComposition()
            false
        }
    }

    private fun initialOpenShelfMode(): ShelfMode = when (Settings.panel.value.openMode) {
        app.dottools.data.ShelfOpenMode.EXPANDED -> ShelfMode.EXPANDED
        app.dottools.data.ShelfOpenMode.COMPACT, app.dottools.data.ShelfOpenMode.SMART_PULL -> ShelfMode.COMPACT
    }

    private fun removePanel() {
        val v = panel ?: return
        panel = null
        state.shown = false
        state.switcherOpen = false
        state.editMode = false
        state.editingSlotIndex = null
        state.shelfMode = initialOpenShelfMode()
        syncHandleExclusion()
        try {
            wm.removeViewImmediate(v)
        } catch (_: Exception) {
        }
        (v.getChildAt(0) as? ComposeView)?.disposeComposition()
    }

    // ---- Motion ----

    private fun panelWidthPx(): Float = Settings.panel.value.width * resources.displayMetrics.density

    private fun rubber(p: Float): Float = when {
        p > 1f -> 1f + (p - 1f) * 0.22f
        p < 0f -> 0f
        else -> p
    }

    /** Spring to open or shut, carrying the speed of the finger into the motion. */
    private fun settle(target: Float, velocity: Float = 0f) {
        anim?.cancel()
        state.switcherOpen = state.switcherOpen && target > 0f
        if (target == 0f) {
            state.editMode = false
            state.editingSlotIndex = null
        }
        anim = ui.launch {
            val spec = if (target > 0f) spring<Float>(dampingRatio = 0.72f, stiffness = 360f) else spring<Float>(dampingRatio = 1f, stiffness = 520f)
            animate(state.progress.floatValue, target, velocity, spec) { v, _ -> state.progress.floatValue = v }
            if (target == 0f) removePanel()
        }
    }

    private fun closeNow() {
        if (panel != null) Log.i(TAG, "closed at once")
        anim?.cancel()
        state.progress.floatValue = 0f
        removePanel()
    }

    private fun feel(t: Touch) {
        val v: View = panel ?: handle ?: return
        Haptics.play(v, t)
    }

    /** A soft click as you pass the point where letting go opens the panel, and a tick if you pull back. */
    private fun threshold(p: Float) {
        if (!armed && p > OPEN_AT) {
            armed = true
            feel(Touch.DETENT)
        } else if (armed && p < OPEN_AT - 0.06f) {
            armed = false
            feel(Touch.TICK)
        }
    }

    private fun launchApp(extra: Intent.() -> Unit) {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply(extra)
        closeNow()
        try {
            startActivity(i)
        } catch (_: Exception) {
        }
    }

    private val actions = object : PanelActions {
        override fun handleDown(y: Float) {
            state.pressed = true
            state.awake = true
            state.fingerY = y
            if (Settings.panel.value.touchTick) feel(Touch.TICK)
        }

        override fun handleMove(y: Float) {
            state.fingerY = y
        }

        override fun handleUp() {
            state.pressed = false
            state.fingerY = -1f
        }

        override fun tap() {
            state.shelfMode = initialOpenShelfMode()
            state.editMode = false
            state.editingSlotIndex = null
            if (!ensurePanel()) return
            Log.i(TAG, "opened by a tap")
            feel(Touch.DETENT)
            settle(1f, 2f)
        }

        override fun dragStart() {
            anim?.cancel()
            armed = false
            state.shelfMode = initialOpenShelfMode()
            state.editMode = false
            state.editingSlotIndex = null
            ensurePanel()
        }

        override fun drag(dx: Float) {
            val p = rubber(dx / panelWidthPx())
            state.progress.floatValue = p
            if (Settings.panel.value.openMode == app.dottools.data.ShelfOpenMode.SMART_PULL &&
                p > 0.72f &&
                state.shelfMode == ShelfMode.COMPACT
            ) {
                state.shelfMode = ShelfMode.EXPANDED
                feel(Touch.CONFIRM)
            }
            threshold(p)
        }

        override fun release(velocity: Float) {
            val vp = (velocity / panelWidthPx()).coerceIn(-9f, 9f)
            val open = when {
                vp > FLING -> true
                vp < -FLING -> false
                else -> state.progress.floatValue > OPEN_AT
            }
            Log.i(TAG, "handle released: speed $vp, pulled ${state.progress.floatValue}, ${if (open) "open" else "close"}")
            settle(if (open) 1f else 0f, vp)
        }

        override fun longPress() {
            Torch.toggle()
            state.flash++
            feel(Touch.PRESS)
        }

        override fun panelDragStart() {
            anim?.cancel()
            dragBase = state.progress.floatValue
            armed = true
        }

        override fun panelDrag(dxOutward: Float) {
            if (dxOutward < -44f && state.shelfMode == ShelfMode.COMPACT && !state.editMode) {
                state.shelfMode = ShelfMode.EXPANDED
                feel(Touch.CONFIRM)
            }
            state.progress.floatValue = rubber(dragBase - dxOutward / panelWidthPx())
        }

        override fun panelRelease(velocityOutward: Float) {
            val vp = (-velocityOutward / panelWidthPx()).coerceIn(-9f, 9f)
            val open = when {
                vp > FLING -> true
                vp < -FLING -> false
                else -> state.progress.floatValue > 0.6f
            }
            if (!open) feel(Touch.TICK)
            Log.i(TAG, "panel released: speed $vp, at ${state.progress.floatValue}, ${if (open) "stay" else "close"}")
            settle(if (open) 1f else 0f, vp)
        }

        override fun close() {
            if (state.editMode) {
                state.editMode = false
                state.editingSlotIndex = null
                state.editSavedPulse++
                feel(Touch.CONFIRM)
                return
            }
            Log.i(TAG, "closed by a tap outside or the app")
            settle(0f)
        }

        override fun setShelfMode(mode: ShelfMode) {
            state.shelfMode = mode
            state.switcherOpen = false
            state.editMode = false
            state.editingSlotIndex = null
            feel(Touch.DETENT)
        }

        override fun pick(tool: ToolId) {
            state.switcherOpen = false
            state.editMode = false
            state.editingSlotIndex = null
            state.tool = tool
            state.shelfMode = ShelfMode.TOOL
            feel(Touch.DETENT)
            Settings.updatePanel { it.copy(lastTool = tool) }
        }

        override fun toggleSwitcher() {
            state.switcherOpen = !state.switcherOpen
            feel(Touch.TICK)
        }

        override fun openTool(tool: ToolId) = launchApp {
            putExtra(MainActivity.EXTRA_TOOL, tool.name)
            putExtra(MainActivity.EXTRA_FROM_SHELF, true)
        }

        override fun openSettings() = launchApp { putExtra(MainActivity.EXTRA_SCREEN, MainActivity.SCREEN_PANEL) }

        override fun launchDotPdfScan() {
            val intent = Intent("app.dotpdf.action.SCAN")
                .setPackage("app.dotpdf")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(intent)
                feel(Touch.CONFIRM)
                closeNow()
            } catch (_: android.content.ActivityNotFoundException) {
                state.scanMissPulse++
                feel(Touch.REJECT)
            } catch (_: Exception) {
                state.scanMissPulse++
                feel(Touch.REJECT)
            }
        }

        override fun leave() = closeNow()
    }

    companion object {
        /** The running panel, for the debug build's automated checks only. */
        @Volatile
        private var current: PanelService? = null

        fun qaOpen() = current?.actions?.tap()

        fun qaClose() = current?.actions?.close()

        fun qaPick(tool: ToolId) {
            val s = current
            if (s != null) s.actions.pick(tool) else Settings.updatePanel { it.copy(lastTool = tool) }
        }

        private const val TAG = "DotPanel"
        private const val CHANNEL = "panel"
        private const val NOTE_ID = 7
        private const val HANDLE_WIDTH_DP = 28
        private const val OPEN_AT = 0.4f
        private const val FLING = 1.4f
        const val ACTION_STOP = "app.dottools.action.STOP_PANEL"
        const val EXTRA_FROM_APP = "fromApp"

        /** Which foreground types the running panel holds, so it can tell when GPS or sound can't run in it yet. */
        val liveTypes = MutableStateFlow(0)

        fun firstTool(cfg: PanelConfig): ToolId =
            if (cfg.lastTool in cfg.tools) cfg.lastTool else cfg.tools.firstOrNull() ?: ToolId.COMPASS

        fun start(context: Context, fromApp: Boolean) {
            if (!Settings.panel.value.enabled || !Settings.canDrawOverlays(context)) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, PanelService::class.java).putExtra(EXTRA_FROM_APP, fromApp))
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PanelService::class.java))
        }
    }
}

/** Root of the panel window. Closes the panel on Back when open, whichever way the phone sends it. */
private class BackFrame(
    context: Context,
    private val isOpen: () -> Boolean,
    private val onBack: () -> Unit,
) : FrameLayout(context) {
    private var callback: Any? = null

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && isOpen()) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                event.startTracking()
                return true
            }
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                onBack()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = OnBackInvokedCallback { if (isOpen()) onBack() }
            findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb)
            callback = cb
        }
    }

    override fun onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = callback as? OnBackInvokedCallback
            if (cb != null) findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(cb)
        }
        callback = null
        super.onDetachedFromWindow()
    }
}
