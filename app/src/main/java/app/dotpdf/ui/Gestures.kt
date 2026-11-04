package app.dotpdf.ui

import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange

enum class Press { TAP, LONG, CANCEL }

/**
 * Waits after a finger goes down and says what it turned into: a tap (lifted quickly),
 * a long press (held still), or something else, like a scroll, which we leave alone.
 */
suspend fun AwaitPointerEventScope.classifyPress(down: PointerInputChange): Press {
    val slop = viewConfiguration.touchSlop
    val result = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        var out = Press.CANCEL
        while (true) {
            val ev = awaitPointerEvent()
            val c = ev.changes.firstOrNull { it.id == down.id }
            if (c == null) break
            if (!c.pressed) {
                out = Press.TAP
                break
            }
            if (c.isConsumed || (c.position - down.position).getDistance() > slop) break
        }
        out
    }
    return result ?: Press.LONG
}
