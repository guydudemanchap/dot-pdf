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
import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.DragEvent
import androidx.core.content.FileProvider
import app.dottools.MainActivity
import app.dottools.R
import app.dottools.data.Feel
import app.dottools.data.PanelConfig
import app.dottools.data.Settings
import app.dottools.data.ShelfOpenMode
import app.dottools.data.Side
import app.dottools.data.ToolId
import app.dottools.pill.PayloadClassifier
import app.dottools.pill.PillDragState
import app.dottools.pill.PillDragStateMachine
import app.dottools.pill.PillStashRepository
import app.dottools.pill.StashCopyResult
import app.dottools.pill.StashItem
import app.dottools.pill.StashKind
import app.dottools.sensors.Torch
import app.dottools.ui.Haptics
import app.dottools.ui.Touch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ShelfMode { COMPACT, EXPANDED, TOOL, STASH }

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
    var dragState by mutableStateOf(PillDragState.IDLE)
    var stashPulse by mutableIntStateOf(0)
    var stashBanner by mutableStateOf<String?>(null)
    var screenWidthDp by mutableFloatStateOf(390f)
    var screenHeightDp by mutableFloatStateOf(844f)
}

/**
 * Unified Side Edge Capsule / Edge Shelf service (single overlay system):
 *  1. Slim edge handle (`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN`) that
 *     also acts as the magnetic cross-app `OnDragListener` drop zone.
 *  2. Compact `WRAP_CONTENT x WRAP_CONTENT` shelf window (`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL |
 *     FLAG_WATCH_OUTSIDE_TOUCH`) hosting Quick Tools, Mini-Tools, and Stash & Portal.
 */
class PanelService : LifecycleService(), SavedStateRegistryOwner {
    private val saved = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    private lateinit var windowContext: Context
    private lateinit var wm: WindowManager
    private val ui = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main)
    private val state = PanelState(firstTool(Settings.panel.value))
    private val dragMachine = PillDragStateMachine()
    private var handle: ComposeView? = null
    private var panel: PanelFrame? = null
    private var panelFocusable = false
    private var panelHiddenForDragOut = false
    private var selfDraggingOut = false
    private var catchingClipboard = false
    private var focusDeferred: CompletableDeferred<Boolean>? = null
    private var catchJob: Job? = null
    private var selfDragFailsafeJob: Job? = null
    private var bannerJob: Job? = null
    private var anim: Job? = null
    private var types = 0
    private var dragBase = 0f
    private var armed = false
    private var landscape = false

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            resetDragOutState()
            closeNow()
        }
    }

    override fun onCreate() {
        current = this
        saved.performAttach()
        saved.performRestore(null)
        super.onCreate()
        PillStashRepository.init(this)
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
        if (intent?.getBooleanExtra(EXTRA_PULSE_STASH, false) == true) {
            pulseStashHandle()
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        refreshScreenMetrics()
        Log.i(TAG, "configuration changed")
        resetDragOutState()
        closeNow()
        apply(Settings.panel.value)
    }

    override fun onDestroy() {
        if (current === this) current = null
        resetDragOutState()
        catchJob?.cancel()
        catchJob = null
        bannerJob?.cancel()
        bannerJob = null
        focusDeferred?.cancel()
        focusDeferred = null
        catchingClipboard = false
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
        val draggingIn = state.dragState != PillDragState.IDLE
        val wDp = if (draggingIn) DRAG_ZONE_WIDTH_DP else HANDLE_WIDTH_DP
        val lenDp = if (draggingIn) max(cfg.handleLength, DRAG_ZONE_MIN_HEIGHT_DP) else cfg.handleLength
        val len = (lenDp * d).roundToInt()
        return baseParams(
            w = (wDp * d).roundToInt(),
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

    private fun updateHandleLayout(cfg: PanelConfig = Settings.panel.value) {
        val v = handle ?: return
        runCatching { wm.updateViewLayout(v, handleParams(cfg)) }
    }

    @android.annotation.SuppressLint("RtlHardcoded")
    private fun panelParams(cfg: PanelConfig): WindowManager.LayoutParams {
        if (panelHiddenForDragOut) {
            return WindowManager.LayoutParams(
                1,
                1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = 0
                y = 0
                alpha = 0f
                title = "Dot Tools shelf"
            }
        }
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val (_, sh) = screenSize()
        val safeTopPx = (44f * d).roundToInt()
        val safeBottomPx = (36f * d).roundToInt()
        val maxAvailH = max(240, sh - safeTopPx - safeBottomPx)
        val tall = state.shelfMode == ShelfMode.TOOL && state.tool in cfg.tall
        val estHDp = when {
            state.shelfMode == ShelfMode.COMPACT -> (cfg.quickSlots.size.coerceIn(2, 5) * 54 + 104).toFloat()
            state.shelfMode == ShelfMode.STASH -> maxOf(cfg.height.toFloat(), 416f)
            tall -> (sh / d) - 80f
            else -> maxOf(cfg.height.toFloat(), 416f)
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

    private fun updatePanelLayout(cfg: PanelConfig = Settings.panel.value): Boolean {
        val v = panel ?: return false
        return runCatching { wm.updateViewLayout(v, panelParams(cfg)) }.isSuccess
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
        val v = ComposeView(windowContext).apply {
            visibility = View.VISIBLE
            setOnDragListener(handleDragListener)
        }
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
        val rects = if (state.shown || state.dragState != PillDragState.IDLE) {
            emptyList()
        } else {
            listOf(Rect(0, 0, v.width, v.height))
        }
        ViewCompat.setSystemGestureExclusionRects(v, rects)
    }

    private fun removeHandle() {
        val v = handle ?: return
        handle = null
        state.dragState = dragMachine.reset()
        runCatching { wm.removeViewImmediate(v) }
        runCatching { v.disposeComposition() }
    }

    private fun ensurePanel(): Boolean {
        if (panel != null) {
            if (panelHiddenForDragOut) {
                panelHiddenForDragOut = false
                panel?.alpha = 1f
                updatePanelLayout()
            }
            return true
        }
        refreshScreenMetrics()
        panelFocusable = false
        panelHiddenForDragOut = false
        val root = PanelFrame(
            windowContext,
            isOpen = { state.progress.floatValue > 0f && !panelHiddenForDragOut },
            onFocusGained = { focusDeferred?.complete(true) },
            onOutside = {
                if (!catchingClipboard && !panelHiddenForDragOut) {
                    Log.i(TAG, "closed by outside touch")
                    closeNow()
                }
            },
            onBack = {
                Log.i(TAG, "closed by Back")
                closeNow()
            },
        ).apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }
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
        panelHiddenForDragOut = false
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

        override fun openStash(from: ShelfMode) {
            if (from != ShelfMode.STASH && from != ShelfMode.TOOL) state.returnMode = from
            state.shelfMode = ShelfMode.STASH
            state.switcherOpen = false
            if (!ensurePanel()) return
            updatePanelLayout()
            feel(Touch.DETENT)
            settle(1f, 2f)
        }

        override fun catchClipboard() = catchClipboardFromFocus()

        override fun clearStash() {
            PillStashRepository.clear()
            feel(Touch.TICK)
            showStashBanner("CLEARED")
        }

        override fun startStashDragOut(item: StashItem) = beginGlobalDragOut(item)

        override fun copyStashItem(item: StashItem) {
            val cm = getSystemService(ClipboardManager::class.java) ?: return
            try {
                val clip = buildClipDataForItem(item) ?: return
                cm.setPrimaryClip(clip)
                feel(Touch.CONFIRM)
                showStashBanner("COPIED")
            } catch (e: Exception) {
                Log.e(PillStashRepository.TAG, "Failed to copy stash item: ${e.message}", e)
                feel(Touch.REJECT)
            }
        }

        override fun shareStashItem(item: StashItem) {
            try {
                val shareIntent = when (item.kind) {
                    StashKind.TEXT, StashKind.URL -> Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, item.content)
                    }
                    StashKind.IMAGE, StashKind.FILE -> {
                        val uri = fileProviderUri(item) ?: return
                        Intent(Intent.ACTION_SEND).apply {
                            type = item.mimeType
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    }
                }
                val chooser = Intent.createChooser(shareIntent, "Share from Dot Stash").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (item.kind == StashKind.IMAGE || item.kind == StashKind.FILE) {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
                closeNow()
                startActivity(chooser)
                feel(Touch.CLICK)
            } catch (e: Exception) {
                Log.e(PillStashRepository.TAG, "Failed to share stash item: ${e.message}", e)
                feel(Touch.REJECT)
            }
        }

        override fun searchStashItem(item: StashItem) {
            val query = item.content.trim()
            if (query.isEmpty()) return
            try {
                val intent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                    putExtra(SearchManager.QUERY, query)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                closeNow()
                try {
                    startActivity(intent)
                } catch (_: Exception) {
                    val fallback = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(fallback)
                }
                feel(Touch.CLICK)
            } catch (e: Exception) {
                Log.e(PillStashRepository.TAG, "Failed to search stash item: ${e.message}", e)
                feel(Touch.REJECT)
            }
        }

        override fun cleanStashUrl(item: StashItem) {
            val before = item.content
            val updated = PillStashRepository.cleanUrl(item.id) ?: return
            if (updated.content != before) {
                feel(Touch.CONFIRM)
                showStashBanner("URL CLEANED")
            } else {
                feel(Touch.TICK)
                showStashBanner("ALREADY CLEAN")
            }
        }

        override fun openStashItem(item: StashItem) {
            try {
                val intent = when (item.kind) {
                    StashKind.URL -> Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse(PayloadClassifier.normalizeUrl(item.content)),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    StashKind.IMAGE, StashKind.FILE -> {
                        val uri = fileProviderUri(item) ?: return
                        Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, item.mimeType)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    }
                    StashKind.TEXT -> return
                }
                closeNow()
                startActivity(intent)
                feel(Touch.CLICK)
            } catch (e: Exception) {
                Log.e(PillStashRepository.TAG, "Failed to open stash item: ${e.message}", e)
                feel(Touch.REJECT)
                showStashBanner("NO APP FOUND")
            }
        }

        override fun removeStashItem(item: StashItem) {
            if (PillStashRepository.remove(item.id)) {
                feel(Touch.TICK)
            }
        }
    }

    // ---- Side Capsule Stash & Portal: Cross-App Drag-In, Clipboard Catch & Global Drag-Out ----

    private val handleDragListener = View.OnDragListener { _, event ->
        if (selfDraggingOut) {
            return@OnDragListener when (event.action) {
                // Must return true on ACTION_DRAG_STARTED so Android delivers ACTION_DRAG_ENDED to clear selfDraggingOut.
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DRAG_ENDED -> {
                    resetDragOutState()
                    if (panelHiddenForDragOut) closeNow()
                    Log.i(PillStashRepository.TAG, "Self drag-out ended result=${event.result}")
                    true
                }
                else -> false
            }
        }

        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> {
                val desc = event.clipDescription
                val accepted = if (desc == null || desc.mimeTypeCount == 0) {
                    true
                } else {
                    (0 until desc.mimeTypeCount).any { idx ->
                        PayloadClassifier.isAcceptedDragMimeType(desc.getMimeType(idx))
                    }
                }
                val next = dragMachine.onDragStarted(accepted)
                state.dragState = next
                if (accepted) {
                    closeNow()
                    updateHandleLayout()
                    syncHandleExclusion()
                    playEffectTick()
                    Log.i(PillStashRepository.TAG, "Side Capsule ACTION_DRAG_STARTED accepted=true state=$next")
                }
                accepted
            }

            DragEvent.ACTION_DRAG_ENTERED -> {
                state.dragState = dragMachine.onDragEntered()
                playEffectTick()
                true
            }

            DragEvent.ACTION_DRAG_LOCATION -> true

            DragEvent.ACTION_DRAG_EXITED -> {
                state.dragState = dragMachine.onDragExited()
                true
            }

            DragEvent.ACTION_DROP -> {
                val outcome = handleClipDrop(event.clipData, source = "drag_drop")
                state.dragState = dragMachine.onDrop(outcome.stashedAny)
                when {
                    outcome.stashedAny -> pulseStashHandle()
                    outcome.hitSizeLimit -> {
                        feel(Touch.REJECT)
                        showStashBanner("TOO LARGE (>10MB)")
                    }
                }
                Log.i(
                    PillStashRepository.TAG,
                    "Side Capsule ACTION_DROP handled=${outcome.stashedAny} oversized=${outcome.hitSizeLimit} count=${PillStashRepository.count}",
                )
                outcome.stashedAny
            }

            DragEvent.ACTION_DRAG_ENDED -> {
                state.dragState = dragMachine.onDragEnded()
                updateHandleLayout()
                syncHandleExclusion()
                Log.i(PillStashRepository.TAG, "Side Capsule ACTION_DRAG_ENDED result=${event.result} count=${PillStashRepository.count}")
                true
            }

            else -> false
        }
    }

    private data class DropOutcome(val stashedAny: Boolean, val hitSizeLimit: Boolean)

    private fun handleClipDrop(clip: ClipData?, source: String): DropOutcome {
        if (clip == null || clip.itemCount == 0) return DropOutcome(stashedAny = false, hitSizeLimit = false)
        val desc = clip.description
        val primaryMime = if (desc != null && desc.mimeTypeCount > 0) desc.getMimeType(0) else null
        var stashedAny = false
        var hitSizeLimit = false

        for (i in 0 until clip.itemCount) {
            val item = clip.getItemAt(i)
            val uri = item.uri
            if (uri != null) {
                when (PillStashRepository.stashUriResult(this, uri, primaryMime, source = source)) {
                    is StashCopyResult.Success -> stashedAny = true
                    StashCopyResult.TooLarge -> hitSizeLimit = true
                    else -> Unit
                }
            } else {
                val rawText = try {
                    item.text?.toString() ?: item.coerceToText(this)?.toString()
                } catch (_: Exception) {
                    null
                }
                if (!rawText.isNullOrBlank()) {
                    if (PillStashRepository.stashText(rawText, source = source) != null) stashedAny = true
                }
            }
        }
        return DropOutcome(stashedAny = stashedAny, hitSizeLimit = hitSizeLimit)
    }

    private fun catchClipboardFromFocus() {
        val frame = panel ?: return
        if (catchingClipboard) return
        catchingClipboard = true
        catchJob = ui.launch {
            val deferred = CompletableDeferred<Boolean>()
            focusDeferred = deferred
            try {
                Log.i(PillStashRepository.TAG, "Catch Clipboard: temporarily clearing FLAG_NOT_FOCUSABLE")
                panelFocusable = true
                updatePanelLayout()
                frame.requestFocus()
                val focused = withTimeoutOrNull(FOCUS_TIMEOUT_MS) { deferred.await() } == true
                Log.i(PillStashRepository.TAG, "Catch Clipboard: window focus acquired=$focused")

                val cm = getSystemService(ClipboardManager::class.java)
                val clip = try {
                    cm?.primaryClip
                } catch (e: SecurityException) {
                    Log.w(PillStashRepository.TAG, "Catch Clipboard SecurityException: ${e.message}")
                    null
                }
                val outcome = handleClipDrop(clip, source = "clipboard_catch")
                when {
                    outcome.stashedAny -> {
                        pulseStashHandle()
                        showStashBanner("CAUGHT")
                    }
                    outcome.hitSizeLimit -> {
                        feel(Touch.REJECT)
                        showStashBanner("TOO LARGE (>10MB)")
                    }
                    else -> {
                        feel(Touch.REJECT)
                        showStashBanner("CLIPBOARD EMPTY")
                    }
                }
            } catch (e: Exception) {
                Log.e(PillStashRepository.TAG, "Catch Clipboard error: ${e.message}", e)
                feel(Touch.REJECT)
            } finally {
                focusDeferred = null
                catchingClipboard = false
                catchJob = null
                panelFocusable = false
                val restored = updatePanelLayout()
                Log.i(PillStashRepository.TAG, "Catch Clipboard: restored FLAG_NOT_FOCUSABLE ok=$restored")
            }
        }
    }

    private fun beginGlobalDragOut(item: StashItem) {
        val frame = panel ?: return
        val clip = buildClipDataForItem(item)
        if (clip == null) {
            feel(Touch.REJECT)
            showStashBanner("FILE MISSING")
            return
        }
        val shadow = SideStashDragShadowBuilder(frame, item)
        selfDraggingOut = true
        val flags = View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ
        val started = try {
            frame.startDragAndDrop(clip, shadow, null, flags)
        } catch (e: Exception) {
            Log.e(PillStashRepository.TAG, "startDragAndDrop failed: ${e.message}", e)
            false
        }
        if (started) {
            feel(Touch.PRESS)
            // Collapse/hide the Side Capsule immediately so the target app beneath is 100% unobstructed.
            panelHiddenForDragOut = true
            panelFocusable = false
            frame.alpha = 0f
            updatePanelLayout()
            selfDragFailsafeJob?.cancel()
            selfDragFailsafeJob = ui.launch {
                delay(SELF_DRAG_FAILSAFE_MS)
                if (selfDraggingOut || panelHiddenForDragOut) {
                    resetDragOutState()
                    closeNow()
                    Log.w(PillStashRepository.TAG, "Self drag-out failsafe reset after timeout")
                }
            }
            Log.i(PillStashRepository.TAG, "Started global drag-out from Side Capsule kind=${item.kind} id=${item.id}")
        } else {
            selfDraggingOut = false
            feel(Touch.REJECT)
            Log.w(PillStashRepository.TAG, "startDragAndDrop returned false for id=${item.id}")
        }
    }

    private fun resetDragOutState() {
        selfDragFailsafeJob?.cancel()
        selfDragFailsafeJob = null
        selfDraggingOut = false
        state.dragState = dragMachine.reset()
        updateHandleLayout()
    }

    private fun pulseStashHandle() {
        state.stashPulse++
        state.awake = true
        playConfirmHaptic()
        Log.i(PillStashRepository.TAG, "Side Capsule stash pulse count=${PillStashRepository.count}")
    }

    private fun showStashBanner(message: String) {
        bannerJob?.cancel()
        state.stashBanner = message
        bannerJob = ui.launch {
            delay(1500L)
            if (state.stashBanner == message) state.stashBanner = null
        }
    }

    private fun buildClipDataForItem(item: StashItem): ClipData? = when (item.kind) {
        StashKind.TEXT, StashKind.URL -> ClipData.newPlainText("Dot Stash", item.content)
        StashKind.IMAGE, StashKind.FILE -> {
            val uri = fileProviderUri(item) ?: return null
            ClipData(item.displayName, arrayOf(item.mimeType), ClipData.Item(uri))
        }
    }

    private fun fileProviderUri(item: StashItem): Uri? {
        val path = item.cachedFilePath ?: return null
        val file = File(path)
        if (!file.exists()) return null
        return try {
            FileProvider.getUriForFile(this, "$packageName.pill.fileprovider", file)
        } catch (e: Exception) {
            Log.e(PillStashRepository.TAG, "FileProvider URI error: ${e.message}", e)
            null
        }
    }

    private fun playEffectTick() {
        if (Settings.style.value.feel == Feel.OFF) return
        if (Build.VERSION.SDK_INT >= 29) {
            val vib = vibrator()
            if (vib != null && vib.hasVibrator()) {
                try {
                    vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
                    return
                } catch (_: Exception) {
                }
            }
        }
        feel(Touch.TICK)
    }

    private fun playConfirmHaptic() {
        if (Settings.style.value.feel == Feel.OFF) return
        if (Build.VERSION.SDK_INT >= 29) {
            val vib = vibrator()
            if (vib != null && vib.hasVibrator()) {
                try {
                    vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
                    return
                } catch (_: Exception) {
                }
            }
        }
        feel(Touch.CONFIRM)
    }

    private fun vibrator(): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    } catch (_: Exception) {
        null
    }

    companion object {
        @Volatile
        private var current: PanelService? = null

        fun qaOpen() = current?.actions?.tap()

        fun qaClose() = current?.actions?.close()

        fun qaOpenStash() {
            val s = current ?: return
            s.ui.launch { s.actions.openStash(ShelfMode.COMPACT) }
        }

        fun qaCatchClipboard() {
            val s = current ?: return
            s.ui.launch {
                if (s.panel == null) s.actions.openStash(ShelfMode.COMPACT)
                s.actions.catchClipboard()
            }
        }

        fun qaPick(tool: ToolId) {
            val s = current
            if (s != null) s.actions.pick(tool) else Settings.updatePanel { it.copy(lastTool = tool) }
        }

        /** Pulses the Side Capsule handle if PanelService is currently running. */
        fun notifyStashUpdated(): Boolean {
            val s = current ?: return false
            s.ui.launch { s.pulseStashHandle() }
            return true
        }

        private const val TAG = "DotPanel"
        private const val CHANNEL = "panel"
        private const val NOTE_ID = 7
        private const val HANDLE_WIDTH_DP = 28
        private const val DRAG_ZONE_WIDTH_DP = 76
        private const val DRAG_ZONE_MIN_HEIGHT_DP = 200
        private const val FOCUS_TIMEOUT_MS = 150L
        private const val SELF_DRAG_FAILSAFE_MS = 20_000L
        private const val OPEN_AT = 0.4f
        private const val FLING = 1.4f
        const val ACTION_STOP = "app.dottools.action.STOP_PANEL"
        const val EXTRA_FROM_APP = "fromApp"
        const val EXTRA_PULSE_STASH = "pulseStash"

        val liveTypes = MutableStateFlow(0)

        fun firstTool(cfg: PanelConfig): ToolId =
            if (cfg.lastTool in cfg.tools) cfg.lastTool else cfg.tools.firstOrNull() ?: ToolId.COMPASS

        fun start(context: Context, fromApp: Boolean, pulseStash: Boolean = false) {
            if (!Settings.panel.value.enabled || !Settings.canDrawOverlays(context)) return
            runCatching {
                val intent = Intent(context, PanelService::class.java)
                    .putExtra(EXTRA_FROM_APP, fromApp)
                    .putExtra(EXTRA_PULSE_STASH, pulseStash)
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, PanelService::class.java)) }
        }
    }
}

/**
 * Non-modal root container for the `WRAP_CONTENT` shelf window.
 * Intercepts `MotionEvent.ACTION_OUTSIDE` so taps outside pass through to the app underneath
 * AND immediately dismiss the shelf, and forwards `onWindowFocusChanged(true)` for Android 10–16
 * clipboard catching.
 */
@android.annotation.SuppressLint("ViewConstructor")
private class PanelFrame(
    context: Context,
    private val isOpen: () -> Boolean,
    private val onFocusGained: () -> Unit,
    private val onOutside: () -> Unit,
    private val onBack: () -> Unit,
) : FrameLayout(context) {
    private var callback: Any? = null

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) onFocusGained()
    }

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

/** Compact Nothing obsidian + red drag shadow for Side Capsule global drag-out. */
private class SideStashDragShadowBuilder(
    view: View,
    private val item: StashItem,
) : View.DragShadowBuilder(view) {
    private val density = view.resources.displayMetrics.density
    private val widthPx = (188 * density).roundToInt()
    private val heightPx = (44 * density).roundToInt()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xEE101014.toInt()
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFD71921.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFD71921.toInt()
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF4F4F2.toInt()
        textSize = 12f * density
        isFakeBoldText = true
    }

    override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
        outShadowSize.set(widthPx, heightPx)
        outShadowTouchPoint.set(widthPx / 2, heightPx / 2)
    }

    override fun onDrawShadow(canvas: Canvas) {
        val pad = 2f * density
        val rect = RectF(pad, pad, widthPx - pad, heightPx - pad)
        val radius = heightPx / 2f
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)
        canvas.drawCircle(16f * density, heightPx / 2f, 3.5f * density, dotPaint)
        val label = item.displayName.replace('\n', ' ').take(20)
        val fm = textPaint.fontMetrics
        val baseline = heightPx / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, 28f * density, baseline, textPaint)
    }
}
