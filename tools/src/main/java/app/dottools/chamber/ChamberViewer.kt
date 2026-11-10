package app.dottools.chamber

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

/** One item, shown inside the chamber. Nothing is handed to another app unless it is moved out. */
@Composable
internal fun Viewer(item: Chamber.Item, all: List<Chamber.Item>, onBack: () -> Unit, onGo: (String) -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val (said, say) = rememberSaid()
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        Chamber.away = false
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { Chamber.export(item, uri) }
            say(if (ok) "A readable copy is out. The sealed one is still here." else "It couldn't be written there. Try another place.")
        }
    }
    val media = item.kind == Chamber.Kind.PHOTO || item.kind == Chamber.Kind.VIDEO
    val row = if (media) all.filter { it.kind == Chamber.Kind.PHOTO || it.kind == Chamber.Kind.VIDEO } else emptyList()
    val at = row.indexOfFirst { it.id == item.id }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(item.name, onBack)
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
            when {
                item.kind == Chamber.Kind.PHOTO -> PhotoPane(item)
                item.kind == Chamber.Kind.VIDEO -> PlayerPane(item, video = true)
                item.mime.startsWith("audio/") -> PlayerPane(item, video = false)
                item.mime == "application/pdf" && Build.VERSION.SDK_INT >= 30 -> PdfPane(item)
                isText(item) -> TextPane(item)
                else -> Column(
                    Modifier.padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(Icons.Doc, null, tint = p.muted, modifier = Modifier.size(40.dp))
                    Label(sizeText(item.size), color = p.fg)
                    Body(
                        "Kept sealed. Dot Tools can show photos, videos, sound, PDFs and text itself. " +
                            "To open this in another app, move a copy out.",
                        color = p.muted, size = 14.sp,
                    )
                }
            }
        }
        if (said != null) Body(said, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = p.accent, size = 13.sp)
        Hairline()
        if (row.size > 1 && at >= 0) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTap(Icons.Back, "Previous") { onGo(row[(at - 1 + row.size) % row.size].id) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Label("${at + 1} OF ${row.size}", color = p.fg) }
                IconTap(Icons.Next, "Next") { onGo(row[(at + 1) % row.size].id) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            DotButton("Move out", Modifier.weight(1f), icon = Icons.OpenOut) {
                Chamber.away = true
                exporter.launch(item.name)
            }
            HoldButton("Hold to delete", Modifier.weight(1f)) {
                scope.launch {
                    withContext(Dispatchers.IO) { Chamber.delete(item) }
                    onBack()
                }
            }
        }
    }
}

@Composable
private fun PhotoPane(item: Chamber.Item) {
    val p = LocalPalette.current
    val small = rememberThumb(item)
    val full by produceState<ImageBitmap?>(null, item.id) {
        value = withContext(Dispatchers.IO) { Chamber.picture(item)?.asImageBitmap() }
    }
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    val shown = full ?: small
    if (shown == null) {
        Label("OPENING", color = p.muted)
        return
    }
    Image(
        shown, item.name,
        Modifier
            .fillMaxSize()
            .pointerInput(item.id) {
                detectTapGestures(onDoubleTap = {
                    if (scale > 1f) {
                        scale = 1f
                        offset = Offset.Zero
                    } else {
                        scale = 2.5f
                    }
                })
            }
            .pointerInput(item.id) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    val reach = Offset(size.width * (scale - 1f) / 2f, size.height * (scale - 1f) / 2f)
                    val moved = offset + pan
                    offset = Offset(moved.x.coerceIn(-reach.x, reach.x), moved.y.coerceIn(-reach.y, reach.y))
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

/** Plays a sealed video or sound file straight from its sealed pieces; no readable copy is made. */
@Composable
private fun PlayerPane(item: Chamber.Item, video: Boolean) {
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
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { toggle() },
            contentAlignment = Alignment.Center,
        ) {
            if (failed) {
                Body(
                    "This phone can't play that file here. Move a copy out to play it in another app.",
                    Modifier.padding(32.dp), color = p.muted, size = 14.sp,
                )
            } else {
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
                        modifier = Modifier.fillMaxWidth().aspectRatio(shape, matchHeightConstraintsFirst = shape < 0.7f),
                    )
                }
                if (!playing) {
                    Box(
                        Modifier.size(72.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (ready) Icon(Icons.Play, "Play", tint = Color.White, modifier = Modifier.size(30.dp))
                        else Label("···", color = Color.White, size = 14.sp)
                    }
                }
            }
        }
        if (!failed) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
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
                modifier = Modifier.padding(horizontal = 16.dp),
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
            if (opened == null) problem = "This PDF can't be shown here (it may be locked with its own password, or very large). Move a copy out to read it."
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

/** A note written and kept inside the chamber. It saves itself as you type. */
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
        BasicTextField(
            value = text,
            onValueChange = { if (loaded) text = it },
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
            textStyle = TextStyle(fontFamily = GeistFamily, fontSize = 17.sp, lineHeight = 25.sp, color = p.fg),
            cursorBrush = SolidColor(p.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
            decorationBox = { inner ->
                Box(Modifier.fillMaxSize()) {
                    if (text.isEmpty() && loaded) Body("Write here. The first line becomes its name.", color = p.muted, size = 17.sp)
                    inner()
                }
            },
        )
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
