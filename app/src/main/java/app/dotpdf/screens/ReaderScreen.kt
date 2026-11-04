package app.dotpdf.screens

import android.graphics.BitmapFactory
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
import app.dotpdf.edit.DraftInk
import app.dotpdf.edit.EditSession
import app.dotpdf.edit.InkColors
import app.dotpdf.edit.InkEdit
import app.dotpdf.edit.MarkerColors
import app.dotpdf.edit.StampEdit
import app.dotpdf.edit.TextEdit
import app.dotpdf.edit.Tool
import app.dotpdf.edit.newId
import app.dotpdf.pdf.LockedPdfException
import app.dotpdf.pdf.NormRect
import app.dotpdf.pdf.PageCache
import app.dotpdf.pdf.PageSpec
import app.dotpdf.pdf.PdfOps
import app.dotpdf.pdf.PdfView
import app.dotpdf.pdf.SearchHit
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
import app.dotpdf.util.Speaker
import app.dotpdf.util.copyUriTo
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
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

private enum class Sheet { NONE, FIND, INDEX, MORE, FORM, SIGNATURES }
private enum class PasswordPurpose { UNLOCK, LOCK }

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
    }
    val latestView by rememberUpdatedState(view)

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = entry.lastPage.coerceAtLeast(0))
    val pageCount = view?.pageCount ?: entry.pages
    val current by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val probe = info.viewportStartOffset + (info.viewportEndOffset - info.viewportStartOffset) * 0.35f
            info.visibleItemsInfo.lastOrNull { it.offset <= probe }?.index ?: listState.firstVisibleItemIndex
        }
    }
    LaunchedEffect(current) {
        delay(600)
        lib.setLastPage(id, current)
    }

    // ---------------------------------------------------------------- reading settings
    var night by remember { mutableStateOf(prefs.getBoolean("night", true)) }
    var keepOn by remember { mutableStateOf(prefs.getBoolean("keepOn", false)) }
    val hostView = LocalView.current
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
    var inkColor by remember { mutableIntStateOf(InkColors[0]) }
    var markerColor by remember { mutableIntStateOf(MarkerColors[0]) }
    var sizeLevel by remember { mutableIntStateOf(1) }
    var draft by remember { mutableStateOf<DraftInk?>(null) }
    val eraseFresh = remember { booleanArrayOf(false) }

    // ---------------------------------------------------------------- sheets and dialogs
    var sheet by remember { mutableStateOf(Sheet.NONE) }
    var indexTab by remember { mutableStateOf(IndexTab.CONTENTS) }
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
        }
    }

    // ---------------------------------------------------------------- actions
    fun jumpTo(page: Int) {
        val target = page.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        scope.launch { listState.scrollToItem(target) }
    }

    suspend fun saveEdits(): Boolean {
        if (!edits.dirty) return true
        setBusy("Saving")
        val ok = try {
            val out = lib.tempFile("edit")
            withContext(Dispatchers.IO) { PdfOps.applyEdits(context, file, edits.items.toList(), out) }
            lib.replaceContent(id, out)
            true
        } catch (e: Exception) {
            Toaster.show("Couldn’t save the changes: ${e.message ?: "unknown error"}")
            false
        }
        if (ok) {
            edits.clear()
            tool = Tool.NONE
            PageCache.clear()
            version++
            Toaster.show("Saved. You can restore the original from More.")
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
            sheet != Sheet.NONE -> sheet = Sheet.NONE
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
                    onTap = { if (tool == Tool.NONE) barsVisible = !barsVisible },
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
                            e is InkEdit && e.page == page && e.points.any { q -> abs(q.x - p.x) < rx && abs(q.y - p.y) < ry }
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
                        Text(stripPdf(entry.name), style = DotType.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                            Toaster.show(if (added) "Page ${current + 1} marked. Find it in Index › Marks." else "Mark removed.")
                        }
                    }
                }
                Hairline()
            }
        }

        // ---------------------------------------------------------------- bottom bar
        if (view != null) {
            AnimatedVisibility(
                visible = barsVisible || tool != Tool.NONE,
                enter = fadeIn() + slideInVertically { it },
                exit = fadeOut() + slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Column(Modifier.fillMaxWidth().background(Dot.Bg.copy(alpha = 0.95f)).navigationBarsPadding()) {
                    Hairline()
                    if (tool == Tool.NONE) {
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
                            BarAction(DotIcons.Index, "Index") { sheet = Sheet.INDEX }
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
                                tool = Tool.PEN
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
                            onInk = { inkColor = it },
                            onMarker = { markerColor = it },
                            onSize = { sizeLevel = it },
                            onSignatures = { sheet = Sheet.SIGNATURES },
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            BarAction(DotIcons.Pen, "Pen", active = tool == Tool.PEN) { tool = Tool.PEN }
                            BarAction(DotIcons.Marker, "Marker", active = tool == Tool.MARKER) { tool = Tool.MARKER }
                            BarAction(DotIcons.Eraser, "Eraser", active = tool == Tool.ERASER) { tool = Tool.ERASER }
                            BarAction(DotIcons.Text, "Text", active = tool == Tool.TEXT) { tool = Tool.TEXT }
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
                    onClose = { sheet = Sheet.NONE },
                )
            }
        }
        SheetOverlay(visible = sheet == Sheet.MORE, onDismiss = { sheet = Sheet.NONE }) {
            MoreSheet(
                hasForm = hasForm,
                hasOriginal = entry.hasOriginal,
                reading = readingPage != null,
                night = night,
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
                onNight = {
                    night = it
                    prefs.edit().putBoolean("night", it).apply()
                },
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
                onRestore = {
                    sheet = Sheet.NONE
                    askRestore = true
                },
                onClose = { sheet = Sheet.NONE },
            )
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
                                lib.update(id) { e ->
                                    e.copy(marks = e.marks.mapNotNull { m ->
                                        val at = specs.indexOfFirst { it.src == m.page }
                                        if (at >= 0) m.copy(page = at) else null
                                    }.sortedBy { it.page })
                                }
                                PageCache.clear()
                                version++
                                showPages = false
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
                        lib.restoreOriginal(id)
                        PageCache.clear()
                        version++
                        setBusy(null)
                        Toaster.show("Original restored.")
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

@Suppress("unused")
private fun Offset.isNear(o: Offset, r: Float) = abs(x - o.x) < r && abs(y - o.y) < r
