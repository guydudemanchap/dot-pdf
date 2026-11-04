package app.dotpdf.edit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import java.util.concurrent.atomic.AtomicLong

/**
 * Every position is normalized to the page as it is displayed: x and y run 0..1 from the top-left,
 * widths and font sizes are fractions of the displayed page width.
 */
sealed class Edit {
    abstract val id: Long
    abstract val page: Int
}

data class InkEdit(
    override val id: Long,
    override val page: Int,
    val points: List<Offset>,
    val color: Int,
    val width: Float,
    val marker: Boolean,
) : Edit()

data class TextEdit(
    override val id: Long,
    override val page: Int,
    val x: Float,
    val y: Float,
    val text: String,
    val size: Float,
    val color: Int,
) : Edit()

data class StampEdit(
    override val id: Long,
    override val page: Int,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val path: String,
) : Edit()

enum class Tool { NONE, PEN, MARKER, ERASER, TEXT, SIGN }

/** The stroke being drawn right now, before the finger lifts. */
data class DraftInk(val page: Int, val points: List<Offset>)

private val ids = AtomicLong(System.currentTimeMillis())
fun newId(): Long = ids.incrementAndGet()

/** Pending edits with undo and redo. Nothing touches the file until Save. */
class EditSession {
    val items = mutableStateListOf<Edit>()
    private val undoStack = ArrayDeque<List<Edit>>()
    private val redoStack = ArrayDeque<List<Edit>>()
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    val dirty: Boolean get() = items.isNotEmpty()

    private fun sync() {
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
    }

    /** Call before a change so it can be undone. */
    fun checkpoint() {
        undoStack.addLast(items.toList())
        if (undoStack.size > 120) undoStack.removeFirst()
        redoStack.clear()
        sync()
    }

    fun add(e: Edit) {
        checkpoint()
        items.add(e)
    }

    /** Several edits that undo together, like a highlight across three lines. */
    fun addAll(list: List<Edit>) {
        if (list.isEmpty()) return
        checkpoint()
        items.addAll(list)
    }

    /** Replace without a checkpoint; used while dragging after a checkpoint at drag start. */
    fun update(e: Edit) {
        val i = items.indexOfFirst { it.id == e.id }
        if (i >= 0) items[i] = e
    }

    fun remove(id: Long) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        checkpoint()
        items.removeAt(i)
    }

    fun removeSilently(ids: Set<Long>) {
        items.removeAll { it.id in ids }
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(items.toList())
        items.clear()
        items.addAll(prev)
        sync()
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(items.toList())
        items.clear()
        items.addAll(next)
        sync()
    }

    fun clear() {
        items.clear()
        undoStack.clear()
        redoStack.clear()
        sync()
    }
}

/** Ink colours offered in the markup bar. */
val InkColors = listOf(
    0xFF111111.toInt(), // ink black
    0xFFD9652B.toInt(), // matte orange
    0xFF2F6FDE.toInt(), // blue
    0xFFD93636.toInt(), // red
    0xFF1F9D57.toInt(), // green
)
val MarkerColors = listOf(
    0xFFFFD43B.toInt(), // yellow
    0xFFD9652B.toInt(), // orange
    0xFF7DD3FC.toInt(), // sky
    0xFF86EFAC.toInt(), // mint
    0xFFF9A8D4.toInt(), // pink
)

/**
 * Night pages invert the PDF and rotate hue 180 degrees, so orange stays orange.
 * The same matrix is applied to overlay colours so edits look the way they will on the page.
 */
val NightMatrix = floatArrayOf(
    0.574f * 0.92f, -1.430f * 0.92f, -0.144f * 0.92f, 0f, 255f * 0.92f,
    -0.426f * 0.92f, -0.430f * 0.92f, -0.144f * 0.92f, 0f, 255f * 0.92f,
    -0.426f * 0.92f, -1.430f * 0.92f, 0.856f * 0.92f, 0f, 255f * 0.92f,
    0f, 0f, 0f, 1f, 0f,
)

fun nightColor(c: Color): Color {
    val r = c.red * 255f
    val g = c.green * 255f
    val b = c.blue * 255f
    val m = NightMatrix
    fun ch(i: Int) = ((m[i] * r + m[i + 1] * g + m[i + 2] * b + m[i + 4]) / 255f).coerceIn(0f, 1f)
    return Color(ch(0), ch(5), ch(10), c.alpha)
}
