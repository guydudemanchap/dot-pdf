package app.dotpdf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import app.dotpdf.edit.EditSession
import app.dotpdf.edit.InkEdit
import app.dotpdf.edit.TextEdit
import app.dotpdf.edit.newId
import app.dotpdf.edit.nightColor
import app.dotpdf.pdf.Glyph
import app.dotpdf.pdf.NormRect
import app.dotpdf.pdf.PageSize
import app.dotpdf.pdf.TextLayer
import app.dotpdf.util.Speaker
import app.dotpdf.util.agoText
import app.dotpdf.util.ensurePdf
import app.dotpdf.util.pad2
import app.dotpdf.util.safeShareName
import app.dotpdf.util.sizeText
import app.dotpdf.util.stripPdf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DotPdfStressTest {
    @Test
    fun editSessionUndoRedoStressAnd120CheckpointCap() {
        val session = EditSession()
        assertFalse(session.dirty)
        assertFalse(session.canUndo)
        assertFalse(session.canRedo)

        // Add 150 edits to stress the 120-checkpoint undo ring buffer.
        for (i in 1..150) {
            session.add(
                TextEdit(
                    id = newId(),
                    page = i % 5,
                    x = 0.1f,
                    y = 0.2f,
                    text = "Note $i",
                    size = 0.04f,
                    color = 0xFF111111.toInt(),
                ),
            )
        }
        assertEquals(150, session.items.size)
        assertTrue(session.canUndo)
        assertFalse(session.canRedo)

        var undoCount = 0
        while (session.canUndo) {
            session.undo()
            undoCount++
        }
        assertEquals(120, undoCount)
        assertEquals(30, session.items.size)
        assertTrue(session.canRedo)

        var redoCount = 0
        while (session.canRedo) {
            session.redo()
            redoCount++
        }
        assertEquals(120, redoCount)
        assertEquals(150, session.items.size)

        // In-place update does not clobber redo/undo unexpectedly; remove & clear tidy everything.
        val stroke = InkEdit(newId(), 0, listOf(Offset(0.1f, 0.1f), Offset(0.5f, 0.5f)), 0xFFD9652B.toInt(), 0.01f, false)
        session.add(stroke)
        session.update(stroke.copy(width = 0.02f))
        assertEquals(0.02f, (session.items.last() as InkEdit).width, 1e-6f)
        session.remove(stroke.id)
        assertEquals(150, session.items.size)
        session.clear()
        assertFalse(session.dirty)
        assertFalse(session.canUndo)
        assertFalse(session.canRedo)
    }

    @Test
    fun textLayerHandlesEmptyOutOfBoundsAndMultilineSelection() {
        // Regression: empty glyph list must never throw IndexOutOfBoundsException.
        val empty = emptyList<Glyph>()
        assertNull(TextLayer.nearest(empty, 0.5f, 0.5f, 0.1f))
        assertEquals(-1, TextLayer.closest(empty, 0.5f, 0.5f))
        assertTrue(TextLayer.word(empty, 0).isEmpty())
        assertEquals("", TextLayer.text(empty, 0, 5))
        assertEquals(0, TextLayer.wordCount(empty, 0, 5))
        assertTrue(TextLayer.lineRects(empty, 0, 5).isEmpty())

        // Out-of-bounds indices must also return safe defaults.
        val glyphs = listOf(
            Glyph("H", NormRect(0.10f, 0.10f, 0.12f, 0.14f), ""),
            Glyph("i", NormRect(0.12f, 0.10f, 0.14f, 0.14f), ""),
            Glyph("!", NormRect(0.16f, 0.10f, 0.18f, 0.14f), " "),
            Glyph("N", NormRect(0.10f, 0.20f, 0.12f, 0.24f), "\n"),
            Glyph("2", NormRect(0.12f, 0.20f, 0.14f, 0.24f), ""),
        )
        assertTrue(TextLayer.word(glyphs, -1).isEmpty())
        assertTrue(TextLayer.word(glyphs, 99).isEmpty())
        assertEquals(0, TextLayer.wordCount(glyphs, 3, 1))

        assertEquals(0..1, TextLayer.word(glyphs, 1))
        assertEquals("Hi !\nN2", TextLayer.text(glyphs, 0, 4))
        assertEquals(3, TextLayer.wordCount(glyphs, 0, 4))
        assertEquals(2, TextLayer.lineRects(glyphs, 0, 4).size)
        assertEquals(1, TextLayer.closest(glyphs, 0.13f, 0.12f))
    }

    @Test
    fun speakerChunkingAndFilenameSanitizationEdgeCases() {
        assertTrue(Speaker.splitChunks("   \n\t  ", 100).isEmpty())
        val dehyphenated = Speaker.splitChunks("inter-\nnational   docu-\nment. Next sentence here.", 30)
        assertTrue(dehyphenated.isNotEmpty())
        assertTrue(dehyphenated.all { it.length <= 30 })
        assertTrue(dehyphenated.joinToString(" ").contains("international document."))

        // 50KB document chunking stress
        val longDoc = ("Dot PDF reads smoothly on 120Hz displays. ").repeat(1200)
        val chunks = Speaker.splitChunks(longDoc, 3800)
        assertTrue(chunks.size > 10)
        assertTrue(chunks.all { it.length <= 3800 })

        // Safe share filename prevents path traversal and enforces .pdf
        assertEquals("report.pdf", safeShareName("report"))
        assertEquals("folder-sub-doc.pdf", safeShareName("folder/sub\\doc.pdf"))
        assertFalse(safeShareName("../../etc/passwd").contains(".."))
        assertFalse(safeShareName("../../etc/passwd").contains("/"))
        assertEquals("Document.pdf", safeShareName("   "))

        assertEquals("doc", stripPdf("doc.PDF"))
        assertEquals("doc.pdf", ensurePdf("doc"))
        assertEquals("05", pad2(5))
        assertEquals("", sizeText(0))
        assertEquals("1 KB", sizeText(100))
        assertEquals("2.0 MB", sizeText(2L * 1024 * 1024))
        assertEquals("", agoText(0))
        assertEquals("Just now", agoText(System.currentTimeMillis()))

        // PageSize ratio guards zero height; nightColor clamps channels in 0..1
        assertEquals(0.707f, PageSize(100f, 0f).ratio, 1e-4f)
        val nc = nightColor(Color(0.85f, 0.4f, 0.17f, 1f))
        assertTrue(nc.red in 0f..1f && nc.green in 0f..1f && nc.blue in 0f..1f)
    }
}
