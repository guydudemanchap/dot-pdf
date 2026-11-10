package app.dotpdf.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.dotpdf.edit.DraftInk
import app.dotpdf.edit.Edit
import app.dotpdf.edit.InkEdit
import app.dotpdf.edit.NightMatrix
import app.dotpdf.edit.StampEdit
import app.dotpdf.edit.TextEdit
import app.dotpdf.edit.Tool
import app.dotpdf.data.Look
import app.dotpdf.data.PageTone
import app.dotpdf.edit.nightColor
import app.dotpdf.pdf.NormRect
import app.dotpdf.pdf.PageLink
import app.dotpdf.pdf.PageCache
import app.dotpdf.pdf.PdfView
import app.dotpdf.ui.Dot
import app.dotpdf.ui.DotIcons
import app.dotpdf.ui.DotsText
import app.dotpdf.ui.GeistFamily
import app.dotpdf.ui.Press
import app.dotpdf.ui.classifyPress
import app.dotpdf.util.pad2
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

val NightFilter = ColorFilter.colorMatrix(ColorMatrix(NightMatrix))

/** Warm takes the blue out of white paper. Mono drops colour and leaves your own marks as the only colour. */
private val WarmFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 0.95f, 0f, 0f, 0f,
            0f, 0f, 0.82f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)
private val MonoFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.299f, 0.587f, 0.114f, 0f, 0f,
            0.299f, 0.587f, 0.114f, 0f, 0f,
            0.299f, 0.587f, 0.114f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/** The filter a page is drawn through, from the page tone picked in the reader. */
fun pageFilter(night: Boolean): ColorFilter? = when {
    night -> NightFilter
    Look.style.tone == PageTone.WARM -> WarmFilter
    Look.style.tone == PageTone.MONO -> MonoFilter
    else -> null
}

/** What shows behind a page while it is still being drawn. */
fun pageSlot(night: Boolean): Color = when {
    night -> Dot.Raise
    Look.style.tone == PageTone.WARM -> Color(0xFFE9DFC6)
    else -> Dot.PaperSlot
}

private val RibbonShape = GenericShape { s, _ ->
    moveTo(0f, 0f)
    lineTo(s.width, 0f)
    lineTo(s.width, s.height)
    lineTo(s.width / 2f, s.height * 0.72f)
    lineTo(0f, s.height)
    close()
}

/** What the reader wants to hear about from a page. */
class PageCallbacks(
    val onTap: (page: Int, x: Float, y: Float) -> Unit,
    val onDoubleTap: () -> Unit,
    val onLongPress: (page: Int, x: Float, y: Float) -> Unit,
    /** [which] is 0 for the start handle, 1 for the end handle. */
    val onHandleDrag: (page: Int, which: Int, x: Float, y: Float) -> Unit,
    val onHandleEnd: () -> Unit,
    val onSelectionTap: () -> Unit,
    val onPlaceText: (page: Int, x: Float, y: Float) -> Unit,
    val onEditText: (id: Long) -> Unit,
    val onCommitInk: (page: Int, points: List<Offset>) -> Unit,
    val onEraseAt: (page: Int, point: Offset, start: Boolean) -> Unit,
    val onScrollBy: (Float) -> Unit,
    val onMoveStart: (id: Long) -> Unit,
    val onMove: (id: Long, dx: Float, dy: Float) -> Unit,
    val onResize: (id: Long, dw: Float) -> Unit,
    val onDelete: (id: Long) -> Unit,
    val setDraft: (DraftInk?) -> Unit,
)

data class InkStyle(val color: Int, val width: Float, val marker: Boolean)

@Composable
fun PageItem(
    view: PdfView,
    index: Int,
    renderWidth: Int,
    baseWidth: Int,
    version: Int,
    night: Boolean,
    pageEdits: List<Edit>,
    draft: DraftInk?,
    draftStyle: InkStyle,
    tool: Tool,
    hits: List<NormRect>,
    links: List<PageLink>,
    selection: List<NormRect>,
    marked: Boolean,
    isCurrent: Boolean,
    callbacks: PageCallbacks,
) {
    val pageSize = view.sizes.getOrNull(index) ?: return
    val key = PageCache.key(view.file, version, index, renderWidth)
    var bmp by remember(key) {
        mutableStateOf<Bitmap?>(PageCache.get(key) ?: PageCache.get(PageCache.key(view.file, version, index, baseWidth)))
    }
    LaunchedEffect(key) {
        val cached = PageCache.get(key)
        if (cached != null) {
            bmp = cached
        } else {
            val b = view.render(index, renderWidth)
            if (b != null) {
                PageCache.put(key, b)
                bmp = b
            }
        }
    }
    val cb by rememberUpdatedState(callbacks)
    val selState = rememberUpdatedState(selection)
    val image = remember(bmp) { bmp?.asImageBitmap() }

    Column {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .aspectRatio(pageSize.ratio)
                .background(pageSlot(night)),
        ) {
            val wPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val hPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

            if (image != null) {
                Image(
                    image, "Page ${index + 1}", Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds,
                    colorFilter = pageFilter(night),
                )
            }

            if (hits.isNotEmpty()) {
                Canvas(Modifier.fillMaxSize()) {
                    for (r in hits) {
                        drawRect(
                            Dot.PageMark.copy(alpha = 0.4f),
                            topLeft = Offset(r.l * size.width, r.t * size.height),
                            size = Size((r.r - r.l) * size.width, (r.b - r.t) * size.height),
                        )
                    }
                }
            }

            // Links get a quiet dotted underline so you can tell they're there.
            if (links.isNotEmpty() && tool == Tool.NONE) {
                Canvas(Modifier.fillMaxSize()) {
                    val step = 5.dp.toPx()
                    val dot = 0.9.dp.toPx()
                    for (l in links) {
                        val y = l.rect.b * size.height + 1.dp.toPx()
                        var x = l.rect.l * size.width + dot
                        val end = l.rect.r * size.width
                        while (x <= end) {
                            drawCircle(Dot.PageMark.copy(alpha = 0.85f), radius = dot, center = Offset(x, y))
                            x += step
                        }
                    }
                }
            }

            val inks = pageEdits.filterIsInstance<InkEdit>()
            if (inks.isNotEmpty() || draft?.page == index) {
                Canvas(Modifier.fillMaxSize()) {
                    for (ink in inks) drawInk(ink.points, ink.color, ink.width, ink.marker, night)
                    if (draft != null && draft.page == index) {
                        drawInk(draft.points, draftStyle.color, draftStyle.width, draftStyle.marker, night)
                    }
                }
            }

            // In text mode, tapping an empty spot places a new text box.
            if (tool == Tool.TEXT) {
                Box(
                    Modifier.fillMaxSize().pointerInput(index) {
                        detectTapGestures(onTap = { o -> cb.onPlaceText(index, o.x / size.width, o.y / size.height) })
                    },
                )
            }

            val editable = tool == Tool.TEXT || tool == Tool.SIGN
            for (e in pageEdits) {
                when (e) {
                    is TextEdit -> TextItem(e, wPx, hPx, night, editable) { cb }
                    is StampEdit -> StampItem(e, wPx, hPx, night, editable) { cb }
                    else -> Unit
                }
            }

            // Selected text: a soft orange wash and two handles.
            if (selection.isNotEmpty()) {
                Canvas(Modifier.fillMaxSize()) {
                    for (r in selection) {
                        drawRect(
                            Dot.PageMark.copy(alpha = 0.3f),
                            topLeft = Offset(r.l * size.width, r.t * size.height),
                            size = Size((r.r - r.l) * size.width, (r.b - r.t) * size.height),
                        )
                    }
                    val stem = 2.dp.toPx()
                    val knob = 6.dp.toPx()
                    val a = selection.first()
                    val b = selection.last()
                    for ((x, r) in listOf(a.l * size.width to a, b.r * size.width to b)) {
                        drawRect(Dot.PageMark, topLeft = Offset(x - stem / 2f, r.t * size.height), size = Size(stem, (r.b - r.t) * size.height))
                        drawCircle(Dot.PageMark, radius = knob, center = Offset(x, r.b * size.height + knob))
                    }
                }
            }

            when {
                tool == Tool.PEN || tool == Tool.MARKER || tool == Tool.ERASER -> Box(
                    Modifier.fillMaxSize().pointerInput(tool, index) { drawGesture(index, tool) { cb } },
                )
                tool == Tool.NONE && selection.isNotEmpty() -> Box(
                    Modifier.fillMaxSize().pointerInput(index) { selectionGesture(index, { selState.value }) { cb } },
                )
                tool == Tool.NONE -> Box(
                    Modifier.fillMaxSize().pointerInput(index) {
                        detectTapGestures(
                            onTap = { o -> cb.onTap(index, o.x / size.width, o.y / size.height) },
                            onDoubleTap = { cb.onDoubleTap() },
                            onLongPress = { o -> cb.onLongPress(index, o.x / size.width, o.y / size.height) },
                        )
                    },
                )
                else -> Unit
            }

            if (marked) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 14.dp)
                        .size(width = 11.dp, height = 18.dp)
                        .background(Dot.Accent, RibbonShape),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.End) {
            DotsText(pad2(index + 1), size = 12, color = if (isCurrent) Dot.Accent else Dot.Muted)
        }
    }
}

private fun DrawScope.drawInk(points: List<Offset>, color: Int, width: Float, marker: Boolean, night: Boolean) {
    if (points.isEmpty()) return
    val path = Path()
    points.forEachIndexed { i, p ->
        val x = p.x * size.width
        val y = p.y * size.height
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    if (points.size == 1) path.lineTo(points[0].x * size.width + 0.5f, points[0].y * size.height)
    val base = Color(color).let { if (night) nightColor(it) else it }
    drawPath(
        path,
        color = if (marker) base.copy(alpha = 0.4f) else base,
        style = Stroke(
            width = (width * size.width).coerceAtLeast(1f),
            cap = if (marker) StrokeCap.Square else StrokeCap.Round,
            join = StrokeJoin.Round,
        ),
        blendMode = if (marker && !night) BlendMode.Multiply else BlendMode.SrcOver,
    )
}

/**
 * While text is selected: drag a handle to grow or shrink the selection, tap to clear it,
 * hold to pick a different word. Anything else (a scroll) passes through.
 */
private suspend fun PointerInputScope.selectionGesture(index: Int, rects: () -> List<NormRect>, cb: () -> PageCallbacks) {
    val grab = 34.dp.toPx()
    val knob = 6.dp.toPx()
    val lift = 16.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val w = size.width.toFloat().coerceAtLeast(1f)
        val h = size.height.toFloat().coerceAtLeast(1f)
        val rs = rects()
        var which = -1
        if (rs.isNotEmpty()) {
            val a = Offset(rs.first().l * w, rs.first().b * h + knob)
            val b = Offset(rs.last().r * w, rs.last().b * h + knob)
            val da = (down.position - a).getDistance()
            val db = (down.position - b).getDistance()
            which = when {
                db <= grab && db <= da -> 1
                da <= grab -> 0
                else -> -1
            }
        }
        if (which >= 0) {
            down.consume()
            while (true) {
                val ev = awaitPointerEvent()
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                // The finger sits on the knob below the line, so aim a little higher.
                cb().onHandleDrag(index, which, c.position.x / w, (c.position.y - lift) / h)
                c.consume()
            }
            cb().onHandleEnd()
        } else {
            when (classifyPress(down)) {
                Press.TAP -> cb().onSelectionTap()
                Press.LONG -> cb().onLongPress(index, down.position.x / w, down.position.y / h)
                Press.CANCEL -> Unit
            }
        }
    }
}

/** One finger draws or erases; two fingers scroll the document. */
private suspend fun PointerInputScope.drawGesture(index: Int, tool: Tool, cb: () -> PageCallbacks) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val w = size.width.toFloat().coerceAtLeast(1f)
        val h = size.height.toFloat().coerceAtLeast(1f)
        fun norm(o: Offset) = Offset((o.x / w).coerceIn(0f, 1f), (o.y / h).coerceIn(0f, 1f))
        down.consume()
        val pts = ArrayList<Offset>()
        var multi = false
        val start = norm(down.position)
        if (tool == Tool.ERASER) {
            cb().onEraseAt(index, start, true)
        } else {
            pts.add(start)
            cb().setDraft(DraftInk(index, pts.toList()))
        }
        while (true) {
            val ev = awaitPointerEvent()
            val pressed = ev.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            if (pressed.size >= 2) {
                if (!multi) {
                    multi = true
                    cb().setDraft(null)
                }
                cb().onScrollBy(-ev.calculatePan().y)
                ev.changes.forEach { it.consume() }
                continue
            }
            if (multi) {
                ev.changes.forEach { it.consume() }
                continue
            }
            val c = pressed.first()
            if (c.positionChanged()) {
                val p = norm(c.position)
                if (tool == Tool.ERASER) {
                    cb().onEraseAt(index, p, false)
                } else {
                    val last = pts.last()
                    if (abs(p.x - last.x) + abs(p.y - last.y) > 0.0015f) {
                        pts.add(p)
                        cb().setDraft(DraftInk(index, pts.toList()))
                    }
                }
                c.consume()
            }
        }
        if (!multi && tool != Tool.ERASER && pts.isNotEmpty()) cb().onCommitInk(index, pts.toList())
        cb().setDraft(null)
    }
}

@Composable
private fun TextItem(e: TextEdit, wPx: Float, hPx: Float, night: Boolean, editable: Boolean, cb: () -> PageCallbacks) {
    val density = LocalDensity.current
    val fontPx = e.size * wPx
    val color = Color(e.color).let { if (night) nightColor(it) else it }
    var mod = Modifier.offset { IntOffset((e.x * wPx).roundToInt(), (e.y * hPx).roundToInt()) }
    if (editable) {
        mod = mod
            .border(1.dp, Dot.PageMark, RoundedCornerShape(2.dp))
            .pointerInput(e.id, wPx, hPx) {
                detectDragGestures(
                    onDragStart = { cb().onMoveStart(e.id) },
                    onDrag = { change, amount ->
                        change.consume()
                        cb().onMove(e.id, amount.x / wPx, amount.y / hPx)
                    },
                )
            }
            .pointerInput(e.id) { detectTapGestures(onTap = { cb().onEditText(e.id) }) }
    }
    Box(mod) {
        Text(
            e.text,
            style = TextStyle(
                fontFamily = GeistFamily,
                fontSize = with(density) { fontPx.toSp() },
                lineHeight = with(density) { (fontPx * 1.25f).toSp() },
                color = color,
            ),
        )
    }
}

@Composable
private fun StampItem(e: StampEdit, wPx: Float, hPx: Float, night: Boolean, editable: Boolean, cb: () -> PageCallbacks) {
    val density = LocalDensity.current
    val img by produceState<ImageBitmap?>(null, e.path) {
        value = withContext(Dispatchers.IO) {
            try { BitmapFactory.decodeFile(e.path)?.asImageBitmap() } catch (_: Exception) { null }
        }
    }
    val wDp = with(density) { (e.w * wPx).toDp() }
    val hDp = with(density) { (e.h * hPx).toDp() }
    var mod = Modifier
        .offset { IntOffset((e.x * wPx).roundToInt(), (e.y * hPx).roundToInt()) }
        .size(wDp, hDp)
    if (editable) {
        mod = mod
            .border(1.dp, Dot.PageMark, RoundedCornerShape(2.dp))
            .pointerInput(e.id, wPx, hPx) {
                detectDragGestures(
                    onDragStart = { cb().onMoveStart(e.id) },
                    onDrag = { change, amount ->
                        change.consume()
                        cb().onMove(e.id, amount.x / wPx, amount.y / hPx)
                    },
                )
            }
    }
    Box(mod) {
        val i = img
        if (i != null) {
            Image(
                i, "Signature", Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
                colorFilter = pageFilter(night),
            )
        }
        if (editable) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 11.dp, y = (-11).dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Dot.PageMark)
                    .clickable { cb().onDelete(e.id) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(DotIcons.Close, "Remove", tint = Color.Black, modifier = Modifier.size(14.dp))
            }
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 11.dp, y = 11.dp)
                    .size(24.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Dot.PageMark)
                    .pointerInput(e.id, wPx) {
                        detectDragGestures(
                            onDragStart = { cb().onMoveStart(e.id) },
                            onDrag = { change, amount ->
                                change.consume()
                                cb().onResize(e.id, amount.x / wPx)
                            },
                        )
                    },
            )
        }
    }
}
