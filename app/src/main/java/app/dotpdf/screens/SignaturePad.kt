package app.dotpdf.screens

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.dotpdf.ui.BoxShape
import app.dotpdf.ui.Dot
import app.dotpdf.ui.DotButton
import app.dotpdf.ui.DotType
import app.dotpdf.ui.Label
import java.io.File
import kotlin.math.max
import kotlin.math.min

private val SignInks = listOf(0xFF111111.toInt() to "Black", 0xFF1D3F9E.toInt() to "Blue")

/** Full-screen pad: draw a signature once, reuse it on any PDF. */
@Composable
fun SignaturePad(dir: File, onCancel: () -> Unit, onSaved: (String) -> Unit) {
    BackHandler(onBack = onCancel)
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var live by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var inkIndex by remember { mutableIntStateOf(0) }
    var padW by remember { mutableIntStateOf(1) }

    Column(
        Modifier
            .fillMaxSize()
            .background(Dot.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Label("New signature")
        Text("Sign inside the box with your finger.", style = DotType.small)
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(BoxShape)
                .background(Color(0xFFF3F1ED))
                .border(1.dp, Dot.Line, BoxShape)
                .pointerInput(Unit) {
                    padW = size.width
                    detectDragGestures(
                        onDragStart = { live = listOf(it) },
                        onDrag = { change, _ ->
                            change.consume()
                            live = live + change.position
                        },
                        onDragEnd = {
                            if (live.size > 1) strokes.add(live)
                            live = emptyList()
                        },
                        onDragCancel = { live = emptyList() },
                    )
                },
        ) {
            val ink = Color(SignInks[inkIndex].first)
            Canvas(Modifier.fillMaxSize()) {
                val w = (size.width / 160f).coerceIn(3f, 9f)
                for (s in strokes + listOf(live)) {
                    if (s.size < 2) continue
                    val p = Path()
                    p.moveTo(s[0].x, s[0].y)
                    for (i in 1 until s.size) p.lineTo(s[i].x, s[i].y)
                    drawPath(p, ink, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                drawLine(Color(0x33000000), Offset(size.width * 0.08f, size.height * 0.72f), Offset(size.width * 0.92f, size.height * 0.72f), strokeWidth = 2f)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SignInks.forEachIndexed { i, (_, name) ->
                DotButton(name, primary = i == inkIndex, onClick = { inkIndex = i })
            }
            Spacer(Modifier.weight(1f))
            DotButton("Clear", enabled = strokes.isNotEmpty(), onClick = { strokes.clear() })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DotButton("Cancel", Modifier.weight(1f), onClick = onCancel)
            DotButton("Save signature", Modifier.weight(1f), primary = true, enabled = strokes.isNotEmpty(), onClick = {
                val path = saveSignature(dir, strokes.toList(), SignInks[inkIndex].first, padW)
                if (path != null) onSaved(path)
            })
        }
        Spacer(Modifier.height(2.dp))
    }
}

/** Crops the strokes to their bounds and saves a transparent PNG. */
private fun saveSignature(dir: File, strokes: List<List<Offset>>, color: Int, padWidth: Int): String? {
    val all = strokes.flatten()
    if (all.isEmpty()) return null
    val stroke = (padWidth / 160f).coerceIn(3f, 9f)
    val pad = stroke * 2 + 8f
    val minX = all.minOf { it.x } - pad
    val minY = all.minOf { it.y } - pad
    val maxX = all.maxOf { it.x } + pad
    val maxY = all.maxOf { it.y } + pad
    // Render at 2x for a crisp result in print.
    val scale = 2f
    val w = max(8, ((maxX - minX) * scale).toInt())
    val h = max(8, ((maxY - minY) * scale).toInt())
    if (w > 6000 || h > 6000) return null
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = stroke * scale
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    for (s in strokes) {
        if (s.size < 2) continue
        val p = android.graphics.Path()
        p.moveTo((s[0].x - minX) * scale, (s[0].y - minY) * scale)
        for (i in 1 until s.size) p.lineTo((s[i].x - minX) * scale, (s[i].y - minY) * scale)
        canvas.drawPath(p, paint)
    }
    dir.mkdirs()
    val out = File(dir, "sig_${System.currentTimeMillis()}.png")
    out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    bmp.recycle()
    return out.path
}

@Suppress("unused")
private fun clampRect(v: Float, a: Float, b: Float) = min(b, max(a, v))
