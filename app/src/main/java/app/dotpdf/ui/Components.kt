package app.dotpdf.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.dotpdf.data.Look
import app.dotpdf.data.Numerals
import kotlinx.coroutines.delay

val BtnShape = RoundedCornerShape(6.dp)
val BoxShape = RoundedCornerShape(8.dp)

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = Dot.Muted) {
    Text(text.uppercase(), modifier = modifier, style = DotType.label.copy(color = color), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Dot-matrix text. Numbers switch to plain mono when Settings asks; the wordmark never does. */
@Composable
fun DotsText(text: String, modifier: Modifier = Modifier, size: Int = 24, color: Color = Dot.Fg) {
    val plain = Look.style.numerals == Numerals.PLAIN && text.any { it.isDigit() }
    val style = if (plain) {
        TextStyle(fontFamily = MonoFamily, fontWeight = FontWeight.Medium, fontSize = (size * 0.86f).sp, color = color)
    } else {
        DotType.dots.copy(fontSize = size.sp, color = color)
    }
    Text(text, modifier = modifier, style = style, maxLines = 1)
}

/** One choice out of a few, side by side. The chosen one is filled; nothing else is coloured. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    val view = androidx.compose.ui.platform.LocalView.current
    Row(modifier.height(40.dp).clip(BtnShape).border(1.dp, Dot.Line, BtnShape)) {
        options.forEachIndexed { i, option ->
            val on = option.first == selected
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(Dot.Line))
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (on) Dot.Fg else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) {
                        if (!on) {
                            // Pick first, so turning Touch on is felt straight away.
                            onPick(option.first)
                            app.dotpdf.util.Haptics.segment(view)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Label(option.second, color = if (on) Color.Black else Dot.Muted)
            }
        }
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Dot.Line))
}

/** Square-ish button with an uppercase mono label. */
@Composable
fun DotButton(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val bg = if (primary) Dot.Accent else Dot.Raise
    val fg = if (primary) Color.Black else Dot.Fg
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .heightIn(min = 40.dp)
            .clip(BtnShape)
            .background(bg)
            .border(1.dp, if (primary) Dot.Accent else Dot.Line, BtnShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text.uppercase(), style = DotType.label.copy(color = fg, fontSize = 11.sp), maxLines = 1)
    }
}

/** Icon over a tiny label, used in the thumb-zone bars. */
@Composable
fun BarAction(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> Dot.Muted.copy(alpha = 0.4f)
        active -> Dot.Accent
        else -> Dot.Fg
    }
    val view = androidx.compose.ui.platform.LocalView.current
    Column(
        modifier
            .clip(BtnShape)
            .clickable(enabled = enabled) {
                app.dotpdf.util.Haptics.tap(view)
                onClick()
            }
            .widthIn(min = 56.dp)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(22.dp))
        Text(label.uppercase(), style = DotType.label.copy(color = tint, fontSize = 9.5.sp), maxLines = 1)
    }
}

@Composable
fun IconTap(icon: ImageVector, description: String, modifier: Modifier = Modifier, tint: Color = Dot.Fg, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier
            .size(44.dp)
            .clip(BtnShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = if (enabled) tint else tint.copy(alpha = 0.35f), modifier = Modifier.size(22.dp))
    }
}

/** 63 dots in 7 groups, like the Phone (4a) Glyph Bar. */
@Composable
fun GlyphProgress(fraction: Float, modifier: Modifier = Modifier, segments: Int = 7, perSegment: Int = 9, dot: Dp = 3.dp) {
    val total = segments * perSegment
    val lit = (fraction.coerceIn(0f, 1f) * total).let { kotlin.math.round(it).toInt() }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (s in 0 until segments) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (d in 0 until perSegment) {
                    val i = s * perSegment + d
                    Box(Modifier.size(dot).clip(CircleShape).background(if (i < lit) Dot.Accent else Dot.Dim))
                }
            }
        }
    }
}

@Composable
fun DotField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    textStyle: TextStyle = DotType.body.copy(fontSize = 16.sp),
    imeAction: androidx.compose.ui.text.input.ImeAction = if (singleLine) androidx.compose.ui.text.input.ImeAction.Done else androidx.compose.ui.text.input.ImeAction.Default,
    onDone: (() -> Unit)? = null,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        textStyle = textStyle,
        cursorBrush = SolidColor(Dot.Accent),
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboardType, imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }, onSearch = { onDone?.invoke() }, onGo = { onDone?.invoke() }),
        visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = modifier,
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .clip(BtnShape)
                    .background(Dot.Raise)
                    .border(1.dp, Dot.Line, BtnShape)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(placeholder, style = textStyle.copy(color = Dot.Muted))
                inner()
            }
        },
    )
}

/** A plain dialog in the app's style. */
@Composable
fun DotDialog(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
    actions: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(BoxShape)
                .background(Dot.Surface)
                .border(BorderStroke(1.dp, Dot.Line), BoxShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Label(title)
            content()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) { actions() }
        }
    }
}

@Composable
fun ConfirmDialog(title: String, message: String, confirm: String, danger: Boolean = false, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    DotDialog(
        title = title,
        onDismiss = onDismiss,
        content = { Text(message, style = DotType.body) },
        actions = {
            DotButton("Cancel", onClick = onDismiss)
            DotButton(confirm, primary = !danger, onClick = onConfirm)
        },
    )
}

/** Row used in settings-style sheets. */
@Composable
fun SheetRow(icon: ImageVector, title: String, hint: String? = null, enabled: Boolean = true, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, tint = Dot.Fg, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = DotType.body)
            if (hint != null) Text(hint, style = DotType.small)
        }
        trailing?.invoke()
    }
}

/** Bottom sheet surface; the caller decides when to show it. */
@Composable
fun SheetSurface(title: String, onClose: () -> Unit, modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
            .background(Dot.Surface)
            .border(1.dp, Dot.Line, RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label(title, Modifier.weight(1f))
            IconTap(DotIcons.Close, "Close", onClick = onClose)
        }
        content()
    }
}

// ---------- toast ----------
object Toaster {
    var message by mutableStateOf<String?>(null)
        private set
    private var action by mutableStateOf<String?>(null)
    private var onAction: (() -> Unit)? = null
    private var stamp by mutableStateOf(0L)

    /** A short note at the bottom. With an action (like Undo) it stays a little longer. */
    fun show(text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        message = text
        action = actionLabel
        this.onAction = onAction
        stamp = System.nanoTime()
    }

    private fun dismiss() {
        message = null
        action = null
        onAction = null
    }

    @Composable
    fun Host(modifier: Modifier = Modifier) {
        val msg = message
        val act = action
        val view = androidx.compose.ui.platform.LocalView.current
        LaunchedEffect(stamp) {
            if (msg != null) {
                delay(if (act != null) 5500 else 3200)
                dismiss()
            }
        }
        if (msg != null) {
            Row(
                modifier
                    .padding(horizontal = 16.dp)
                    .clip(BtnShape)
                    .background(Dot.Raise)
                    .border(1.dp, Dot.Line, BtnShape)
                    .padding(start = 14.dp, end = if (act != null) 4.dp else 14.dp, top = 4.dp, bottom = 4.dp)
                    .heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(msg, style = DotType.body.copy(fontSize = 14.sp), modifier = Modifier.weight(1f, fill = false).padding(vertical = 7.dp))
                if (act != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        act.uppercase(),
                        style = DotType.label.copy(color = Dot.Accent, fontSize = 11.sp),
                        modifier = Modifier
                            .clip(BtnShape)
                            .clickable {
                                val f = onAction
                                dismiss()
                                app.dotpdf.util.Haptics.confirm(view)
                                f?.invoke()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}
