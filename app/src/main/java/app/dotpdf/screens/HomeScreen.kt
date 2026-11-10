package app.dotpdf.screens

import android.app.Activity
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.dotpdf.DotApplication
import app.dotpdf.data.DocEntry
import app.dotpdf.pdf.PdfOps
import app.dotpdf.ui.BoxShape
import app.dotpdf.ui.ConfirmDialog
import app.dotpdf.ui.Dot
import app.dotpdf.data.Accent
import app.dotpdf.data.Feel
import app.dotpdf.data.Ground
import app.dotpdf.data.Look
import app.dotpdf.data.Numerals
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
import app.dotpdf.ui.Segmented
import app.dotpdf.ui.SheetOverlay
import app.dotpdf.ui.SheetRow
import app.dotpdf.ui.SheetSurface
import app.dotpdf.ui.Toaster
import app.dotpdf.ui.findActivity
import app.dotpdf.util.AppIcon
import app.dotpdf.util.AppIcons
import app.dotpdf.util.Haptics
import app.dotpdf.util.agoText
import app.dotpdf.util.copyUriTo
import app.dotpdf.util.shareFile
import app.dotpdf.util.sizeText
import app.dotpdf.util.stripPdf
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun stampName(prefix: String): String =
    "$prefix " + SimpleDateFormat("d MMM HH.mm", Locale.getDefault()).format(Date())

@Composable
fun HomeScreen(onOpen: (String) -> Unit, onMerge: (List<Uri>) -> Unit, setBusy: (String?) -> Unit) {
    val context = LocalContext.current
    val lib = DotApplication.library
    val docs by lib.docs.collectAsState()
    val scope = rememberCoroutineScope()
    var menuFor by remember { mutableStateOf<DocEntry?>(null) }
    var renameFor by remember { mutableStateOf<DocEntry?>(null) }
    var deleteFor by remember { mutableStateOf<DocEntry?>(null) }
    var exportFor by remember { mutableStateOf<DocEntry?>(null) }
    var settingsOpen by remember { mutableStateOf(false) }
    var currentIcon by remember { mutableStateOf(AppIcons.current(context)) }
    var pendingIcon by remember { mutableStateOf<AppIcon?>(null) }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            setBusy("Opening")
            try { onOpen(lib.importUri(uri, link = true).id) } catch (_: Exception) { Toaster.show("That file couldn’t be opened.") }
            setBusy(null)
        }
    }
    val mergeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.size >= 2) onMerge(uris)
        else if (uris.size == 1) Toaster.show("Pick at least two PDFs to merge.")
    }
    val photosLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(60)) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            setBusy("Making a PDF")
            try {
                val out = lib.tempFile("photos")
                withContext(Dispatchers.IO) { PdfOps.imagesToPdf(context, uris, out) }
                onOpen(lib.addFile(out, stampName("Photos")).id)
            } catch (e: Exception) {
                Toaster.show(e.message ?: "Those photos couldn’t be turned into a PDF.")
            }
            setBusy(null)
        }
    }
    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val pdfUri = GmsDocumentScanningResult.fromActivityResultIntent(res.data)?.pdf?.uri
            if (pdfUri != null) scope.launch {
                setBusy("Saving scan")
                try {
                    val tmp = lib.tempFile("scan")
                    withContext(Dispatchers.IO) { copyUriTo(context, pdfUri, tmp) }
                    onOpen(lib.addFile(tmp, stampName("Scan")).id)
                } catch (_: Exception) {
                    Toaster.show("The scan couldn’t be saved.")
                }
                setBusy(null)
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val doc = exportFor
        exportFor = null
        if (uri != null && doc != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out -> lib.file(doc.id).inputStream().use { it.copyTo(out) } }
                }
                Toaster.show("Saved to your files.")
            } catch (_: Exception) {
                Toaster.show("Couldn’t save there. Try another folder.")
            }
        }
    }

    fun startScan() {
        val activity = context.findActivity() ?: return
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(60)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
            .addOnSuccessListener { sender -> scanLauncher.launch(IntentSenderRequest.Builder(sender).build()) }
            .addOnFailureListener { Toaster.show("The scanner isn’t available. Update Google Play services and try again.") }
    }

    Box(Modifier.fillMaxSize().background(Dot.Bg)) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            item {
                Column(Modifier.statusBarsPadding().padding(horizontal = 18.dp)) {
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DotsText("DOT", size = 30)
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.size(9.dp).clip(CircleShape).background(Dot.Accent))
                        Spacer(Modifier.width(6.dp))
                        DotsText("PDF", size = 30, color = Dot.Muted)
                        Spacer(Modifier.weight(1f))
                        IconTap(DotIcons.Sliders, "Settings") { settingsOpen = true }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("Read, mark up, sign and fix PDFs. Everything stays on this phone.", style = DotType.small)
                    Spacer(Modifier.height(22.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ToolTile(DotIcons.Folder, "Open", Modifier.weight(1f), primary = true) { openLauncher.launch(arrayOf("application/pdf")) }
                        ToolTile(DotIcons.Scan, "Scan", Modifier.weight(1f)) { startScan() }
                        ToolTile(DotIcons.Photo, "Photos", Modifier.weight(1f)) {
                            photosLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        ToolTile(DotIcons.Merge, "Merge", Modifier.weight(1f)) { mergeLauncher.launch(arrayOf("application/pdf")) }
                    }
                    Spacer(Modifier.height(28.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("Library", Modifier.weight(1f))
                        Label(if (docs.size == 1) "1 file" else "${docs.size} files")
                    }
                    Spacer(Modifier.height(8.dp))
                    Hairline()
                }
            }
            if (docs.isEmpty()) {
                item {
                    Text(
                        "Nothing here yet. Open a PDF from your phone, scan a page with the camera, or turn photos into a PDF. " +
                            "You can also open PDFs from WhatsApp, Gmail or Files with Dot PDF.",
                        style = DotType.small,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 18.dp),
                    )
                }
            }
            items(docs, key = { it.id }) { doc ->
                DocRow(doc, onClick = { lib.touch(doc.id); onOpen(doc.id) }, onMore = { menuFor = doc })
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }

        SheetOverlay(visible = menuFor != null, onDismiss = { menuFor = null }) {
            val doc = menuFor
            if (doc != null) {
                SheetSurface(title = stripPdf(doc.name), onClose = { menuFor = null }) {
                    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 12.dp)) {
                        SheetRow(DotIcons.Rename, "Rename") { renameFor = doc; menuFor = null }
                        SheetRow(DotIcons.Share, "Share") { menuFor = null; shareFile(context, lib.file(doc.id), doc.name) }
                        if (doc.sourceUri != null) {
                            SheetRow(DotIcons.Close, "Stop updating the original", hint = "Saves stay in Dot PDF until you use Save to Files") {
                                lib.unlink(doc.id); menuFor = null
                                Toaster.show("Edits now stay in Dot PDF.")
                            }
                        }
                        SheetRow(DotIcons.Export, "Save to Files", hint = "Put a copy anywhere on your phone") {
                            menuFor = null; exportFor = doc; exportLauncher.launch(doc.name)
                        }
                        SheetRow(DotIcons.Trash, "Remove from library", hint = "Deletes Dot PDF’s copy, not the file you opened") {
                            deleteFor = doc; menuFor = null
                        }
                    }
                }
            }
        }

        SheetOverlay(visible = settingsOpen, onDismiss = { settingsOpen = false }) {
            SheetSurface(title = "Settings", onClose = { settingsOpen = false }) {
                val style = Look.style
                val hostView = androidx.compose.ui.platform.LocalView.current
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp)
                        .padding(top = 4.dp, bottom = 18.dp),
                ) {
                    Label("Accent")
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Accent.entries.forEach { a ->
                            AccentChoice(a, selected = a == style.accent) {
                                if (a != style.accent) {
                                    Haptics.segment(hostView)
                                    Look.update { it.copy(accent = a) }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    Label("Ground")
                    Spacer(Modifier.height(8.dp))
                    Segmented(listOf(Ground.BLACK to "Black", Ground.CHARCOAL to "Charcoal"), style.ground, Modifier.fillMaxWidth()) { v ->
                        Look.update { it.copy(ground = v) }
                    }
                    Spacer(Modifier.height(16.dp))
                    Label("Page numbers")
                    Spacer(Modifier.height(8.dp))
                    Segmented(listOf(Numerals.DOTS to "Dot matrix", Numerals.PLAIN to "Plain"), style.numerals, Modifier.fillMaxWidth()) { v ->
                        Look.update { it.copy(numerals = v) }
                    }
                    Spacer(Modifier.height(16.dp))
                    Label("Touch")
                    Spacer(Modifier.height(8.dp))
                    Segmented(listOf(Feel.OFF to "Off", Feel.SOFT to "Soft", Feel.FULL to "Full"), style.feel, Modifier.fillMaxWidth()) { v ->
                        Look.update { it.copy(feel = v) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        when (style.feel) {
                            Feel.OFF -> "No vibration."
                            Feel.SOFT -> "Taps, drags and Save. No ticks as pages pass."
                            Feel.FULL -> "Everything, with a tick for each page that passes."
                        },
                        style = DotType.small,
                    )
                    Hairline(Modifier.padding(top = 14.dp, bottom = 2.dp))
                    SheetRow(DotIcons.Down, "Volume keys scroll", hint = "Down moves on, Up goes back. Paused while reading aloud", trailing = {
                        DotSwitch(style.volumeKeys) { on -> Look.update { it.copy(volumeKeys = on) } }
                    }) {
                        val on = !style.volumeKeys
                        Look.update { it.copy(volumeKeys = on) }
                        Haptics.toggle(hostView, on)
                    }
                    Hairline(Modifier.padding(top = 2.dp, bottom = 14.dp))
                    Label("App icon")
                    Spacer(Modifier.height(10.dp))
                    AppIcons.all.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { icon ->
                                IconChoice(icon, selected = icon == currentIcon, modifier = Modifier.weight(1f)) {
                                    if (icon != currentIcon) pendingIcon = icon
                                }
                            }
                        }
                    }
                    Text(
                        "Switch any time, no update needed. Your home screen drops the old icon when you switch, so add the new one from the app drawer.",
                        style = DotType.small,
                    )
                }
            }
        }

        pendingIcon?.let { icon ->
            ConfirmDialog(
                title = "Use ${icon.name}?",
                message = "Your home screen will lose the current Dot PDF icon. Add the new one from the app drawer. Dot PDF may close for a second while Android swaps it.",
                confirm = "Switch",
                onDismiss = { pendingIcon = null },
                onConfirm = {
                    pendingIcon = null
                    try {
                        AppIcons.select(context, icon)
                        currentIcon = icon
                        Toaster.show("Icon changed. Find it in your app drawer.")
                    } catch (_: Exception) {
                        Toaster.show("Android didn’t allow the icon change.")
                    }
                },
            )
        }

        renameFor?.let { doc ->
            var name by remember(doc.id) { mutableStateOf(stripPdf(doc.name)) }
            DotDialog(
                title = "Rename",
                onDismiss = { renameFor = null },
                content = { DotField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = "Name") },
                actions = {
                    DotButton("Cancel", onClick = { renameFor = null })
                    DotButton("Rename", primary = true, enabled = name.isNotBlank(), onClick = { lib.rename(doc.id, name); renameFor = null })
                },
            )
        }
        deleteFor?.let { doc ->
            ConfirmDialog(
                title = "Remove",
                message = "Remove “${stripPdf(doc.name)}” and its edits from Dot PDF? The original file elsewhere on your phone isn’t touched.",
                confirm = "Remove",
                danger = true,
                onDismiss = { deleteFor = null },
                onConfirm = { lib.remove(doc.id); deleteFor = null },
            )
        }
    }
}

@Composable
private fun ToolTile(icon: ImageVector, label: String, modifier: Modifier = Modifier, primary: Boolean = false, onClick: () -> Unit) {
    Column(
        modifier
            .height(84.dp)
            .clip(BoxShape)
            .background(if (primary) Dot.Accent else Dot.Raise)
            .border(1.dp, if (primary) Dot.Accent else Dot.Line, BoxShape)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(icon, label, tint = if (primary) androidx.compose.ui.graphics.Color.Black else Dot.Fg, modifier = Modifier.size(24.dp))
        Label(label, color = if (primary) androidx.compose.ui.graphics.Color.Black else Dot.Fg)
    }
}

@Composable
private fun AccentChoice(accent: Accent, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .semantics { contentDescription = "${accent.label} accent" }
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .border(1.5.dp, if (selected) Dot.Fg else Color.Transparent, CircleShape)
                .padding(6.dp)
                .clip(CircleShape)
                .background(Color(accent.argb)),
        )
        Label(accent.label, color = if (selected) Dot.Fg else Dot.Muted)
    }
}

@Composable
private fun IconChoice(icon: AppIcon, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(BoxShape)
            .background(if (selected) Dot.AccentSoft else Color.Transparent)
            .border(1.dp, if (selected) Dot.Accent else Dot.Line, BoxShape)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // The foreground is a 108dp adaptive layer; the visible circle is the middle 72dp.
        Box(Modifier.size(52.dp).clip(CircleShape).background(Color.Black), contentAlignment = Alignment.Center) {
            Image(painterResource(icon.foreground), icon.name, Modifier.requiredSize(78.dp))
        }
        Label(icon.name, color = if (selected) Dot.Fg else Dot.Muted)
    }
}

@Composable
private fun DocRow(doc: DocEntry, onClick: () -> Unit, onMore: () -> Unit) {
    val lib = DotApplication.library
    val thumb by produceState<ImageBitmap?>(null, doc.id, doc.thumbVersion) {
        value = withContext(Dispatchers.IO) {
            try { BitmapFactory.decodeFile(lib.thumbFile(doc.id).path)?.asImageBitmap() } catch (_: Exception) { null }
        }
    }
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 18.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(width = 46.dp, height = 62.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
                    .background(Dot.Raise)
                    .border(1.dp, Dot.Line, androidx.compose.foundation.shape.RoundedCornerShape(3.dp)),
                contentAlignment = Alignment.Center,
            ) {
                val t = thumb
                if (t != null) Image(t, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Icon(if (doc.locked) DotIcons.Lock else DotIcons.Doc, null, tint = Dot.Muted, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(stripPdf(doc.name), style = DotType.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val bits = listOfNotNull(
                    if (doc.locked) "Locked" else if (doc.pages > 0) (if (doc.pages == 1) "1 page" else "${doc.pages} pages") else null,
                    sizeText(doc.size).ifEmpty { null },
                    agoText(doc.openedAt).ifEmpty { null },
                    if (doc.marks.isNotEmpty()) "${doc.marks.size} marks" else null,
                    if (doc.sourceUri != null) "Linked" else null,
                )
                Label(bits.joinToString(" · "))
                if (doc.pages > 1) {
                    GlyphProgress((doc.lastPage + 1f) / doc.pages, segments = 3, perSegment = 8, dot = 2.5.dp)
                }
            }
            IconTap(DotIcons.More, "More for ${doc.name}", onClick = onMore)
        }
        Box(Modifier.padding(start = 18.dp)) { Hairline() }
    }
}
