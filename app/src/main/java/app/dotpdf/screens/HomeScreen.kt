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
fun HomeScreen(
    onOpen: (String) -> Unit,
    onMerge: (List<Uri>) -> Unit,
    setBusy: (String?) -> Unit,
    autoScan: Boolean = false,
    onAutoScanConsumed: () -> Unit = {},
) {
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

    androidx.compose.runtime.LaunchedEffect(autoScan) {
        if (autoScan) {
            onAutoScanConsumed()
            startScan()
        }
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
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ToolTile(DotIcons.Folder, "Open", Modifier.weight(1f), primary = true) { openLauncher.launch(arrayOf("application/pdf")) }
                        ToolTile(DotIcons.Scan, "Scan", Modifier.weight(1f)) { startScan() }
                        ToolTile(DotIcons.Photo, "Photos", Modifier.weight(1f)) {
                            photosLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        ToolTile(DotIcons.Merge, "Merge", Modifier.weight(1f)) { mergeLauncher.launch(arrayOf("application/pdf")) }
                    }
                    Spacer(Modifier.height(24.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label("Library", Modifier.weight(1f))
                        Label("${docs.size}")
                    }
                    Spacer(Modifier.height(8.dp))
                    Hairline()
                }
            }
            if (docs.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 42.dp), contentAlignment = Alignment.Center) {
                        Label("NO FILES")
                    }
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
                            SheetRow(DotIcons.Close, "Unlink original") {
                                lib.unlink(doc.id); menuFor = null
                                Toaster.show("Unlinked")
                            }
                        }
                        SheetRow(DotIcons.Export, "Save to Files") {
                            menuFor = null; exportFor = doc; exportLauncher.launch(doc.name)
                        }
                        SheetRow(DotIcons.Trash, "Remove") {
                            deleteFor = doc; menuFor = null
                        }
                    }
                }
            }
        }

        SheetOverlay(visible = settingsOpen, onDismiss = { settingsOpen = false }) {
            SheetSurface(title = "Settings", onClose = { settingsOpen = false }) {
                Column(Modifier.padding(horizontal = 18.dp).padding(top = 4.dp, bottom = 18.dp)) {
                    var haptics by remember { mutableStateOf(DotApplication.prefs.getBoolean("haptics", true)) }
                    val hostView = androidx.compose.ui.platform.LocalView.current
                    SheetRow(DotIcons.Screen, "Haptics", trailing = {
                        DotSwitch(haptics) {
                            haptics = it
                            DotApplication.prefs.edit().putBoolean("haptics", it).apply()
                        }
                    }) {
                        haptics = !haptics
                        DotApplication.prefs.edit().putBoolean("haptics", haptics).apply()
                        Haptics.toggle(hostView, haptics)
                    }
                    Hairline(Modifier.padding(vertical = 8.dp))
                    // 4-dot matching launcher icon color picker (Nothing Red, Pure White, Signal Amber, OLED Minimal)
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Label("Icon color", Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            AppIcons.colorVariants.forEach { variant ->
                                val on = variant == currentIcon
                                Box(
                                    Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .border(2.dp, if (on) Dot.Fg else Color.Transparent, CircleShape)
                                        .padding(4.dp)
                                        .clip(CircleShape)
                                        .background(Color(variant.dotArgb))
                                        .clickable {
                                            if (!on) pendingIcon = variant
                                        },
                                )
                            }
                        }
                    }
                    Hairline(Modifier.padding(vertical = 8.dp))
                    Label("Glyph shapes")
                    Spacer(Modifier.height(10.dp))
                    AppIcons.shapes.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { icon ->
                                IconChoice(icon, selected = icon == currentIcon, modifier = Modifier.weight(1f)) {
                                    if (icon != currentIcon) pendingIcon = icon
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }

        pendingIcon?.let { icon ->
            ConfirmDialog(
                title = icon.name.uppercase(),
                message = "Switch launcher icon?",
                confirm = "Switch",
                onDismiss = { pendingIcon = null },
                onConfirm = {
                    pendingIcon = null
                    try {
                        AppIcons.select(context, icon)
                        currentIcon = icon
                        Toaster.show("Icon updated")
                    } catch (_: Exception) {
                        Toaster.show("Icon change blocked")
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
                message = stripPdf(doc.name),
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
            .height(82.dp)
            .clip(BoxShape)
            .background(if (primary) Dot.Accent else Dot.Surface)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(icon, label, tint = if (primary) Color.White else Dot.Fg, modifier = Modifier.size(22.dp))
        Label(label, color = if (primary) Color.White else Dot.Fg)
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
