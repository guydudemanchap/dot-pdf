package app.dottools.chamber

import android.app.Activity
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.core.Morse
import app.dottools.sensors.Torch
import app.dottools.ui.Body
import app.dottools.ui.Card
import app.dottools.ui.Corner
import app.dottools.ui.DotButton
import app.dottools.ui.DotMatrixGlyph
import app.dottools.ui.DotSlider
import app.dottools.ui.DotSwitch
import app.dottools.ui.DotoFamily
import app.dottools.ui.Hairline
import app.dottools.ui.HoldButton
import app.dottools.ui.IconTap
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.PrivateBox
import app.dottools.ui.ScreenHeader
import app.dottools.ui.Segmented
import app.dottools.ui.SettingRow
import app.dottools.ui.SmallCorner
import app.dottools.ui.Title
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sqrt

private sealed interface Page {
    data object List : Page
    data object Settings : Page
    data object Camera : Page
    data object Voice : Page
    data class View(val id: String, val ids: kotlin.collections.List<String>) : Page
    data class Note(val id: String?) : Page
    data class Secret(val id: String?) : Page
    data class Checklist(val id: String?) : Page
    data class Shrinking(val ids: kotlin.collections.List<String>, val back: Page) : Page
}

fun sizeText(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
    else -> String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
}

fun clockText(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60)
    else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
}

internal fun dayText(ms: Long): String = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(ms))

private enum class Tab(val label: String, val kinds: Set<Chamber.Kind>) {
    ALL("All", Chamber.Kind.entries.toSet()),
    PHOTOS("Photos", setOf(Chamber.Kind.PHOTO)),
    VIDEOS("Videos", setOf(Chamber.Kind.VIDEO)),
    AUDIO("Audio", setOf(Chamber.Kind.AUDIO)),
    FILES("Files", setOf(Chamber.Kind.FILE)),
    NOTES("Notes", setOf(Chamber.Kind.NOTE)),
    SECRETS("Secrets", setOf(Chamber.Kind.SECRET)),
    CHECKLISTS("Lists", setOf(Chamber.Kind.CHECKLIST)),
}

internal fun Chamber.Item.isMedia() = kind == Chamber.Kind.PHOTO || kind == Chamber.Kind.VIDEO

/** Everything shown while a chamber is open. It replaces the rest of the app until it locks. */
@Composable
fun ChamberHost() {
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val focus = LocalFocusManager.current
    val items by Chamber.items.collectAsState()
    val prefs by Chamber.prefs.collectAsState()
    val busy by Chamber.busy.collectAsState()
    val notice by Chamber.notice.collectAsState()
    val jump by Chamber.jump.collectAsState()
    var page by remember { mutableStateOf<Page>(Page.List) }

    // The keyboard that typed the phrase goes away with it.
    LaunchedEffect(Unit) { focus.clearFocus(force = true) }

    // Nothing in here can be screenshotted, recorded, or seen in the list of recent apps.
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        if (!Chamber.qa) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    ScreenOffLock()
    ShakeToLock(prefs.shakeToLock)
    FaceDownLock(prefs.faceDownLock)

    // Long jobs (sealing a big video, recording) keep the screen awake so it doesn't sleep and lock half way.
    val recording = page == Page.Voice
    DisposableEffect(busy != null || recording) {
        view.keepScreenOn = busy != null || recording
        onDispose { view.keepScreenOn = false }
    }

    // Left untouched, it locks itself (15s / 1m / 5m / Never).
    LaunchedEffect(prefs.idleSeconds) {
        val limit = prefs.idleSeconds * 1_000L
        if (limit <= 0L) return@LaunchedEffect
        while (true) {
            delay(2_000)
            if (Chamber.busy.value != null) Chamber.touch()
            if (SystemClock.uptimeMillis() - Chamber.lastActive > limit) Chamber.lock()
        }
    }

    LaunchedEffect(notice) {
        if (notice != null) {
            delay(4_000)
            Chamber.notice.value = null
        }
    }

    // The emulator check steers the screens it wants to photograph.
    LaunchedEffect(jump) {
        when (val j = jump) {
            null -> Unit
            "list" -> page = Page.List
            "settings" -> page = Page.Settings
            "camera" -> page = Page.Camera
            "voice" -> page = Page.Voice
            "note" -> page = Page.Note(Chamber.items.value.firstOrNull { it.kind == Chamber.Kind.NOTE }?.id)
            else -> Chamber.items.value.firstOrNull { it.kind.name == j || it.name.endsWith(".$j") }?.let { item ->
                val ids = if (item.isMedia()) Chamber.items.value.filter { it.isMedia() }.map { it.id } else listOf(item.id)
                page = Page.View(item.id, ids)
            }
        }
        Chamber.jump.value = null
    }

    BackHandler {
        if (page == Page.List) Chamber.lock() else page = Page.List
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .pointerInput(Unit) {
                // Watches every touch without taking it, to know the chamber is being used.
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        Chamber.touch()
                    }
                }
            },
    ) {
        val inset = if (page is Page.View || page == Page.Camera) Modifier else Modifier.statusBarsPadding().navigationBarsPadding()
        Box(Modifier.fillMaxSize().then(inset)) {
            when (val pg = page) {
                Page.List -> ChamberList(
                    items = items,
                    prefs = prefs,
                    onOpen = { item, ids ->
                        page = when (item.kind) {
                            Chamber.Kind.NOTE -> Page.Note(item.id)
                            Chamber.Kind.SECRET -> Page.Secret(item.id)
                            Chamber.Kind.CHECKLIST -> Page.Checklist(item.id)
                            else -> Page.View(item.id, ids)
                        }
                    },
                    onSettings = { page = Page.Settings },
                    onNote = { page = Page.Note(null) },
                    onSecret = { page = Page.Secret(null) },
                    onChecklist = { page = Page.Checklist(null) },
                    onCamera = { page = Page.Camera },
                    onVoice = { page = Page.Voice },
                    onShrink = { ids -> page = Page.Shrinking(ids, Page.List) },
                )
                Page.Settings -> ChamberSettings(onBack = { page = Page.List })
                Page.Camera -> CameraPage(onBack = { page = Page.List })
                Page.Voice -> VoicePage(onBack = { page = Page.List })
                is Page.Note -> NoteEditor(pg.id, onBack = { page = Page.List })
                is Page.Secret -> SecretEditor(pg.id, onBack = { page = Page.List })
                is Page.Checklist -> ChecklistEditor(pg.id, onBack = { page = Page.List })
                is Page.Shrinking -> ShrinkPage(pg.ids, onDone = { page = pg.back })
                is Page.View -> {
                    val list = pg.ids.mapNotNull { id -> items.firstOrNull { it.id == id } }
                    if (list.isEmpty()) {
                        LaunchedEffect(pg) { page = Page.List }
                    } else {
                        key(pg.id) {
                            Viewer(
                                list, pg.id,
                                onBack = { page = Page.List },
                                onShrink = { item -> page = Page.Shrinking(listOf(item.id), Page.View(item.id, pg.ids)) },
                            )
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            notice != null,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 112.dp),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(
                Modifier
                    .clip(SmallCorner)
                    .background(p.raise)
                    .border(1.dp, p.line, SmallCorner)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Label(notice ?: "", color = p.fg)
            }
        }
        val doing = busy
        if (doing != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.82f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    BusyDots()
                    Label(doing, color = p.fg, size = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun BusyDots() {
    val p = LocalPalette.current
    val step by produceState(0) {
        while (true) {
            delay(220)
            value = (value + 1) % 3
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(3) { i ->
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (i == step) p.accent else p.dim))
        }
    }
}

/** Three sharp shakes close the chamber, for when there is no time to find the button. */
@Composable
private fun ShakeToLock(on: Boolean) {
    val context = LocalContext.current
    DisposableEffect(on) {
        val sm = if (on) context.getSystemService(SensorManager::class.java) else null
        val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sm == null || accel == null) return@DisposableEffect onDispose { }
        var last = 0L
        var hits = 0
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) / SensorManager.GRAVITY_EARTH
                if (g < 2.4f) return
                val now = SystemClock.uptimeMillis()
                if (now - last < 120) return
                hits = if (now - last < 700) hits + 1 else 1
                last = now
                if (hits >= 3) Chamber.lock()
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_GAME)
        onDispose { sm.unregisterListener(listener) }
    }
}

// ---------------------------------------------------------------- the list

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChamberList(
    items: List<Chamber.Item>,
    prefs: Chamber.Prefs,
    onOpen: (Chamber.Item, List<String>) -> Unit,
    onSettings: () -> Unit,
    onNote: () -> Unit,
    onSecret: () -> Unit,
    onChecklist: () -> Unit,
    onCamera: () -> Unit,
    onVoice: () -> Unit,
    onShrink: (List<String>) -> Unit,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(Tab.ALL) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var moved by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var said by remember { mutableStateOf<String?>(null) }
    var pendingMedia by remember { mutableIntStateOf(0) }
    var otherRemoved by remember { mutableIntStateOf(0) }
    val selecting = selected.isNotEmpty()

    LaunchedEffect(said) {
        if (said != null) {
            delay(4_000)
            said = null
        }
    }

    val counts = Tab.entries.associateWith { t -> items.count { it.kind in t.kinds } }
    val tabs = Tab.entries.filter { it == Tab.ALL || (counts[it] ?: 0) > 0 }
    val current = if (tab in tabs) tab else Tab.ALL
    val shown = items.filter { it.kind in current.kinds }
    val media = shown.filter { it.isMedia() }
    val rest = shown.filterNot { it.isMedia() }
    // Gone items drop out of the selection.
    val ids = items.map { it.id }.toSet()
    LaunchedEffect(ids) { selected = selected.intersect(ids) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        Chamber.away = false
        if (uris.isNotEmpty()) scope.launch {
            val done = withContext(Dispatchers.IO) { Chamber.addAll(uris) }
            moved = done
            if (done.size < uris.size) said = "${uris.size - done.size} couldn't be read"
        }
    }
    val deleter = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        Chamber.away = false
        val removed = if (res.resultCode == Activity.RESULT_OK) pendingMedia else 0
        val total = pendingMedia + otherRemoved
        val gone = removed + otherRemoved
        said = if (gone == 0) "Originals kept" else "$gone of ${moved.size.coerceAtLeast(total)} originals removed"
        moved = emptyList()
    }
    fun removeOriginals() {
        val list = moved
        scope.launch {
            val (mediaUris, others) = withContext(Dispatchers.IO) { Chamber.mediaUris(list) }
            otherRemoved = withContext(Dispatchers.IO) { Chamber.deleteDocuments(others) }
            if (mediaUris.isNotEmpty() && Build.VERSION.SDK_INT >= 30) {
                pendingMedia = mediaUris.size
                val ask = MediaStore.createDeleteRequest(Chamber.resolver(), mediaUris)
                Chamber.away = true
                deleter.launch(IntentSenderRequest.Builder(ask.intentSender).build())
            } else {
                said = if (otherRemoved == list.size) "Originals removed" else "${list.size - otherRemoved} need deleting by hand"
                moved = emptyList()
            }
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        Chamber.away = false
        if (tree != null) {
            val chosen = items.filter { it.id in selected }
            scope.launch {
                val n = withContext(Dispatchers.IO) { Chamber.exportAll(chosen, tree) }
                said = if (n == chosen.size) "$n copied out" else "$n of ${chosen.size} copied out"
                selected = emptySet()
            }
        }
    }

    BackHandler(enabled = selecting) { selected = emptySet() }

    fun open(item: Chamber.Item) {
        if (selecting) {
            selected = if (item.id in selected) selected - item.id else selected + item.id
        } else {
            onOpen(item, if (item.isMedia()) media.map { it.id } else listOf(item.id))
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Header.
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                IconTap(Icons.Close, "Stop selecting") { selected = emptySet() }
                Spacer(Modifier.width(14.dp))
                Num("${selected.size}", 26.sp)
                Spacer(Modifier.width(8.dp))
                Label("SELECTED", Modifier.weight(1f))
                DotButton(if (selected.size == shown.size) "None" else "All") {
                    selected = if (selected.size == shown.size) emptySet() else shown.map { it.id }.toSet()
                }
            } else {
                DotMatrixGlyph(
                    grid = sigilToGrid(prefs.sigil),
                    modifier = Modifier.size(26.dp),
                    onColor = p.accent,
                    offColor = p.dim.copy(alpha = 0.35f),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    prefs.name.uppercase().take(12),
                    style = TextStyle(fontFamily = DotoFamily, fontWeight = FontWeight.Bold, fontSize = 24.sp, color = p.fg),
                )
                Spacer(Modifier.weight(1f))
                IconTap(Icons.Settings, "Chamber settings", onClick = onSettings)
                Spacer(Modifier.width(8.dp))
                IconTap(Icons.Lock, "Lock chamber") { Chamber.lock() }
            }
        }
        // Tabs: only kinds that are here, each with its count.
        LazyRow(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(tabs, key = { it.name }) { t ->
                val on = t == current
                Column(
                    Modifier
                        .clip(SmallCorner)
                        .clickable { tab = t }
                        .semantics { contentDescription = "${t.label}, ${counts[t]}" }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Label(t.label, color = if (on) p.fg else p.muted, size = 11.sp)
                        Spacer(Modifier.width(6.dp))
                        Num((counts[t] ?: 0).toString().padStart(2, '0'), 14.sp, color = if (on) p.accent else p.muted)
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.size(width = 18.dp, height = 2.dp).clip(CircleShape).background(if (on) p.accent else Color.Transparent))
                }
            }
        }
        Hairline()

        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (moved.isNotEmpty()) {
                    item(span = { GridItemSpan(3) }) {
                        Column(
                            Modifier
                                .padding(bottom = 8.dp)
                                .clip(Corner)
                                .background(p.surface)
                                .border(1.dp, p.line, Corner)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Num("${moved.size}", 22.sp)
                                Spacer(Modifier.width(8.dp))
                                Label("MOVED IN · ORIGINALS STILL ON THE PHONE", Modifier.padding(bottom = 3.dp))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DotButton("Remove originals", Modifier.weight(1.4f), primary = true) { removeOriginals() }
                                DotButton("Keep", Modifier.weight(1f)) { moved = emptyList() }
                            }
                        }
                    }
                }
                if (items.isEmpty()) {
                    item(span = { GridItemSpan(3) }) {
                        Column(Modifier.fillMaxWidth().padding(top = 120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                repeat(5) { Box(Modifier.size(5.dp).clip(CircleShape).background(p.dim)) }
                            }
                            Spacer(Modifier.height(14.dp))
                            Label("NOTHING HERE YET")
                        }
                    }
                }
                items(media, key = { it.id }) { item ->
                    MediaTile(item, selecting, item.id in selected, onClick = { open(item) }, onHold = { selected = selected + item.id })
                }
                if (rest.isNotEmpty() && media.isNotEmpty()) {
                    item(span = { GridItemSpan(3) }) { Spacer(Modifier.height(10.dp)) }
                }
                items(rest, key = { it.id }, span = { GridItemSpan(3) }) { item ->
                    ItemRow(item, selecting, item.id in selected, onClick = { open(item) }, onHold = { selected = selected + item.id })
                }
            }
            said?.let { text ->
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 14.dp)
                        .clip(SmallCorner)
                        .background(p.raise)
                        .border(1.dp, p.line, SmallCorner)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Label(text, color = p.fg)
                }
            }
        }
        Hairline()
        if (selecting) {
            // Videos among the chosen can be made smaller.
            val videos = items.filter { it.id in selected && it.kind == Chamber.Kind.VIDEO }
            val canShrink = videos.isNotEmpty() && Shrink.available
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DotButton("Move out", Modifier.weight(1f), icon = if (canShrink) null else Icons.OpenOut) {
                    Chamber.away = true
                    folder.launch(null)
                }
                if (canShrink) {
                    DotButton("Shrink", Modifier.weight(0.9f)) {
                        val ids = videos.map { it.id }
                        selected = emptySet()
                        onShrink(ids)
                    }
                }
                HoldButton("Hold to delete", Modifier.weight(if (canShrink) 1.5f else 1f)) {
                    val chosen = items.filter { it.id in selected }
                    selected = emptySet()
                    scope.launch {
                        withContext(Dispatchers.IO) { Chamber.deleteAll(chosen) }
                        said = "${chosen.size} deleted"
                    }
                }
            }
        } else {
            LazyRow(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    AddTile(Icons.Plus, "File", Modifier.width(74.dp), primary = true) {
                        Chamber.away = true
                        picker.launch(arrayOf("*/*"))
                    }
                }
                item { AddTile(Icons.Key, "Secret", Modifier.width(74.dp), onClick = onSecret) }
                item { AddTile(Icons.Checklist, "List", Modifier.width(74.dp), onClick = onChecklist) }
                item { AddTile(Icons.Note, "Note", Modifier.width(74.dp), onClick = onNote) }
                item { AddTile(Icons.Camera, "Cam", Modifier.width(74.dp), onClick = onCamera) }
                item { AddTile(Icons.Mic, "Voice", Modifier.width(74.dp), onClick = onVoice) }
            }
        }
    }
}

@Composable
private fun AddTile(icon: ImageVector, label: String, modifier: Modifier, primary: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    val fg = if (primary) p.onAccent else p.fg
    Column(
        modifier
            .height(68.dp)
            .clip(SmallCorner)
            .background(if (primary) p.accent else p.raise)
            .border(1.dp, if (primary) p.accent else p.line, SmallCorner)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(19.dp))
        Label(label, color = fg, size = 10.sp)
    }
}

@Composable
fun rememberThumb(item: Chamber.Item): ImageBitmap? {
    val bmp by produceState(Chamber.cachedThumb(item)?.asImageBitmap(), item.id) {
        if (value == null) value = withContext(Dispatchers.IO) { Chamber.thumb(item)?.asImageBitmap() }
    }
    return bmp
}

/** The mark in a tile's corner while choosing several. */
@Composable
private fun Pick(on: Boolean, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(
        modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(if (on) p.accent else Color.Black.copy(alpha = 0.45f))
            .border(1.5.dp, if (on) p.accent else Color.White.copy(alpha = 0.85f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Icon(Icons.Check, null, tint = p.onAccent, modifier = Modifier.size(13.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaTile(item: Chamber.Item, selecting: Boolean, picked: Boolean, onClick: () -> Unit, onHold: () -> Unit) {
    val p = LocalPalette.current
    val thumb = rememberThumb(item)
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(SmallCorner)
            .background(p.surface)
            .border(if (picked) 2.dp else 1.dp, if (picked) p.accent else p.line, SmallCorner)
            .combinedClickable(onLongClick = onHold, onClick = onClick),
    ) {
        if (thumb != null) {
            Image(thumb, item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(
                if (item.kind == Chamber.Kind.VIDEO) Icons.Play else Icons.Doc, item.name,
                tint = p.muted, modifier = Modifier.align(Alignment.Center).size(22.dp),
            )
        }
        if (item.kind == Chamber.Kind.VIDEO) {
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(5.dp)
                    .clip(SmallCorner)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Play, null, tint = Color.White, modifier = Modifier.size(10.dp))
                Label(clockText(item.durationMs), color = Color.White, size = 9.sp)
            }
        }
        if (selecting) Pick(picked, Modifier.align(Alignment.TopEnd).padding(6.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(item: Chamber.Item, selecting: Boolean, picked: Boolean, onClick: () -> Unit, onHold: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(SmallCorner)
            .background(p.surface)
            .border(if (picked) 2.dp else 1.dp, if (picked) p.accent else p.line, SmallCorner)
            .combinedClickable(onLongClick = onHold, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = when (item.kind) {
            Chamber.Kind.NOTE -> Icons.Note
            Chamber.Kind.SECRET -> Icons.Key
            Chamber.Kind.CHECKLIST -> Icons.Checklist
            Chamber.Kind.AUDIO -> Icons.Mic
            else -> Icons.Doc
        }
        Icon(icon, null, tint = if (item.kind == Chamber.Kind.SECRET) p.accent else p.fg, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Title(item.name)
            Label(
                when (item.kind) {
                    Chamber.Kind.NOTE, Chamber.Kind.SECRET, Chamber.Kind.CHECKLIST -> "${item.kind.name} · ${dayText(item.added)}"
                    Chamber.Kind.AUDIO -> "${clockText(item.durationMs)} · ${dayText(item.added)}"
                    else -> "${sizeText(item.size)} · ${dayText(item.added)}"
                },
            )
        }
        if (selecting) Pick(picked) else Icon(Icons.Next, null, tint = p.muted, modifier = Modifier.size(14.dp))
    }
}

// ---------------------------------------------------------------- settings

private val Speeds = listOf(5 to "Slow", 8 to "Normal", 12 to "Fast")

@Composable
private fun ChamberSettings(onBack: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val prefs by Chamber.prefs.collectAsState()
    val session by Chamber.session.collectAsState()
    var chamberName by remember(prefs.name) { mutableStateOf(prefs.name) }
    var phrase by remember { mutableStateOf("") }
    var level by remember { mutableIntStateOf(session?.level ?: 1) }
    var wpm by remember { mutableIntStateOf(session?.wpm ?: 8) }
    var tolerance by remember(prefs.wpmTolerance) { mutableStateOf(prefs.wpmTolerance) }
    var said by remember { mutableStateOf<String?>(null) }
    var backupSaid by remember { mutableStateOf<String?>(null) }
    var anotherSaid by remember { mutableStateOf<String?>(null) }
    val another = remember { KeyInput() }
    val incoming = remember { KeyInput(level = session?.level ?: Torch.maxLevel) }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        Chamber.away = false
        if (uri != null) scope.launch {
            val k = incoming
            val problem = withContext(Dispatchers.IO) { Chamber.restore(uri, k.phrase, k.level, k.wpm) }
            backupSaid = problem ?: "RESTORED"
            if (problem == null) k.phrase = ""
        }
    }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        Chamber.away = false
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { Chamber.backup(uri) }
            backupSaid = if (ok) "EXPORTED .DOTVAULT" else "FAILED"
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenHeader("SETTINGS", onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Identity: Name + 5x5 Dot-Sigil
            Card {
                Label("IDENTITY")
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        PrivateBox(chamberName, { chamberName = it }, "Chamber name")
                    }
                    DotButton("Save", enabled = chamberName.trim().isNotEmpty() && chamberName.trim() != prefs.name) {
                        Chamber.setPrefs { it.copy(name = chamberName.trim().take(16)) }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Label("5×5 SIGIL")
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    SigilEditor(prefs.sigil) { next -> Chamber.setPrefs { it.copy(sigil = next) } }
                }
            }

            // 2. Custom Knock Editor (Phrase + Brightness Zone + Speed + WPM Tolerance)
            Card {
                Label("CUSTOM KNOCK")
                Spacer(Modifier.height(10.dp))
                PrivateBox(phrase, { phrase = it; said = null }, "New Morse phrase")
                if (Torch.maxLevel > 1) {
                    Spacer(Modifier.height(14.dp))
                    Label("BRIGHTNESS · $level / ${Torch.maxLevel}")
                    val steps = (Torch.maxLevel - 1).coerceAtLeast(1)
                    DotSlider((level - 1f) / steps, { f -> level = 1 + (f * steps).roundToInt() }, steps = steps, description = "Brightness zone")
                }
                Spacer(Modifier.height(14.dp))
                Label("SPEED")
                Spacer(Modifier.height(8.dp))
                Segmented(Speeds, wpm, Modifier.fillMaxWidth()) { wpm = it }
                Spacer(Modifier.height(14.dp))
                Label("WPM TOLERANCE")
                Spacer(Modifier.height(8.dp))
                Segmented(
                    Chamber.WpmTolerance.entries.map { it to it.label },
                    tolerance,
                    Modifier.fillMaxWidth(),
                ) { tolerance = it }
                Spacer(Modifier.height(12.dp))
                HoldButton("Hold to rekey", Modifier.fillMaxWidth(), enabled = Chamber.weight(phrase) >= Chamber.MIN_PHRASE) {
                    val text = phrase
                    val at = level
                    val speed = wpm
                    val tol = tolerance
                    scope.launch {
                        val problem = withContext(Dispatchers.IO) { Chamber.rekey(text, at, speed, tol) }
                        said = problem ?: "UPDATED"
                        if (problem == null) phrase = ""
                    }
                }
                said?.let {
                    Spacer(Modifier.height(10.dp))
                    Label(it, color = p.accent)
                }
            }

            // 3. Physical Phone (4a) Security Reflexes
            Card {
                Label("SECURITY REFLEXES")
                Spacer(Modifier.height(6.dp))
                SettingRow("Lock on background") {
                    DotSwitch(prefs.lockOnLeave, "Lock on background") { on -> Chamber.setPrefs { it.copy(lockOnLeave = on) } }
                }
                Hairline()
                SettingRow("Face-down slam-lock") {
                    DotSwitch(prefs.faceDownLock, "Face-down slam-lock") { on -> Chamber.setPrefs { it.copy(faceDownLock = on) } }
                }
                Hairline()
                SettingRow("Shake to lock") {
                    DotSwitch(prefs.shakeToLock, "Shake to lock") { on -> Chamber.setPrefs { it.copy(shakeToLock = on) } }
                }
                Hairline()
                Spacer(Modifier.height(10.dp))
                Label("IDLE AUTO-LOCK")
                Spacer(Modifier.height(8.dp))
                Segmented(
                    listOf(15 to "15s", 60 to "1m", 300 to "5m", 0 to "Never"),
                    prefs.idleSeconds,
                    Modifier.fillMaxWidth(),
                ) { secs ->
                    Chamber.setPrefs { it.copy(idleSeconds = secs) }
                }
            }

            // 4. Decoy Knock (seals a separate empty chamber slot)
            Card {
                Label("DECOY KNOCK")
                Spacer(Modifier.height(10.dp))
                KeyFields(another, "Decoy phrase")
                Spacer(Modifier.height(12.dp))
                HoldButton("Hold to seal decoy", Modifier.fillMaxWidth(), enabled = another.ready) {
                    val k = another
                    scope.launch {
                        val problem = withContext(Dispatchers.IO) { Chamber.createAnother(k.phrase, k.level, k.wpm) }
                        anotherSaid = problem ?: "DECOY SEALED"
                        if (problem == null) k.phrase = ""
                    }
                }
                anotherSaid?.let {
                    Spacer(Modifier.height(10.dp))
                    Label(it, color = p.accent)
                }
            }

            // 5. Zero-Knowledge AES-GCM .dotvault Backup
            Card {
                Label("ZERO-KNOWLEDGE BACKUP")
                Spacer(Modifier.height(10.dp))
                DotButton("Export .dotvault", Modifier.fillMaxWidth(), icon = Icons.OpenOut) {
                    Chamber.away = true
                    saver.launch("archive.dotvault")
                }
                Spacer(Modifier.height(14.dp))
                Hairline()
                Spacer(Modifier.height(14.dp))
                Label("IMPORT .DOTVAULT")
                Spacer(Modifier.height(10.dp))
                KeyFields(incoming, "Backup phrase")
                Spacer(Modifier.height(12.dp))
                DotButton("Import .dotvault", Modifier.fillMaxWidth(), enabled = incoming.phrase.isNotBlank()) {
                    Chamber.away = true
                    opener.launch(arrayOf("*/*"))
                }
                backupSaid?.let {
                    Spacer(Modifier.height(10.dp))
                    Label(it, color = p.accent)
                }
            }

            HoldButton("Hold to erase chamber", Modifier.fillMaxWidth()) {
                scope.launch { withContext(Dispatchers.IO) { Chamber.destroy() } }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

// ---------------------------------------------------------------- keys

/** A phrase, a brightness and a speed: everything a chamber's key is made of. */
private class KeyInput(phrase: String = "", level: Int = Torch.maxLevel, wpm: Int = 8) {
    var phrase by mutableStateOf(phrase)
    var level by mutableIntStateOf(level)
    var wpm by mutableIntStateOf(wpm)
    val ready: Boolean get() = Chamber.weight(phrase) >= Chamber.MIN_PHRASE
}

@Composable
private fun KeyFields(key: KeyInput, hint: String) {
    PrivateBox(key.phrase, { key.phrase = it }, hint)
    if (Torch.maxLevel > 1) {
        Spacer(Modifier.height(14.dp))
        Label("BRIGHTNESS · ${key.level} OF ${Torch.maxLevel}")
        val steps = (Torch.maxLevel - 1).coerceAtLeast(1)
        DotSlider((key.level - 1f) / steps, { f -> key.level = 1 + (f * steps).roundToInt() }, steps = steps, description = "Brightness")
    }
    Spacer(Modifier.height(14.dp))
    Label("SPEED")
    Spacer(Modifier.height(8.dp))
    Segmented(Speeds, key.wpm, Modifier.fillMaxWidth()) { key.wpm = it }
}

// ---------------------------------------------------------------- the first one

/**
 * The one time Dot Tools mentions a chamber outside one: the first time it opens on a phone
 * that has none. Seal one or skip; either way this screen never appears again, and from then on
 * everything about chambers is inside them.
 */
@Composable
fun ChamberSetup() {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val key = remember { KeyInput() }
    var said by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    val injected by Chamber.qaMessage.collectAsState()
    LaunchedEffect(injected) {
        injected?.let {
            key.phrase = it
            Chamber.qaMessage.value = null
        }
    }

    Box(Modifier.fillMaxSize().background(p.bg).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.padding(top = 26.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("CHAMBER", style = TextStyle(fontFamily = DotoFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = p.fg))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.size(9.dp).clip(CircleShape).background(p.accent))
                }
                Body("A sealed space behind the torch. Set its key once; this screen won't appear again.", color = p.muted, size = 14.sp)
                Card {
                    KeyFields(key, "Phrase")
                }
                Body("To open it: same brightness and speed, the phrase in the Morse box, Flash message.", color = p.muted, size = 13.sp)
                said?.let { Body(it, color = p.accent, size = 14.sp) }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HoldButton("Hold to seal", Modifier.fillMaxWidth(), enabled = key.ready && !working) {
                    working = true
                    val phrase = key.phrase
                    val level = key.level
                    val wpm = key.wpm
                    scope.launch {
                        val problem = withContext(Dispatchers.IO) { Chamber.setup(phrase, level, wpm) }
                        working = false
                        if (problem != null) said = problem
                    }
                }
                DotButton("Skip", Modifier.fillMaxWidth(), enabled = !working) { Chamber.finishSetup() }
            }
        }
        if (working) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.82f)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    BusyDots()
                    Label("Sealing", color = p.fg, size = 12.sp)
                }
            }
        }
    }
}
