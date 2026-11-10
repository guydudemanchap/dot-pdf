package app.dotpdf.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.dotpdf.DotApplication
import app.dotpdf.data.Look
import app.dotpdf.data.PageTone
import app.dotpdf.edit.DraftInk
import app.dotpdf.edit.EditSession
import app.dotpdf.edit.InkColors
import app.dotpdf.edit.InkEdit
import app.dotpdf.edit.MarkerColors
import app.dotpdf.edit.StampEdit
import app.dotpdf.edit.TextEdit
import app.dotpdf.edit.Tool
import app.dotpdf.edit.newId
import app.dotpdf.pdf.Glyph
import app.dotpdf.pdf.LockedPdfException
import app.dotpdf.pdf.NormRect
import app.dotpdf.pdf.PageCache
import app.dotpdf.pdf.PageLink
import app.dotpdf.pdf.PageSpec
import app.dotpdf.pdf.PdfOps
import app.dotpdf.pdf.PdfView
import app.dotpdf.pdf.SearchHit
import app.dotpdf.pdf.TextLayer
import app.dotpdf.pdf.newSpecId
import app.dotpdf.ui.BarAction
import app.dotpdf.ui.BtnShape
import app.dotpdf.ui.ConfirmDialog
import app.dotpdf.ui.Dot
import app.dotpdf.ui.DotButton
import app.dotpdf.ui.DotDialog
import app.dotpdf.ui.DotField
import app.dotpdf.ui.DotIcons
import app.dotpdf.ui.DotType
import app.dotpdf.ui.DotsText
import app.dotpdf.ui.GlyphProgress
import app.dotpdf.ui.Hairline
import app.dotpdf.ui.IconTap
import app.dotpdf.ui.Label
import app.dotpdf.ui.SheetOverlay
import app.dotpdf.ui.Toaster
import app.dotpdf.util.Haptics
import app.dotpdf.util.PageImages
import app.dotpdf.util.Speaker
import app.dotpdf.util.VolumeKeys
import app.dotpdf.util.copyUriTo
import app.dotpdf.util.printPdf
import app.dotpdf.util.pad2
import app.dotpdf.util.shareFile
import app.dotpdf.util.sizeText
import app.dotpdf.util.stripPdf
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Sheet { NONE, FIND, INDEX, MORE, FORM, SIGNATURES }
private enum class PasswordPurpose { UNLOCK, LOCK }

/** Selected text on one page: letters [start]..[end] of [glyphs]. */
private data class TextSel(val page: Int, val glyphs: List<Glyph>, val start: Int, val end: Int)
private enum class Markup { HIGHLIGHT, UNDERLINE, STRIKE }

private data class TextDraft(val page: Int, val x: Float, val y: Float, val text: String, val existingId: Long?, val sizeLevel: Int)

private val PenWidths = floatArrayOf(0.0025f, 0.004f, 0.007f)
private val MarkerWidths = floatArrayOf(0.018f, 0.026f, 0.036f)
private val TextSizes = floatArrayOf(0.022f, 0.03f, 0.045f)

@Composable
fun ReaderScreen(id: String, onBack: () -> Unit, onOpenDoc: (String) -> Unit, setBusy: (String?) -> Unit) {
    val context = LocalContext.current
    val lib = DotApplication.library
    val prefs = DotApplication.prefs
    val scope = rememberCoroutineScope()
    val docs by lib.docs.collectAsState()
    val entry = docs.firstOrNull { it.id == id }
    if (entry == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val file = remember(id) { lib.file(id) }

    // ---------------------------------------------------------------- document
    var version by remember { mutableIntStateOf(0) }
    var view by remember { mutableStateOf<PdfView?>(null) }
    var locked by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var hasForm by remember { mutableStateOf(false) }
    var links by remember { mutableStateOf<Map<Int, List<PageLink>>>(emptyMap()) }

    LaunchedEffect(version) {
        val old = view
        view = null
        old?.close()
        locked = false
        loadError = null
        try {
            view = withContext(Dispatchers.IO) { PdfView.open(file) }
        } catch (_: LockedPdfException) {
            locked = true
        } catch (_: Exception) {
            loadError = "This file couldn’t be opened. It may be damaged or not really a PDF."
        }
        if (view != null) hasForm = withContext(Dispatchers.IO) { PdfOps.hasForm(file) }
        if (view != null) {
            links = withContext(Dispatchers.IO) {
                try { PDDocument.load(file).use { TextLayer.links(it) } } catch (_: Exception) { emptyMap() }
            }
        }
    }
    val latestView by rememberUpdatedState(view)

    // Letters with positions, read lazily per page for selecting text.
    var sel by remember { mutableStateOf<TextSel?>(null) }
    val glyphCache = remember { HashMap<Int, List<Glyph>>() }
    val textDoc = remember { arrayOfNulls<PDDocument>(1) }
    val textLock = remember { Mutex() }
    LaunchedEffect(version) {
        sel = null
        textLock.withLock {
            glyphCache.clear()
            val d = textDoc[0]
            textDoc[0] = null
            withContext(Dispatchers.IO) { try { d?.close() } catch (_: Exception) { } }
        }
    }
    suspend fun glyphsFor(page: Int): List<Glyph> = textLock.withLock {
        glyphCache[page] ?: withContext(Dispatchers.IO) {
            try {
                val doc = textDoc[0] ?: PDDocument.load(file).also { textDoc[0] = it }
                TextLayer.glyphs(doc, page)
            } catch (_: Exception) {
                emptyList()
            }
        }.also { glyphCache[page] = it }
    }

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = entry.lastPage.coerceAtLeast(0))
    val pageCount = view?.pageCount ?: entry.pages
    val current by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val probe = info.viewportStartOffset + (info.viewportEndOffset - info.viewportStartOffset) * 0.35f
            info.visibleItemsInfo.lastOrNull { it.offset <= probe }?.index ?: listState.firstVisibleItemIndex
        }
    }
    val hostView = LocalView.current
    val firstPage = remember { booleanArrayOf(true) }
    var scrubbing by remember { mutableStateOf(false) }
    LaunchedEffect(current) {
        // A light detent each time a page passes, like a dial clicking round.
        if (firstPage[0]) firstPage[0] = false else if (!scrubbing) Haptics.tick(hostView)
        delay(600)
        lib.setLastPage(id, current)
    }

    // ---------------------------------------------------------------- reading settings
    val night = Look.style.tone == PageTone.NIGHT
    var keepOn by remember { mutableStateOf(prefs.getBoolean("keepOn", false)) }
    DisposableEffect(keepOn) {
        hostView.keepScreenOn = keepOn
        onDispose { hostView.keepScreenOn = false }
    }
    var barsVisible by remember { mutableStateOf(true) }
    var scale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }

    // ---------------------------------------------------------------- editing
    val edits = remember { EditSession() }
    var tool by remember { mutableStateOf(Tool.NONE) }
    var inkColor by remember { mutableIntStateOf(prefs.getInt("inkColor", InkColors[0])) }
    var markerColor by remember { mutableIntStateOf(prefs.getInt("markerColor", MarkerColors[0])) }
    var sizeLevel by remember { mutableIntStateOf(prefs.getInt("sizeLevel", 1).coerceIn(0, 2)) }
    fun pickTool(t: Tool) {
        tool = t
        if (t == Tool.PEN || t == Tool.MARKER || t == Tool.TEXT) prefs.edit().putString("lastTool", t.name).apply()
    }
    fun lastTool(): Tool = try { Tool.valueOf(prefs.getString("lastTool", "PEN") ?: "PEN") } catch (_: Exception) { Tool.PEN }
    var draft by remember { mutableStateOf<DraftInk?>(null) }
    val eraseFresh = remember { booleanArrayOf(false) }

    // ---------------------------------------------------------------- sheets and dialogs
    var sheet by remember { mutableStateOf(Sheet.NONE) }
    var indexTab by remember { mutableStateOf(IndexTab.PAGES) }
    var pageMenu by remember { mutableStateOf<Int?>(null) }
    var pendingLink by remember { mutableStateOf<String?>(null) }
    var showPages by remember { mutableStateOf(false) }
    var showPad by remember { mutableStateOf(false) }
    var goTo by remember { mutableStateOf(false) }
    var textDraft by remember { mutableStateOf<TextDraft?>(null) }
    var askLeave by remember { mutableStateOf(false) }
    var askRestore by remember { mutableStateOf(false) }
    var passwordFor by remember { mutableStateOf<PasswordPurpose?>(null) }
    var lockedCopy by remember { mutableStateOf<File?>(null) }
    var pendingExport by remember { mutableStateOf<File?>(null) }

    // ---------------------------------------------------------------- search
    val results = remember { mutableStateListOf<SearchHit>() }
    val hits = remember { mutableStateMapOf<Int, List<NormRect>>() }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searchProgress by remember { mutableIntStateOf(0) }
    var searchJob by remember { mutableStateOf<Job?>(null) }

    // ---------------------------------------------------------------- read aloud
    val speaker = remember { Speaker(context) }
    var readingPage by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            speaker.shutdown()
            latestView?.close()
            try { textDoc[0]?.close() } catch (_: Exception) { }
            textDoc[0] = null
        }
    }

    // ---------------------------------------------------------------- volume keys
    // Only while plainly reading: not with a sheet open, a tool in hand, or the voice reading aloud.
    val keysScroll = rememberUpdatedState(
        Look.style.volumeKeys && sheet == Sheet.NONE && tool == Tool.NONE && readingPage == null && !showPages && !showPad,
    )
    DisposableEffect(Unit) {
        val mine: (Int) -> Boolean = { step ->
            if (keysScroll.value) {
                val screen = listState.layoutInfo.viewportSize.height.toFloat()
                scope.launch { listState.animateScrollBy(screen * 0.85f * step / scale.coerceAtLeast(1f)) }
                true
            } else {
                false
            }
        }
        VolumeKeys.handler = mine
        onDispose { if (VolumeKeys.handler === mine) VolumeKeys.handler = null }
    }

    // ---------------------------------------------------------------- actions
    fun jumpTo(page: Int) {
        val target = page.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        scope.launch { listState.scrollToItem(target) }
    }

    suspend fun saveEdits(): Boolean {
        if (!edits.dirty) return true
        setBusy("Saving")
        var synced = false
        val ok = try {
            val out = lib.tempFile("edit")
            withContext(Dispatchers.IO) { PdfOps.applyEdits(context, file, edits.items.toList(), out) }
            synced = lib.replaceContent(id, out)
            true
        } catch (e: Exception) {
            Haptics.reject(hostView)
            Toaster.show("Couldn’t save the changes: ${e.message ?: "unknown error"}")
            false
        }
        if (ok) {
            edits.clear()
            tool = Tool.NONE
            PageCache.clear()
            version++
            Haptics.saved(hostView)
            Toaster.show(if (synced) "Saved, and your file on the phone is updated too." else "Saved. You can restore the original from More.")
        }
        setBusy(null)
        return ok
    }

    fun stopReading() {
        readingPage = null
        speaker.stop()
    }

    fun readPage(page: Int) {
        if (page >= pageCount) {
            stopReading()
            Toaster.show("Finished reading.")
            return
        }
        readingPage = page
        jumpTo(page)
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                try { PDDocument.load(file).use { PdfOps.pageText(it, page) } } catch (_: Exception) { "" }
            }
            if (readingPage != page) return@launch
            if (text.isBlank()) {
                readPage(page + 1)
                return@launch
            }
            speaker.speak(text) { if (readingPage == page) readPage(page + 1) }
        }
    }

    fun runSearch() {
        val q = query.trim()
        searchJob?.cancel()
        results.clear()
        hits.clear()
        searchProgress = 0
        if (q.isEmpty()) return
        searching = true
        searchJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    PDDocument.load(file).use { doc ->
                        val total = doc.numberOfPages
                        for (i in 0 until total) {
                            ensureActive()
                            val hit = try { PdfOps.searchPage(doc, i, q) } catch (_: Exception) { null }
                            withContext(Dispatchers.Main) {
                                searchProgress = i + 1
                                if (hit != null) {
                                    results.add(hit)
                                    hits[i] = hit.rects
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toaster.show("Search stopped. This PDF couldn’t be read as text.")
            } finally {
                searching = false
            }
        }
    }

    fun requestBack() {
        when {
            showPad -> showPad = false
            pageMenu != null -> pageMenu = null
            sheet != Sheet.NONE -> sheet = Sheet.NONE
            sel != null -> sel = null
            edits.dirty -> askLeave = true
            tool != Tool.NONE -> tool = Tool.NONE
            else -> { stopReading(); onBack() }
        }
    }
    BackHandler(enabled = !showPages) { requestBack() }

    fun placeStamp(path: String) {
        val v = view ?: return
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        val iw = opts.outWidth.coerceAtLeast(1).toFloat()
        val ih = opts.outHeight.coerceAtLeast(1).toFloat()
        val ps = v.sizes.getOrNull(current) ?: return
        val w = 0.34f
        val h = (w * ps.width * ih / iw / ps.height).coerceIn(0.03f, 0.7f)
        edits.add(StampEdit(newId(), current, 0.5f - w / 2f, 0.5f - h / 2f, w, h, path))
        tool = Tool.SIGN
        Toaster.show("Drag it into place. The orange corner resizes it.")
    }

    // ---------------------------------------------------------------- page actions (apply at once, undo from the toast)
    fun remapMarks(specs: List<PageSpec>) {
        lib.update(id) { e ->
            e.copy(marks = e.marks.mapNotNull { m ->
                val at = specs.indexOfFirst { it.src == m.page && !it.blank }
                if (at >= 0) m.copy(page = at) else null
            }.sortedBy { it.page })
        }
    }

    fun pageOp(message: String, busy: String, build: (List<PageSpec>) -> List<PageSpec>) {
        scope.launch {
            if (!saveEdits()) return@launch
            val v = view ?: return@launch
            val specs = build((0 until v.pageCount).map { PageSpec(it) })
            if (specs.isEmpty()) return@launch
            setBusy(busy)
            try {
                val backup = lib.tempFile("undo")
                val marksBefore = lib.get(id)?.marks ?: emptyList()
                val out = lib.tempFile("pages")
                withContext(Dispatchers.IO) {
                    file.copyTo(backup, overwrite = true)
                    PdfOps.rebuild(file, specs, out)
                }
                lib.replaceContent(id, out)
                remapMarks(specs)
                PageCache.clear()
                version++
                Haptics.confirm(hostView)
                Toaster.show(message, "Undo") {
                    scope.launch {
                        setBusy("Undoing")
                        try {
                            val back = lib.tempFile("redo")
                            withContext(Dispatchers.IO) { backup.copyTo(back, overwrite = true) }
                            lib.replaceContent(id, back)
                            lib.update(id) { it.copy(marks = marksBefore) }
                            PageCache.clear()
                            version++
                        } catch (_: Exception) {
                            Toaster.show("Couldn’t undo that.")
                        }
                        setBusy(null)
                    }
                }
            } catch (_: Exception) {
                Haptics.reject(hostView)
                Toaster.show("Couldn’t change the pages.")
            }
            setBusy(null)
        }
    }

    fun extractPages(specs: List<PageSpec>) {
        scope.launch {
            if (!saveEdits()) return@launch
            setBusy("Extracting")
            try {
                val out = lib.tempFile("extract")
                withContext(Dispatchers.IO) { PdfOps.rebuild(file, specs, out) }
                val label = if (specs.size == 1) "page ${specs[0].src + 1}" else "${specs.size} pages"
                lib.addFile(out, "${stripPdf(entry.name)} ($label)")
                Haptics.confirm(hostView)
                Toaster.show("Saved $label as a new PDF in your library.")
            } catch (_: Exception) {
                Toaster.show("Couldn’t extract those pages.")
            }
            setBusy(null)
        }
    }

    fun pageImages(pages: List<Int>, toPhotos: Boolean) {
        val v = view ?: return
        if (pages.isEmpty()) return
        scope.launch {
            setBusy(if (pages.size == 1) "Making the image" else "Making ${pages.size} images")
            try {
                val files = PageImages.render(context, v, pages, entry.name)
                if (toPhotos && Build.VERSION.SDK_INT >= 29) {
                    val n = PageImages.saveToPhotos(context, files)
                    Haptics.confirm(hostView)
                    Toaster.show(if (n == 1) "Saved to Photos › Dot PDF." else "Saved $n images to Photos › Dot PDF.")
                } else {
                    PageImages.share(context, files)
                }
            } catch (_: Exception) {
                Toaster.show("Couldn’t make images of those pages.")
            }
            setBusy(null)
        }
    }

    // ---------------------------------------------------------------- selected text
    fun selectedText(): String {
        val s0 = sel ?: return ""
        return TextLayer.text(s0.glyphs, s0.start, s0.end)
    }

    fun copySelection() {
        val text = selectedText()
        if (text.isEmpty()) return
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Dot PDF", text))
        Haptics.confirm(hostView)
        if (Build.VERSION.SDK_INT < 33) Toaster.show("Copied.")
        sel = null
    }

    fun shareSelection() {
        val text = selectedText()
        if (text.isEmpty()) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, "Share text").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        sel = null
    }

    fun markupSelection(kind: Markup) {
        val s0 = sel ?: return
        val v = view ?: return
        val ratio = v.sizes.getOrNull(s0.page)?.ratio ?: 0.707f
        val rects = TextLayer.lineRects(s0.glyphs, s0.start, s0.end)
        val list = rects.map { r ->
            val lineH = r.b - r.t
            when (kind) {
                Markup.HIGHLIGHT -> {
                    // Marker width is a fraction of page width; the line height is a fraction of page height.
                    val width = lineH / ratio
                    val half = width / 2f
                    val y = (r.t + r.b) / 2f
                    val x1 = r.l + half
                    val x2 = (r.r - half).coerceAtLeast(x1)
                    InkEdit(newId(), s0.page, listOf(Offset(x1, y), Offset(x2, y)), markerColor, width, marker = true)
                }
                Markup.UNDERLINE, Markup.STRIKE -> {
                    val width = (lineH / ratio * 0.075f).coerceAtLeast(0.0016f)
                    val y = r.t + lineH * (if (kind == Markup.UNDERLINE) 0.86f else 0.55f)
                    InkEdit(newId(), s0.page, listOf(Offset(r.l, y), Offset(r.r, y)), inkColor, width, marker = false)
                }
            }
        }
        edits.addAll(list)
        Haptics.confirm(hostView)
        sel = null
        barsVisible = true
    }

    // Saving a working copy elsewhere
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val src = pendingExport
        pendingExport = null
        if (uri != null && src != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
                }
                Toaster.show("Saved to your files.")
            } catch (_: Exception) {
                Toaster.show("Couldn’t save there. Try another folder.")
            }
        }
    }
    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            try {
                val dir = File(context.filesDir, "images").apply { mkdirs() }
                val dest = File(dir, "img_${System.currentTimeMillis()}")
                withContext(Dispatchers.IO) { copyUriTo(context, uri, dest) }
                placeStamp(dest.path)
            } catch (_: Exception) {
                Toaster.show("That photo couldn’t be added.")
            }
        }
    }
    val appendLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val specs = pendingAppendSpecs
        if (uri != null && specs != null) scope.launch {
            setBusy("Adding pages")
            try {
                val ordered = lib.tempFile("ordered")
                val extra = lib.tempFile("extra")
                val merged = lib.tempFile("merged")
                withContext(Dispatchers.IO) {
                    PdfOps.rebuild(file, specs, ordered)
                    copyUriTo(context, uri, extra)
                    PdfOps.merge(listOf(ordered, extra), merged)
                    ordered.delete(); extra.delete()
                }
                lib.replaceContent(id, merged)
                PageCache.clear()
                version++
                Toaster.show("Pages added to the end.")
            } catch (_: Exception) {
                Toaster.show("Couldn’t add that PDF. If it’s locked, unlock it first.")
            }
            setBusy(null)
        }
    }

    // ---------------------------------------------------------------- layout
    val density = LocalDensity.current
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val drawing = tool == Tool.PEN || tool == Tool.MARKER || tool == Tool.ERASER
    val marked = entry.marks.any { it.page == current }
    val selRects = remember(sel) { sel?.let { TextLayer.lineRects(it.glyphs, it.start, it.end) } ?: emptyList() }

    Box(Modifier.fillMaxSize().background(Dot.Bg)) {
        val v = view
        when {
            locked -> CenterMessage(
                "This PDF is locked",
                "Enter its password to open it. Dot PDF then keeps an unlocked copy on this phone.",
                "Enter password",
            ) { passwordFor = PasswordPurpose.UNLOCK }
            loadError != null -> CenterMessage("Can’t open this file", loadError ?: "", "Back") { onBack() }
            v == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Label("Opening") }
            else -> BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (drawing) Modifier else Modifier.pointerInput(Unit) {
                            // Two fingers zoom; one finger pans sideways while zoomed.
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                do {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val pressed = ev.changes.count { it.pressed }
                                    if (pressed >= 2) {
                                        scale = (scale * ev.calculateZoom()).coerceIn(1f, 4f)
                                        val maxPan = (scale - 1f) * size.width / 2f
                                        panX = (panX + ev.calculatePan().x).coerceIn(-maxPan, maxPan)
                                        ev.changes.forEach { it.consume() }
                                    } else if (pressed == 1 && scale > 1.01f) {
                                        val maxPan = (scale - 1f) * size.width / 2f
                                        panX = (panX + ev.calculatePan().x).coerceIn(-maxPan, maxPan)
                                    }
                                } while (ev.changes.any { it.pressed })
                                if (scale < 1.04f) {
                                    scale = 1f
                                    panX = 0f
                                }
                            }
                        },
                    ),
            ) {
                val sidePad = 12.dp
                val baseWidth = with(density) { (maxWidth - sidePad * 2).roundToPx() }.coerceAtLeast(120)
                val bucket = when {
                    scale > 2.4f -> 3
                    scale > 1.4f -> 2
                    else -> 1
                }
                val renderWidth = (baseWidth * bucket).coerceAtMost(3200)
                val zoomRoom = with(density) { (constraints.maxHeight * (1f - 1f / scale)).toDp() }
                val callbacks = PageCallbacks(
                    onTap = onTap@{ page, x, y ->
                        if (tool != Tool.NONE) return@onTap
                        if (sel != null) {
                            sel = null
                            return@onTap
                        }
                        val pad = 0.012f
                        val hit = links[page]?.firstOrNull { l ->
                            x >= l.rect.l - pad && x <= l.rect.r + pad && y >= l.rect.t - pad && y <= l.rect.b + pad
                        }
                        val target = hit?.page
                        val url = hit?.url
                        when {
                            target != null -> {
                                val from = current
                                Haptics.segment(hostView)
                                jumpTo(target)
                                Toaster.show("Jumped to page ${target + 1}.", "Back to ${from + 1}") { jumpTo(from) }
                            }
                            url != null -> {
                                Haptics.tap(hostView)
                                pendingLink = url
                            }
                            else -> barsVisible = !barsVisible
                        }
                    },
                    onLongPress = { page, x, y ->
                        if (tool == Tool.NONE) {
                            Haptics.press(hostView)
                            scope.launch {
                                val gl = glyphsFor(page)
                                val i = TextLayer.nearest(gl, x, y, 0.02f)
                                if (i == null) {
                                    sel = null
                                    pageMenu = page
                                } else {
                                    val w = TextLayer.word(gl, i)
                                    sel = TextSel(page, gl, w.first, w.last)
                                    barsVisible = true
                                }
                            }
                        }
                    },
                    onHandleDrag = { page, which, x, y ->
                        val s0 = sel
                        if (s0 != null && s0.page == page && s0.glyphs.isNotEmpty()) {
                            val i = TextLayer.closest(s0.glyphs, x, y)
                            val ns = if (which == 0) minOf(i, s0.end) else s0.start
                            val ne = if (which == 1) maxOf(i, s0.start) else s0.end
                            if (ns != s0.start || ne != s0.end) {
                                sel = s0.copy(start = ns, end = ne)
                                Haptics.handle(hostView)
                            }
                        }
                    },
                    onHandleEnd = { },
                    onSelectionTap = { sel = null },
                    onDoubleTap = {
                        if (scale > 1.2f) {
                            scale = 1f
                            panX = 0f
                        } else {
                            scale = 2f
                        }
                    },
                    onPlaceText = { page, x, y -> textDraft = TextDraft(page, x, y, "", null, sizeLevel) },
                    onEditText = { eid ->
                        val e = edits.items.firstOrNull { it.id == eid } as? TextEdit
                        if (e != null) {
                            val level = TextSizes.indexOfFirst { abs(it - e.size) < 0.001f }.coerceAtLeast(0)
                            textDraft = TextDraft(e.page, e.x, e.y, e.text, e.id, level)
                        }
                    },
                    onCommitInk = { page, pts ->
                        val marker = tool == Tool.MARKER
                        edits.add(
                            InkEdit(
                                newId(), page, pts,
                                color = if (marker) markerColor else inkColor,
                                width = if (marker) MarkerWidths[sizeLevel] else PenWidths[sizeLevel],
                                marker = marker,
                            ),
                        )
                    },
                    onEraseAt = { page, p, start ->
                        if (start) eraseFresh[0] = true
                        val ps = v.sizes.getOrNull(page)
                        val rx = 0.025f
                        val ry = if (ps != null) rx * ps.ratio else rx
                        val ids = edits.items.filter { e ->
                            e is InkEdit && e.page == page && nearInk(e.points, p, rx + e.width / 2f, ry + e.width / 2f * (ps?.ratio ?: 1f))
                        }.map { it.id }.toSet()
                        if (ids.isNotEmpty()) {
                            if (eraseFresh[0]) {
                                edits.checkpoint()
                                eraseFresh[0] = false
                            }
                            edits.removeSilently(ids)
                        }
                    },
                    onScrollBy = { dy -> listState.dispatchRawDelta(dy) },
                    onMoveStart = { edits.checkpoint() },
                    onMove = { eid, dx, dy ->
                        when (val e = edits.items.firstOrNull { it.id == eid }) {
                            is TextEdit -> edits.update(e.copy(x = (e.x + dx).coerceIn(-0.1f, 0.98f), y = (e.y + dy).coerceIn(-0.05f, 0.98f)))
                            is StampEdit -> edits.update(e.copy(x = (e.x + dx).coerceIn(-0.2f, 0.98f), y = (e.y + dy).coerceIn(-0.1f, 0.98f)))
                            else -> Unit
                        }
                    },
                    onResize = { eid, dw ->
                        val e = edits.items.firstOrNull { it.id == eid } as? StampEdit
                        if (e != null) {
                            val nw = (e.w + dw).coerceIn(0.05f, 1f)
                            edits.update(e.copy(w = nw, h = e.h * nw / e.w))
                        }
                    },
                    onDelete = { eid -> edits.remove(eid) },
                    setDraft = { draft = it },
                )
                val style = InkStyle(
                    color = if (tool == Tool.MARKER) markerColor else inkColor,
                    width = if (tool == Tool.MARKER) MarkerWidths[sizeLevel] else PenWidths[sizeLevel],
                    marker = tool == Tool.MARKER,
                )
                LazyColumn(
                    state = listState,
                    userScrollEnabled = !drawing,
                    contentPadding = PaddingValues(
                        start = sidePad, end = sidePad,
                        top = topInset + 68.dp,
                        bottom = bottomInset + 128.dp + zoomRoom,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = panX
                            transformOrigin = TransformOrigin(0.5f, 0f)
                        },
                ) {
                    items(count = v.pageCount, key = { it }) { index ->
                        PageItem(
                            view = v,
                            index = index,
                            renderWidth = renderWidth,
                            baseWidth = baseWidth,
                            version = version,
                            night = night,
                            pageEdits = edits.items.filter { it.page == index },
                            draft = draft,
                            draftStyle = style,
                            tool = tool,
                            hits = hits[index] ?: emptyList(),
                            links = links[index] ?: emptyList(),
                            selection = if (sel?.page == index) selRects else emptyList(),
                            marked = entry.marks.any { it.page == index },
                            isCurrent = index == current,
                            callbacks = callbacks,
                        )
                    }
                }
            }
        }

        // ---------------------------------------------------------------- top bar
        AnimatedVisibility(
            visible = barsVisible || tool != Tool.NONE || view == null,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Column(Modifier.fillMaxWidth().background(Dot.Bg.copy(alpha = 0.95f)).statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconTap(DotIcons.Back, "Back") { requestBack() }
                    Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (edits.dirty) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(Dot.Accent))
                                Spacer(Modifier.width(7.dp))
                            }
                            Text(stripPdf(entry.name), style = DotType.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Label(
                            when {
                                edits.dirty -> "Unsaved changes"
                                tool != Tool.NONE -> "Editing"
                                readingPage != null -> "Reading aloud"
                                else -> listOfNotNull(
                                    if (pageCount == 1) "1 page" else "$pageCount pages",
                                    sizeText(entry.size).ifEmpty { null },
                                ).joinToString(" · ")
                            },
                            color = if (edits.dirty) Dot.Accent else Dot.Muted,
                        )
                    }
                    if (tool != Tool.NONE || edits.dirty) {
                        IconTap(DotIcons.Undo, "Undo", enabled = edits.canUndo) { edits.undo() }
                        IconTap(DotIcons.Redo, "Redo", enabled = edits.canRedo) { edits.redo() }
                        DotButton("Save", primary = true, enabled = edits.dirty, onClick = { scope.launch { saveEdits() } })
                        Spacer(Modifier.width(6.dp))
                    } else if (view != null) {
                        IconTap(
                            if (marked) DotIcons.BookmarkOn else DotIcons.Bookmark,
                            if (marked) "Remove mark" else "Mark this page",
                            tint = if (marked) Dot.Accent else Dot.Fg,
                        ) {
                            val added = lib.toggleMark(id, current)
                            Haptics.toggle(hostView, added)
                            Toaster.show(if (added) "Page ${current + 1} marked. Find it in Pages › Marks." else "Mark removed.")
                        }
                    }
                }
                Hairline()
            }
        }

        // ---------------------------------------------------------------- bottom bar
        if (view != null) {
            AnimatedVisibility(
                visible = barsVisible || tool != Tool.NONE || sel != null,
                enter = fadeIn() + slideInVertically { it },
                exit = fadeOut() + slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Column(Modifier.fillMaxWidth().background(Dot.Bg.copy(alpha = 0.95f)).navigationBarsPadding()) {
                    Hairline()
                    val s0 = sel
                    if (s0 != null && tool == Tool.NONE) {
                        val words = TextLayer.wordCount(s0.glyphs, s0.start, s0.end)
                        Label(
                            if (words == 1) "1 word selected · drag the handles" else "$words words selected",
                            Modifier.align(Alignment.CenterHorizontally).padding(top = 9.dp),
                            color = Dot.Accent,
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            BarAction(DotIcons.Copy, "Copy") { copySelection() }
                            BarAction(DotIcons.Marker, "Highlight") { markupSelection(Markup.HIGHLIGHT) }
                            BarAction(DotIcons.Underline, "Underline") { markupSelection(Markup.UNDERLINE) }
                            BarAction(DotIcons.Strike, "Strike") { markupSelection(Markup.STRIKE) }
                            BarAction(DotIcons.Share, "Share") { shareSelection() }
                            BarAction(DotIcons.Close, "Done") { sel = null }
                        }
                    } else if (tool == Tool.NONE) {
                        GlyphProgress(
                            if (pageCount <= 1) 1f else (current + 1f) / pageCount,
                            Modifier.align(Alignment.CenterHorizontally).padding(top = 9.dp),
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BarAction(DotIcons.Search, "Find") { sheet = Sheet.FIND }
                            BarAction(DotIcons.Pages, "Pages") {
                                indexTab = IndexTab.PAGES
                                sheet = Sheet.INDEX
                            }
                            Row(
                                Modifier.clip(BtnShape).clickable { goTo = true }.padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.Bottom,
                            ) {
                                DotsText(pad2(current + 1), size = 26)
                                Spacer(Modifier.width(4.dp))
                                DotsText("/${pad2(pageCount)}", size = 15, color = Dot.Muted)
                            }
                            BarAction(DotIcons.Edit, "Edit") {
                                stopReading()
                                sel = null
                                pickTool(lastTool())
                                barsVisible = true
                            }
                            BarAction(DotIcons.More, "More") { sheet = Sheet.MORE }
                        }
                    } else {
                        MarkupOptions(
                            tool = tool,
                            inkColor = inkColor,
                            markerColor = markerColor,
                            sizeLevel = sizeLevel,
                            onInk = {
                                inkColor = it
                                prefs.edit().putInt("inkColor", it).apply()
                                Haptics.tap(hostView)
                            },
                            onMarker = {
                                markerColor = it
                                prefs.edit().putInt("markerColor", it).apply()
                                Haptics.tap(hostView)
                            },
                            onSize = {
                                sizeLevel = it
                                prefs.edit().putInt("sizeLevel", it).apply()
                                Haptics.tap(hostView)
                            },
                            onSignatures = { sheet = Sheet.SIGNATURES },
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            BarAction(DotIcons.Pen, "Pen", active = tool == Tool.PEN) { pickTool(Tool.PEN) }
                            BarAction(DotIcons.Marker, "Marker", active = tool == Tool.MARKER) { pickTool(Tool.MARKER) }
                            BarAction(DotIcons.Eraser, "Eraser", active = tool == Tool.ERASER) { pickTool(Tool.ERASER) }
                            BarAction(DotIcons.Text, "Text", active = tool == Tool.TEXT) { pickTool(Tool.TEXT) }
                            BarAction(DotIcons.Sign, "Sign", active = tool == Tool.SIGN) {
                                tool = Tool.SIGN
                                sheet = Sheet.SIGNATURES
                            }
                            BarAction(DotIcons.Check, "Done") { tool = Tool.NONE }
                        }
                    }
                }
            }
        }

        // Page number while the bars are hidden.
        if (!barsVisible && tool == Tool.NONE && view != null) {
            DotsText(
                "${pad2(current + 1)}/${pad2(pageCount)}",
                Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp),
                size = 13,
                color = Dot.Muted,
            )
        }

        // ---------------------------------------------------------------- scrubber
        // A dot rail on the right edge: press and slide to fly through pages, one detent per page.
        val vScrub = view
        if (vScrub != null && vScrub.pageCount > 2 && tool == Tool.NONE && sel == null &&
            (barsVisible || scrubbing || listState.isScrollInProgress)
        ) {
            var scrubPage by remember { mutableIntStateOf(-1) }
            val count = vScrub.pageCount
            val dots = count.coerceAtMost(28)
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(top = topInset + 76.dp, bottom = bottomInset + 140.dp)
                    .fillMaxHeight()
                    .width(30.dp)
                    .pointerInput(count) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            scrubbing = true
                            fun to(y: Float) {
                                val f = (y / size.height.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                val pg = (f * (count - 1)).roundToInt()
                                if (pg != scrubPage) {
                                    scrubPage = pg
                                    Haptics.segment(hostView)
                                    scope.launch { listState.scrollToItem(pg) }
                                }
                            }
                            to(down.position.y)
                            while (true) {
                                val ev = awaitPointerEvent()
                                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                to(c.position.y)
                                c.consume()
                            }
                            scrubbing = false
                            scrubPage = -1
                        }
                    },
            ) {
                Column(
                    Modifier.fillMaxHeight().align(Alignment.CenterEnd).padding(end = 9.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val lit = if (count <= 1) 0 else ((current.toFloat() / (count - 1)) * (dots - 1)).roundToInt()
                    for (d in 0 until dots) {
                        Box(
                            Modifier
                                .size(if (d == lit) 6.dp else 3.dp)
                                .clip(CircleShape)
                                .background(if (d == lit) Dot.Accent else Dot.Muted.copy(alpha = if (scrubbing) 0.9f else 0.5f)),
                        )
                    }
                }
            }
            if (scrubbing) {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 44.dp)
                        .clip(BtnShape)
                        .background(Dot.Raise)
                        .border(1.dp, Dot.Accent, BtnShape)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        DotsText(pad2(current + 1), size = 34)
                        Spacer(Modifier.width(4.dp))
                        DotsText("/${pad2(count)}", size = 16, color = Dot.Muted)
                    }
                }
            }
        }

        // ---------------------------------------------------------------- sheets
        SheetOverlay(visible = sheet == Sheet.FIND, onDismiss = { sheet = Sheet.NONE }) {
            FindSheet(
                query = query,
                onQueryChange = { query = it },
                onSearch = { runSearch() },
                results = results,
                searching = searching,
                progress = searchProgress,
                total = pageCount,
                onPick = { hit ->
                    sheet = Sheet.NONE
                    jumpTo(hit.page)
                },
                onClear = {
                    searchJob?.cancel()
                    query = ""
                    results.clear()
                    hits.clear()
                },
                onClose = { sheet = Sheet.NONE },
            )
        }
        val vv = view
        if (vv != null) {
            SheetOverlay(visible = sheet == Sheet.INDEX, onDismiss = { sheet = Sheet.NONE }) {
                IndexSheet(
                    view = vv, file = file, version = version, night = night, current = current,
                    marks = entry.marks, initialTab = indexTab, onTab = { indexTab = it },
                    onJump = { sheet = Sheet.NONE; jumpTo(it) },
                    onNote = { page, note -> lib.setMarkNote(id, page, note) },
                    onRemoveMark = { page -> lib.toggleMark(id, page) },
                    onOrganize = {
                        sheet = Sheet.NONE
                        scope.launch { if (saveEdits()) showPages = true }
                    },
                    onPageMenu = { page ->
                        sheet = Sheet.NONE
                        pageMenu = page
                    },
                    onClose = { sheet = Sheet.NONE },
                )
            }
        }
        SheetOverlay(visible = sheet == Sheet.MORE, onDismiss = { sheet = Sheet.NONE }) {
            MoreSheet(
                hasForm = hasForm,
                hasOriginal = entry.hasOriginal,
                reading = readingPage != null,
                tone = Look.style.tone,
                keepOn = keepOn,
                onForm = {
                    scope.launch { if (saveEdits()) sheet = Sheet.FORM }
                },
                onPages = {
                    sheet = Sheet.NONE
                    scope.launch { if (saveEdits()) showPages = true }
                },
                onRead = {
                    sheet = Sheet.NONE
                    if (readingPage != null) stopReading() else readPage(current)
                },
                onTone = { t -> Look.update { it.copy(tone = t) } },
                onKeepOn = {
                    keepOn = it
                    prefs.edit().putBoolean("keepOn", it).apply()
                },
                onFocus = {
                    sheet = Sheet.NONE
                    barsVisible = false
                    Toaster.show("Tap a page to bring the bars back.")
                },
                onCompress = {
                    sheet = Sheet.NONE
                    scope.launch {
                        if (!saveEdits()) return@launch
                        setBusy("Compressing")
                        try {
                            val out = lib.tempFile("small")
                            val changed = withContext(Dispatchers.IO) { PdfOps.compress(file, out) }
                            val before = file.length()
                            val after = out.length()
                            if (changed == 0 || after >= before * 0.95) {
                                out.delete()
                                Toaster.show("This PDF is already about as small as it gets.")
                            } else {
                                lib.addFile(out, stripPdf(entry.name) + " (compressed)")
                                Toaster.show("Saved a smaller copy: ${sizeText(before)} → ${sizeText(after)}. It’s in your library.")
                            }
                        } catch (_: Exception) {
                            Toaster.show("Couldn’t compress this PDF.")
                        }
                        setBusy(null)
                    }
                },
                onLock = {
                    sheet = Sheet.NONE
                    scope.launch { if (saveEdits()) passwordFor = PasswordPurpose.LOCK }
                },
                onShare = {
                    sheet = Sheet.NONE
                    scope.launch { if (saveEdits()) shareFile(context, file, entry.name) }
                },
                onExport = {
                    sheet = Sheet.NONE
                    scope.launch {
                        if (saveEdits()) {
                            pendingExport = file
                            exportLauncher.launch(entry.name)
                        }
                    }
                },
                onPrint = {
                    sheet = Sheet.NONE
                    scope.launch {
                        if (saveEdits() && !printPdf(context, file, entry.name)) Toaster.show("Printing isn’t available on this phone.")
                    }
                },
                onRestore = {
                    sheet = Sheet.NONE
                    askRestore = true
                },
                onClose = { sheet = Sheet.NONE },
            )
        }

        // ---------------------------------------------------------------- one page
        val vMenu = view
        SheetOverlay(visible = pageMenu != null && vMenu != null, onDismiss = { pageMenu = null }) {
            val pg = pageMenu
            if (pg != null && vMenu != null && pg < vMenu.pageCount) {
                PageActionsSheet(
                    view = vMenu,
                    page = pg,
                    version = version,
                    night = night,
                    onRotate = {
                        pageMenu = null
                        pageOp("Page ${pg + 1} rotated.", "Rotating") { base -> base.map { if (it.src == pg) it.copy(rotate = 90) else it } }
                    },
                    onDuplicate = {
                        pageMenu = null
                        pageOp("Page ${pg + 1} duplicated.", "Copying") { base ->
                            base.flatMap { if (it.src == pg) listOf(it, it.copy(id = newSpecId())) else listOf(it) }
                        }
                    },
                    onBlank = {
                        pageMenu = null
                        pageOp("Blank page added after ${pg + 1}.", "Adding a page") { base ->
                            base.flatMap { if (it.src == pg) listOf(it, PageSpec(pg, blank = true, id = newSpecId())) else listOf(it) }
                        }
                    },
                    onExtract = {
                        pageMenu = null
                        extractPages(listOf(PageSpec(pg)))
                    },
                    onShareImage = {
                        pageMenu = null
                        pageImages(listOf(pg), toPhotos = false)
                    },
                    onSaveImage = if (PageImages.canSaveToPhotos) ({
                        pageMenu = null
                        pageImages(listOf(pg), toPhotos = true)
                    }) else null,
                    onDelete = {
                        pageMenu = null
                        pageOp("Page ${pg + 1} deleted.", "Deleting") { base -> base.filter { it.src != pg } }
                    },
                    onClose = { pageMenu = null },
                )
            }
        }
        SheetOverlay(visible = sheet == Sheet.FORM, onDismiss = { sheet = Sheet.NONE }) {
            FormSheet(
                file = file,
                version = version,
                onSave = { values, flatten ->
                    scope.launch {
                        setBusy("Saving form")
                        try {
                            val out = lib.tempFile("form")
                            val failed = withContext(Dispatchers.IO) { PdfOps.writeForm(file, values, flatten, out) }
                            lib.replaceContent(id, out)
                            PageCache.clear()
                            version++
                            sheet = Sheet.NONE
                            Toaster.show(if (failed.isEmpty()) "Form saved." else "Saved, but these fields couldn’t be filled: ${failed.joinToString()}")
                        } catch (e: Exception) {
                            Toaster.show("The form couldn’t be saved. ${e.message ?: ""}")
                        }
                        setBusy(null)
                    }
                },
                onClose = { sheet = Sheet.NONE },
            )
        }
        SheetOverlay(visible = sheet == Sheet.SIGNATURES, onDismiss = { sheet = Sheet.NONE }) {
            SignaturesSheet(
                dir = lib.signatureDir,
                onPick = { path ->
                    sheet = Sheet.NONE
                    placeStamp(path)
                },
                onNew = {
                    sheet = Sheet.NONE
                    showPad = true
                },
                onPhoto = {
                    sheet = Sheet.NONE
                    photoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onClose = { sheet = Sheet.NONE },
            )
        }

        // ---------------------------------------------------------------- full-screen tools
        if (showPad) {
            SignaturePad(
                dir = lib.signatureDir,
                onCancel = { showPad = false },
                onSaved = { path ->
                    showPad = false
                    placeStamp(path)
                },
            )
        }
        if (showPages && vv != null) {
            key(version) {
                PagesScreen(
                    view = vv,
                    version = version,
                    night = night,
                    onClose = { showPages = false },
                    onApply = { specs ->
                        scope.launch {
                            setBusy("Saving pages")
                            try {
                                val out = lib.tempFile("pages")
                                withContext(Dispatchers.IO) { PdfOps.rebuild(file, specs, out) }
                                lib.replaceContent(id, out)
                                // Keep marks on the pages they were on.
                                remapMarks(specs)
                                PageCache.clear()
                                version++
                                showPages = false
                                Haptics.saved(hostView)
                                Toaster.show("Pages saved.")
                            } catch (_: Exception) {
                                Toaster.show("Couldn’t save the page changes.")
                            }
                            setBusy(null)
                        }
                    },
                    onExtract = { specs ->
                        scope.launch {
                            setBusy("Extracting")
                            try {
                                val out = lib.tempFile("extract")
                                withContext(Dispatchers.IO) { PdfOps.rebuild(file, specs, out) }
                                val label = if (specs.size == 1) "page ${specs[0].src + 1}" else "${specs.size} pages"
                                lib.addFile(out, "${stripPdf(entry.name)} ($label)")
                                Toaster.show("Saved $label as a new PDF in your library.")
                            } catch (_: Exception) {
                                Toaster.show("Couldn’t extract those pages.")
                            }
                            setBusy(null)
                        }
                    },
                    onAddPdf = { specs ->
                        pendingAppendSpecs = specs
                        appendLauncher.launch(arrayOf("application/pdf"))
                    },
                    onShareImages = { pages -> pageImages(pages, toPhotos = false) },
                )
            }
        }

        // ---------------------------------------------------------------- dialogs
        if (goTo) {
            var text by remember { mutableStateOf("") }
            DotDialog(
                title = "Go to page",
                onDismiss = { goTo = false },
                content = {
                    DotField(
                        text, { text = it.filter { c -> c.isDigit() }.take(5) }, Modifier.fillMaxWidth(),
                        placeholder = "1 to $pageCount", keyboardType = KeyboardType.Number,
                        onDone = {
                            text.toIntOrNull()?.let { jumpTo(it - 1) }
                            goTo = false
                        },
                    )
                },
                actions = {
                    DotButton("Cancel", onClick = { goTo = false })
                    DotButton("Go", primary = true, enabled = text.isNotEmpty(), onClick = {
                        text.toIntOrNull()?.let { jumpTo(it - 1) }
                        goTo = false
                    })
                },
            )
        }

        textDraft?.let { d ->
            var text by remember(d) { mutableStateOf(d.text) }
            var level by remember(d) { mutableIntStateOf(d.sizeLevel) }
            DotDialog(
                title = if (d.existingId == null) "Add text" else "Edit text",
                onDismiss = { textDraft = null },
                content = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        DotField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = "Type here", singleLine = false)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Small", "Medium", "Large").forEachIndexed { i, label ->
                                DotButton(label, primary = level == i, onClick = { level = i })
                            }
                        }
                    }
                },
                actions = {
                    if (d.existingId != null) {
                        DotButton("Delete", onClick = {
                            edits.remove(d.existingId)
                            textDraft = null
                        })
                    }
                    DotButton("Cancel", onClick = { textDraft = null })
                    DotButton(if (d.existingId == null) "Place" else "Update", primary = true, enabled = text.isNotBlank(), onClick = {
                        if (d.existingId == null) {
                            edits.add(TextEdit(newId(), d.page, d.x, d.y, text.trimEnd(), TextSizes[level], inkColor))
                        } else {
                            val e = edits.items.firstOrNull { it.id == d.existingId } as? TextEdit
                            if (e != null) {
                                edits.checkpoint()
                                edits.update(e.copy(text = text.trimEnd(), size = TextSizes[level]))
                            }
                        }
                        sizeLevel = level
                        textDraft = null
                    })
                },
            )
        }

        pendingLink?.let { url ->
            DotDialog(
                title = "Open link",
                onDismiss = { pendingLink = null },
                content = { Text(url, style = DotType.body, maxLines = 4, overflow = TextOverflow.Ellipsis) },
                actions = {
                    DotButton("Copy", onClick = {
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Link", url))
                        pendingLink = null
                        if (Build.VERSION.SDK_INT < 33) Toaster.show("Link copied.")
                    })
                    DotButton("Open", primary = true, onClick = {
                        pendingLink = null
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {
                            Toaster.show("No app on this phone can open that link.")
                        }
                    })
                },
            )
        }

        if (askLeave) {
            DotDialog(
                title = "Unsaved changes",
                onDismiss = { askLeave = false },
                content = { Text("Save your edits to this PDF before leaving?", style = DotType.body) },
                actions = {
                    DotButton("Discard", onClick = {
                        askLeave = false
                        edits.clear()
                        tool = Tool.NONE
                    })
                    DotButton("Save", primary = true, onClick = {
                        askLeave = false
                        scope.launch { saveEdits() }
                    })
                },
            )
        }

        if (askRestore) {
            ConfirmDialog(
                title = "Restore original",
                message = "Put back the PDF exactly as it was before your first saved edit? Every saved change is removed.",
                confirm = "Restore",
                danger = true,
                onDismiss = { askRestore = false },
                onConfirm = {
                    askRestore = false
                    scope.launch {
                        setBusy("Restoring")
                        val synced = lib.restoreOriginal(id)
                        PageCache.clear()
                        version++
                        setBusy(null)
                        Haptics.confirm(hostView)
                        Toaster.show(if (synced) "Original restored, here and in your files." else "Original restored.")
                    }
                },
            )
        }

        passwordFor?.let { purpose ->
            var pw by remember(purpose) { mutableStateOf("") }
            var pw2 by remember(purpose) { mutableStateOf("") }
            val lockMode = purpose == PasswordPurpose.LOCK
            val valid = if (lockMode) pw.length >= 4 && pw == pw2 else pw.isNotEmpty()
            fun submit() {
                if (!valid) return
                passwordFor = null
                scope.launch {
                    if (lockMode) {
                        setBusy("Locking")
                        try {
                            val out = File(lib.workDir, stripPdf(entry.name) + " (locked).pdf")
                            withContext(Dispatchers.IO) { PdfOps.protect(file, pw, out) }
                            lockedCopy = out
                        } catch (_: Exception) {
                            Toaster.show("Couldn’t lock this PDF.")
                        }
                    } else {
                        setBusy("Unlocking")
                        try {
                            val out = lib.tempFile("unlocked")
                            withContext(Dispatchers.IO) { PdfOps.decrypt(file, pw, out) }
                            lib.replaceUnlocked(id, out)
                            PageCache.clear()
                            version++
                        } catch (_: InvalidPasswordException) {
                            Toaster.show("Wrong password. Try again.")
                            passwordFor = PasswordPurpose.UNLOCK
                        } catch (_: Exception) {
                            Toaster.show("Couldn’t unlock this PDF.")
                        }
                    }
                    setBusy(null)
                }
            }
            DotDialog(
                title = if (lockMode) "Lock with password" else "Password",
                onDismiss = { passwordFor = null },
                content = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (lockMode) Text("Anyone opening the copy will need this password. Your copy here stays unlocked.", style = DotType.small)
                        DotField(pw, { pw = it }, Modifier.fillMaxWidth(), placeholder = "Password", password = true, onDone = { if (!lockMode) submit() })
                        if (lockMode) {
                            DotField(pw2, { pw2 = it }, Modifier.fillMaxWidth(), placeholder = "Type it again", password = true, onDone = { submit() })
                            if (pw.isNotEmpty() && pw.length < 4) Label("Use at least 4 characters", color = Dot.Accent)
                            else if (pw2.isNotEmpty() && pw != pw2) Label("The two passwords don’t match", color = Dot.Accent)
                        }
                    }
                },
                actions = {
                    DotButton("Cancel", onClick = { passwordFor = null })
                    DotButton(if (lockMode) "Lock" else "Open", primary = true, enabled = valid, onClick = { submit() })
                },
            )
        }

        lockedCopy?.let { copy ->
            DotDialog(
                title = "Locked copy ready",
                onDismiss = { lockedCopy = null },
                content = { Text("Send it, or save it somewhere on your phone. It opens only with the password.", style = DotType.body) },
                actions = {
                    DotButton("Share", onClick = {
                        lockedCopy = null
                        shareFile(context, copy, copy.name)
                    })
                    DotButton("Save to Files", primary = true, onClick = {
                        lockedCopy = null
                        pendingExport = copy
                        exportLauncher.launch(copy.name)
                    })
                },
            )
        }
    }
}

/** Holds the page order chosen in Organize while the file picker is open. */
private var pendingAppendSpecs: List<PageSpec>? = null

@Composable
private fun MarkupOptions(
    tool: Tool,
    inkColor: Int,
    markerColor: Int,
    sizeLevel: Int,
    onInk: (Int) -> Unit,
    onMarker: (Int) -> Unit,
    onSize: (Int) -> Unit,
    onSignatures: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (tool) {
            Tool.PEN, Tool.TEXT, Tool.MARKER -> {
                val colors = if (tool == Tool.MARKER) MarkerColors else InkColors
                val selected = if (tool == Tool.MARKER) markerColor else inkColor
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (c in colors) {
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .border(2.dp, if (c == selected) Dot.Accent else Dot.Line, CircleShape)
                                .padding(4.dp)
                                .clip(CircleShape)
                                .background(Color(c))
                                .clickable { if (tool == Tool.MARKER) onMarker(c) else onInk(c) },
                        )
                    }
                }
                if (tool != Tool.TEXT) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        for (i in 0..2) {
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(BtnShape)
                                    .border(1.dp, if (i == sizeLevel) Dot.Accent else Dot.Line, BtnShape)
                                    .clickable { onSize(i) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.size((4 + i * 4).dp).clip(CircleShape).background(if (i == sizeLevel) Dot.Accent else Dot.Fg))
                            }
                        }
                    }
                } else {
                    Label("Tap the page to add text")
                }
            }
            Tool.ERASER -> Text("Swipe over pen or marker ink to erase it.", style = DotType.small)
            Tool.SIGN -> {
                Text("Drag to move. Orange corner resizes.", style = DotType.small, modifier = Modifier.weight(1f))
                DotButton("Add", icon = DotIcons.Plus, onClick = onSignatures)
            }
            Tool.NONE -> Unit
        }
    }
}

@Composable
private fun CenterMessage(title: String, body: String, action: String, onAction: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = DotType.heading)
            Text(body, style = DotType.small)
            DotButton(action, primary = true, onClick = onAction)
        }
    }
}

/** True if [p] is within the ellipse (rx, ry) of any point or segment of the stroke. */
private fun nearInk(points: List<Offset>, p: Offset, rx: Float, ry: Float): Boolean {
    if (points.isEmpty() || rx <= 0f || ry <= 0f) return false
    val qx = p.x / rx
    val qy = p.y / ry
    if (points.size == 1) {
        val dx = points[0].x / rx - qx
        val dy = points[0].y / ry - qy
        return dx * dx + dy * dy <= 1f
    }
    for (i in 1 until points.size) {
        val ax = points[i - 1].x / rx
        val ay = points[i - 1].y / ry
        val bx = points[i].x / rx
        val by = points[i].y / ry
        val abx = bx - ax
        val aby = by - ay
        val len2 = abx * abx + aby * aby
        val t = if (len2 <= 0f) 0f else (((qx - ax) * abx + (qy - ay) * aby) / len2).coerceIn(0f, 1f)
        val dx = ax + abx * t - qx
        val dy = ay + aby * t - qy
        if (dx * dx + dy * dy <= 1f) return true
    }
    return false
}
