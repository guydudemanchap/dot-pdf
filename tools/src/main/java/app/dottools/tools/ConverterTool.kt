package app.dottools.tools

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.core.Entry
import app.dottools.core.MeasureUnit
import app.dottools.core.NumberText
import app.dottools.core.Quantity
import app.dottools.core.Units
import app.dottools.data.Settings
import app.dottools.ui.Hairline
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Touch
import app.dottools.ui.numStyle
import kotlinx.coroutines.delay

/**
 * Type a value once and see it in every unit of its kind. Tap a result to type in that unit
 * instead; hold it to copy. Includes Bengal land measures and lakh and crore.
 */
@Composable
fun ConverterTool(env: ToolEnv) {
    val p = LocalPalette.current
    val view = LocalView.current
    val context = LocalContext.current
    val quantity by Settings.converterQuantity.collectAsState()
    val units by Settings.converterUnits.collectAsState()
    val entries by Settings.converterEntries.collectAsState()
    val from = Units.byId(units[quantity])?.takeIf { it.quantity == quantity } ?: Units.default(quantity)
    val entry = Entry(entries[quantity] ?: "1")
    val indian = quantity == Quantity.NUMBER
    var note by remember { mutableStateOf<String?>(null) }
    var noteKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(noteKey) {
        if (note != null) {
            delay(1500)
            note = null
        }
    }

    fun type(e: Entry) {
        if (e.text == entry.text) {
            Haptics.play(view, Touch.REJECT)
            return
        }
        Settings.setConverterEntry(quantity, e.text)
    }

    fun useUnit(u: MeasureUnit) {
        if (u.id == from.id) return
        val v = Units.convert(entry.value, from, u)
        Settings.setConverterUnit(quantity, u.id)
        Settings.setConverterEntry(quantity, Entry.of(v).text)
        Haptics.play(view, Touch.DETENT)
    }

    fun copy(text: String) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Converted value", text))
        Haptics.play(view, Touch.CLICK)
        note = "COPIED $text"
        noteKey++
    }

    val compact = env.compact
    val pad = if (compact) 12.dp else 16.dp
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    // A short panel (not full height): smaller keys so the results still get some room.
    val short = compact && maxHeight < 460.dp
    val base = from.toBase(entry.value)
    val results = Units.of(quantity).filter { it.id != from.id }

    Column(Modifier.fillMaxSize()) {
        Categories(quantity, Modifier.padding(top = if (compact) 8.dp else 4.dp), pad) {
            Settings.setConverterQuantity(it)
            Haptics.play(view, Touch.DETENT)
        }
        // What you're typing, in the unit you're typing it in.
        Column(Modifier.fillMaxWidth().padding(horizontal = pad, vertical = if (compact) 8.dp else 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val shown = display(entry.text, indian)
                Text(
                    shown,
                    Modifier.weight(1f).semantics { contentDescription = "$shown ${from.name}" },
                    style = numStyle(fit(shown.length, compact), p.fg),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (quantity == Quantity.TEMPERATURE) {
                    PressKey(Modifier.width(52.dp), "Plus or minus", height = 40.dp, onClick = { type(entry.negate()) }) { Label("±", color = p.fg, size = 14.sp) }
                }
            }
            Label(from.name, color = p.accent)
        }
        UnitChips(quantity, from, pad) { useUnit(it) }
        Spacer(Modifier.height(6.dp))
        Hairline(Modifier.padding(horizontal = pad))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = pad, vertical = 4.dp)) {
                if (quantity == Quantity.LENGTH) {
                    item(key = "ftin") {
                        val text = NumberText.feetInches(base)
                        ResultRow(text, "Feet and inches", "", compact, onTap = { copy(text) }, onHold = { copy(text) })
                    }
                }
                items(results, key = { it.id }) { u ->
                    val v = Units.convert(entry.value, from, u)
                    val text = NumberText.format(v, indian = indian)
                    val secondary = if (u.id == "one") NumberText.format(v, indian = false) else null
                    ResultRow(text, u.name, if (secondary != null && secondary != text) secondary else u.symbol, compact, onTap = { useUnit(u) }, onHold = { copy(text) })
                }
            }
            CopiedNote(note, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
        }

        Keypad(entry, compact, short, pad, ::type)
    }
    }
}

/** A small pill that fades in after copying. Its own function so it isn't tied to the column around it. */
@Composable
private fun CopiedNote(note: String?, modifier: Modifier) {
    val p = LocalPalette.current
    AnimatedVisibility(note != null, modifier, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.clip(RoundedCornerShape(16.dp)).background(p.raise).border(1.dp, p.line, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
            Label(note ?: "", color = p.fg)
        }
    }
}

private fun fit(length: Int, compact: Boolean): TextUnit {
    val s = when {
        length <= 6 -> 60f
        length <= 9 -> 48f
        length <= 12 -> 38f
        else -> 30f
    }
    return (if (compact) s * 0.78f else s).sp
}

/** Typed text with thousands separators, keeping exactly what was typed after the point. */
private fun display(text: String, indian: Boolean): String {
    val negative = text.startsWith("-")
    val t = text.removePrefix("-")
    val dot = t.indexOf('.')
    val whole = (if (dot >= 0) t.substring(0, dot) else t).ifEmpty { "0" }
    val frac = if (dot >= 0) t.substring(dot) else ""
    return (if (negative) "−" else "") + NumberText.group(whole, indian) + frac
}

@Composable
private fun Categories(selected: Quantity, modifier: Modifier, pad: androidx.compose.ui.unit.Dp, onPick: (Quantity) -> Unit) {
    val p = LocalPalette.current
    val state = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, Quantity.entries.indexOf(selected) - 1))
    LazyRow(modifier.fillMaxWidth(), state = state, contentPadding = PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(Quantity.entries.toList(), key = { it.name }) { q ->
            val on = q == selected
            Box(
                Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (on) p.accent else p.surface)
                    .border(1.dp, if (on) p.accent else p.line, RoundedCornerShape(18.dp))
                    .clickable(enabled = !on) { onPick(q) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Label(q.title, color = if (on) p.onAccent else p.fg) }
        }
    }
}

@Composable
private fun UnitChips(quantity: Quantity, from: MeasureUnit, pad: androidx.compose.ui.unit.Dp, onPick: (MeasureUnit) -> Unit) {
    val p = LocalPalette.current
    val list = Units.of(quantity)
    androidx.compose.runtime.key(quantity) {
        val state = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, list.indexOfFirst { it.id == from.id } - 1))
        LazyRow(Modifier.fillMaxWidth(), state = state, contentPadding = PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.id }) { u ->
                val on = u.id == from.id
                Box(
                    Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (on) p.raise else p.bg)
                        .border(1.dp, if (on) p.accent else p.line, RoundedCornerShape(8.dp))
                        .semantics { contentDescription = "Type in ${u.name}" }
                        .clickable(enabled = !on) { onPick(u) }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) { Label(u.symbol.ifEmpty { u.name }, color = if (on) p.accent else p.muted, size = 10.sp) }
            }
        }
    }
}

@Composable
private fun ResultRow(value: String, name: String, symbol: String, compact: Boolean, onTap: () -> Unit, onHold: () -> Unit) {
    val p = LocalPalette.current
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .semantics { contentDescription = "$value $name. Tap to type in $name, hold to copy." }
                .pointerInput(value, name) { detectTapGestures(onTap = { onTap() }, onLongPress = { onHold() }) }
                .padding(vertical = if (compact) 8.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(value, style = numStyle(if (compact) 18.sp else 22.sp, p.fg), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Label(name, size = 10.sp)
            }
            if (symbol.isNotEmpty()) Label(symbol, color = p.muted, size = 10.sp)
        }
        Hairline()
    }
}

/** A phone-style keypad. Each key clicks under your finger; hold ⌫ to clear. */
@Composable
private fun Keypad(entry: Entry, compact: Boolean, short: Boolean, pad: androidx.compose.ui.unit.Dp, type: (Entry) -> Unit) {
    val p = LocalPalette.current
    val h = if (short) 34.dp else if (compact) 42.dp else 54.dp
    val size = if (compact) 20.sp else 24.sp
    Column(
        Modifier.fillMaxWidth().padding(horizontal = pad, vertical = if (short) 4.dp else if (compact) 8.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (short) 4.dp else 6.dp),
    ) {
        listOf("123", "456", "789").forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { d ->
                    PressKey(Modifier.weight(1f), "$d", height = h, onClick = { type(entry.digit(d)) }) {
                        Text("$d", style = numStyle(size, p.fg))
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PressKey(Modifier.weight(1f), "Point", height = h, onClick = { type(entry.dot()) }) { Text(".", style = numStyle(size, p.fg)) }
            PressKey(Modifier.weight(1f), "0", height = h, onClick = { type(entry.digit('0')) }) { Text("0", style = numStyle(size, p.fg)) }
            PressKey(
                Modifier.weight(1f), "Delete. Hold to clear.", height = h,
                onHold = { type(entry.clear()) },
                onClick = { type(entry.back()) },
            ) { Icon(Icons.Back, null, tint = p.fg) }
        }
    }
}
