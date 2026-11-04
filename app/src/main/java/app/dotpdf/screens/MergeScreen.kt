package app.dotpdf.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.dotpdf.DotApplication
import app.dotpdf.pdf.PdfOps
import app.dotpdf.ui.Dot
import app.dotpdf.ui.DotButton
import app.dotpdf.ui.DotField
import app.dotpdf.ui.DotIcons
import app.dotpdf.ui.DotType
import app.dotpdf.ui.DotsText
import app.dotpdf.ui.Hairline
import app.dotpdf.ui.IconTap
import app.dotpdf.ui.Label
import app.dotpdf.ui.Toaster
import app.dotpdf.util.copyUriTo
import app.dotpdf.util.displayName
import app.dotpdf.util.pad2
import app.dotpdf.util.stripPdf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class MergeItem(val uri: Uri, val name: String)

@Composable
fun MergeScreen(initial: List<Uri>, onBack: () -> Unit, onDone: (String) -> Unit, setBusy: (String?) -> Unit) {
    val context = LocalContext.current
    val lib = DotApplication.library
    val scope = rememberCoroutineScope()
    val items = remember {
        mutableStateListOf<MergeItem>().apply {
            addAll(initial.map { MergeItem(it, stripPdf(displayName(context, it) ?: "PDF")) })
        }
    }
    var name by remember { mutableStateOf("Merged " + SimpleDateFormat("d MMM", Locale.getDefault()).format(Date())) }
    BackHandler(onBack = onBack)

    val addLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        items.addAll(uris.map { MergeItem(it, stripPdf(displayName(context, it) ?: "PDF")) })
    }

    fun merge() {
        scope.launch {
            setBusy("Merging")
            val temps = ArrayList<File>()
            try {
                val out = lib.tempFile("merged")
                withContext(Dispatchers.IO) {
                    for (it in items) {
                        val t = lib.tempFile("part")
                        copyUriTo(context, it.uri, t)
                        temps.add(t)
                    }
                    PdfOps.merge(temps, out)
                }
                onDone(lib.addFile(out, name.ifBlank { "Merged" }).id)
            } catch (e: Exception) {
                Toaster.show("Couldn’t merge. If one of the PDFs is locked, open and unlock it first.")
            } finally {
                temps.forEach { it.delete() }
                setBusy(null)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Dot.Bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTap(DotIcons.Back, "Back", onClick = onBack)
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text("Merge PDFs", style = DotType.title)
                Label("${items.size} files · top to bottom")
            }
        }
        Hairline()
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Name of the new PDF")
            DotField(name, { name = it }, Modifier.fillMaxWidth())
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 18.dp)) {
            itemsIndexed(items, key = { i, it -> "${it.uri}#$i" }) { i, it ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    DotsText(pad2(i + 1), size = 18, color = Dot.Accent)
                    Text(it.name, style = DotType.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                    IconTap(DotIcons.Up, "Move up", enabled = i > 0) {
                        val t = items[i - 1]; items[i - 1] = items[i]; items[i] = t
                    }
                    IconTap(DotIcons.Down, "Move down", enabled = i < items.lastIndex) {
                        val t = items[i + 1]; items[i + 1] = items[i]; items[i] = t
                    }
                    IconTap(DotIcons.Close, "Remove") { items.removeAt(i) }
                }
                Hairline()
            }
        }
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DotButton("Add PDFs", Modifier.weight(1f), icon = DotIcons.Plus, onClick = { addLauncher.launch(arrayOf("application/pdf")) })
            DotButton("Merge", Modifier.weight(1f), primary = true, enabled = items.size >= 2, onClick = { merge() })
        }
        Spacer(Modifier.height(2.dp))
    }
}
