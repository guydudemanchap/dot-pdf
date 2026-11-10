package app.dottools.chamber

import android.app.Activity
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.core.Morse
import app.dottools.sensors.Torch
import app.dottools.ui.Body
import app.dottools.ui.Card
import app.dottools.ui.Corner
import app.dottools.ui.DotButton
import app.dottools.ui.DotSlider
import app.dottools.ui.DotSwitch
import app.dottools.ui.DotoFamily
import app.dottools.ui.GeistFamily
import app.dottools.ui.Hairline
import app.dottools.ui.HoldButton
import app.dottools.ui.IconTap
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.ScreenHeader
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
    data class View(val id: String) : Page
    data class Note(val id: String?) : Page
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

private fun dayText(ms: Long): String = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(ms))

/** Everything shown while a chamber is open. It replaces the rest of the app until it locks. */
@Composable
fun ChamberHost() {
    val p = LocalPalette.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val items by Chamber.items.collectAsState()
    val prefs by Chamber.prefs.collectAsState()
    val busy by Chamber.busy.collectAsState()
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
    ShakeToLock(prefs.shakeToLock)

    // The emulator check steers the screens it wants to photograph.
    LaunchedEffect(jump) {
        when (val j = jump) {
            null -> Unit
            "list" -> page = Page.List
            "settings" -> page = Page.Settings
            "note" -> page = Page.Note(Chamber.items.value.firstOrNull { it.kind == Chamber.Kind.NOTE }?.id)
            else -> Chamber.items.value.firstOrNull { it.kind.name == j || it.name.endsWith(".$j") }?.let { page = Page.View(it.id) }
        }
        Chamber.jump.value = null
    }

    BackHandler {
        if (page == Page.List) Chamber.lock() else page = Page.List
    }

    Box(Modifier.fillMaxSize().background(p.bg).statusBarsPadding().navigationBarsPadding()) {
        when (val pg = page) {
            Page.List -> ChamberList(
                items = items,
                onOpen = { page = if (it.kind == Chamber.Kind.NOTE) Page.Note(it.id) else Page.View(it.id) },
                onSettings = { page = Page.Settings },
                onNote = { page = Page.Note(null) },
            )
            Page.Settings -> ChamberSettings(onBack = { page = Page.List })
            is Page.Note -> NoteEditor(pg.id, onBack = { page = Page.List })
            is Page.View -> {
                val item = items.firstOrNull { it.id == pg.id }
                if (item == null) {
                    LaunchedEffect(pg) { page = Page.List }
                } else {
                    Viewer(item, items, onBack = { page = Page.List }, onGo = { page = Page.View(it) })
                }
            }
        }
        val doing = busy
        if (doing != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.78f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
                contentAlignment = Alignment.Center,
            ) {
                Label(doing, color = p.fg, size = 12.sp)
            }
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

@Composable
private fun ChamberList(
    items: List<Chamber.Item>,
    onOpen: (Chamber.Item) -> Unit,
    onSettings: () -> Unit,
    onNote: () -> Unit,
) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf<Chamber.Kind?>(null) }
    var moved by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var said by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        Chamber.away = false
        if (uris.isNotEmpty()) scope.launch {
            val done = withContext(Dispatchers.IO) { Chamber.addAll(uris) }
            moved = done
            said = if (done.size < uris.size) "${uris.size - done.size} couldn't be read and were left where they are." else null
        }
    }

    val media = items.filter { it.kind == Chamber.Kind.PHOTO || it.kind == Chamber.Kind.VIDEO }
    val rest = items.filter { it.kind == Chamber.Kind.FILE || it.kind == Chamber.Kind.NOTE }
    val shownMedia = media.filter { filter == null || it.kind == filter }
    val shownRest = rest.filter { filter == null || it.kind == filter }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("CHAMBER", style = TextStyle(fontFamily = DotoFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = p.fg))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(9.dp).clip(CircleShape).background(p.accent))
            Spacer(Modifier.weight(1f))
            IconTap(Icons.Style, "Chamber settings", onClick = onSettings)
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(span = { GridItemSpan(3) }) {
                Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((kind, name) in listOf(
                        Chamber.Kind.PHOTO to "Photos", Chamber.Kind.VIDEO to "Videos",
                        Chamber.Kind.FILE to "Files", Chamber.Kind.NOTE to "Notes",
                    )) {
                        CountTile(name, items.count { it.kind == kind }, filter == kind, Modifier.weight(1f)) {
                            filter = if (filter == kind) null else kind
                        }
                    }
                }
            }
            if (moved.isNotEmpty()) {
                item(span = { GridItemSpan(3) }) {
                    Card(Modifier.padding(bottom = 6.dp)) {
                        Title(if (moved.size == 1) "1 moved in" else "${moved.size} moved in")
                        Spacer(Modifier.height(6.dp))
                        Body(
                            "The originals are still where they were. Dot Tools can ask Android to delete them now. " +
                                "A copy already backed up to a cloud stays there until you delete it there.",
                            color = p.muted, size = 13.sp,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HoldButton("Hold to remove originals", Modifier.weight(1f)) {
                                val list = moved
                                moved = emptyList()
                                scope.launch {
                                    val n = withContext(Dispatchers.IO) { Chamber.removeOriginals(list) }
                                    said = when {
                                        n == list.size -> "Originals removed."
                                        n == 0 -> "Android didn't allow those to be removed from here. Delete them yourself."
                                        else -> "$n removed. ${list.size - n} need deleting by hand."
                                    }
                                }
                            }
                            DotButton("Keep") { moved = emptyList() }
                        }
                    }
                }
            }
            said?.let { text ->
                item(span = { GridItemSpan(3) }) {
                    Body(text, Modifier.padding(bottom = 6.dp).clickable { said = null }, color = p.accent, size = 13.sp)
                }
            }
            if (items.isEmpty()) {
                item(span = { GridItemSpan(3) }) {
                    Body(
                        "Nothing in here yet. Move in photos, videos or any file, or write a note. " +
                            "Whatever is in here is sealed on this phone and shows nowhere else: not in your gallery, your files, or recent apps.",
                        Modifier.padding(top = 8.dp), color = p.muted, size = 14.sp,
                    )
                }
            }
            items(shownMedia, key = { it.id }) { item -> MediaTile(item) { onOpen(item) } }
            if (shownRest.isNotEmpty() && shownMedia.isNotEmpty()) {
                item(span = { GridItemSpan(3) }) { Spacer(Modifier.height(6.dp)) }
            }
            items(shownRest, key = { it.id }, span = { GridItemSpan(3) }) { item -> FileRow(item) { onOpen(item) } }
        }
        Hairline()
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotButton("Move in", Modifier.weight(1.3f), primary = true, icon = Icons.Plus) {
                Chamber.away = true
                picker.launch(arrayOf("*/*"))
            }
            DotButton("Note", Modifier.weight(1f), icon = Icons.Note, onClick = onNote)
            DotButton("Lock", Modifier.weight(1f), icon = Icons.Lock) { Chamber.lock() }
        }
    }
}

@Composable
private fun CountTile(name: String, count: Int, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(
        modifier
            .clip(SmallCorner)
            .background(p.surface)
            .border(1.dp, if (selected) p.accent else p.line, SmallCorner)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "$count $name" + if (selected) ", showing only these" else "" }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Num(count.toString().padStart(2, '0'), 24.sp)
        Label(name, color = if (selected) p.fg else p.muted, size = 10.sp)
    }
}

@Composable
fun rememberThumb(item: Chamber.Item): ImageBitmap? {
    val bmp by produceState(Chamber.cachedThumb(item)?.asImageBitmap(), item.id) {
        if (value == null) value = withContext(Dispatchers.IO) { Chamber.thumb(item)?.asImageBitmap() }
    }
    return bmp
}

@Composable
private fun MediaTile(item: Chamber.Item, onClick: () -> Unit) {
    val p = LocalPalette.current
    val thumb = rememberThumb(item)
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(SmallCorner)
            .background(p.surface)
            .border(1.dp, p.line, SmallCorner)
            .clickable(onClick = onClick),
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
    }
}

@Composable
private fun FileRow(item: Chamber.Item, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(SmallCorner)
            .background(p.surface)
            .border(1.dp, p.line, SmallCorner)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (item.kind == Chamber.Kind.NOTE) Icons.Note else Icons.Doc, null, tint = p.fg, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Title(item.name)
            Label(if (item.kind == Chamber.Kind.NOTE) dayText(item.added) else "${sizeText(item.size)} · ${dayText(item.added)}")
        }
        Icon(Icons.Next, null, tint = p.muted, modifier = Modifier.size(14.dp))
    }
}

// ---------------------------------------------------------------- settings

/** A text box in the app's style. */
@Composable
fun PhraseField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    BasicTextField(
        value = value,
        onValueChange = { onChange(it.take(120)) },
        modifier = modifier.fillMaxWidth(),
        textStyle = TextStyle(fontFamily = GeistFamily, fontSize = 18.sp, color = p.fg),
        cursorBrush = SolidColor(p.accent),
        singleLine = true,
        // No suggestions, so the keyboard has less reason to remember what was typed.
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(SmallCorner)
                    .background(p.raise)
                    .border(1.dp, p.line, SmallCorner)
                    .padding(horizontal = 12.dp, vertical = 13.dp),
            ) {
                if (value.isEmpty()) Body(hint, color = p.muted, size = 18.sp)
                inner()
            }
        },
    )
}

@Composable
private fun ChamberSettings(onBack: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val prefs by Chamber.prefs.collectAsState()
    val session by Chamber.session.collectAsState()
    var phrase by remember { mutableStateOf("") }
    var level by remember { mutableIntStateOf(session?.level ?: 1) }
    var said by remember { mutableStateOf<String?>(null) }
    var backupSaid by remember { mutableStateOf<String?>(null) }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        Chamber.away = false
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { Chamber.backup(uri) }
            backupSaid = if (ok) "Saved. It opens with the phrase and brightness this chamber has today." else "The backup couldn't be written there. Try another place."
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenHeader("CHAMBER SETTINGS", onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card {
                Title("The way in")
                Spacer(Modifier.height(6.dp))
                Body(
                    "In the torch, set the brightness, type the phrase in the Morse box and press Flash message. " +
                        "With any other phrase or brightness the torch just flashes.",
                    color = p.muted, size = 13.sp,
                )
                Spacer(Modifier.height(14.dp))
                Label("NEW PHRASE")
                Spacer(Modifier.height(8.dp))
                PhraseField(phrase, { phrase = it; said = null }, "Type a new phrase")
                if (Torch.maxLevel > 1) {
                    Spacer(Modifier.height(14.dp))
                    Label("BRIGHTNESS IT NEEDS · $level OF ${Torch.maxLevel}")
                    val steps = (Torch.maxLevel - 1).coerceAtLeast(1)
                    DotSlider((level - 1f) / steps, { f -> level = 1 + (f * steps).roundToInt() }, steps = steps, description = "Brightness the phrase needs")
                }
                Spacer(Modifier.height(12.dp))
                HoldButton("Hold to change", Modifier.fillMaxWidth(), enabled = Chamber.weight(phrase) >= Chamber.MIN_PHRASE) {
                    val text = phrase
                    val at = level
                    scope.launch {
                        val problem = withContext(Dispatchers.IO) { Chamber.rekey(text, at) }
                        said = problem ?: "Changed. Only ${Morse.normalize(text)} at brightness $at opens it now."
                        if (problem == null) phrase = ""
                    }
                }
                said?.let {
                    Spacer(Modifier.height(10.dp))
                    Body(it, color = p.accent, size = 13.sp)
                }
            }
            Card {
                Title("A second chamber")
                Spacer(Modifier.height(6.dp))
                Body(
                    "A different phrase can open a different chamber, holding only things you don't mind showing. " +
                        "In the torch, type the new phrase and hold Flash message. Neither chamber shows that the other exists.",
                    color = p.muted, size = 13.sp,
                )
            }
            Card {
                SettingRow("Lock when I leave", "Screen off, another app, or the home gesture") {
                    DotSwitch(prefs.lockOnLeave, "Lock when I leave") { on -> Chamber.setPrefs { it.copy(lockOnLeave = on) } }
                }
                Hairline()
                SettingRow("Shake to lock", "Three sharp shakes close it at once") {
                    DotSwitch(prefs.shakeToLock, "Shake to lock") { on -> Chamber.setPrefs { it.copy(shakeToLock = on) } }
                }
            }
            Card {
                Title("Sealed backup")
                Spacer(Modifier.height(6.dp))
                Body(
                    "One locked file with everything in this chamber. Keep it on a memory card, a computer or a cloud drive. " +
                        "It opens only in Dot Tools, with this chamber's phrase and brightness as they are today. " +
                        "To bring it back, type that phrase in the torch and hold Flash message.",
                    color = p.muted, size = 13.sp,
                )
                Spacer(Modifier.height(12.dp))
                DotButton("Save a sealed backup", Modifier.fillMaxWidth(), icon = Icons.OpenOut) {
                    Chamber.away = true
                    saver.launch("signal-log.bin")
                }
                backupSaid?.let {
                    Spacer(Modifier.height(10.dp))
                    Body(it, color = p.accent, size = 13.sp)
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(Corner)
                    .border(1.dp, p.accent, Corner)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Label("NO WAY BACK IN", color = p.accent)
                Body(
                    "Forget the phrase or its brightness, or uninstall Dot Tools, and everything in this chamber is gone. " +
                        "Nobody can recover it, including you. A sealed backup is the only spare.",
                    size = 14.sp,
                )
            }
            HoldButton("Hold to destroy this chamber", Modifier.fillMaxWidth()) {
                scope.launch { withContext(Dispatchers.IO) { Chamber.destroy() } }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

// ---------------------------------------------------------------- making one

/** Shown after Flash message is held with a phrase that opens nothing: the offer to make a chamber for it. */
@Composable
fun NewChamberScreen(offer: Chamber.Offer) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val busy by Chamber.busy.collectAsState()
    var said by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    val phrase = Morse.normalize(offer.phrase)
    val longEnough = Chamber.weight(phrase) >= Chamber.MIN_PHRASE
    val close = { Chamber.offer.value = null }

    LaunchedEffect(Unit) { focus.clearFocus(force = true) }
    BackHandler(onBack = close)

    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        Chamber.away = false
        if (uri != null) scope.launch {
            working = true
            val problem = withContext(Dispatchers.IO) { Chamber.restore(uri, offer.phrase, offer.level) }
            working = false
            if (Chamber.session.value != null) {
                // The chamber is open with whatever came across; a partial problem is shown inside.
                Chamber.offer.value = null
            } else {
                said = problem
            }
        }
    }

    Box(Modifier.fillMaxSize().background(p.bg).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("NEW CHAMBER", close)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Card {
                    Label("THE PHRASE")
                    Spacer(Modifier.height(8.dp))
                    Text(phrase, style = TextStyle(fontFamily = DotoFamily, fontWeight = FontWeight.Bold, fontSize = 26.sp, color = p.accent))
                    Spacer(Modifier.height(14.dp))
                    Label(if (Torch.maxLevel > 1) "AT BRIGHTNESS ${offer.level} OF ${Torch.maxLevel}" else "THIS PHONE'S TORCH HAS ONE BRIGHTNESS")
                }
                Body(
                    "Seal a chamber and this phrase becomes its only key. From then on, typing it in the Morse box at this brightness " +
                        "and pressing Flash message opens a sealed space for photos, videos, files and notes. " +
                        "At any other brightness, or with any other words, the torch simply flashes them.",
                    size = 14.sp,
                )
                Body(
                    "There is no way back in without both. Nothing is stored that could remind you, and nobody can reset it.",
                    color = p.muted, size = 14.sp,
                )
                if (!longEnough) {
                    Body("Use at least ${Chamber.MIN_PHRASE} letters or numbers. A short phrase is too easy to stumble on.", color = p.accent, size = 14.sp)
                }
                said?.let { Body(it, color = p.accent, size = 14.sp) }
                Spacer(Modifier.height(4.dp))
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HoldButton("Hold to seal a new chamber", Modifier.fillMaxWidth(), enabled = longEnough && !working) {
                    working = true
                    scope.launch {
                        val problem = withContext(Dispatchers.IO) { Chamber.create(offer.phrase, offer.level) }
                        working = false
                        if (problem == null) Chamber.offer.value = null else said = problem
                    }
                }
                DotButton("Bring in a sealed backup", Modifier.fillMaxWidth(), enabled = longEnough && !working) {
                    Chamber.away = true
                    opener.launch(arrayOf("*/*"))
                }
            }
        }
        val doing = busy ?: if (working) "Sealing" else null
        if (doing != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.78f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
                contentAlignment = Alignment.Center,
            ) {
                Label(doing, color = p.fg, size = 12.sp)
            }
        }
    }
}

/** Shared by the viewer and the note editor. */
@Composable
internal fun rememberSaid(): Pair<String?, (String?) -> Unit> {
    var said by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(said) {
        if (said != null) {
            delay(3500)
            said = null
        }
    }
    return said to { said = it }
}
