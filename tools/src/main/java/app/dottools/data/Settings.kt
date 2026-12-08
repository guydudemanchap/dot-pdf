package app.dottools.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import app.dottools.core.Instrument
import app.dottools.core.Quantity
import org.json.JSONArray
import org.json.JSONObject
import android.provider.Settings as AndroidSettings

enum class ToolId(val title: String) {
    COMPASS("Compass"),
    LEVEL("Level"),
    RULER("Scale"),
    TORCH("Torch"),
    TIMER("Timer"),
    STOPWATCH("Stopwatch"),
    METRONOME("Metronome"),
    TUNER("Tuner"),
    CONVERTER("Converter"),
    GPS("GPS"),
    TRAIL("Trail"),
    SUN("Sun"),
    SOUND("Sound"),
    LIGHT("Light"),
    COUNTER("Counter"),
    WHISTLE("Whistle"),
    FIELD("Field"),
    SEISMO("Seismo"),
    RPM("RPM"),
    POWER("Power"),
    LOUPE("Loupe"),
    SPECTRUM("Spectrum"),
    WEATHER("Weather"),
    CHROMA("Chroma"),
    TONE("Tone"),
    PROTRACTOR("Angle"),
    PING("Ping"),
    FLUXMAP("Flux Map"),
    SPEED("Speed"),
    ;

    companion object {
        val defaultPanel = listOf(
            COMPASS, LEVEL, RULER, TORCH, TIMER, STOPWATCH, METRONOME, TUNER, CONVERTER,
            GPS, LIGHT, COUNTER, RPM, POWER, LOUPE, SPECTRUM, WEATHER, CHROMA, FLUXMAP, SPEED, TONE, PROTRACTOR, PING,
        )

        /** Added in the second round; existing panels get them appended once. */
        val roundTwo = listOf(TIMER, STOPWATCH, METRONOME, TUNER, CONVERTER)
    }
}

enum class ShelfOpenMode(val label: String) {
    COMPACT("Pill"),
    EXPANDED("Drawer"),
    SMART_PULL("Smart"),
}

enum class QuickAction(val title: String) {
    SCAN("Scan"),
    BUZZER("Buzzer"),
    GLYPH("Glyph"),
}

sealed interface QuickSlot {
    data class Tool(val id: ToolId) : QuickSlot
    data class Action(val action: QuickAction) : QuickSlot

    fun encode(): String = when (this) {
        is Tool -> "T:${id.name}"
        is Action -> "A:${action.name}"
    }

    val title: String
        get() = when (this) {
            is Tool -> id.title
            is Action -> action.title
        }

    companion object {
        val defaults: List<QuickSlot> = listOf(
            Tool(ToolId.TORCH),
            Tool(ToolId.WHISTLE),
            Tool(ToolId.RPM),
            Action(QuickAction.SCAN),
        )

        fun decode(raw: String): QuickSlot? = when {
            raw.startsWith("T:") -> ToolId.entries.firstOrNull { it.name == raw.removePrefix("T:") }?.let { Tool(it) }
            raw.startsWith("A:") -> QuickAction.entries.firstOrNull { it.name == raw.removePrefix("A:") }?.let { Action(it) }
            else -> null
        }

        val allChoices: List<QuickSlot>
            get() = QuickAction.entries.map { Action(it) } + ToolId.entries.map { Tool(it) }
    }
}

enum class Accent(val argb: Long, val label: String) {
    RED(0xFFD71921, "Red"),
    ORANGE(0xFFD9652B, "Orange"),
    MINT(0xFF4FD1A1, "Mint"),
    ICE(0xFF7CC4FF, "Ice"),
    LEMON(0xFFE8D84A, "Lemon"),
    WHITE(0xFFECE8E3, "White"),
}

enum class ThemeMode { NIGHT, DAY }
enum class SurfaceStyle { TONAL, FRAMED }
enum class Numerals { DOTS, PLAIN }
enum class Rings { DOTS, LINES }
enum class Ground { BLACK, CHARCOAL }
enum class Feel { OFF, SOFT, FULL }

/** How every tool looks and feels. One place, applied everywhere, including the edge panel. */
data class ToolStyle(
    val accent: Accent = Accent.RED,
    val mode: ThemeMode = ThemeMode.NIGHT,
    val surface: SurfaceStyle = SurfaceStyle.TONAL,
    val numerals: Numerals = Numerals.DOTS,
    val rings: Rings = Rings.DOTS,
    val ground: Ground = Ground.BLACK,
    val fullLabels: Boolean = true,
    val fullScreenTools: Boolean = false,
    val feel: Feel = Feel.FULL,
)

enum class Side { LEFT, RIGHT }
enum class Thickness(val dp: Int) { THIN(3), REGULAR(5), BOLD(7) }

data class PanelConfig(
    val enabled: Boolean = false,
    val side: Side = Side.RIGHT,
    /** Centre of the handle, as a fraction of the screen height. */
    val handleY: Float = 0.42f,
    /** Android lets an app keep up to 200dp of each edge away from the Back gesture. */
    val handleLength: Int = 120,
    val thickness: Thickness = Thickness.REGULAR,
    /** How visible the handle is when you're not touching it. */
    val idleAlpha: Float = 0.35f,
    val width: Int = 300,
    val height: Int = 400,
    val tools: List<ToolId> = ToolId.defaultPanel,
    val lastTool: ToolId = ToolId.COMPASS,
    val hideInLandscape: Boolean = true,
    val touchTick: Boolean = true,
    val holdForTorch: Boolean = true,
    /** Tools that use the full height of the screen in the panel instead of the panel size. */
    val tall: Set<ToolId> = setOf(ToolId.RULER, ToolId.CONVERTER),
    /** Default open behavior: Compact Pill, Expanded Drawer, or Smart Pull past haptic detent. */
    val openMode: ShelfOpenMode = ShelfOpenMode.SMART_PULL,
    /** Configurable 2..5 slots shown on the compact edge pill. */
    val quickSlots: List<QuickSlot> = QuickSlot.defaults,
    /** Modular visibility toggles for the expanded shelf drawer. */
    val showTelemetry: Boolean = true,
    val showGlyphStrip: Boolean = true,
    val showActionRow: Boolean = true,
    /** When true, Settings -> Shelf layout prevents accidental layout edits. */
    val layoutLocked: Boolean = false,
)

data class Place(val name: String, val lat: Double, val lon: Double, val time: Long)

inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
    enumValues<E>().firstOrNull { it.name == name } ?: fallback

/** Everything the app remembers. Shared live between the app screens and the edge panel. */
object Settings {
    private var prefs: SharedPreferences? = null

    val style = MutableStateFlow(ToolStyle())
    val panel = MutableStateFlow(PanelConfig())
    val counter = MutableStateFlow(0)
    val counterStep = MutableStateFlow(1)
    val places = MutableStateFlow<List<Place>>(emptyList())
    val compassTarget = MutableStateFlow(-1)
    val compassLocked = MutableStateFlow<Float?>(null)
    val trueNorth = MutableStateFlow(false)
    val rulerInches = MutableStateFlow(false)
    /** The Morse box takes taps on a key instead of typing. */
    val morseTap = MutableStateFlow(false)
    val rulerScale = MutableStateFlow(1f)
    val soundOffset = MutableStateFlow(0f)
    val tunerInstrument = MutableStateFlow(Instrument.CHROMATIC)
    val a4 = MutableStateFlow(440)
    val converterQuantity = MutableStateFlow(Quantity.LENGTH)
    val converterUnits = MutableStateFlow<Map<Quantity, String>>(emptyMap())
    val converterEntries = MutableStateFlow<Map<Quantity, String>>(emptyMap())

    fun init(context: Context) {
        val p = context.getSharedPreferences("dottools", Context.MODE_PRIVATE)
        prefs = p
        style.value = ToolStyle(
            accent = enumOr(p.getString("accent", null), Accent.RED),
            mode = enumOr(p.getString("mode", null), ThemeMode.NIGHT),
            surface = enumOr(p.getString("surface", null), SurfaceStyle.TONAL),
            numerals = enumOr(p.getString("numerals", null), Numerals.DOTS),
            rings = enumOr(p.getString("rings", null), Rings.DOTS),
            ground = enumOr(p.getString("ground", null), Ground.BLACK),
            fullLabels = p.getBoolean("fullLabels", true),
            fullScreenTools = p.getBoolean("fullScreenTools", false),
            feel = enumOr(p.getString("feel", null), Feel.FULL),
        )
        val d = PanelConfig()
        val saved = p.getString("p.tools", null)
            ?.split(',')
            ?.mapNotNull { s -> ToolId.entries.firstOrNull { it.name == s } }
            ?.takeIf { it.isNotEmpty() }
        val version = p.getInt("p.version", 0)
        // A panel set up before round two gets the new tools added at the end, once.
        val tools = when {
            saved == null -> d.tools
            version < 2 -> saved + ToolId.roundTwo.filter { it !in saved }
            else -> saved
        }
        val savedTall = p.getString("p.tall", null)
            ?.split(',')
            ?.mapNotNull { s -> ToolId.entries.firstOrNull { it.name == s } }
            ?.toSet()
        val tall = when {
            savedTall == null -> d.tall
            version < 2 -> savedTall + ToolId.CONVERTER
            else -> savedTall
        }
        val savedQuick = p.getString("p.quickSlots", null)
            ?.split(',')
            ?.mapNotNull { QuickSlot.decode(it) }
            ?.takeIf { it.size in 2..5 }
            ?: d.quickSlots
        val openMode = enumOr(p.getString("p.openMode", null), d.openMode)
        val showTelemetry = p.getBoolean("p.showTelemetry", d.showTelemetry)
        val showGlyphStrip = p.getBoolean("p.showGlyphStrip", d.showGlyphStrip)
        val showActionRow = p.getBoolean("p.showActionRow", d.showActionRow)
        val layoutLocked = p.getBoolean("p.layoutLocked", d.layoutLocked)
        panel.value = PanelConfig(
            enabled = p.getBoolean("p.enabled", d.enabled),
            side = enumOr(p.getString("p.side", null), d.side),
            handleY = p.getFloat("p.handleY", d.handleY),
            handleLength = p.getInt("p.handleLength", d.handleLength),
            thickness = enumOr(p.getString("p.thickness", null), d.thickness),
            idleAlpha = p.getFloat("p.idleAlpha", d.idleAlpha),
            width = p.getInt("p.width", d.width),
            height = p.getInt("p.height", d.height),
            tools = tools,
            lastTool = enumOr(p.getString("p.lastTool", null), d.lastTool),
            hideInLandscape = p.getBoolean("p.hideLandscape", d.hideInLandscape),
            touchTick = p.getBoolean("p.touchTick", d.touchTick),
            holdForTorch = p.getBoolean("p.holdTorch", d.holdForTorch),
            tall = tall,
            openMode = openMode,
            quickSlots = savedQuick,
            showTelemetry = showTelemetry,
            showGlyphStrip = showGlyphStrip,
            showActionRow = showActionRow,
            layoutLocked = layoutLocked,
        )
        if (version < 3) {
            p.edit()
                .putInt("p.version", 3)
                .putString("p.tools", tools.joinToString(",") { it.name })
                .putString("p.tall", tall.joinToString(",") { it.name })
                .putString("p.openMode", openMode.name)
                .putString("p.quickSlots", savedQuick.joinToString(",") { it.encode() })
                .putBoolean("p.showTelemetry", showTelemetry)
                .putBoolean("p.showGlyphStrip", showGlyphStrip)
                .putBoolean("p.showActionRow", showActionRow)
                .putBoolean("p.layoutLocked", layoutLocked)
                .apply()
        }
        counter.value = p.getInt("counter", 0)
        counterStep.value = p.getInt("counterStep", 1)
        compassTarget.value = p.getInt("compassTarget", -1)
        compassLocked.value = if (p.contains("compassLocked")) p.getFloat("compassLocked", 0f) else null
        trueNorth.value = p.getBoolean("trueNorth", false)
        rulerInches.value = p.getBoolean("rulerInches", false)
        morseTap.value = p.getBoolean("morseTap", false)
        rulerScale.value = p.getFloat("rulerScale", 1f)
        soundOffset.value = p.getFloat("soundOffset", 0f)
        tunerInstrument.value = enumOr(p.getString("tu.instrument", null), Instrument.CHROMATIC)
        a4.value = p.getInt("tu.a4", 440).coerceIn(415, 466)
        converterQuantity.value = enumOr(p.getString("cv.q", null), Quantity.LENGTH)
        converterUnits.value = Quantity.entries.mapNotNull { q -> p.getString("cv.u.${q.name}", null)?.let { q to it } }.toMap()
        converterEntries.value = Quantity.entries.mapNotNull { q -> p.getString("cv.e.${q.name}", null)?.let { q to it } }.toMap()
        places.value = try {
            val arr = JSONArray(p.getString("places", "[]"))
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Place(o.getString("name"), o.getDouble("lat"), o.getDouble("lon"), o.optLong("time"))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun edit(block: SharedPreferences.Editor.() -> Unit) {
        prefs?.edit()?.apply { block(); apply() }
    }

    fun updateStyle(f: (ToolStyle) -> ToolStyle) {
        val s = f(style.value)
        style.value = s
        edit {
            putString("accent", s.accent.name)
            putString("mode", s.mode.name)
            putString("surface", s.surface.name)
            putString("numerals", s.numerals.name)
            putString("rings", s.rings.name)
            putString("ground", s.ground.name)
            putBoolean("fullLabels", s.fullLabels)
            putBoolean("fullScreenTools", s.fullScreenTools)
            putString("feel", s.feel.name)
        }
    }

    fun updatePanel(f: (PanelConfig) -> PanelConfig) {
        val c = f(panel.value).let { raw ->
            raw.copy(quickSlots = raw.quickSlots.take(5).ifEmpty { QuickSlot.defaults })
        }
        panel.value = c
        edit {
            putBoolean("p.enabled", c.enabled)
            putString("p.side", c.side.name)
            putFloat("p.handleY", c.handleY)
            putInt("p.handleLength", c.handleLength)
            putString("p.thickness", c.thickness.name)
            putFloat("p.idleAlpha", c.idleAlpha)
            putInt("p.width", c.width)
            putInt("p.height", c.height)
            putString("p.tools", c.tools.joinToString(",") { it.name })
            putString("p.lastTool", c.lastTool.name)
            putBoolean("p.hideLandscape", c.hideInLandscape)
            putBoolean("p.touchTick", c.touchTick)
            putBoolean("p.holdTorch", c.holdForTorch)
            putString("p.tall", c.tall.joinToString(",") { it.name })
            putString("p.openMode", c.openMode.name)
            putString("p.quickSlots", c.quickSlots.joinToString(",") { it.encode() })
            putBoolean("p.showTelemetry", c.showTelemetry)
            putBoolean("p.showGlyphStrip", c.showGlyphStrip)
            putBoolean("p.showActionRow", c.showActionRow)
            putBoolean("p.layoutLocked", c.layoutLocked)
        }
    }

    fun setCounter(v: Int) {
        counter.value = v
        edit { putInt("counter", v) }
    }

    fun setCounterStep(v: Int) {
        counterStep.value = v
        edit { putInt("counterStep", v) }
    }

    fun setCompassTarget(i: Int) {
        compassTarget.value = i
        edit { putInt("compassTarget", i) }
    }

    fun setCompassLocked(deg: Float?) {
        compassLocked.value = deg
        edit {
            if (deg == null) remove("compassLocked") else putFloat("compassLocked", deg)
        }
    }

    fun setTrueNorth(v: Boolean) {
        trueNorth.value = v
        edit { putBoolean("trueNorth", v) }
    }

    fun setMorseTap(v: Boolean) {
        morseTap.value = v
        edit { putBoolean("morseTap", v) }
    }

    fun setRulerInches(v: Boolean) {
        rulerInches.value = v
        edit { putBoolean("rulerInches", v) }
    }

    fun setRulerScale(v: Float) {
        rulerScale.value = v
        edit { putFloat("rulerScale", v) }
    }

    fun setTunerInstrument(i: Instrument) {
        tunerInstrument.value = i
        edit { putString("tu.instrument", i.name) }
    }

    fun setA4(hz: Int) {
        val v = hz.coerceIn(415, 466)
        a4.value = v
        edit { putInt("tu.a4", v) }
    }

    fun setConverterQuantity(q: Quantity) {
        converterQuantity.value = q
        edit { putString("cv.q", q.name) }
    }

    fun setConverterUnit(q: Quantity, id: String) {
        converterUnits.value = converterUnits.value + (q to id)
        edit { putString("cv.u.${q.name}", id) }
    }

    fun setConverterEntry(q: Quantity, text: String) {
        converterEntries.value = converterEntries.value + (q to text)
        edit { putString("cv.e.${q.name}", text) }
    }

    fun setSoundOffset(v: Float) {
        soundOffset.value = v
        edit { putFloat("soundOffset", v) }
    }

    fun addPlace(p: Place) {
        places.value = places.value + p
        savePlaces()
    }

    fun removePlace(index: Int) {
        val list = places.value.toMutableList()
        if (index !in list.indices) return
        list.removeAt(index)
        places.value = list
        val t = compassTarget.value
        when {
            t == index -> setCompassTarget(-1)
            t > index -> setCompassTarget(t - 1)
        }
        savePlaces()
    }

    private fun savePlaces() {
        val arr = JSONArray()
        places.value.forEach {
            arr.put(JSONObject().put("name", it.name).put("lat", it.lat).put("lon", it.lon).put("time", it.time))
        }
        edit { putString("places", arr.toString()) }
    }

    fun canDrawOverlays(context: Context): Boolean = AndroidSettings.canDrawOverlays(context)
}
