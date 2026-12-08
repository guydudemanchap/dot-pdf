package app.dottools.chamber

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.SurfaceTexture
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.rememberUpdatedState
import app.dottools.ui.PrivateField
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.dottools.ui.Body
import app.dottools.ui.DotButton
import app.dottools.ui.DotSlider
import app.dottools.ui.GeistFamily
import app.dottools.ui.Hairline
import app.dottools.ui.HoldButton
import app.dottools.ui.IconTap
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.ScreenHeader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.FileOutputStream

/** Outlives a screen just long enough to close what it had open. */
private val Closers = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private fun isText(item: Chamber.Item): Boolean =
    item.mime.startsWith("text/") || item.mime in setOf("application/json", "application/xml") ||
        item.name.substringAfterLast('.', "").lowercase() in setOf("txt", "md", "csv", "json", "log", "xml")

/**
 * Items shown inside the chamber. Photos and videos swipe from one to the next; a tap hides
 * everything but the picture. Nothing is handed to another app unless it is moved out.
 */
@Composable
internal fun Viewer(list: List<Chamber.Item>, startId: String, onBack: () -> Unit, onShrink: (Chamber.Item) -> Unit = {}) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val (said, say) = rememberSaid()
    val start = list.indexOfFirst { it.id == startId }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = start) { list.size }
    val item = list[pager.currentPage.coerceIn(0, list.lastIndex)]
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        Chamber.away = false
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { Chamber.export(item, uri) }
            say(if (ok) "Copied out." else "Couldn't save there.")
        }
    }
    val media = item.isMedia()

    // The viewer turns with the phone, so photos and videos can go sideways. The rest of the
    // app stays upright: the compass and level are made for it.
    val activity = androidx.activity.compose.LocalActivity.current
    DisposableEffect(activity) {
        if (activity == null) return@DisposableEffect onDispose { }
        val before = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
        onDispose { activity.requestedOrientation = before }
    }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Sideways on a photo or video goes full screen; a tap brings the controls back.
    LaunchedEffect(landscape) { chrome = !(landscape && media) }
    val full = landscape && media && !chrome
    DisposableEffect(activity, full) {
        val bars = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (full) {
            bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (full) bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    val sideBars = WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)

    Column(
        Modifier
            .fillMaxSize()
            .background(if (media) Color.Black else p.bg)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
    ) {
        AnimatedVisibility(chrome || !media, enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().windowInsetsPadding(sideBars).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTap(Icons.Back, "Back", onClick = onBack)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Label(item.name, color = p.fg, size = 12.sp)
                    Label(if (item.kind == Chamber.Kind.NOTE) dayText(item.added) else "${sizeText(item.size)} · ${dayText(item.added)}", size = 10.sp)
                }
                if (list.size > 1) Num("${pager.currentPage + 1}/${list.size}", 16.sp, color = p.muted)
            }
        }
        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            userScrollEnabled = !zoomed && list.size > 1,
            key = { list[it].id },
            beyondViewportPageCount = 1,
        ) { page ->
            val entry = list[page]
            val settled = pager.settledPage == page
            Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
                when {
                    entry.kind == Chamber.Kind.PHOTO -> PhotoPane(entry, onTap = { chrome = !chrome }, onZoom = { z -> if (settled) zoomed = z })
                    entry.kind == Chamber.Kind.VIDEO -> if (settled) PlayerPane(entry, video = true, controls = chrome, onTap = { chrome = !chrome }) else Poster(entry)
                    entry.kind == Chamber.Kind.AUDIO || entry.mime.startsWith("audio/") -> PlayerPane(entry, video = false)
                    entry.mime == "application/pdf" && Build.VERSION.SDK_INT >= 30 -> PdfPane(entry)
                    isText(entry) -> TextPane(entry)
                    else -> Column(
                        Modifier.padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(Icons.Doc, null, tint = p.muted, modifier = Modifier.size(40.dp))
                        Label(sizeText(entry.size), color = p.fg)
                        Body("Move it out to open it.", color = p.muted, size = 14.sp)
                    }
                }
            }
        }
        if (said != null) Label(said, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = p.accent)
        AnimatedVisibility(chrome || !media, enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // A video can also be made smaller, next to moving it out and deleting it.
                val canShrink = item.kind == Chamber.Kind.VIDEO && Shrink.available
                DotButton("Move out", Modifier.weight(1f), icon = if (canShrink) null else Icons.OpenOut) {
                    Chamber.away = true
                    exporter.launch(item.name)
                }
                if (canShrink) DotButton("Shrink", Modifier.weight(0.9f)) { onShrink(item) }
                HoldButton("Hold to delete", Modifier.weight(if (canShrink) 1.5f else 1f)) {
                    val gone = item
                    scope.launch {
                        withContext(Dispatchers.IO) { Chamber.delete(gone) }
                        if (list.size <= 1) onBack()
                    }
                }
            }
        }
    }
}

/** A video's first frame with a play mark, while it isn't the one on screen. */
@Composable
private fun Poster(item: Chamber.Item) {
    val thumb = rememberThumb(item)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        thumb?.let { Image(it, item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        Box(Modifier.size(72.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Play, "Play", tint = Color.White, modifier = Modifier.size(30.dp))
        }
    }
}

/**
 * A photo that pinches and double-taps to zoom. One finger on an unzoomed photo is left alone,
 * so the swipe to the next one still works; once zoomed, one finger moves around the photo.
 */
@Composable
private fun PhotoPane(item: Chamber.Item, onTap: () -> Unit, onZoom: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val small = rememberThumb(item)
    val full by produceState<ImageBitmap?>(null, item.id) {
        value = withContext(Dispatchers.IO) { Chamber.picture(item)?.asImageBitmap() }
    }
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    val tap by rememberUpdatedState(onTap)
    val zoom by rememberUpdatedState(onZoom)
    LaunchedEffect(scale > 1f) { zoom(scale > 1f) }
    DisposableEffect(item.id) { onDispose { zoom(false) } }
    val shown = full ?: small
    if (shown == null) {
        Label("OPENING", color = p.muted)
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        fun clamp(o: Offset, s: Float): Offset {
            val rx = w * (s - 1f) / 2f
            val ry = h * (s - 1f) / 2f
            return Offset(o.x.coerceIn(-rx, rx), o.y.coerceIn(-ry, ry))
        }
        Image(
            shown, item.name,
            Modifier
                .fillMaxSize()
                .pointerInput(item.id) {
                    detectTapGestures(
                        onTap = { tap() },
                        onDoubleTap = { at ->
                            if (scale > 1f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.5f
                                offset = clamp(Offset((w / 2f - at.x) * 1.5f, (h / 2f - at.y) * 1.5f), 2.5f)
                            }
                        },
                    )
                }
                .pointerInput(item.id) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val ev = awaitPointerEvent()
                            val fingers = ev.changes.count { it.pressed }
                            if (fingers >= 2) {
                                scale = (scale * ev.calculateZoom()).coerceIn(1f, 6f)
                                offset = clamp(offset + ev.calculatePan(), scale)
                                ev.changes.forEach { it.consume() }
                            } else if (scale > 1.01f) {
                                offset = clamp(offset + ev.calculatePan(), scale)
                                ev.changes.forEach { it.consume() }
                            }
                        } while (ev.changes.any { it.pressed })
                        if (scale < 1.01f) {
                            scale = 1f
                            offset = Offset.Zero
                        }
                    }
                }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            contentScale = ContentScale.Fit,
        )
    }
}

/** Plays a sealed video or sound file straight from its sealed pieces; no readable copy is made. */
@Composable
private fun PlayerPane(item: Chamber.Item, video: Boolean, controls: Boolean = true, onTap: () -> Unit = {}) {
    val p = LocalPalette.current
    var ready by remember(item.id) { mutableStateOf(false) }
    var failed by remember(item.id) { mutableStateOf(false) }
    var playing by remember(item.id) { mutableStateOf(false) }
    var position by remember(item.id) { mutableIntStateOf(0) }
    var duration by remember(item.id) { mutableIntStateOf(item.durationMs.toInt()) }
    var shape by remember(item.id) {
        val turned = item.rotation % 180 != 0
        val w = if (turned) item.height else item.width
        val h = if (turned) item.width else item.height
        mutableFloatStateOf(if (w > 0 && h > 0) w.toFloat() / h else 16f / 9f)
    }
    val player = remember(item.id) { MediaPlayer() }

    DisposableEffect(item.id) {
        var source: SealSource? = null
        try {
            val opened = SealSource(Chamber.open(item))
            source = opened
            player.setDataSource(opened)
            player.setOnPreparedListener { mp ->
                ready = true
                duration = mp.duration
                if (mp.videoWidth > 0 && mp.videoHeight > 0) shape = mp.videoWidth.toFloat() / mp.videoHeight
                mp.start()
                playing = true
            }
            player.setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) shape = w.toFloat() / h }
            player.setOnCompletionListener {
                playing = false
                position = duration
            }
            player.setOnErrorListener { _, _, _ ->
                failed = true
                playing = false
                true
            }
            player.prepareAsync()
        } catch (_: Exception) {
            failed = true
        }
        onDispose {
            try { player.release() } catch (_: Exception) { }
            try { source?.close() } catch (_: Exception) { }
        }
    }
    LaunchedEffect(playing) {
        while (playing) {
            try { position = player.currentPosition } catch (_: Exception) { }
            Chamber.touch()
            delay(200)
        }
    }

    fun toggle() {
        if (!ready || failed) return
        try {
            if (playing) {
                player.pause()
                playing = false
            } else {
                if (position >= duration - 200) player.seekTo(0)
                player.start()
                playing = true
            }
        } catch (_: Exception) {
            failed = true
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(item.id) {
                    detectTapGestures(onTap = { if (video) onTap() else toggle() }, onDoubleTap = { toggle() })
                },
            contentAlignment = Alignment.Center,
        ) {
            if (failed) {
                Body(
                    "Can't play this here. Move it out to play it.",
                    Modifier.padding(32.dp), color = p.muted, size = 14.sp,
                )
            } else {
                if (!video) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        Icon(Icons.Mic, null, tint = if (playing) p.accent else p.muted, modifier = Modifier.size(36.dp))
                        Num(clockText(position.toLong()), 44.sp)
                    }
                }
                if (video) {
                    AndroidView(
                        factory = { context ->
                            TextureView(context).apply {
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                        try { player.setSurface(Surface(st)) } catch (_: Exception) { }
                                    }

                                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                        try { player.setSurface(null) } catch (_: Exception) { }
                                        return true
                                    }

                                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                }
                            }
                        },
                        // Fits whichever way the phone is held, without stretching.
                        modifier = Modifier.aspectRatio(shape, matchHeightConstraintsFirst = shape < 0.7f),
                    )
                }
                if (!playing && video) {
                    // Paused or not started: a big play mark in the middle, tappable.
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f))
                            .clickable(enabled = ready) { toggle() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (ready) Icon(Icons.Play, null, tint = Color.White, modifier = Modifier.size(30.dp))
                        else Label("···", color = Color.White, size = 14.sp)
                    }
                }
            }
        }
        if (!failed && !video) {
            DotButton(if (playing) "Pause" else "Play", Modifier.fillMaxWidth().padding(horizontal = 16.dp), primary = !playing, icon = if (playing) Icons.Hold else Icons.Play) { toggle() }
            Spacer(Modifier.height(12.dp))
        }
        if (!failed && (controls || !video)) {
            val sideBars = WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)
            Row(Modifier.fillMaxWidth().windowInsetsPadding(sideBars).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (video) {
                    IconTap(if (playing) Icons.Hold else Icons.Play, if (playing) "Pause" else "Play") { toggle() }
                    Spacer(Modifier.width(14.dp))
                }
                Num(clockText(position.toLong()), 16.sp)
                Spacer(Modifier.weight(1f))
                Num(clockText(duration.toLong()), 16.sp, color = p.muted)
            }
            DotSlider(
                value = if (duration > 0) position.toFloat() / duration else 0f,
                onChange = { f ->
                    if (ready) {
                        position = (f * duration).toInt()
                        try { player.seekTo(position) } catch (_: Exception) { }
                    }
                },
                modifier = Modifier.windowInsetsPadding(sideBars).padding(horizontal = 16.dp),
                steps = 40,
                description = "Position in the recording",
            )
        }
    }
}

/**
 * A PDF opened from memory. Android's PDF drawer needs a real file handle, so the sealed file is
 * opened into a memory-only file that exists nowhere on storage and vanishes when this closes.
 */
@RequiresApi(30)
private class MemoryPdf(item: Chamber.Item) {
    private val pfd: ParcelFileDescriptor
    private val renderer: PdfRenderer
    private val lock = Mutex()
    val ratios: List<Float>

    init {
        val fd = Os.memfd_create("doc", 0)
        var handle: ParcelFileDescriptor? = null
        try {
            handle = ParcelFileDescriptor.dup(fd)
            FileOutputStream(fd).use { out -> Chamber.open(item).use { it.stream().copyTo(out, 64 * 1024) } }
            Os.lseek(handle.fileDescriptor, 0, OsConstants.SEEK_SET)
            pfd = handle
            renderer = PdfRenderer(handle)
        } catch (e: Throwable) {
            try { handle?.close() } catch (_: Exception) { }
            throw e
        }
        ratios = (0 until renderer.pageCount).map { i ->
            renderer.openPage(i).use { if (it.height > 0) it.width.toFloat() / it.height else 0.707f }
        }
    }

    suspend fun page(index: Int, widthPx: Int): Bitmap? = lock.withLock {
        withContext(Dispatchers.IO) {
            try {
                renderer.openPage(index).use { page ->
                    val w = widthPx.coerceIn(64, 2000)
                    val h = (w * page.height.toFloat() / page.width).toInt().coerceIn(64, 6000)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(AndroidColor.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

    suspend fun close() = lock.withLock {
        try { renderer.close() } catch (_: Exception) { }
        try { pfd.close() } catch (_: Exception) { }
    }
}

@RequiresApi(30)
@Composable
private fun PdfPane(item: Chamber.Item) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var problem by remember(item.id) { mutableStateOf<String?>(null) }
    var doc by remember(item.id) { mutableStateOf<MemoryPdf?>(null) }
    DisposableEffect(item.id) {
        val job = scope.launch {
            val opened = withContext(Dispatchers.IO) {
                try {
                    if (item.size > 200L * 1024 * 1024) null else MemoryPdf(item)
                } catch (_: Throwable) {
                    null
                }
            }
            if (opened == null) problem = "Can't show this PDF here. Move it out to read it."
            doc = opened
        }
        onDispose {
            job.cancel()
            val d = doc
            doc = null
            if (d != null) Closers.launch { d.close() }
        }
    }
    val d = doc
    when {
        problem != null -> Body(problem!!, Modifier.padding(32.dp), color = p.muted, size = 14.sp)
        d == null -> Label("OPENING", color = p.muted)
        else -> BoxWithConstraints(Modifier.fillMaxSize()) {
            val widthPx = constraints.maxWidth
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(d.ratios.size) { i ->
                    val bmp by produceState<ImageBitmap?>(null, d, i) { value = d.page(i, widthPx)?.asImageBitmap() }
                    Box(Modifier.fillMaxWidth().aspectRatio(d.ratios[i]).background(Color.White)) {
                        bmp?.let { Image(it, "Page ${i + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TextPane(item: Chamber.Item) {
    val p = LocalPalette.current
    val text by produceState<String?>(null, item.id) { value = withContext(Dispatchers.IO) { Chamber.text(item) } }
    val t = text
    if (t == null) {
        Label("OPENING", color = p.muted)
    } else {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Body(t, size = 15.sp)
        }
    }
}

// ---------------------------------------------------------------- notes

/** A note written and kept inside the chamber. It saves itself as you type; the keyboard learns none of it. */
@Composable
internal fun NoteEditor(id: String?, onBack: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var noteId by remember { mutableStateOf(id) }
    var text by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(id == null) }

    LaunchedEffect(Unit) {
        if (id != null) {
            val item = Chamber.items.value.firstOrNull { it.id == id }
            val got = if (item != null) withContext(Dispatchers.IO) { Chamber.text(item) } else ""
            text = got
            saved = got
            loaded = true
        }
    }
    // One save at a time, so a new note is never written twice.
    val saving = remember { Mutex() }
    suspend fun flush() {
        saving.withLock {
            val now = text
            if (!loaded || now == saved) return
            val current = noteId
            noteId = withContext(Dispatchers.IO) { Chamber.saveNote(current, now) }
            saved = now
        }
    }
    // Saved a moment after each pause in typing, so locking in a hurry loses almost nothing.
    LaunchedEffect(text, loaded) {
        if (!loaded || text == saved) return@LaunchedEffect
        Chamber.touch()
        delay(700)
        flush()
    }
    fun finish() {
        scope.launch {
            flush()
            onBack()
        }
    }
    BackHandler { finish() }

    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenHeader("NOTE", onBack = { finish() })
        if (loaded) {
            PrivateField(
                text, { text = it },
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                hint = "Write here",
                caps = false,
                multiLine = true,
                sizeSp = 17f,
                maxLength = 200_000,
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        Hairline()
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotButton("Done", Modifier.weight(1f), primary = true) { finish() }
            if (noteId != null) {
                HoldButton("Hold to delete", Modifier.weight(1f)) {
                    scope.launch {
                        saving.withLock {
                            val current = noteId
                            text = ""
                            saved = ""
                            noteId = null
                            withContext(Dispatchers.IO) { Chamber.saveNote(current, "") }
                        }
                        onBack()
                    }
                }
            }
        }
    }
}

/** A short line that clears itself after a few seconds. */
@Composable
internal fun rememberSaid(): Pair<String?, (String?) -> Unit> {
    var said by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(said) {
        if (said != null) {
            delay(3500)
            said = null
        }
    }
    return said to { said = it }
}
