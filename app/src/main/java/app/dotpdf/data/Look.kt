package app.dotpdf.data

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The same six as Dot Tools, so the two apps can be set to match. */
enum class Accent(val argb: Long, val label: String) {
    ORANGE(0xFFD9652B, "Orange"),
    RED(0xFFE5484D, "Red"),
    MINT(0xFF4FD1A1, "Mint"),
    ICE(0xFF7CC4FF, "Ice"),
    LEMON(0xFFE8D84A, "Lemon"),
    WHITE(0xFFECE8E3, "White"),
}

enum class Ground { BLACK, CHARCOAL }
enum class Numerals { DOTS, PLAIN }

/** Soft keeps taps, toggles and Save; Full adds the ticks as pages pass and handles move. */
enum class Feel { OFF, SOFT, FULL }

/** How pages are shown. Only the view changes, never the PDF. */
enum class PageTone(val label: String) {
    PAPER("Paper"),
    WARM("Warm"),
    MONO("Mono"),
    NIGHT("Night"),
}

data class Style(
    val accent: Accent = Accent.ORANGE,
    val ground: Ground = Ground.BLACK,
    val numerals: Numerals = Numerals.DOTS,
    val feel: Feel = Feel.FULL,
    val tone: PageTone = PageTone.NIGHT,
    val volumeKeys: Boolean = false,
)

private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
    enumValues<E>().firstOrNull { it.name == name } ?: fallback

/** How Dot PDF looks and feels. One place, read everywhere; a change redraws the app at once. */
object Look {
    private var prefs: SharedPreferences? = null

    var style by mutableStateOf(Style())
        private set

    fun init(p: SharedPreferences) {
        prefs = p
        style = Style(
            accent = enumOr(p.getString("accent", null), Accent.ORANGE),
            ground = enumOr(p.getString("ground", null), Ground.BLACK),
            numerals = enumOr(p.getString("numerals", null), Numerals.DOTS),
            // Builds before these options kept an on/off switch for each; carry the choice over.
            feel = enumOr(p.getString("feel", null), if (p.getBoolean("haptics", true)) Feel.FULL else Feel.OFF),
            tone = enumOr(p.getString("tone", null), if (p.getBoolean("night", true)) PageTone.NIGHT else PageTone.PAPER),
            volumeKeys = p.getBoolean("volumeKeys", false),
        )
    }

    fun update(change: (Style) -> Style) {
        val s = change(style)
        style = s
        prefs?.edit()?.apply {
            putString("accent", s.accent.name)
            putString("ground", s.ground.name)
            putString("numerals", s.numerals.name)
            putString("feel", s.feel.name)
            putString("tone", s.tone.name)
            putBoolean("volumeKeys", s.volumeKeys)
            apply()
        }
    }
}
