package app.dottools.chamber

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.dottools.ui.Card
import app.dottools.ui.DotButton
import app.dottools.ui.Hairline
import app.dottools.ui.Haptics
import app.dottools.ui.IconTap
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.PrivateBox
import app.dottools.ui.ScreenHeader
import app.dottools.ui.Title
import app.dottools.ui.Touch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Decode a 25-bit integer sigil into a 5×5 DotMatrixGlyph string grid. */
internal fun sigilToGrid(mask: Int): List<String> = List(5) { r ->
    buildString(5) {
        for (c in 0 until 5) {
            val bit = 24 - (r * 5 + c)
            append(if ((mask and (1 shl bit)) != 0) '#' else '.')
        }
    }
}

/** Interactive 5×5 dot-matrix sigil editor inside an unlocked Chamber's settings. */
@Composable
internal fun SigilEditor(mask: Int, onChange: (Int) -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        for (r in 0 until 5) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in 0 until 5) {
                    val bit = 24 - (r * 5 + c)
                    val on = (mask and (1 shl bit)) != 0
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(if (on) p.accent else p.raise)
                            .border(1.dp, if (on) p.accent else p.line, CircleShape)
                            .clickable {
                                Haptics.play(view, Touch.TICK)
                                val next = mask xor (1 shl bit)
                                onChange(if (next == 0) Chamber.DEFAULT_SIGIL else next)
                            },
                    )
                }
            }
        }
    }
}

/** Immediately locks the chamber when the screen turns off. */
@Composable
internal fun ScreenOffLock() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) {
                    Chamber.lock()
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
}

/**
 * Face-Down Slam-Lock reflex for Nothing Phone (4a):
 * Proximity covered (< maxRange) AND Accelerometer z < -7.5 m/s² triggers immediate Chamber.lock().
 */
@Composable
internal fun FaceDownLock(enabled: Boolean) {
    val context = LocalContext.current
    DisposableEffect(enabled) {
        val sm = if (enabled) context.getSystemService(SensorManager::class.java) else null
        val prox = sm?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sm == null || prox == null || accel == null) return@DisposableEffect onDispose {}

        var near = false
        var faceDown = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                when (e.sensor.type) {
                    Sensor.TYPE_PROXIMITY -> near = e.values[0] < prox.maximumRange
                    Sensor.TYPE_ACCELEROMETER -> faceDown = e.values[2] < -7.5f
                }
                if (near && faceDown) {
                    Chamber.lock()
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sm.registerListener(listener, prox, SensorManager.SENSOR_DELAY_NORMAL)
        sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_NORMAL)
        onDispose { sm.unregisterListener(listener) }
    }
}

private data class SecretField(val label: String, val value: String)

private object ClipboardGuard {
    private val handler = Handler(Looper.getMainLooper())
    private var clearTask: Runnable? = null

    fun copyFor20s(context: Context, label: String, value: String) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(label, value).apply {
            if (Build.VERSION.SDK_INT >= 33) {
                description.extras = android.os.PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
            }
        }
        cm.setPrimaryClip(clip)
        clearTask?.let { handler.removeCallbacks(it) }
        val task = Runnable {
            runCatching {
                if (Build.VERSION.SDK_INT >= 28) {
                    cm.clearPrimaryClip()
                } else {
                    cm.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }
        }
        clearTask = task
        handler.postDelayed(task, 20_000L)
    }
}

/**
 * Encrypted Masked Secrets editor (key-value pairs masked behind dots, tap-to-reveal,
 * tap-to-copy with automatic 20-second clipboard clear).
 */
@Composable
internal fun SecretEditor(id: String?, onBack: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    var recordId by remember { mutableStateOf(id) }
    var title by remember { mutableStateOf("") }
    val fields = remember { mutableStateListOf<SecretField>() }
    val revealed = remember { mutableStateListOf<Int>() }
    var newKey by remember { mutableStateOf("") }
    var newVal by remember { mutableStateOf("") }
    var clipCountdown by remember { mutableIntStateOf(0) }

    LaunchedEffect(id) {
        val existing = id?.let { want -> Chamber.items.value.firstOrNull { it.id == want } }
        if (existing != null) {
            title = existing.name
            val raw = withContext(Dispatchers.IO) { Chamber.text(existing) }
            runCatching {
                val arr = JSONArray(raw)
                fields.clear()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    fields.add(SecretField(o.optString("k"), o.optString("v")))
                }
            }
        }
    }

    LaunchedEffect(clipCountdown) {
        if (clipCountdown > 0) {
            delay(1000L)
            clipCountdown--
        }
    }

    fun persist(andExit: Boolean) {
        if (newKey.isNotBlank() || newVal.isNotBlank()) {
            fields.add(SecretField(newKey.trim().ifEmpty { "KEY" }, newVal))
            newKey = ""
            newVal = ""
        }
        val arr = JSONArray()
        fields.forEach { f -> arr.put(JSONObject().put("k", f.label).put("v", f.value)) }
        val snapTitle = title.trim().ifEmpty { fields.firstOrNull()?.label ?: "SECRET" }
        val snapJson = arr.toString()
        scope.launch {
            if (fields.isEmpty() && recordId != null) {
                val gone = Chamber.items.value.firstOrNull { it.id == recordId }
                if (gone != null) withContext(Dispatchers.IO) { Chamber.delete(gone) }
            } else if (fields.isNotEmpty()) {
                recordId = withContext(Dispatchers.IO) {
                    Chamber.saveStructured(recordId, Chamber.Kind.SECRET, snapTitle, snapJson)
                }
            }
            if (andExit) onBack()
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenHeader("SECRET", onBack = { persist(andExit = true) }) {
            if (clipCountdown > 0) {
                Label("CLIP ${clipCountdown}S", color = p.accent)
            } else {
                IconTap(Icons.Check, "Save") { persist(andExit = true) }
            }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card {
                Label("TITLE")
                Spacer(Modifier.height(6.dp))
                PrivateBox(title, { title = it }, "Title")
            }

            fields.forEachIndexed { idx, field ->
                val shown = idx in revealed
                Card {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(
                            Modifier
                                .weight(1f)
                                .clickable {
                                    Haptics.play(view, Touch.TICK)
                                    if (shown) revealed.remove(idx) else revealed.add(idx)
                                },
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Label(field.label.uppercase())
                            Title(if (shown) field.value else "••••••••••••", color = if (shown) p.fg else p.muted)
                        }
                        IconTap(Icons.Copy, "Copy") {
                            ClipboardGuard.copyFor20s(context, field.label, field.value)
                            clipCountdown = 20
                            Haptics.play(view, Touch.CONFIRM)
                        }
                        Spacer(Modifier.width(6.dp))
                        IconTap(Icons.Close, "Remove") {
                            fields.removeAt(idx)
                            revealed.remove(idx)
                        }
                    }
                }
            }

            Card {
                Label("ADD FIELD")
                Spacer(Modifier.height(8.dp))
                PrivateBox(newKey, { newKey = it }, "Label (e.g. PIN)")
                Spacer(Modifier.height(8.dp))
                PrivateBox(newVal, { newVal = it }, "Value")
                Spacer(Modifier.height(10.dp))
                DotButton("Add", Modifier.fillMaxWidth(), primary = true, enabled = newVal.isNotBlank()) {
                    fields.add(SecretField(newKey.trim().ifEmpty { "VALUE" }, newVal))
                    newKey = ""
                    newVal = ""
                    persist(andExit = false)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private data class CheckRow(val text: String, val done: Boolean)

/**
 * Encrypted Checklist editor inside an unlocked Chamber.
 */
@Composable
internal fun ChecklistEditor(id: String?, onBack: () -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    var recordId by remember { mutableStateOf(id) }
    var title by remember { mutableStateOf("") }
    val rows = remember { mutableStateListOf<CheckRow>() }
    var draft by remember { mutableStateOf("") }

    LaunchedEffect(id) {
        val existing = id?.let { want -> Chamber.items.value.firstOrNull { it.id == want } }
        if (existing != null) {
            title = existing.name
            val raw = withContext(Dispatchers.IO) { Chamber.text(existing) }
            runCatching {
                val arr = JSONArray(raw)
                rows.clear()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    rows.add(CheckRow(o.optString("t"), o.optBoolean("d", false)))
                }
            }
        }
    }

    fun persist(andExit: Boolean) {
        if (draft.isNotBlank()) {
            rows.add(CheckRow(draft.trim(), false))
            draft = ""
        }
        val arr = JSONArray()
        rows.forEach { r -> arr.put(JSONObject().put("t", r.text).put("d", r.done)) }
        val snapTitle = title.trim().ifEmpty { rows.firstOrNull()?.text ?: "CHECKLIST" }
        val snapJson = arr.toString()
        scope.launch {
            if (rows.isEmpty() && recordId != null) {
                val gone = Chamber.items.value.firstOrNull { it.id == recordId }
                if (gone != null) withContext(Dispatchers.IO) { Chamber.delete(gone) }
            } else if (rows.isNotEmpty()) {
                recordId = withContext(Dispatchers.IO) {
                    Chamber.saveStructured(recordId, Chamber.Kind.CHECKLIST, snapTitle, snapJson)
                }
            }
            if (andExit) onBack()
        }
    }

    val doneCount = rows.count { it.done }

    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenHeader("CHECKLIST", onBack = { persist(andExit = true) }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Num("$doneCount/${rows.size}", 15.sp, color = p.accent)
                IconTap(Icons.Check, "Save") { persist(andExit = true) }
            }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card {
                Label("TITLE")
                Spacer(Modifier.height(6.dp))
                PrivateBox(title, { title = it }, "List title")
            }

            Card {
                if (rows.isEmpty()) {
                    Label("EMPTY")
                } else {
                    rows.forEachIndexed { idx, r ->
                        if (idx > 0) Hairline()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    Haptics.play(view, Touch.DETENT)
                                    rows[idx] = r.copy(done = !r.done)
                                    persist(andExit = false)
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(if (r.done) p.accent else p.raise)
                                    .border(1.5.dp, if (r.done) p.accent else p.muted, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (r.done) Icon(Icons.Check, null, tint = p.onAccent, modifier = Modifier.size(13.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Title(r.text, Modifier.weight(1f), color = if (r.done) p.muted else p.fg)
                            IconTap(Icons.Close, "Delete") {
                                rows.removeAt(idx)
                                persist(andExit = false)
                            }
                        }
                    }
                }
            }

            Card {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        PrivateBox(draft, { draft = it }, "New item")
                    }
                    DotButton("Add", primary = true, enabled = draft.isNotBlank()) {
                        rows.add(CheckRow(draft.trim(), false))
                        draft = ""
                        persist(andExit = false)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
