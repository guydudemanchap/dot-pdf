package app.dottools.ui

import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import app.dottools.R

/**
 * A text box the keyboard is told not to learn from: nothing typed here is added to its
 * suggestions, its history, or anything it syncs. Gboard shows its incognito mark while typing.
 * Used wherever a phrase or a note is typed.
 */
@Composable
fun PrivateField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String = "",
    caps: Boolean = true,
    multiLine: Boolean = false,
    maxLines: Int = 3,
    sizeSp: Float = 18f,
    maxLength: Int = 120,
    onDone: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    val change by rememberUpdatedState(onValueChange)
    val done by rememberUpdatedState(onDone)
    val fg = p.fg.toArgb()
    val muted = p.muted.toArgb()
    val accent = p.accent.toArgb()
    AndroidView(
        factory = { ctx ->
            QuietEditText(ctx).apply {
                // Set once here, not on every redraw: each change makes the box lay itself out again.
                if (Build.VERSION.SDK_INT >= 29) {
                    textCursorDrawable = GradientDrawable().apply {
                        setColor(accent)
                        setSize((2 * ctx.resources.displayMetrics.density).toInt(), 1)
                    }
                }
                highlightColor = (accent and 0x00FFFFFF) or 0x55000000
                setTextColor(fg)
                setHintTextColor(muted)
                background = null
                setPadding(0, 0, 0, 0)
                typeface = ResourcesCompat.getFont(ctx, R.font.geist_regular)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
                this.hint = hint
                gravity = Gravity.TOP or Gravity.START
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                    (if (multiLine) EditorInfo.IME_ACTION_NONE else EditorInfo.IME_ACTION_DONE)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                    (if (caps) InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS else InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) or
                    (if (multiLine) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
                if (multiLine) {
                    isSingleLine = false
                    setLineSpacing(0f, 1.42f)
                } else {
                    // Wraps onto a few lines but keeps a Done key instead of a new line.
                    setHorizontallyScrolling(false)
                    this.maxLines = maxLines
                }
                filters = arrayOf(InputFilter.LengthFilter(maxLength))
                setText(value)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        val now = s?.toString() ?: ""
                        if (now != (tag as? String)) {
                            tag = now
                            change(now)
                        }
                    }
                })
                tag = value
                setOnEditorActionListener { _, action, _ ->
                    if (action == EditorInfo.IME_ACTION_DONE) {
                        done?.invoke()
                        clearFocus()
                        false
                    } else {
                        false
                    }
                }
            }
        },
        update = { et ->
            if (et.currentTextColor != fg) et.setTextColor(fg)
            if (et.text.toString() != value) {
                et.tag = value
                et.setText(value)
                et.setSelection(value.length)
            }
        },
        modifier = modifier,
    )
}

/** The same in a framed box, for forms. */
@Composable
fun PrivateBox(value: String, onValueChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(
        modifier
            .fillMaxWidth()
            .clip(SmallCorner)
            .background(p.raise)
            .border(1.dp, p.line, SmallCorner)
            .padding(horizontal = 12.dp, vertical = 13.dp),
    ) {
        PrivateField(value, onValueChange, Modifier.fillMaxWidth(), hint = hint, maxLines = 1)
    }
}

/**
 * An EditText that only asks to be scrolled into view while you are typing in it. A plain one
 * asks every time it redraws, and inside a scrolling screen that pulls the whole screen back to it.
 */
private class QuietEditText(context: android.content.Context) : EditText(context) {
    override fun requestRectangleOnScreen(rectangle: android.graphics.Rect, immediate: Boolean): Boolean =
        if (isFocused) super.requestRectangleOnScreen(rectangle, immediate) else false

    override fun bringPointIntoView(offset: Int): Boolean = if (isFocused) super.bringPointIntoView(offset) else false
}
