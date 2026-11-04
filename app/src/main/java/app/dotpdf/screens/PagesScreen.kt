package app.dotpdf.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.dotpdf.pdf.PageSpec
import app.dotpdf.pdf.PdfView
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
import app.dotpdf.ui.Toaster
import app.dotpdf.util.pad2

/** Rotate, reorder, delete and extract pages. Nothing is written until Save. */
@Composable
fun PagesScreen(
    view: PdfView,
    version: Int,
    night: Boolean,
    onClose: () -> Unit,
    onApply: (List<PageSpec>) -> Unit,
    onExtract: (List<PageSpec>) -> Unit,
    onAddPdf: (List<PageSpec>) -> Unit,
) {
    val original = remember(view) { (0 until view.pageCount).map { PageSpec(it) } }
    val specs = remember(view) { mutableStateListOf<PageSpec>().apply { addAll(original) } }
    val selected = remember(view) { mutableStateListOf<Int>() } // source page numbers
    var askDiscard by remember { mutableStateOf(false) }
    val changed = specs.toList() != original

    fun close() { if (changed) askDiscard = true else onClose() }
    BackHandler { close() }

    fun selectedPositions() = specs.indices.filter { specs[it].src in selected }

    fun move(step: Int) {
        val positions = selectedPositions().let { if (step > 0) it.reversed() else it }
        for (p in positions) {
            val q = p + step
            if (q !in specs.indices || specs[q].src in selected) continue
            val tmp = specs[q]
            specs[q] = specs[p]
            specs[p] = tmp
        }
    }

    Column(Modifier.fillMaxSize().background(Dot.Bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTap(DotIcons.Back, "Back") { close() }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text("Organize pages", style = DotType.title)
                Label(if (selected.isEmpty()) "${specs.size} pages · tap to select" else "${selected.size} selected")
            }
            DotButton("Add PDF", icon = DotIcons.Plus, onClick = { onAddPdf(specs.toList()) })
            Spacer(Modifier.width(8.dp))
            DotButton("Save", primary = true, enabled = changed, onClick = { onApply(specs.toList()) })
            Spacer(Modifier.width(8.dp))
        }
        Hairline()
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            itemsIndexed(specs, key = { _, s -> s.src }) { pos, spec ->
                val on = spec.src in selected
                Column(
                    Modifier.clickable {
                        if (on) selected.remove(spec.src) else selected.add(spec.src)
                    },
                ) {
                    Box {
                        Thumb(
                            view, spec.src, version, night,
                            Modifier.fillMaxWidth().aspectRatio(1f),
                            highlighted = on, rotate = spec.rotate,
                        )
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
                        DotsText(pad2(pos + 1), size = 13, color = if (on) Dot.Accent else Dot.Fg)
                        if (spec.src != pos || spec.rotate != 0) {
                            Spacer(Modifier.width(6.dp))
                            Label("was ${spec.src + 1}" + if (spec.rotate != 0) " · ${spec.rotate}°" else "")
                        }
                    }
                }
            }
        }
        Hairline()
        val any = selected.isNotEmpty()
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            BarAction(DotIcons.Rotate, "Rotate", enabled = any) {
                for (i in specs.indices) {
                    if (specs[i].src in selected) specs[i] = specs[i].copy(rotate = (specs[i].rotate + 90) % 360)
                }
            }
            BarAction(DotIcons.Back, "Earlier", enabled = any) { move(-1) }
            BarAction(DotIcons.Forward, "Later", enabled = any) { move(1) }
            BarAction(DotIcons.Extract, "Extract", enabled = any) {
                onExtract(specs.filter { it.src in selected })
            }
            BarAction(DotIcons.Trash, "Delete", enabled = any) {
                if (selected.size >= specs.size) {
                    Toaster.show("A PDF needs at least one page.")
                } else {
                    specs.removeAll { it.src in selected }
                    selected.clear()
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
