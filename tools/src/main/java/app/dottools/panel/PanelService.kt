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
import android.view.MotionEvent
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
import app.dottools.data.ShelfOpenMode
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
import kotlin.math.min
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
    var returnMode by mutableStateOf(ShelfMode.COMPACT)
    var switcherOpen by mutableStateOf(false)
    var tool by mutableStateOf(first)
    var flash by mutableIntStateOf(0)
    var scanMissPulse by mutableIntStateOf(0)
    var screenWidthDp by mutableFloatStateOf(390f)
    var screenHeightDp by mutableFloatStateOf(844f)
}

/**
 * The edge shelf service. Two non-modal overlay windows:
 *  1. Slim edge handle (`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL`)
 *  2. Compact `WRAP_CONTENT x WRAP_CONTENT` shelf window (`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL |
 *     FLAG_WATCH_OUTSIDE_TOUCH`), anchored cleanly to the configured edge so taps outside pass
 *     through to the underlying app AND dismiss the shelf immediately without ever hijacking focus.
 */
class PanelService : LifecycleService(), SavedStateRegistryOwner {
    private val saved = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    private lateinit var windowContext: Context
    private lateinit var wm: WindowManager
    private val ui = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main)
    private val state = PanelState(firstTool(Settings.panel.value))
    private var handle: ComposeView? = null
    private var panel: PanelFrame? = null
    private var panelFocusable = false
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
        refreshScreenMetrics()
        createChannel()
        ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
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
        refreshScreenMetrics()
        Log.i(TAG, "configuration changed")
        closeNow()
        apply(Settings.panel.value)
    }

    override fun onDestroy() {
        if (current === this) current = null
        closeNow()
        removeHandle()
        runCatching { unregisterReceiver(screenOff) }
        ui.cancel()
        liveTypes.value = 0
        super.onDestroy()
    }

    // ---- Foreground ----

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun goForeground(fromApp: Boolean) {
        val base = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        var t = base
        if (Build.VERSION.SDK_INT >= 29) {
            val loc = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            if ((fromApp || (types and loc) != 0) && granted(Manifest.permission.ACCESS_FINE_LOCATION)) t = t or loc
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val mic = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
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
            .setContentTitle("Edge shelf is on")
            .setContentText("Swipe from the $side edge.")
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

    private fun refreshScreenMetrics() {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val (sw, sh) = screenSize()
        state.screenWidthDp = sw / d
        state.screenHeightDp = sh / d
    }

    private fun baseParams(w: Int, h: Int, focusable: Boolean, watchOutside: Boolean, name: String) =
        WindowManager.LayoutParams(
            w,
            h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                (if (watchOutside) WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH else 0) or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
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

    @android.annotation.SuppressLint("RtlHardcoded")
    private fun handleParams(cfg: PanelConfig): WindowManager.LayoutParams {
        val d = resources.displayMetrics.density
        val (_, sh) = screenSize()
        val len = (cfg.handleLength * d).roundToInt()
        return baseParams(
            w = (HANDLE_WIDTH_DP * d).roundToInt(),
            h = len,
            focusable = false,
            watchOutside = false,
            name = "Dot Tools handle",
        ).apply {
            gravity = Gravity.TOP or if (cfg.side == Side.RIGHT) Gravity.RIGHT else Gravity.LEFT
            x = 0
            y = (cfg.handleY * sh - len / 2f).roundToInt().coerceIn(0, max(0, sh - len))
        }
    }

    @android.annotation.SuppressLint("RtlHardcoded")
    private fun panelParams(cfg: PanelConfig): WindowManager.LayoutParams {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val (_, sh) = screenSize()
        val safeTopPx = (44f * d).roundToInt()
        val safeBottomPx = (36f * d).roundToInt()
        val maxAvailH = max(240, sh - safeTopPx - safeBottomPx)
        val tall = state.shelfMode == ShelfMode.TOOL && state.tool in cfg.tall
        val estHDp = when {
            state.shelfMode == ShelfMode.COMPACT -> (cfg.quickSlots.size.coerceIn(2, 5) * 54 + 54).toFloat()
            tall -> (sh / d) - 80f
            else -> maxOf(cfg.height.toFloat(), 388f)
        }
        val estHPx = min((estHDp * d).roundToInt(), maxAvailH)
        val topY = if (tall) {
            safeTopPx
        } else {
            (cfg.handleY * sh - estHPx / 2f).roundToInt()
                .coerceIn(safeTopPx, max(safeTopPx, sh - safeBottomPx - estHPx))
        }
        val marginPx = if (tall) 0 else (10f * d).roundToInt()
        return baseParams(
            w = ViewGroup.LayoutParams.WRAP_CONTENT,
            h = ViewGroup.LayoutParams.WRAP_CONTENT,
            focusable = panelFocusable,
            watchOutside = true,
            name = "Dot Tools shelf",
        ).apply {
            gravity = Gravity.TOP or if (cfg.side == Side.RIGHT) Gravity.RIGHT else Gravity.LEFT
            x = marginPx
            y = topY
            windowAnimations = 0
        }
    }

    private fun updatePanelLayout(cfg: PanelConfig = Settings.panel.value) {
        val v = panel ?: return
        runCatching { wm.updateViewLayout(v, panelParams(cfg)) }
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
        refreshScreenMetrics()
        updatePanelLayout(cfg)
        val lp = handleParams(cfg)
        val existing = handle
        if (existing != null) {
            runCatching { wm.updateViewLayout(existing, lp) }
            return
        }
        val v = ComposeView(windowContext)
        prepare(v)
        v.setContent { HandleUi(state, actions) }
        v.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            syncHandleExclusion(view)
        }
        val added = runCatching {
            wm.addView(v, lp)
            handle = v
        }
        if (added.isFailure) {
            Log.w(TAG, "Failed to attach handle overlay", added.exceptionOrNull())
            runCatching { v.disposeComposition() }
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
        runCatching { wm.removeViewImmediate(v) }
        runCatching { v.disposeComposition() }
    }

    private fun ensurePanel(): Boolean {
        if (panel != null) return true
        refreshScreenMetrics()
        panelFocusable = false
        val root = PanelFrame(
            windowContext,
            isOpen = { state.progress.floatValue > 0f },
            onOutside = {
                Log.i(TAG, "closed by outside touch")
                closeNow()
            },
            onBack = {
                Log.i(TAG, "closed by Back")
                closeNow()
            },
        )
        prepare(root)
        val compose = ComposeView(windowContext)
        compose.setContent { PanelUi(state, actions) }
        root.addView(
            compose,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        val lp = panelParams(Settings.panel.value)
        return runCatching {
            wm.addView(root, lp)
            panel = root
            state.shown = true
            syncHandleExclusion()
            true
        }.onFailure { err ->
            Log.w(TAG, "Failed to attach shelf overlay", err)
            runCatching { compose.disposeComposition() }
        }.getOrDefault(false)
    }

    private fun initialOpenShelfMode(): ShelfMode = when (Settings.panel.value.openMode) {
        ShelfOpenMode.EXPANDED -> ShelfMode.EXPANDED
        ShelfOpenMode.COMPACT, ShelfOpenMode.SMART_PULL -> ShelfMode.COMPACT
    }

    private fun removePanel() {
        val v = panel ?: return
        panel = null
        panelFocusable = false
        state.shown = false
        state.switcherOpen = false
        val initial = initialOpenShelfMode()
        state.shelfMode = initial
        state.returnMode = initial
        syncHandleExclusion()
        runCatching { wm.removeViewImmediate(v) }
        runCatching { (v.getChildAt(0) as? ComposeView)?.disposeComposition() }
    }

    // ---- Motion ----

    private fun panelWidthPx(): Float = Settings.panel.value.width * resources.displayMetrics.density

    private fun rubber(p: Float): Float = when {
        p > 1f -> 1f + (p - 1f) * 0.18f
        p < 0f -> 0f
        else -> p
    }

    /** Spring to open or detach cleanly on shut. */
    private fun settle(target: Float, velocity: Float = 0f) {
        anim?.cancel()
        state.switcherOpen = state.switcherOpen && target > 0f
        if (target <= 0f) {
            closeNow()
            return
        }
        anim = ui.launch {
            val spec = spring<Float>(dampingRatio = 0.78f, stiffness = 400f)
            animate(state.progress.floatValue, target, velocity, spec) { v, _ -> state.progress.floatValue = v }
        }
    }

    /** Immediate non-blocking detachment so the overlay can never get stuck on screen. */
    private fun closeNow() {
        if (panel != null) Log.i(TAG, "detached immediately")
        anim?.cancel()
        anim = null
        state.progress.floatValue = 0f
        removePanel()
    }

    private fun feel(t: Touch) {
        val v: View = panel ?: handle ?: return
        Haptics.play(v, t)
    }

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
        runCatching { startActivity(i) }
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
            val initial = initialOpenShelfMode()
            state.shelfMode = initial
            state.returnMode = initial
            if (!ensurePanel()) return
            Log.i(TAG, "opened by tap")
            feel(Touch.DETENT)
            settle(1f, 2f)
        }

        override fun dragStart() {
            anim?.cancel()
            armed = false
            val initial = initialOpenShelfMode()
            state.shelfMode = initial
            state.returnMode = initial
            ensurePanel()
        }

        override fun drag(dx: Float) {
            val p = rubber(dx / panelWidthPx())
            state.progress.floatValue = p
            if (Settings.panel.value.openMode == ShelfOpenMode.SMART_PULL &&
                p > 0.72f &&
                state.shelfMode == ShelfMode.COMPACT
            ) {
                state.shelfMode = ShelfMode.EXPANDED
                state.returnMode = ShelfMode.EXPANDED
                updatePanelLayout()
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
            if (dxOutward < -44f && state.shelfMode == ShelfMode.COMPACT) {
                state.shelfMode = ShelfMode.EXPANDED
                state.returnMode = ShelfMode.EXPANDED
                updatePanelLayout()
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
            settle(if (open) 1f else 0f, vp)
        }

        override fun close() = closeNow()

        override fun setShelfMode(mode: ShelfMode) {
            state.shelfMode = mode
            if (mode != ShelfMode.TOOL) state.returnMode = mode
            state.switcherOpen = false
            updatePanelLayout()
            feel(Touch.DETENT)
        }

        override fun peekMiniTool(tool: ToolId, from: ShelfMode) {
            state.switcherOpen = false
            if (from != ShelfMode.TOOL) state.returnMode = from
            state.tool = tool
            state.shelfMode = ShelfMode.TOOL
            updatePanelLayout()
            feel(Touch.CONFIRM)
            Settings.updatePanel { it.copy(lastTool = tool) }
        }

        override fun pick(tool: ToolId) = peekMiniTool(tool, state.returnMode)

        override fun toggleSwitcher() {
            state.switcherOpen = !state.switcherOpen
            feel(Touch.TICK)
        }

        override fun setFocusable(focusable: Boolean) {
            if (panelFocusable == focusable) return
            panelFocusable = focusable
            updatePanelLayout()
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

        val liveTypes = MutableStateFlow(0)

        fun firstTool(cfg: PanelConfig): ToolId =
            if (cfg.lastTool in cfg.tools) cfg.lastTool else cfg.tools.firstOrNull() ?: ToolId.COMPASS

        fun start(context: Context, fromApp: Boolean) {
            if (!Settings.panel.value.enabled || !Settings.canDrawOverlays(context)) return
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, PanelService::class.java).putExtra(EXTRA_FROM_APP, fromApp))
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, PanelService::class.java)) }
        }
    }
}

/**
 * Non-modal root container for the `WRAP_CONTENT` shelf window.
 * Intercepts `MotionEvent.ACTION_OUTSIDE` so taps outside both pass through to the app underneath
 * AND immediately dismiss the shelf.
 */
@android.annotation.SuppressLint("ViewConstructor")
private class PanelFrame(
    context: Context,
    private val isOpen: () -> Boolean,
    private val onOutside: () -> Unit,
    private val onBack: () -> Unit,
) : FrameLayout(context) {
    private var callback: Any? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE && isOpen()) {
            onOutside()
            return false
        }
        return super.dispatchTouchEvent(ev)
    }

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
            runCatching {
                findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb)
            }
            callback = cb
        }
    }

    override fun onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = callback as? OnBackInvokedCallback
            if (cb != null) runCatching { findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(cb) }
        }
        callback = null
        super.onDetachedFromWindow()
    }
}
