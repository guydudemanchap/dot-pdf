package app.dotpdf.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import app.dotpdf.pdf.PageSpec
import app.dotpdf.pdf.PdfView
import app.dotpdf.pdf.newSpecId
import app.dotpdf.ui.BarAction
import app.dotpdf.ui.ConfirmDialog
import app.dotpdf.ui.Dot
import app.dotpdf.ui.DotButton
import app.dotpdf.ui.DotIcons
import app.dotpdf.ui.DotType
import app.dotpdf.ui.DotsText
import app.dotpdf.ui.Hairline
import app.dotpdf.ui.IconTap
import app.dotpdf.ui.Label
import app.dotpdf.ui.Press
import app.dotpdf.ui.Toaster
import app.dotpdf.ui.classifyPress
import app.dotpdf.util.Haptics
import app.dotpdf.util.pad2
import kotlinx.coroutines.launch

/**
 * Hold a page and drag it to reorder; tap pages to select them for the bar below.
 * Nothing is written until Save, and every change here can be undone from the toast.
 */
@Composable
fun PagesScreen(
    view: PdfView,
    version: Int,
    night: Boolean,
    onClose: () -> Unit,
    onApply: (List<PageSpec>) -> Unit,
    onExtract: (List<PageSpec>) -> Unit,
    onAddPdf: (List<PageSpec>) -> Unit,
    onShareImages: (List<Int>) -> Unit,
) {
    val hv = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val original = remember(view) { (0 until view.pageCount).map { PageSpec(it) } }
    val specs = remember(view) { mutableStateListOf<PageSpec>().apply { addAll(original) } }
    val selected = remember(view) { mutableStateListOf<Long>() } // spec ids
    var askDiscard by remember { mutableStateOf(false) }
    val changed = specs.toList() != original
    val gridState = rememberLazyGridState()

    // Drag state. Item bounds are measured without the drag offset applied.
    var dragId by remember { mutableStateOf<Long?>(null) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var grab by remember { mutableStateOf(Offset.Zero) }
    val itemRects = remember { HashMap<Long, Rect>() }
    var gridRect by remember { mutableStateOf(Rect.Zero) }
    val edge = with(density) { 72.dp.toPx() }

    fun close() { if (changed) askDiscard = true else onClose() }
    BackHandler { close() }

    fun snapshotUndo(message: String) {
        val before = specs.toList()
        val sel = selected.toList()
        Toaster.show(message, "Undo") {
            specs.clear(); specs.addAll(before)
            selected.clear(); selected.addAll(sel)
        }
    }

    fun startDrag(id: Long, local: Offset) {
        val r = itemRects[id] ?: return
        dragId = id
        grab = local
        pointer = r.topLeft + local
        Haptics.lift(hv)
    }

    fun dragTo(id: Long, local: Offset) {
        val r = itemRects[id] ?: return
        pointer = r.topLeft + local
        if (pointer.y < gridRect.top + edge) scope.launch { gridState.scrollBy(-20f) }
        else if (pointer.y > gridRect.bottom - edge) scope.launch { gridState.scrollBy(20f) }
        val visible = gridState.layoutInfo.visibleItemsInfo.map { it.key }.toSet()
        val target = itemRects.entries.firstOrNull { (k, rect) -> k != id && k in visible && rect.contains(pointer) }?.key ?: return
        val from = specs.indexOfFirst { it.id == id }
        val to = specs.indexOfFirst { it.id == target }
        if (from >= 0 && to >= 0 && from != to) {
            specs.add(to, specs.removeAt(from))
            Haptics.segment(hv)
        }
    }

    fun endDrag() {
        if (dragId != null) Haptics.drop(hv)
        dragId = null
    }

    fun toggle(id: Long) {
        if (id in selected) selected.remove(id) else selected.add(id)
        Haptics.tap(hv)
    }

    Column(Modifier.fillMaxSize().background(Dot.Bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTap(DotIcons.Back, "Back") { close() }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text("Organize pages", style = DotType.title)
                Label(if (selected.isEmpty()) "${specs.size} pages · hold to drag" else "${selected.size} selected")
            }
            val all = selected.size == specs.size && specs.isNotEmpty()
            DotButton(if (all) "None" else "All", onClick = {
                selected.clear()
                if (!all) selected.addAll(specs.map { it.id })
            })
            Spacer(Modifier.width(8.dp))
            DotButton("Save", primary = true, enabled = changed, onClick = { onApply(specs.toList()) })
            Spacer(Modifier.width(8.dp))
        }
        Hairline()
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            state = gridState,
            modifier = Modifier
                .weight(1f)
                .onGloballyPositioned { gridRect = Rect(it.positionInRoot(), it.size.toSize()) },
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            itemsIndexed(specs, key = { _, s -> s.id }) { pos, spec ->
                val on = spec.id in selected
                val dragging = dragId == spec.id
                Column(
                    Modifier
                        .then(if (dragging) Modifier.zIndex(1f) else Modifier.animateItem())
                        .onGloballyPositioned { itemRects[spec.id] = Rect(it.positionInRoot(), it.size.toSize()) }
                        .pointerInput(spec.id) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                when (classifyPress(down)) {
                                    Press.TAP -> toggle(spec.id)
                                    Press.LONG -> {
                                        startDrag(spec.id, down.position)
                                        try {
                                            while (true) {
                                                val ev = awaitPointerEvent()
                                                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                                if (!c.pressed) break
                                                dragTo(spec.id, c.position)
                                                c.consume()
                                            }
                                        } finally {
                                            endDrag()
                                        }
                                    }
                                    Press.CANCEL -> Unit
                                }
                            }
                        }
                        .graphicsLayer {
                            if (dragging) {
                                val r = itemRects[spec.id]
                                if (r != null) {
                                    translationX = pointer.x - grab.x - r.left
                                    translationY = pointer.y - grab.y - r.top
                                }
                                scaleX = 1.06f
                                scaleY = 1.06f
                                alpha = 0.94f
                            }
                        },
                ) {
                    Box {
                        if (spec.blank) {
                            BlankThumb(night, on || dragging, Modifier.fillMaxWidth().aspectRatio(1f))
                        } else {
                            Thumb(
                                view, spec.src, version, night,
                                Modifier.fillMaxWidth().aspectRatio(1f),
                                highlighted = on || dragging, rotate = spec.rotate,
                            )
                        }
                        if (on) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(Dot.Accent),
                                contentAlignment = Alignment.Center,
                            ) {
                                androidx.compose.material3.Icon(DotIcons.Check, null, tint = Color.Black, modifier = Modifier.size(13.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DotsText(pad2(pos + 1), size = 13, color = if (on || dragging) Dot.Accent else Dot.Fg)
                        val note = when {
                            spec.blank -> "blank"
                            spec.id != spec.src.toLong() -> "copy of ${spec.src + 1}"
                            spec.src != pos || spec.rotate != 0 -> "was ${spec.src + 1}" + if (spec.rotate != 0) " · ${spec.rotate}°" else ""
                            else -> null
                        }
                        if (note != null) {
                            Spacer(Modifier.width(6.dp))
                            Label(note)
                        }
                    }
                }
            }
        }
        Hairline()
        val picked = specs.filter { it.id in selected }
        val any = picked.isNotEmpty()
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            if (!any) {
                BarAction(DotIcons.Blank, "Blank") {
                    val last = specs.lastOrNull() ?: return@BarAction
                    specs.add(PageSpec(last.src, blank = true, id = newSpecId()))
                    Toaster.show("Blank page added at the end.")
                }
                BarAction(DotIcons.Plus, "Add PDF") { onAddPdf(specs.toList()) }
                BarAction(DotIcons.Check, "Select all") { selected.addAll(specs.map { it.id }) }
            } else {
                BarAction(DotIcons.Rotate, "Rotate") {
                    for (i in specs.indices) {
                        if (specs[i].id in selected) specs[i] = specs[i].copy(rotate = (specs[i].rotate + 90) % 360)
                    }
                }
                BarAction(DotIcons.Copy, "Copy") {
                    snapshotUndo(if (picked.size == 1) "Page copied." else "${picked.size} pages copied.")
                    val out = ArrayList<PageSpec>()
                    for (s in specs) {
                        out.add(s)
                        if (s.id in selected) out.add(s.copy(id = newSpecId()))
                    }
                    specs.clear(); specs.addAll(out)
                }
                BarAction(DotIcons.Blank, "Blank") {
                    val at = specs.indexOfLast { it.id in selected }
                    val ref = specs.getOrNull(at) ?: return@BarAction
                    specs.add(at + 1, PageSpec(ref.src, blank = true, id = newSpecId()))
                }
                BarAction(DotIcons.Extract, "Extract") { onExtract(picked) }
                BarAction(DotIcons.Photo, "Images", enabled = picked.any { !it.blank }) {
                    onShareImages(picked.filter { !it.blank }.map { it.src }.distinct())
                }
                BarAction(DotIcons.Trash, "Delete") {
                    if (picked.size >= specs.size) {
                        Haptics.reject(hv)
                        Toaster.show("A PDF needs at least one page.")
                    } else {
                        snapshotUndo(if (picked.size == 1) "Page removed." else "${picked.size} pages removed.")
                        specs.removeAll { it.id in selected }
                        selected.clear()
                    }
                }
            }
        }
    }

    if (askDiscard) {
        ConfirmDialog(
            title = "Unsaved page changes",
            message = "Leave without saving the new page order?",
            confirm = "Leave",
            danger = true,
            onDismiss = { askDiscard = false },
            onConfirm = { askDiscard = false; onClose() },
        )
    }
}

@Composable
private fun BlankThumb(night: Boolean, highlighted: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(3.dp)
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize(0.72f)
                .clip(shape)
                .background(if (night) Dot.Raise else Dot.PaperSlot)
                .border(if (highlighted) 2.dp else 1.dp, if (highlighted) Dot.Accent else Dot.Line, shape),
            contentAlignment = Alignment.Center,
        ) {
            Label("Blank")
        }
    }
}
