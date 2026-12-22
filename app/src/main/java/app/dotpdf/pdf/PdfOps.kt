package app.dotpdf.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.net.Uri
import app.dotpdf.R
import app.dotpdf.edit.Edit
import app.dotpdf.edit.InkEdit
import app.dotpdf.edit.StampEdit
import app.dotpdf.edit.TextEdit
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDPushButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode as PdfBlendMode

data class NormRect(val l: Float, val t: Float, val r: Float, val b: Float)
data class SearchHit(val page: Int, val rects: List<NormRect>, val snippet: String, val count: Int)
data class OutlineItem(val title: String, val depth: Int, val page: Int?)
/**
 * One page of a rebuilt PDF: which original page it comes from and how much extra to turn it.
 * A [blank] page takes its size from [src]. [id] tells copies of the same page apart.
 */
data class PageSpec(val src: Int, val rotate: Int = 0, val blank: Boolean = false, val id: Long = src.toLong())

private val specIds = java.util.concurrent.atomic.AtomicLong(1L shl 40)
fun newSpecId(): Long = specIds.incrementAndGet()

enum class FieldKind { TEXT, CHECK, RADIO, CHOICE }
data class FormField(
    val name: String,
    val label: String,
    val kind: FieldKind,
    val value: String,
    val checked: Boolean,
    val options: List<Pair<String, String>>,
    val readOnly: Boolean,
    val multiline: Boolean,
)

/** Everything that changes a PDF goes through here. Run all of it off the main thread. */
object PdfOps {

    private fun normRot(r: Int) = ((r % 360) + 360) % 360

    /** Maps a point in PDF space (relative to the crop box) to the displayed page, 0..1 from top-left. */
    private fun toDisplay(px: Float, py: Float, w: Float, h: Float, rot: Int): Pair<Float, Float> = when (rot) {
        90 -> Pair(py / h, px / w)
        180 -> Pair(1f - px / w, py / h)
        270 -> Pair(1f - py / h, 1f - px / w)
        else -> Pair(px / w, 1f - py / h)
    }

    // ---------------------------------------------------------------- edits

    /** Burns pending edits into the page content and writes a new file. */
    fun applyEdits(context: Context, src: File, edits: List<Edit>, dst: File) {
        PDDocument.load(src).use { doc ->
            for ((pageIndex, list) in edits.groupBy { it.page }) {
                if (pageIndex !in 0 until doc.numberOfPages) continue
                val page = doc.getPage(pageIndex)
                val box = page.cropBox
                val x0 = box.lowerLeftX
                val y0 = box.lowerLeftY
                val w = box.width
                val h = box.height
                val rot = normRot(page.rotation)
                val dw = if (rot == 90 || rot == 270) h else w
                val dh = if (rot == 90 || rot == 270) w else h
                // Display space: points, origin top-left, y pointing down.
                val toPdf = when (rot) {
                    90 -> Matrix(0f, 1f, 1f, 0f, x0, y0)
                    180 -> Matrix(-1f, 0f, 0f, 1f, x0 + w, y0)
                    270 -> Matrix(0f, -1f, -1f, 0f, x0 + w, y0 + h)
                    else -> Matrix(1f, 0f, 0f, -1f, x0, y0 + h)
                }
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.saveGraphicsState()
                    cs.transform(toPdf)
                    // Draw markers first so pen ink and text sit on top.
                    val ordered = list.sortedBy { if (it is InkEdit && it.marker) 0 else 1 }
                    for (e in ordered) {
                        when (e) {
                            is InkEdit -> drawInk(cs, e, dw, dh)
                            is TextEdit -> drawText(context, doc, cs, e, dw, dh)
                            is StampEdit -> drawStamp(doc, cs, e, dw, dh)
                        }
                    }
                    cs.restoreGraphicsState()
                }
            }
            doc.save(dst)
        }
    }

    private fun rgb(color: Int) = Triple(((color shr 16) and 0xFF) / 255f, ((color shr 8) and 0xFF) / 255f, (color and 0xFF) / 255f)

    private fun drawInk(cs: PDPageContentStream, e: InkEdit, dw: Float, dh: Float) {
        if (e.points.isEmpty()) return
        cs.saveGraphicsState()
        val gs = PDExtendedGraphicsState()
        if (e.marker) {
            gs.setStrokingAlphaConstant(0.4f)
            gs.setBlendMode(PdfBlendMode.MULTIPLY)
        } else {
            gs.setStrokingAlphaConstant(1f)
        }
        cs.setGraphicsStateParameters(gs)
        val (r, g, b) = rgb(e.color)
        cs.setStrokingColor(r, g, b)
        cs.setLineWidth(max(0.4f, e.width * dw))
        cs.setLineCapStyle(if (e.marker) 2 else 1)
        cs.setLineJoinStyle(1)
        val first = e.points.first()
        cs.moveTo(first.x * dw, first.y * dh)
        if (e.points.size == 1) {
            cs.lineTo(first.x * dw + 0.01f, first.y * dh)
        } else {
            for (i in 1 until e.points.size) {
                val p = e.points[i]
                cs.lineTo(p.x * dw, p.y * dh)
            }
        }
        cs.stroke()
        cs.restoreGraphicsState()
    }

    private val systemFonts = listOf(
        "/system/fonts/NotoSansDevanagari-Regular.ttf",
        "/system/fonts/NotoSansBengali-Regular.ttf",
        "/system/fonts/NotoSansTamil-Regular.ttf",
        "/system/fonts/NotoSansTelugu-Regular.ttf",
        "/system/fonts/NotoSansGujarati-Regular.ttf",
        "/system/fonts/NotoSansKannada-Regular.ttf",
        "/system/fonts/NotoSansMalayalam-Regular.ttf",
        "/system/fonts/NotoSansGurmukhi-Regular.ttf",
        "/system/fonts/Roboto-Regular.ttf",
    )

    /** Embeds Geist, or the first system font that has every character in the text. */
    private fun fontFor(context: Context, doc: PDDocument, text: String): PDFont {
        val sample = text.replace("\n", "").replace("\r", "")
        val sources = ArrayList<() -> InputStream>()
        sources.add { context.resources.openRawResource(R.font.geist_regular) }
        for (path in systemFonts) {
            val f = File(path)
            if (f.exists()) sources.add { f.inputStream() }
        }
        for (open in sources) {
            try {
                val font = open().use { PDType0Font.load(doc, it, true) }
                font.getStringWidth(sample)
                return font
            } catch (_: Exception) {
                // try the next font
            }
        }
        return PDType1Font.HELVETICA
    }

    private fun drawText(context: Context, doc: PDDocument, cs: PDPageContentStream, e: TextEdit, dw: Float, dh: Float) {
        if (e.text.isBlank()) return
        val font = fontFor(context, doc, e.text)
        val size = max(4f, e.size * dw)
        val lineHeight = size * 1.25f
        val (r, g, b) = rgb(e.color)
        e.text.split("\n").forEachIndexed { i, line ->
            if (line.isEmpty()) return@forEachIndexed
            val safe = try { font.getStringWidth(line); line } catch (_: Exception) { line.filter { it.code < 128 } }
            cs.beginText()
            cs.setFont(font, size)
            cs.setNonStrokingColor(r, g, b)
            // Flip back to text space so the glyphs stand upright in our y-down display space.
            cs.setTextMatrix(Matrix(1f, 0f, 0f, -1f, e.x * dw, e.y * dh + size * 0.92f + i * lineHeight))
            cs.showText(safe)
            cs.endText()
        }
    }

    private fun drawStamp(doc: PDDocument, cs: PDPageContentStream, e: StampEdit, dw: Float, dh: Float) {
        val bmp = BitmapFactory.decodeFile(e.path) ?: return
        try {
            val img = LosslessFactory.createFromImage(doc, bmp)
            val x = e.x * dw
            val y = e.y * dh
            val w = e.w * dw
            val h = e.h * dh
            cs.drawImage(img, Matrix(w, 0f, 0f, -h, x, y + h))
        } finally {
            bmp.recycle()
        }
    }

    // ---------------------------------------------------------------- forms

    fun hasForm(file: File): Boolean = try {
        PDDocument.load(file).use { doc ->
            val form = doc.documentCatalog.acroForm ?: return@use false
            form.fieldTree.any { it !is PDSignatureField && it !is PDPushButton && it.widgets.isNotEmpty() }
        }
    } catch (_: Exception) {
        false
    }

    fun readForm(file: File): List<FormField> = PDDocument.load(file).use { doc ->
        val form = doc.documentCatalog.acroForm ?: return@use emptyList()
        form.fieldTree.mapNotNull { f ->
            val label = f.alternateFieldName?.takeIf { it.isNotBlank() }
                ?: f.partialName?.takeIf { it.isNotBlank() }
                ?: f.fullyQualifiedName
            when (f) {
                is PDSignatureField, is PDPushButton -> null
                is PDCheckBox -> FormField(f.fullyQualifiedName, label, FieldKind.CHECK, "", f.isChecked, emptyList(), f.isReadOnly, false)
                is PDRadioButton -> FormField(
                    f.fullyQualifiedName, label, FieldKind.RADIO, f.valueAsString ?: "", false,
                    f.onValues.map { it to it }, f.isReadOnly, false,
                )
                is PDChoice -> {
                    val exports = f.optionsExportValues ?: emptyList()
                    val shown = f.optionsDisplayValues ?: emptyList()
                    val opts = exports.indices.map { i -> exports[i] to (shown.getOrNull(i) ?: exports[i]) }
                    FormField(f.fullyQualifiedName, label, FieldKind.CHOICE, f.valueAsString ?: "", false, opts, f.isReadOnly, false)
                }
                is PDTextField -> FormField(
                    f.fullyQualifiedName, label, FieldKind.TEXT, f.value ?: "", false, emptyList(), f.isReadOnly, f.isMultiline,
                )
                else -> null
            }
        }
    }

    /** Writes field values; returns the labels of fields that could not be filled. */
    fun writeForm(src: File, values: Map<String, String>, flatten: Boolean, dst: File): List<String> {
        PDDocument.load(src).use { doc ->
            val form = doc.documentCatalog.acroForm ?: throw IOException("This PDF has no form fields.")
            val failed = ArrayList<String>()
            for ((name, v) in values) {
                val f = form.getField(name) ?: continue
                try {
                    when (f) {
                        is PDCheckBox -> if (v == "true") f.check() else f.unCheck()
                        is PDRadioButton -> if (v.isNotEmpty()) f.setValue(v)
                        is PDChoice -> f.setValue(v)
                        is PDTextField -> f.setValue(v)
                    }
                } catch (_: Exception) {
                    try {
                        f.cosObject.setString(COSName.V, v)
                        form.setNeedAppearances(true)
                    } catch (_: Exception) {
                        failed.add(f.partialName ?: name)
                    }
                }
            }
            if (flatten) {
                try { form.flatten() } catch (_: Exception) { }
            }
            doc.save(dst)
            return failed
        }
    }

    // ---------------------------------------------------------------- text, search, outline

    private class PositionStripper : PDFTextStripper() {
        val runs = ArrayList<Pair<String, List<TextPosition>>>()
        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            if (text != null && textPositions != null) runs.add(text to ArrayList(textPositions))
        }
    }

    fun searchPage(doc: PDDocument, pageIndex: Int, needle: String): SearchHit? {
        if (needle.isBlank()) return null
        val page = doc.getPage(pageIndex)
        val crop = page.cropBox
        val w = crop.width
        val h = crop.height
        val rot = normRot(page.rotation)
        val stripper = PositionStripper()
        stripper.setSortByPosition(true)
        stripper.setStartPage(pageIndex + 1)
        stripper.setEndPage(pageIndex + 1)
        stripper.getText(doc)
        val q = needle.lowercase()
        val rects = ArrayList<NormRect>()
        var snippet = ""
        for ((text, positions) in stripper.runs) {
            val hay = text.lowercase()
            var from = 0
            while (true) {
                val at = hay.indexOf(q, from)
                if (at < 0) break
                from = at + q.length
                if (snippet.isEmpty()) {
                    val start = max(0, at - 40)
                    val end = min(text.length, at + q.length + 60)
                    snippet = (if (start > 0) "…" else "") + text.substring(start, end).trim() + (if (end < text.length) "…" else "")
                }
                if (positions.isEmpty()) continue
                val ratio = positions.size.toFloat() / text.length.coerceAtLeast(1)
                val s = (at * ratio).toInt().coerceIn(0, positions.size - 1)
                val e = ((at + q.length) * ratio).roundToInt().coerceIn(s + 1, positions.size)
                var minU = 1f; var minV = 1f; var maxU = 0f; var maxV = 0f
                for (tp in positions.subList(s, e)) {
                    val x = tp.textMatrix.translateX
                    val y = tp.textMatrix.translateY
                    val gw = tp.widthDirAdj
                    val gh = if (tp.heightDir > 0f) tp.heightDir else tp.fontSizeInPt
                    for ((cx, cy) in listOf(x to y - gh * 0.25f, x + gw to y - gh * 0.25f, x to y + gh, x + gw to y + gh)) {
                        val (u, v) = toDisplay(cx, cy, w, h, rot)
                        minU = min(minU, u); maxU = max(maxU, u); minV = min(minV, v); maxV = max(maxV, v)
                    }
                }
                if (maxU > minU && maxV > minV) rects.add(NormRect(minU, minV, maxU, maxV))
            }
        }
        if (snippet.isEmpty()) return null
        return SearchHit(pageIndex, rects, snippet, rects.size.coerceAtLeast(1))
    }

    fun pageText(doc: PDDocument, pageIndex: Int): String {
        val s = PDFTextStripper()
        s.setStartPage(pageIndex + 1)
        s.setEndPage(pageIndex + 1)
        return s.getText(doc)
    }

    fun outline(file: File): List<OutlineItem> = try {
        PDDocument.load(file).use { doc ->
            val root = doc.documentCatalog.documentOutline ?: return@use emptyList()
            val out = ArrayList<OutlineItem>()
            fun walk(items: Iterable<PDOutlineItem>, depth: Int) {
                for (item in items) {
                    if (out.size > 600) return
                    val page = try {
                        item.findDestinationPage(doc)?.let { p -> doc.pages.indexOf(p).takeIf { it >= 0 } }
                    } catch (_: Exception) { null }
                    out.add(OutlineItem(item.title ?: "Untitled", depth, page))
                    if (item.hasChildren()) walk(item.children(), depth + 1)
                }
            }
            walk(root.children(), 0)
            out
        }
    } catch (_: Exception) {
        emptyList()
    }

    // ---------------------------------------------------------------- pages

    /** Writes the pages in a new order with extra rotation. Also used to extract a selection. */
    fun rebuild(src: File, specs: List<PageSpec>, dst: File) {
        PDDocument.load(src).use { doc ->
            val originals = (0 until doc.numberOfPages).map { doc.getPage(it) }
            val baseRot = originals.map { normRot(it.rotation) }
            // Copy inherited attributes onto each page before pages are moved or copied.
            for (p in originals) {
                p.mediaBox = p.mediaBox
                p.cropBox = p.cropBox
                p.resources = p.resources
            }
            val used = BooleanArray(originals.size)
            val pages = specs.map { spec ->
                val base = originals[spec.src]
                val page = when {
                    spec.blank -> PDPage(PDRectangle(base.cropBox.width, base.cropBox.height))
                    used[spec.src] -> PDPage(COSDictionary(base.cosObject)).also { copy ->
                        // A copy shares the drawing but not the clickable bits, which belong to one page.
                        copy.cosObject.removeItem(COSName.ANNOTS)
                    }
                    else -> {
                        used[spec.src] = true
                        base
                    }
                }
                page.rotation = normRot(baseRot[spec.src] + spec.rotate)
                page
            }
            while (doc.numberOfPages > 0) doc.removePage(0)
            pages.forEach { doc.addPage(it) }
            doc.save(dst)
        }
    }

    fun merge(files: List<File>, dst: File) {
        val merger = PDFMergerUtility()
        files.forEach { merger.addSource(it) }
        merger.setDestinationFileName(dst.path)
        merger.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
    }

    /** Re-encodes large photos inside the PDF. Text and drawings stay sharp. Returns images changed. */
    fun compress(src: File, dst: File, maxSide: Int = 1600, quality: Float = 0.6f): Int {
        var changed = 0
        PDDocument.load(src).use { doc ->
            for (page in doc.pages) {
                val res = page.resources ?: continue
                for (name in res.xObjectNames.toList()) {
                    val xo = try { res.getXObject(name) } catch (_: Exception) { null }
                    if (xo !is PDImageXObject) continue
                    if (xo.isStencil || xo.cosObject.containsKey(COSName.SMASK)) continue
                    val bmp = try { xo.image } catch (_: Throwable) { null } ?: continue
                    if (bmp.width.toLong() * bmp.height < 250_000L) continue
                    val scale = min(1f, maxSide.toFloat() / max(bmp.width, bmp.height))
                    val scaled = if (scale < 1f) {
                        Bitmap.createScaledBitmap(bmp, (bmp.width * scale).roundToInt().coerceAtLeast(1), (bmp.height * scale).roundToInt().coerceAtLeast(1), true)
                    } else bmp
                    try {
                        val jpeg = JPEGFactory.createFromImage(doc, onWhite(scaled), quality)
                        res.put(name, jpeg)
                        changed++
                    } catch (_: Throwable) {
                        // keep the original image
                    }
                }
            }
            doc.save(dst)
        }
        return changed
    }

    private fun onWhite(src: Bitmap): Bitmap {
        if (!src.hasAlpha()) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(android.graphics.Color.WHITE)
        c.drawBitmap(src, 0f, 0f, null)
        return out
    }

    fun protect(src: File, password: String, dst: File) {
        PDDocument.load(src).use { doc ->
            val policy = StandardProtectionPolicy(password, password, AccessPermission())
            policy.setEncryptionKeyLength(256)
            doc.protect(policy)
            doc.save(dst)
        }
    }

    /** Opens a locked PDF with its password and saves an unlocked copy. Throws if the password is wrong. */
    fun decrypt(src: File, password: String, dst: File) {
        PDDocument.load(src, password).use { doc ->
            doc.setAllSecurityToBeRemoved(true)
            doc.save(dst)
        }
    }

    fun imagesToPdf(context: Context, uris: List<Uri>, dst: File) {
        PDDocument().use { doc ->
            for (uri in uris) {
                val bmp = decodeScaled(context, uri, 2200) ?: continue
                val a4 = PDRectangle.A4
                val rect = if (bmp.width > bmp.height) PDRectangle(a4.height, a4.width) else PDRectangle(a4.width, a4.height)
                val page = PDPage(rect)
                doc.addPage(page)
                val img = JPEGFactory.createFromImage(doc, onWhite(bmp), 0.85f)
                val margin = 18f
                val scale = min((rect.width - 2 * margin) / bmp.width, (rect.height - 2 * margin) / bmp.height)
                val w = bmp.width * scale
                val h = bmp.height * scale
                PDPageContentStream(doc, page).use { cs ->
                    cs.drawImage(img, (rect.width - w) / 2f, (rect.height - h) / 2f, w, h)
                }
            }
            if (doc.numberOfPages == 0) throw IOException("None of those photos could be read.")
            doc.save(dst)
        }
    }

    private fun decodeScaled(context: Context, uri: Uri, maxSide: Int): Bitmap? = try {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val s = info.size
            val scale = min(1f, maxSide.toFloat() / max(s.width, s.height))
            if (scale < 1f) decoder.setTargetSize((s.width * scale).roundToInt().coerceAtLeast(1), (s.height * scale).roundToInt().coerceAtLeast(1))
        }
    } catch (_: Exception) {
        null
    }
}
