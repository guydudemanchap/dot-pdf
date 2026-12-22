package app.dottools.pill

import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.FileProvider
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.dottools.data.Feel
import app.dottools.data.PillConfig
import app.dottools.data.Settings
import app.dottools.ui.Haptics
import app.dottools.ui.Touch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.roundToInt

/** Reactive Compose state shared between the Dot Pill overlay controller and PillUi. */
class PillOverlayState {
    var dragState by mutableStateOf(PillDragState.IDLE)
    var trayOpen by mutableStateOf(false)
    var pulseTick by mutableIntStateOf(0)
    var statusBanner by mutableStateOf<String?>(null)
}

/** Actions exposed from the Dot Pill UI back to PillOverlayController. */
interface PillActions {
    fun toggleTray()
    fun closeTray()
    fun catchClipboard()
    fun clearAll()
    fun startDragOut(item: StashItem)
    fun copyItem(item: StashItem)
    fun shareItem(item: StashItem)
    fun searchItem(item: StashItem)
    fun cleanUrl(item: StashItem)
    fun openItem(item: StashItem)
    fun removeItem(item: StashItem)
}

/**
 * Manages the persistent Dot Pill `TYPE_APPLICATION_OVERLAY` window inside `PanelService`.
 *
 * Keeps `View.VISIBLE` and `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN`
 * at rest so it never intercepts underlying app touches or dismisses the keyboard (IME), while
 * still receiving system `DragEvent`s, expanding for drops/tray, temporarily acquiring focus for
 * Android 10–16 clipboard reads, and initiating global drag-out (`DRAG_FLAG_GLOBAL`).
 */
class PillOverlayController(
    private val serviceContext: Context,
    private val windowContext: Context,
    private val wm: WindowManager,
    private val lifecycleOwner: LifecycleOwner,
    private val savedStateOwner: SavedStateRegistryOwner,
    private val uiScope: CoroutineScope,
) {
    val state = PillOverlayState()

    private val dragMachine = PillDragStateMachine()
    private var root: PillOverlayFrame? = null
    private var currentConfig: PillConfig = Settings.pill.value
    private var landscape: Boolean = false
    private var selfDraggingOut: Boolean = false
    private var catchingClipboard: Boolean = false
    private var focusDeferred: CompletableDeferred<Boolean>? = null
    private var catchJob: Job? = null
    private var selfDragFailsafeJob: Job? = null
    private var bannerJob: Job? = null
    private var currentCount: Int = PillStashRepository.count

    val isAttached: Boolean get() = root != null

    val actions = object : PillActions {
        override fun toggleTray() {
            if (state.dragState != PillDragState.IDLE) return
            state.trayOpen = !state.trayOpen
            playHaptic(if (state.trayOpen) Touch.DETENT else Touch.TICK)
            updateWindowLayout(focusable = false)
            Log.i(TAG, "Pill tray toggled open=${state.trayOpen} count=$currentCount")
        }

        override fun closeTray() {
            if (!state.trayOpen) return
            state.trayOpen = false
            updateWindowLayout(focusable = false)
            Log.i(TAG, "Pill tray closed")
        }

        override fun catchClipboard() {
            catchClipboardFromFocus()
        }

        override fun clearAll() {
            PillStashRepository.clear()
            playHaptic(Touch.TICK)
            showBanner("CLEARED")
        }

        override fun startDragOut(item: StashItem) {
            beginGlobalDragOut(item)
        }

        override fun copyItem(item: StashItem) {
            val cm = serviceContext.getSystemService(ClipboardManager::class.java) ?: return
            try {
                val clip = buildClipDataForItem(item) ?: return
                cm.setPrimaryClip(clip)
                playHaptic(Touch.CONFIRM)
                showBanner("COPIED")
                Log.i(TAG, "Copied stashed item kind=${item.kind} id=${item.id}")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to copy item: ${e.message}", e)
                playHaptic(Touch.REJECT)
            }
        }

        override fun shareItem(item: StashItem) {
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
                val chooser = Intent.createChooser(shareIntent, "Share from Dot Pill").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (item.kind == StashKind.IMAGE || item.kind == StashKind.FILE) {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
                closeTray()
                serviceContext.startActivity(chooser)
                playHaptic(Touch.CLICK)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to share item: ${e.message}", e)
                playHaptic(Touch.REJECT)
            }
        }

        override fun searchItem(item: StashItem) {
            try {
                val query = item.content.trim()
                if (query.isEmpty()) return
                val intent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                    putExtra(SearchManager.QUERY, query)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                closeTray()
                try {
                    serviceContext.startActivity(intent)
                } catch (_: Exception) {
                    val fallback = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    serviceContext.startActivity(fallback)
                }
                playHaptic(Touch.CLICK)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to search item: ${e.message}", e)
                playHaptic(Touch.REJECT)
            }
        }

        override fun cleanUrl(item: StashItem) {
            val before = item.content
            val updated = PillStashRepository.cleanUrl(item.id) ?: return
            if (updated.content != before) {
                playHaptic(Touch.CONFIRM)
                showBanner("URL CLEANED")
            } else {
                playHaptic(Touch.TICK)
                showBanner("ALREADY CLEAN")
            }
        }

        override fun openItem(item: StashItem) {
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
                closeTray()
                serviceContext.startActivity(intent)
                playHaptic(Touch.CLICK)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to open item: ${e.message}", e)
                playHaptic(Touch.REJECT)
                showBanner("NO APP FOUND")
            }
        }

        override fun removeItem(item: StashItem) {
            if (PillStashRepository.remove(item.id)) {
                playHaptic(Touch.TICK)
            }
        }
    }

    fun apply(cfg: PillConfig, isLandscape: Boolean) {
        currentConfig = cfg
        landscape = isLandscape
        if (!cfg.enabled || !Settings.canDrawOverlays(serviceContext) || (cfg.hideInLandscape && isLandscape)) {
            detach()
            return
        }
        if (root == null) {
            attach()
        } else {
            updateWindowLayout(focusable = false)
        }
    }

    fun onItemsChanged(items: List<StashItem>) {
        currentCount = items.size
        if (root != null && !catchingClipboard) {
            updateWindowLayout(focusable = false)
        }
    }

    fun pulseConfirmation() {
        state.pulseTick++
        playConfirmHaptic()
        if (root != null) {
            updateWindowLayout(focusable = false)
        }
        Log.i(TAG, "Pill confirmation pulse fired count=${PillStashRepository.count}")
    }

    fun closeTrayNow() {
        selfDragFailsafeJob?.cancel()
        selfDragFailsafeJob = null
        selfDraggingOut = false
        if (state.trayOpen || state.dragState != PillDragState.IDLE) {
            state.trayOpen = false
            state.dragState = dragMachine.reset()
            if (!catchingClipboard) {
                updateWindowLayout(focusable = false)
            }
        }
    }

    fun detach() {
        val v = root ?: return
        root = null
        catchJob?.cancel()
        catchJob = null
        selfDragFailsafeJob?.cancel()
        selfDragFailsafeJob = null
        bannerJob?.cancel()
        bannerJob = null
        focusDeferred?.cancel()
        focusDeferred = null
        catchingClipboard = false
        selfDraggingOut = false
        state.trayOpen = false
        state.dragState = dragMachine.reset()
        try {
            wm.removeViewImmediate(v)
        } catch (_: Exception) {
        }
        (v.getChildAt(0) as? ComposeView)?.disposeComposition()
        Log.i(TAG, "Dot Pill overlay detached")
    }

    private fun attach() {
        if (root != null) return
        val frame = PillOverlayFrame(
            context = windowContext,
            onFocusGained = { focusDeferred?.complete(true) },
            onOutsideTouch = {
                if (state.trayOpen && !catchingClipboard) {
                    actions.closeTray()
                }
            },
        ).apply {
            visibility = View.VISIBLE
            isFocusable = true
            isFocusableInTouchMode = true
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(savedStateOwner)
            setOnDragListener(dragListener)
        }

        val compose = ComposeView(windowContext).apply {
            setContent { PillOverlayUi(state = state, actions = actions) }
        }
        frame.addView(
            compose,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        val lp = buildLayoutParams(focusable = false)
        try {
            wm.addView(frame, lp)
            root = frame
            Log.i(
                TAG,
                "Dot Pill overlay attached visibility=${frame.visibility} notFocusable=${(lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0}",
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add Dot Pill overlay: ${e.message}", e)
            root = null
            compose.disposeComposition()
        }
    }

    // ---- Path A: Cross-App Drag-In (OnDragListener) ----

    private val dragListener = View.OnDragListener { _, event ->
        if (selfDraggingOut) {
            return@OnDragListener when (event.action) {
                // Must return true on ACTION_DRAG_STARTED so Android delivers ACTION_DRAG_ENDED to clear selfDraggingOut.
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DRAG_ENDED -> {
                    selfDragFailsafeJob?.cancel()
                    selfDragFailsafeJob = null
                    selfDraggingOut = false
                    state.dragState = dragMachine.reset()
                    updateWindowLayout(focusable = false)
                    Log.i(TAG, "Self drag-out ended result=${event.result}")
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
                    state.trayOpen = false
                    updateWindowLayout(focusable = false)
                    playEffectTick()
                    Log.i(TAG, "ACTION_DRAG_STARTED accepted=true state=$next")
                } else {
                    Log.d(TAG, "ACTION_DRAG_STARTED accepted=false")
                }
                accepted
            }

            DragEvent.ACTION_DRAG_ENTERED -> {
                state.dragState = dragMachine.onDragEntered()
                playEffectTick()
                Log.d(TAG, "ACTION_DRAG_ENTERED state=${state.dragState}")
                true
            }

            DragEvent.ACTION_DRAG_LOCATION -> true

            DragEvent.ACTION_DRAG_EXITED -> {
                state.dragState = dragMachine.onDragExited()
                Log.d(TAG, "ACTION_DRAG_EXITED state=${state.dragState}")
                true
            }

            DragEvent.ACTION_DROP -> {
                val handled = handleClipDrop(event.clipData, source = "drag_drop")
                state.dragState = dragMachine.onDrop(handled)
                if (handled) {
                    pulseConfirmation()
                }
                Log.i(TAG, "ACTION_DROP handled=$handled state=${state.dragState} count=${PillStashRepository.count}")
                handled
            }

            DragEvent.ACTION_DRAG_ENDED -> {
                state.dragState = dragMachine.onDragEnded()
                updateWindowLayout(focusable = false)
                Log.i(TAG, "ACTION_DRAG_ENDED result=${event.result} state=${state.dragState} count=${PillStashRepository.count}")
                true
            }

            else -> false
        }
    }

    private fun handleClipDrop(clip: ClipData?, source: String): Boolean {
        if (clip == null || clip.itemCount == 0) return false
        val desc = clip.description
        val primaryMime = if (desc != null && desc.mimeTypeCount > 0) desc.getMimeType(0) else null
        var stashedAny = false

        for (i in 0 until clip.itemCount) {
            val item = clip.getItemAt(i)
            val uri = item.uri
            if (uri != null) {
                val added = PillStashRepository.stashUri(serviceContext, uri, primaryMime, source = source)
                if (added != null) stashedAny = true
            } else {
                val rawText = try {
                    item.text?.toString() ?: item.coerceToText(serviceContext)?.toString()
                } catch (_: Exception) {
                    null
                }
                if (!rawText.isNullOrBlank()) {
                    val added = PillStashRepository.stashText(rawText, source = source)
                    if (added != null) stashedAny = true
                }
            }
        }
        return stashedAny
    }

    // ---- Path C: Tap-to-Catch Clipboard (Android 10–16 Safe) ----

    private fun catchClipboardFromFocus() {
        val frame = root ?: return
        if (catchingClipboard) return
        catchingClipboard = true
        catchJob = uiScope.launch {
            val deferred = CompletableDeferred<Boolean>()
            focusDeferred = deferred
            try {
                Log.i(TAG, "Catch Clipboard: clearing FLAG_NOT_FOCUSABLE temporarily")
                updateWindowLayout(focusable = true)
                frame.requestFocus()
                val focused = withTimeoutOrNull(FOCUS_TIMEOUT_MS) { deferred.await() } == true
                Log.i(TAG, "Catch Clipboard: window focus acquired=$focused")

                val cm = serviceContext.getSystemService(ClipboardManager::class.java)
                val clip = try {
                    cm?.primaryClip
                } catch (e: SecurityException) {
                    Log.w(TAG, "Catch Clipboard SecurityException: ${e.message}")
                    null
                }
                val stashed = handleClipDrop(clip, source = "clipboard_catch")
                if (stashed) {
                    state.pulseTick++
                    playConfirmHaptic()
                    showBanner("CAUGHT")
                } else {
                    playHaptic(Touch.REJECT)
                    showBanner("CLIPBOARD EMPTY")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Catch Clipboard error: ${e.message}", e)
                playHaptic(Touch.REJECT)
            } finally {
                focusDeferred = null
                catchingClipboard = false
                catchJob = null
                // Strictly restore FLAG_NOT_FOCUSABLE even on cancellation so IME/touches are never hijacked.
                val restored = updateWindowLayout(focusable = false)
                Log.i(TAG, "Catch Clipboard: restored FLAG_NOT_FOCUSABLE ok=$restored")
            }
        }
    }

    // ---- Global Drag-Out (DRAG_FLAG_GLOBAL | DRAG_FLAG_GLOBAL_URI_READ) ----

    private fun beginGlobalDragOut(item: StashItem) {
        val frame = root ?: return
        val clip = buildClipDataForItem(item)
        if (clip == null) {
            playHaptic(Touch.REJECT)
            showBanner("FILE MISSING")
            return
        }
        val shadow = PillDragShadowBuilder(frame, item)
        selfDraggingOut = true
        val flags = View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ
        val started = try {
            frame.startDragAndDrop(clip, shadow, null, flags)
        } catch (e: Exception) {
            Log.e(TAG, "startDragAndDrop failed: ${e.message}", e)
            false
        }
        if (started) {
            playHaptic(Touch.PRESS)
            // Collapse tray immediately so the target app beneath is completely unobstructed.
            state.trayOpen = false
            updateWindowLayout(focusable = false)
            selfDragFailsafeJob?.cancel()
            selfDragFailsafeJob = uiScope.launch {
                delay(SELF_DRAG_FAILSAFE_MS)
                if (selfDraggingOut) {
                    selfDraggingOut = false
                    state.dragState = dragMachine.reset()
                    updateWindowLayout(focusable = false)
                    Log.w(TAG, "Self drag-out failsafe reset after timeout")
                }
            }
            Log.i(TAG, "Started global drag-out kind=${item.kind} id=${item.id}")
        } else {
            selfDraggingOut = false
            playHaptic(Touch.REJECT)
            Log.w(TAG, "startDragAndDrop returned false for id=${item.id}")
        }
    }

    private fun buildClipDataForItem(item: StashItem): ClipData? = when (item.kind) {
        StashKind.TEXT, StashKind.URL -> ClipData.newPlainText("Dot Pill", item.content)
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
            FileProvider.getUriForFile(
                serviceContext,
                "${serviceContext.packageName}.pill.fileprovider",
                file,
            )
        } catch (e: Exception) {
            Log.e(TAG, "FileProvider URI error: ${e.message}", e)
            null
        }
    }

    // ---- Window LayoutParams ----

    private fun buildLayoutParams(focusable: Boolean): WindowManager.LayoutParams {
        val d = serviceContext.resources.displayMetrics.density
        val (wDp, hDp) = when {
            state.dragState == PillDragState.DRAG_ACTIVE ||
                state.dragState == PillDragState.DRAG_HOVER ||
                state.dragState == PillDragState.DRAG_EXITED ||
                state.dragState == PillDragState.DROPPED -> DROP_WINDOW_WIDTH_DP to DROP_WINDOW_HEIGHT_DP
            state.trayOpen -> TRAY_WINDOW_WIDTH_DP to trayHeightDp(currentCount)
            currentCount > 0 -> REST_WITH_COUNT_WIDTH_DP to REST_HEIGHT_DP
            else -> REST_WIDTH_DP to REST_HEIGHT_DP
        }
        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        var flags = baseFlags
        if (!focusable) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (state.trayOpen && !focusable) {
            flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        }

        val wPx = (wDp * d).roundToInt()
        val hPx = (hDp * d).roundToInt()
        val baseY = computeAnchorTopPx(d)

        return WindowManager.LayoutParams(
            wPx,
            hPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = baseY
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
            title = WINDOW_TITLE
        }
    }

    /** Aligns the Pill cleanly around the center display cutout (Nothing Phone (4a) punch-hole). */
    private fun computeAnchorTopPx(density: Float): Int {
        val userOffset = (currentConfig.yOffsetDp * density).roundToInt()
        val restingHalf = ((REST_HEIGHT_DP * density) / 2f).roundToInt()
        if (Build.VERSION.SDK_INT >= 30) {
            val cutout = wm.currentWindowMetrics.windowInsets.displayCutout
            val topRect = cutout?.boundingRectTop
            if (topRect != null && !topRect.isEmpty) {
                val centerY = (topRect.top + topRect.bottom) / 2
                return (centerY - restingHalf + userOffset).coerceAtLeast((2 * density).roundToInt())
            }
        }
        return ((DEFAULT_TOP_DP * density).roundToInt() + userOffset).coerceAtLeast((2 * density).roundToInt())
    }

    private fun trayHeightDp(itemCount: Int): Int {
        val estimated = if (itemCount == 0) 172 else (112 + itemCount.coerceAtMost(4) * 96)
        return estimated.coerceIn(172, TRAY_MAX_HEIGHT_DP)
    }

    private fun updateWindowLayout(focusable: Boolean): Boolean {
        val frame = root ?: return false
        val lp = buildLayoutParams(focusable = focusable)
        return try {
            wm.updateViewLayout(frame, lp)
            true
        } catch (e: Exception) {
            Log.w(TAG, "updateViewLayout failed: ${e.message}")
            false
        }
    }

    // ---- Feedback & Haptics ----

    private fun showBanner(message: String) {
        bannerJob?.cancel()
        state.statusBanner = message
        bannerJob = uiScope.launch {
            delay(1400)
            if (state.statusBanner == message) state.statusBanner = null
        }
    }

    private fun playHaptic(t: Touch) {
        val v = root ?: return
        Haptics.play(v, t)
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
        playHaptic(Touch.TICK)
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
        playHaptic(Touch.CONFIRM)
    }

    private fun vibrator(): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= 31) {
            serviceContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            serviceContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    } catch (_: Exception) {
        null
    }

    companion object {
        const val TAG = PillStashRepository.TAG
        const val WINDOW_TITLE = "Dot Pill"
        private const val FOCUS_TIMEOUT_MS = 150L
        private const val SELF_DRAG_FAILSAFE_MS = 20_000L
        private const val DEFAULT_TOP_DP = 10
        private const val REST_WIDTH_DP = 112
        private const val REST_WITH_COUNT_WIDTH_DP = 136
        private const val REST_HEIGHT_DP = 32
        private const val DROP_WINDOW_WIDTH_DP = 276
        private const val DROP_WINDOW_HEIGHT_DP = 78
        private const val TRAY_WINDOW_WIDTH_DP = 336
        private const val TRAY_MAX_HEIGHT_DP = 448
    }
}

/**
 * Root view for the Dot Pill overlay window.
 * Forwards `onWindowFocusChanged(true)` for Android 10–16 clipboard catching and
 * `MotionEvent.ACTION_OUTSIDE` for collapsing the expanded tray without stealing focus.
 */
private class PillOverlayFrame(
    context: Context,
    private val onFocusGained: () -> Unit,
    private val onOutsideTouch: () -> Unit,
) : FrameLayout(context) {
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) {
            onFocusGained()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_OUTSIDE) {
            onOutsideTouch()
            return true
        }
        return super.onTouchEvent(event)
    }
}

/** Compact Nothing-styled obsidian + red drag shadow for global drag-out. */
private class PillDragShadowBuilder(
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

        val dotRadius = 3.5f * density
        canvas.drawCircle(16f * density, heightPx / 2f, dotRadius, dotPaint)

        val label = item.displayName.replace('\n', ' ').take(20)
        val fm = textPaint.fontMetrics
        val baseline = heightPx / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, 28f * density, baseline, textPaint)
    }
}
