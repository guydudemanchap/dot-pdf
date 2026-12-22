package app.dotpdf.pdf

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One letter on the page. [before] is what separates it from the previous letter: "", " " or "\n". */
data class Glyph(val text: String, val rect: NormRect, val before: String)

/** A tappable area: either a page in this PDF or a web address. */
data class PageLink(val rect: NormRect, val page: Int?, val url: String?)

/** Letters with positions for selecting and marking text, and the links on each page. */
object TextLayer {

    private fun normRot(r: Int) = ((r % 360) + 360) % 360

    private fun toDisplay(px: Float, py: Float, w: Float, h: Float, rot: Int): Pair<Float, Float> = when (rot) {
        90 -> Pair(py / h, px / w)
        180 -> Pair(1f - px / w, py / h)
        270 -> Pair(1f - py / h, 1f - px / w)
        else -> Pair(px / w, 1f - py / h)
    }

    private fun box(points: List<Pair<Float, Float>>, w: Float, h: Float, rot: Int): NormRect? {
        if (w <= 0f || h <= 0f) return null
        var minU = Float.MAX_VALUE
        var minV = Float.MAX_VALUE
        var maxU = -Float.MAX_VALUE
        var maxV = -Float.MAX_VALUE
        for ((x, y) in points) {
            val (u, v) = toDisplay(x, y, w, h, rot)
            minU = min(minU, u); maxU = max(maxU, u); minV = min(minV, v); maxV = max(maxV, v)
        }
        if (!(maxU > minU && maxV > minV)) return null
        return NormRect(minU.coerceIn(0f, 1f), minV.coerceIn(0f, 1f), maxU.coerceIn(0f, 1f), maxV.coerceIn(0f, 1f))
    }

    /** PDFTextStripper hands over one word at a time. */
    private class WordStripper : PDFTextStripper() {
        val words = ArrayList<List<TextPosition>>()
        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            if (!textPositions.isNullOrEmpty()) words.add(ArrayList(textPositions))
        }
    }

    fun glyphs(doc: PDDocument, pageIndex: Int): List<Glyph> {
        val page = doc.getPage(pageIndex)
        val crop = page.cropBox
        val w = crop.width
        val h = crop.height
        val rot = normRot(page.rotation)
        val stripper = WordStripper()
        stripper.setSortByPosition(true)
        stripper.setStartPage(pageIndex + 1)
        stripper.setEndPage(pageIndex + 1)
        stripper.getText(doc)
        val out = ArrayList<Glyph>()
        var prev: NormRect? = null
        for (word in stripper.words) {
            var first = true
            for (tp in word) {
                val u = tp.unicode ?: continue
                if (u.isBlank()) continue
                val x = tp.textMatrix.translateX
                val y = tp.textMatrix.translateY
                val gw = tp.widthDirAdj
                val gh = if (tp.heightDir > 0f) tp.heightDir else tp.fontSizeInPt
                val r = box(listOf(x to y - gh * 0.25f, x + gw to y - gh * 0.25f, x to y + gh, x + gw to y + gh), w, h, rot) ?: continue
                val p = prev
                val before = when {
                    out.isEmpty() -> ""
                    !first -> ""
                    p != null && sameLine(p, r) -> " "
                    else -> "\n"
                }
                out.add(Glyph(u, r, before))
                prev = r
                first = false
            }
        }
        return out
    }

    private fun sameLine(a: NormRect, b: NormRect): Boolean {
        val overlap = min(a.b, b.b) - max(a.t, b.t)
        return overlap > 0.5f * min(a.b - a.t, b.b - b.t)
    }

    private fun union(a: NormRect, b: NormRect) = NormRect(min(a.l, b.l), min(a.t, b.t), max(a.r, b.r), max(a.b, b.b))

    private fun dist(r: NormRect, x: Float, y: Float): Float {
        val dx = max(max(r.l - x, 0f), x - r.r)
        val dy = max(max(r.t - y, 0f), y - r.b)
        return sqrt(dx * dx + dy * dy)
    }

    /** The letter under the finger, or within [maxDist] of it. */
    fun nearest(gl: List<Glyph>, x: Float, y: Float, maxDist: Float): Int? {
        var best = -1
        var bestD = Float.MAX_VALUE
        gl.forEachIndexed { i, g ->
            val d = dist(g.rect, x, y)
            if (d < bestD) { bestD = d; best = i }
        }
        return if (best >= 0 && bestD <= maxDist) best else null
    }

    /** The letter a dragged handle should snap to; prefers staying on the same line. */
    fun closest(gl: List<Glyph>, x: Float, y: Float): Int {
        if (gl.isEmpty()) return -1
        var best = 0
        var bestD = Float.MAX_VALUE
        gl.forEachIndexed { i, g ->
            val r = g.rect
            val dy = max(max(r.t - y, 0f), y - r.b)
            val dx = abs((r.l + r.r) / 2f - x)
            val d = dy * 4f + dx
            if (d < bestD) { bestD = d; best = i }
        }
        return best
    }

    /** The whole word around letter [i]. */
    fun word(gl: List<Glyph>, i: Int): IntRange {
        if (gl.isEmpty() || i !in gl.indices) return IntRange.EMPTY
        var s = i
        while (s > 0 && gl[s].before.isEmpty()) s--
        var e = i
        while (e + 1 < gl.size && gl[e + 1].before.isEmpty()) e++
        return s..e
    }

    fun text(gl: List<Glyph>, s: Int, e: Int): String = buildString {
        if (gl.isEmpty() || s > e) return@buildString
        for (k in s..e) {
            val g = gl.getOrNull(k) ?: continue
            if (k > s) append(g.before)
            append(g.text)
        }
    }

    fun wordCount(gl: List<Glyph>, s: Int, e: Int): Int {
        if (gl.isEmpty() || s > e || s !in gl.indices) return 0
        val end = e.coerceAtMost(gl.lastIndex)
        return 1 + (s + 1..end).count { k -> gl.getOrNull(k)?.before?.isNotEmpty() == true }
    }

    /** One rectangle per line of the selection, for drawing and for highlights. */
    fun lineRects(gl: List<Glyph>, s: Int, e: Int): List<NormRect> {
        val out = ArrayList<NormRect>()
        var cur: NormRect? = null
        for (k in s..e) {
            val g = gl.getOrNull(k) ?: continue
            val c = cur
            cur = if (c == null || (k != s && g.before == "\n") || !sameLine(c, g.rect)) {
                if (c != null) out.add(c)
                g.rect
            } else {
                union(c, g.rect)
            }
        }
        cur?.let { out.add(it) }
        return out
    }

    // ---------------------------------------------------------------- links

    fun links(doc: PDDocument): Map<Int, List<PageLink>> {
        val out = HashMap<Int, List<PageLink>>()
        for (i in 0 until doc.numberOfPages) {
            val page = doc.getPage(i)
            val anns = try { page.annotations } catch (_: Exception) { continue }
            val crop = page.cropBox
            val w = crop.width
            val h = crop.height
            val rot = normRot(page.rotation)
            val list = ArrayList<PageLink>()
            for (a in anns) {
                if (a !is PDAnnotationLink) continue
                val r = a.rectangle ?: continue
                val x0 = r.lowerLeftX - crop.lowerLeftX
                val y0 = r.lowerLeftY - crop.lowerLeftY
                val x1 = r.upperRightX - crop.lowerLeftX
                val y1 = r.upperRightY - crop.lowerLeftY
                val rect = box(listOf(x0 to y0, x1 to y0, x0 to y1, x1 to y1), w, h, rot) ?: continue
                var url: String? = null
                var dest: PDDestination? = null
                try {
                    when (val act = a.action) {
                        is PDActionURI -> url = act.uri
                        is PDActionGoTo -> dest = act.destination
                        else -> Unit
                    }
                    if (url == null && dest == null) dest = a.destination
                } catch (_: Exception) {
                    // a broken link is just not a link
                }
                val target = try { resolve(doc, dest) } catch (_: Exception) { null }
                if (!url.isNullOrBlank() || target != null) list.add(PageLink(rect, target, url?.takeIf { it.isNotBlank() }))
            }
            if (list.isNotEmpty()) out[i] = list
        }
        return out
    }

    private fun resolve(doc: PDDocument, d: PDDestination?): Int? {
        val pd: PDPageDestination = when (d) {
            is PDPageDestination -> d
            is PDNamedDestination -> doc.documentCatalog.findNamedDestinationPage(d)
            else -> null
        } ?: return null
        val n = pd.retrievePageNumber()
        return if (n in 0 until doc.numberOfPages) n else null
    }
}
