package app.dottools.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import app.dottools.data.ToolId

/** Thin line icons on a 24-unit grid, tinted by the caller. */
object Icons {
    private fun line(name: String, d: String, width: Float = 1.6f): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes(d),
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()

    val Back = line("back", "M15 5l-7 7 7 7")
    val Compass = line("compass", "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18zM15.5 8.5l-2 5-5 2 2-5z")
    val Level = line("level", "M5 8.5h14a3.5 3.5 0 0 1 0 7H5a3.5 3.5 0 0 1 0-7zM10 12a2 2 0 1 0 4 0a2 2 0 1 0-4 0z")
    val Ruler = line("ruler", "M3 8h18v8H3zM7 8v3M11 8v4M15 8v3M19 8v4")
    val Gps = line("gps", "M12 3v3M12 18v3M3 12h3M18 12h3M12 7a5 5 0 1 0 0 10a5 5 0 1 0 0-10zM12 11a1 1 0 1 0 0 2a1 1 0 1 0 0-2z")
    val Sound = line("sound", "M4 10v4M8 7v10M12 4v16M16 8v8M20 11v2", width = 1.8f)
    val Light = line("light", "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8zM12 2v2M12 20v2M2 12h2M20 12h2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4")
    val Torch = line("torch", "M8 3h8v4l-2 4v10h-4V11L8 7zM8 7h8")
    val Counter = line("counter", "M5 5h14v14H5zM12 9v6M9 12h6")
    val Timer = line("timer", "M7 3h10M7 21h10M8 3v2c0 3 8 4 8 7s-8 4-8 7v2M16 3v2c0 3-8 4-8 7s8 4 8 7v2")
    val Stopwatch = line("stopwatch", "M12 7a7 7 0 1 0 0 14a7 7 0 1 0 0-14zM10 3h4M12 3v4M12 14l3-3M18.5 6.5l1.5-1.5")
    val Metronome = line("metronome", "M10 3h4l5 18H5zM12 16l4-10M7.2 14h9.6")
    val Tuner = line("tuner", "M9 3v7a3 3 0 0 0 6 0V3M12 13v8")
    val Converter = line("converter", "M4 8h15l-3.5-3.5M20 16H5l3.5 3.5")
    val Panel = line("panel", "M5 4h14v16H5zM15 4v16M17.5 10v4")
    val Style = line("style", "M4 7h9M17 7h3M4 17h3M11 17h9M15 5v4M9 15v4")
    val Lock = line("lock", "M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3")
    val Unlock = line("unlock", "M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 6.7-1.4")
    val Share = line("share", "M12 3v12M8 7l4-4 4 4M5 13v6a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-6")
    val Copy = line("copy", "M9 9h10v11H9zM5 15V4h10")
    val Plus = line("plus", "M12 5v14M5 12h14")
    val Tall = line("tall", "M12 4v16M8 7.5l4-4 4 4M8 16.5l4 4 4-4")
    val Minus = line("minus", "M5 12h14")
    val Close = line("close", "M6 6l12 12M18 6L6 18")
    val Chevron = line("chevron", "M6 9l6 6 6-6")
    val Next = line("next", "M9 5l7 7-7 7")
    val OpenOut = line("open", "M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5")
    val Pin = line("pin", "M12 21s-7-6.3-7-11a7 7 0 0 1 14 0c0 4.7-7 11-7 11zM12 8a2 2 0 1 0 0 4a2 2 0 1 0 0-4z")
    val Check = line("check", "M5 12.5l4.5 4.5L19 7")
    val Up = line("up", "M5 15l7-7 7 7")
    val Down = line("down", "M5 9l7 7 7-7")
    val Reset = line("reset", "M4 4v6h6M4.5 15a8 8 0 1 0 1.9-8.3L4 10")
    val Power = line("power", "M12 3v8M7 6.3a7 7 0 1 0 10 0", width = 1.9f)
    val Arrow = line("arrow", "M12 20V4M6 10l6-6 6 6", width = 2f)
    val Hold = line("hold", "M8 5v14M16 5v14", width = 2f)
    val Play = line("play", "M8 5l11 7-11 7z")
    val Camera = line("camera", "M4 8h3l1.5-2.5h7L17 8h3v11H4zM12 10.5a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0-7z")
    val Mic = line("mic", "M12 3.5a2.5 2.5 0 0 0-2.5 2.5v5a2.5 2.5 0 0 0 5 0V6A2.5 2.5 0 0 0 12 3.5zM6.5 11a5.5 5.5 0 0 0 11 0M12 16.5V20M9 20h6")
    val Flip = line("flip", "M4 12a8 8 0 0 1 14-5.3M18 3v4h-4M20 12a8 8 0 0 1-14 5.3M6 21v-4h4")
    val Doc = line("doc", "M6 3h8l4 4v14H6zM14 3v4h4")
    val Note = line("note", "M5 4h14v16H5zM8 8h8M8 12h8M8 16h5")
    val Sun = line("sun", "M3 17h18M6.5 17a5.5 5.5 0 0 1 11 0M12 5v3M4.6 9.6l2.1 2.1M19.4 9.6l-2.1 2.1")
    val Trail = line("trail", "M6 20h0.01M7 15.5h0.01M10.5 12.5h0.01M14.5 12h0.01M17 8.5h0.01M17.5 4.5h0.01", width = 2.6f)
    val Whistle = line("whistle", "M9 9h11v3.5l-5.5 2A5.5 5.5 0 1 1 9 9zM9 14.5a1 1 0 1 0 0.01 0")
    val Field = line("field", "M6 5v9a6 6 0 0 0 12 0V5h-3.5v9a2.5 2.5 0 0 1-5 0V5zM6 9h3.5M14.5 9h3.5")
    val Seismo = line("seismo", "M2 12h4l2-5 3 11 3-13 2.5 9 1.5-2h4")
    val Settings = line(
        "settings",
        "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6zM12 3.5h0.01M12 20.5h0.01M3.5 12h0.01M20.5 12h0.01M6 6h0.01M18 18h0.01M18 6h0.01M6 18h0.01",
        width = 2.4f,
    )
    val Rpm = line("rpm", "M12 4a8 8 0 1 0 8 8M12 12l5-5M12 12h0.01M17.5 4.5h0.01M20 8.5h0.01")
    val Watt = line("watt", "M13 3L5 14h6l-1 7 9-11h-6z")
    val Loupe = line("loupe", "M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14zM16.2 16.2L20.5 20.5M11 8v6M8 11h6")
    val Spectrum = line("spectrum", "M3 16v3M7 11v8M11 6v13M15 9v10M19 13v6M21 16v3", width = 1.9f)
    val Weather = line("weather", "M7 18h10a4 4 0 0 0 0-8a5.5 5.5 0 0 0-10.6-1.4A3.8 3.8 0 0 0 7 18z")
    val Chroma = line("chroma", "M12 3c-3 4.8-6 8-6 11a6 6 0 1 0 12 0c0-3-3-6.2-6-11zM12 14h0.01")
    val Scan = line("scan", "M4 8V5a1 1 0 0 1 1-1h3M16 4h3a1 1 0 0 1 1 1v3M20 16v3a1 1 0 0 1-1 1h-3M8 20H5a1 1 0 0 1-1-1v-3M5 12h14")
    val Buzzer = line("buzzer", "M12 5a5 5 0 0 0-5 5v4l-2 2h14l-2-2v-4a5 5 0 0 0-5-5zM10 19a2 2 0 0 0 4 0")
    val Glyph = line("glyph", "M12 3v2M12 7v2M12 11v2M12 15v2M12 19v2", width = 2.6f)
    val Key = line("key", "M8 15a4 4 0 1 1 3.5-2l8.5 0v3M17 13v3")
    val Checklist = line("checklist", "M4 7l2 2 3-3M12 7h8M4 13l2 2 3-3M12 13h8M4 19h2M12 19h8")
    val Tone = line("tone", "M3 12c2-6 4-6 6 0s4 6 6 0 4-6 6 0")
    val Protractor = line("protractor", "M4 18h16M4 18a8 8 0 0 1 16 0M12 18l5-5M12 18h0.01")
    val Ping = line("ping", "M4 17a10 10 0 0 1 16 0M7.5 14.5a6 6 0 0 1 9 0M12 18h0.01", width = 2f)
    val Edit = line("edit", "M4 20h4l11-11-4-4L4 16v4zM13.5 6.5l4 4")
    val FluxMap = line(
        "fluxmap",
        "M5 5h0.01M10 5h0.01M15 5h0.01M19 5h0.01M5 10h0.01M10 10h0.01M15 10h0.01M19 10h0.01M5 15h0.01M10 15h0.01M15 15h0.01M19 15h0.01M5 19h0.01M10 19h0.01M15 19h0.01M19 19h0.01",
        width = 2.6f,
    )
    val Speed = line("speed", "M4.5 16.5a8.5 8.5 0 1 1 15 0M12 15l4.2-4.2M12 15h0.01", width = 1.9f)

    fun of(id: ToolId): ImageVector = when (id) {
        ToolId.COMPASS -> Compass
        ToolId.LEVEL -> Level
        ToolId.TORCH -> Torch
        ToolId.GPS -> Gps
        ToolId.TRAIL -> Trail
        ToolId.SUN -> Sun
        ToolId.SOUND -> Sound
        ToolId.LIGHT -> Light
        ToolId.RULER -> Ruler
        ToolId.COUNTER -> Counter
        ToolId.TIMER -> Timer
        ToolId.STOPWATCH -> Stopwatch
        ToolId.METRONOME -> Metronome
        ToolId.TUNER -> Tuner
        ToolId.CONVERTER -> Converter
        ToolId.WHISTLE -> Whistle
        ToolId.FIELD -> Field
        ToolId.SEISMO -> Seismo
        ToolId.RPM -> Rpm
        ToolId.POWER -> Watt
        ToolId.LOUPE -> Loupe
        ToolId.SPECTRUM -> Spectrum
        ToolId.WEATHER -> Weather
        ToolId.CHROMA -> Chroma
        ToolId.TONE -> Tone
        ToolId.PROTRACTOR -> Protractor
        ToolId.PING -> Ping
        ToolId.FLUXMAP -> FluxMap
        ToolId.SPEED -> Speed
    }

    fun ofSlot(slot: app.dottools.data.QuickSlot): ImageVector = when (slot) {
        is app.dottools.data.QuickSlot.Tool -> of(slot.id)
        is app.dottools.data.QuickSlot.Action -> when (slot.action) {
            app.dottools.data.QuickAction.SCAN -> Scan
            app.dottools.data.QuickAction.BUZZER -> Buzzer
            app.dottools.data.QuickAction.GLYPH -> Glyph
        }
    }
}
