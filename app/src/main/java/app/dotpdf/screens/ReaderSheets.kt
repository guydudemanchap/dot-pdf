package app.dotpdf.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.graphicsLayer
import app.dotpdf.data.Mark
import app.dotpdf.data.PageTone
import app.dotpdf.pdf.FieldKind
import app.dotpdf.pdf.FormField
import app.dotpdf.pdf.OutlineItem
import app.dotpdf.pdf.PageCache
import app.dotpdf.pdf.PdfOps
import app.dotpdf.pdf.PdfView
import app.dotpdf.pdf.SearchHit
import app.dotpdf.ui.BoxShape
import app.dotpdf.ui.BtnShape
import app.dotpdf.ui.Dot
import app.dotpdf.ui.DotButton
import app.dotpdf.ui.DotField
import app.dotpdf.ui.DotIcons
import app.dotpdf.ui.DotType
import app.dotpdf.ui.DotsText
import app.dotpdf.ui.Hairline
import app.dotpdf.ui.IconTap
import app.dotpdf.ui.Label
import app.dotpdf.ui.Segmented
import app.dotpdf.ui.SheetRow
import app.dotpdf.ui.SheetSurface
import app.dotpdf.util.pad2
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun DotSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val view = androidx.compose.ui.platform.LocalView.current
    Switch(
        checked = checked,
        onCheckedChange = {
            app.dotpdf.util.Haptics.toggle(view, it)
            onChange(it)
        },
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.Black,
            checkedTrackColor = Dot.Accent,
            checkedBorderColor = Dot.Accent,
            uncheckedThumbColor = Dot.Muted,
            uncheckedTrackColor = Dot.Raise,
            uncheckedBorderColor = Dot.Line,
        ),
    )
}

// ---------------------------------------------------------------- find

@Composable
fun FindSheet(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    results: List<SearchHit>,
    searching: Boolean,
    progress: Int,
    total: Int,
    onPick: (SearchHit) -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
) {
    SheetSurface("Find", onClose) {
        Column(Modifier.padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DotField(query, onQueryChange, Modifier.weight(1f), placeholder = "Words in this PDF", imeAction = ImeAction.Search, onDone = onSearch)
                DotButton("Find", primary = true, enabled = query.isNotBlank(), onClick = onSearch)
            }
            Spacer(Modifier.height(10.dp))
            val matches = results.sumOf { it.count }
            val status = when {
                searching -> "Searching page $progress of $total · $matches found"
                query.isBlank() -> "Type a word, then tap Find"
                results.isEmpty() && progress > 0 -> "No matches. Scanned PDFs have no text to search."
                results.isEmpty() -> ""
                else -> "$matches ${if (matches == 1) "match" else "matches"} on ${results.size} ${if (results.size == 1) "page" else "pages"}"
            }
            Label(status)
            Spacer(Modifier.height(6.dp))
            Hairline()
        }
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
            items(results, key = { it.page }) { hit ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onPick(hit) }
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DotsText(pad2(hit.page + 1), size = 18, color = Dot.Muted)
                    Text(highlight(hit.snippet, query), style = DotType.body.copy(fontSize = 14.sp), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (hit.count > 1) Label("×${hit.count}")
                }
                Hairline()
            }
        }
        if (results.isNotEmpty() && !searching) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                DotButton("Clear highlights", onClick = onClear)
            }
        }
    }
}

private fun highlight(text: String, query: String) = buildAnnotatedString {
    val q = query.trim()
    val at = if (q.isEmpty()) -1 else text.lowercase().indexOf(q.lowercase())
    if (at < 0) {
        append(text)
    } else {
        append(text.substring(0, at))
        withStyle(SpanStyle(color = Dot.Accent)) { append(text.substring(at, at + q.length)) }
        append(text.substring(at + q.length))
    }
}

// ---------------------------------------------------------------- index

enum class IndexTab { PAGES, CONTENTS, MARKS }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IndexSheet(
    view: PdfView,
    file: File,
    version: Int,
    night: Boolean,
    current: Int,
    marks: List<Mark>,
    initialTab: IndexTab,
    onTab: (IndexTab) -> Unit,
    onJump: (Int) -> Unit,
    onNote: (Int, String) -> Unit,
    onRemoveMark: (Int) -> Unit,
    onOrganize: () -> Unit,
    onPageMenu: (Int) -> Unit,
    onClose: () -> Unit,
) {
    var tab by remember { mutableStateOf(initialTab) }
    val outline by produceState<List<OutlineItem>?>(null, file, version) {
        value = withContext(Dispatchers.IO) { PdfOps.outline(file) }
    }
    LaunchedEffect(outline) {
        if (outline != null && outline!!.isEmpty() && tab == IndexTab.CONTENTS) tab = IndexTab.PAGES
    }
    SheetSurface("Pages", onClose) {
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (t in IndexTab.values()) {
                val on = t == tab
                Column(
                    Modifier
                        .clip(BtnShape)
                        .clickable { tab = t; onTab(t) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Label(t.name, color = if (on) Dot.Fg else Dot.Muted)
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.width(28.dp).height(2.dp).background(if (on) Dot.Accent else Color.Transparent))
                }
            }
        }
        Hairline()
        when (tab) {
            IndexTab.CONTENTS -> {
                val entries = outline
                when {
                    entries == null -> Label("Reading contents", Modifier.padding(18.dp))
                    entries.isEmpty() -> Text("This PDF has no contents list. Use Pages to jump by thumbnail.", style = DotType.small, modifier = Modifier.padding(18.dp))
                    else -> LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
                        items(entries) { it2 ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = it2.page != null) { it2.page?.let(onJump) }
                                    .padding(start = (it2.depth.coerceAtMost(4) * 14).dp, top = 12.dp, bottom = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(it2.title, style = DotType.body, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (it2.page != null) DotsText(pad2(it2.page + 1), size = 15, color = if (it2.page == current) Dot.Accent else Dot.Muted)
                            }
                        }
                    }
                }
            }
            IndexTab.PAGES -> {
                Row(
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Label("Tap to jump · hold for page actions", Modifier.weight(1f))
                    DotButton("Organize", icon = DotIcons.Pages, onClick = onOrganize)
                }
                LazyVerticalGrid(
                columns = GridCells.Adaptive(92.dp),
                modifier = Modifier.weight(1f, fill = false).heightIn(min = 200.dp),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(view.pageCount) { i ->
                    Column(Modifier.combinedClickable(onClick = { onJump(i) }, onLongClick = { onPageMenu(i) })) {
                        Thumb(view, i, version, night, Modifier.fillMaxWidth().aspectRatio(view.sizes[i].ratio), highlighted = i == current)
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            DotsText(pad2(i + 1), size = 13, color = if (i == current) Dot.Accent else Dot.Muted)
                            if (marks.any { it.page == i }) {
                                Spacer(Modifier.width(6.dp))
                                Box(Modifier.size(5.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Dot.Accent))
                            }
                        }
                    }
                }
            }
            }
            IndexTab.MARKS -> {
                if (marks.isEmpty()) {
                    Text("No marks yet. Tap the bookmark at the top of the screen to mark the page you’re on.", style = DotType.small, modifier = Modifier.padding(18.dp))
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
                        items(marks, key = { it.page }) { m ->
                            var note by remember(m.page) { mutableStateOf(m.note) }
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.clip(BtnShape).clickable { onJump(m.page) }.padding(6.dp)) {
                                    DotsText(pad2(m.page + 1), size = 20, color = Dot.Accent)
                                }
                                DotField(note, { note = it; onNote(m.page, it) }, Modifier.weight(1f), placeholder = "Add a note")
                                IconTap(DotIcons.Close, "Remove mark") { onRemoveMark(m.page) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Thumb(view: PdfView, index: Int, version: Int, night: Boolean, modifier: Modifier, highlighted: Boolean = false, rotate: Int = 0) {
    val width = 260
    val key = PageCache.key(view.file, version, index, width)
    val img by produceState<ImageBitmap?>(PageCache.get(key)?.asImageBitmap(), key) {
        if (value == null) {
            val b = view.render(index, width)
            if (b != null) {
                PageCache.put(key, b)
                value = b.asImageBitmap()
            }
        }
    }
    Box(
        modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
            .background(pageSlot(night))
            .border(if (highlighted) 2.dp else 1.dp, if (highlighted) Dot.Accent else Dot.Line, androidx.compose.foundation.shape.RoundedCornerShape(3.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val i = img
        if (i != null) {
            Image(
                i, "Page ${index + 1}",
                Modifier
                    .fillMaxSize()
                    .padding(if (rotate % 180 != 0) 6.dp else 0.dp)
                    .graphicsLayer { rotationZ = rotate.toFloat() },
                contentScale = ContentScale.Fit,
                colorFilter = pageFilter(night),
            )
        }
    }
}

// ---------------------------------------------------------------- more

@Composable
fun MoreSheet(
    hasForm: Boolean,
    hasOriginal: Boolean,
    reading: Boolean,
    tone: PageTone,
    keepOn: Boolean,
    onForm: () -> Unit,
    onPages: () -> Unit,
    onRead: () -> Unit,
    onTone: (PageTone) -> Unit,
    onKeepOn: (Boolean) -> Unit,
    onFocus: () -> Unit,
    onCompress: () -> Unit,
    onLock: () -> Unit,
    onShare: () -> Unit,
    onExport: () -> Unit,
    onPrint: () -> Unit,
    onRestore: () -> Unit,
    onClose: () -> Unit,
) {
    SheetSurface("More", onClose) {
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 10.dp),
        ) {
            if (hasForm) SheetRow(DotIcons.Form, "Fill form", hint = "Type into this PDF’s fields and tick its boxes", onClick = onForm)
            SheetRow(DotIcons.Pages, "Organize pages", hint = "Drag to reorder, rotate, copy, delete, extract, add pages", onClick = onPages)
            SheetRow(DotIcons.Speaker, if (reading) "Stop reading" else "Read aloud", hint = "Reads from this page onward", onClick = onRead)
            Row(
                Modifier.fillMaxWidth().padding(top = 13.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(DotIcons.Moon, null, tint = Dot.Fg, modifier = Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    Text("Page tone", style = DotType.body)
                    Text(
                        when (tone) {
                            PageTone.PAPER -> "Pages as they are"
                            PageTone.WARM -> "Cream paper, softer in the evening"
                            PageTone.MONO -> "Grey pages. Your own marks keep their colour"
                            PageTone.NIGHT -> "White pages turn black, easier at night and on battery"
                        },
                        style = DotType.small,
                    )
                }
            }
            Segmented(
                PageTone.entries.map { it to it.label },
                tone,
                Modifier.fillMaxWidth().padding(start = 36.dp, bottom = 10.dp),
                onPick = onTone,
            )
            SheetRow(DotIcons.Screen, "Keep screen on", hint = "Stops the screen dimming while you read", trailing = { DotSwitch(keepOn, onKeepOn) }) { onKeepOn(!keepOn) }
            SheetRow(DotIcons.Eye, "Focus mode", hint = "Hide the bars. Tap a page to bring them back", onClick = onFocus)
            Hairline(Modifier.padding(vertical = 4.dp))
            SheetRow(DotIcons.Compress, "Compress", hint = "Shrink the photos inside. Saved as a new copy", onClick = onCompress)
            SheetRow(DotIcons.Lock, "Lock with password", hint = "Make a protected copy to send", onClick = onLock)
            SheetRow(DotIcons.Share, "Share", onClick = onShare)
            SheetRow(DotIcons.Export, "Save to Files", hint = "Put a copy anywhere on your phone", onClick = onExport)
            SheetRow(DotIcons.Print, "Print", hint = "Any printer on your Wi-Fi, or Save as PDF", onClick = onPrint)
            if (hasOriginal) SheetRow(DotIcons.Restore, "Restore original", hint = "Undo every saved edit to this PDF", onClick = onRestore)
        }
    }
}

// ---------------------------------------------------------------- forms

@Composable
fun FormSheet(file: File, version: Int, onSave: (Map<String, String>, Boolean) -> Unit, onClose: () -> Unit) {
    val fields by produceState<List<FormField>?>(null, file, version) {
        value = withContext(Dispatchers.IO) { try { PdfOps.readForm(file) } catch (_: Exception) { emptyList() } }
    }
    val values = remember(fields) {
        mutableStateMapOf<String, String>().apply {
            fields?.forEach { put(it.name, if (it.kind == FieldKind.CHECK) it.checked.toString() else it.value) }
        }
    }
    var flatten by remember { mutableStateOf(false) }
    SheetSurface("Fill form", onClose) {
        val list = fields
        when {
            list == null -> Label("Reading form fields", Modifier.padding(18.dp))
            list.none { !it.readOnly } -> Text(
                "This PDF has no fields you can fill. Use Edit, then Text, to type anywhere on the page instead.",
                style = DotType.small, modifier = Modifier.padding(18.dp),
            )
            else -> {
                LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
                    items(list.filter { !it.readOnly }, key = { it.name }) { f ->
                        FieldEditor(f, values[f.name] ?: "") { values[f.name] = it }
                    }
                }
                Hairline()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Lock answers", style = DotType.body)
                        Text("Nobody can change them afterwards", style = DotType.small)
                    }
                    DotSwitch(flatten) { flatten = it }
                }
                Row(Modifier.padding(horizontal = 18.dp).padding(bottom = 14.dp)) {
                    DotButton("Save form", Modifier.fillMaxWidth(), primary = true, onClick = { onSave(values.toMap(), flatten) })
                }
            }
        }
    }
}

@Composable
private fun FieldEditor(f: FormField, value: String, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (f.kind) {
            FieldKind.TEXT -> {
                Label(f.label)
                DotField(value, onChange, Modifier.fillMaxWidth(), placeholder = "Type here", singleLine = !f.multiline)
            }
            FieldKind.CHECK -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f.label, style = DotType.body, modifier = Modifier.weight(1f))
                DotSwitch(value == "true") { onChange(it.toString()) }
            }
            FieldKind.RADIO, FieldKind.CHOICE -> {
                Label(f.label)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((export, shown) in f.options) {
                        DotButton(shown.ifBlank { export }, primary = value == export, onClick = { onChange(export) })
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- signatures

@Composable
fun SignaturesSheet(dir: File, onPick: (String) -> Unit, onNew: () -> Unit, onPhoto: () -> Unit, onClose: () -> Unit) {
    var files by remember {
        mutableStateOf(dir.listFiles { f -> f.name.endsWith(".png") }?.sortedByDescending { it.lastModified() } ?: emptyList())
    }
    SheetSurface("Sign or insert", onClose) {
        Column(Modifier.padding(horizontal = 18.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DotButton("New signature", Modifier.weight(1f), primary = true, icon = DotIcons.Sign, onClick = onNew)
                DotButton("Insert photo", Modifier.weight(1f), icon = DotIcons.Photo, onClick = onPhoto)
            }
            Spacer(Modifier.height(14.dp))
            Label(if (files.isEmpty()) "Saved signatures" else "Tap a signature to place it")
            Spacer(Modifier.height(8.dp))
            if (files.isEmpty()) {
                Text("No saved signatures yet. Draw one and it’s kept on this phone for next time.", style = DotType.small)
                Spacer(Modifier.height(16.dp))
            }
        }
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
            items(files, key = { it.path }) { f ->
                val img by produceState<ImageBitmap?>(null, f.path) {
                    value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(f.path)?.asImageBitmap() }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(72.dp)
                            .clip(BoxShape)
                            .background(Color(0xFFF3F1ED))
                            .clickable { onPick(f.path) }
                            .padding(8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val i = img
                        if (i != null) Image(i, "Saved signature", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    }
                    IconTap(DotIcons.Trash, "Delete signature") {
                        f.delete()
                        files = files.filter { it.path != f.path }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- page actions

/** Everything you can do to one page, right where you are. Changes apply at once and can be undone. */
@Composable
fun PageActionsSheet(
    view: PdfView,
    page: Int,
    version: Int,
    night: Boolean,
    onRotate: () -> Unit,
    onDuplicate: () -> Unit,
    onBlank: () -> Unit,
    onExtract: () -> Unit,
    onShareImage: () -> Unit,
    onSaveImage: (() -> Unit)?,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    SheetSurface("Page", onClose) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val ratio = view.sizes.getOrNull(page)?.ratio ?: 0.707f
            Thumb(view, page, version, night, Modifier.height(72.dp).aspectRatio(ratio))
            Row(verticalAlignment = Alignment.Bottom) {
                DotsText(pad2(page + 1), size = 30)
                Spacer(Modifier.width(4.dp))
                DotsText("/${pad2(view.pageCount)}", size = 16, color = Dot.Muted)
            }
        }
        Hairline()
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 10.dp),
        ) {
            SheetRow(DotIcons.Rotate, "Rotate", hint = "Turn it a quarter to the right", onClick = onRotate)
            SheetRow(DotIcons.Copy, "Duplicate", hint = "Put a copy right after it", onClick = onDuplicate)
            SheetRow(DotIcons.Blank, "Insert blank page", hint = "Same size, right after this one", onClick = onBlank)
            SheetRow(DotIcons.Extract, "Extract", hint = "Save this page as its own PDF", onClick = onExtract)
            SheetRow(DotIcons.Share, "Share as image", hint = "Send just this page, as a picture", onClick = onShareImage)
            if (onSaveImage != null) SheetRow(DotIcons.Photo, "Save to Photos", hint = "Into Pictures › Dot PDF", onClick = onSaveImage)
            Hairline(Modifier.padding(vertical = 4.dp))
            SheetRow(DotIcons.Trash, "Delete page", hint = "You can undo straight after", enabled = view.pageCount > 1, onClick = onDelete)
        }
    }
}
