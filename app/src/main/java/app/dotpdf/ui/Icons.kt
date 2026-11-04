package app.dotpdf.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Thin line icons drawn on a 24-unit grid, tinted by the caller. */
object DotIcons {
    private fun line(name: String, d: String, width: Float = 1.6f, filled: Boolean = false): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes(d),
                fill = if (filled) SolidColor(Color.White) else null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()

    val Back = line("back", "M15 5l-7 7 7 7")
    val Forward = line("forward", "M9 5l7 7-7 7")
    val Search = line("search", "M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13zM15.5 15.5L20 20")
    val Index = line("index", "M4 6h16M4 12h16M4 18h10")
    val Edit = line("edit", "M4 20h4L19 9a2.1 2.1 0 0 0-3-3L5 17v3zM14 7l3 3")
    val More = line("more", "M5.5 12h0.01M12 12h0.01M18.5 12h0.01", width = 2.8f)
    val Bookmark = line("bookmark", "M7 3.5h10v17l-5-3.6-5 3.6z")
    val BookmarkOn = line("bookmark_on", "M7 3.5h10v17l-5-3.6-5 3.6z", filled = true)
    val Plus = line("plus", "M12 5v14M5 12h14")
    val Scan = line("scan", "M4 8V5a1 1 0 0 1 1-1h3M16 4h3a1 1 0 0 1 1 1v3M20 16v3a1 1 0 0 1-1 1h-3M8 20H5a1 1 0 0 1-1-1v-3M4 12h16")
    val Photo = line("photo", "M4 5h16v14H4zM4 16l5-5 4 4 3-3 4 4M15.5 9h0.01")
    val Merge = line("merge", "M4 4h7v7H4zM13 13h7v7h-7zM11 7.5h3.5a2 2 0 0 1 2 2V13")
    val Folder = line("folder", "M3 7a1 1 0 0 1 1-1h5l2 2h9a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1z")
    val Pen = line("pen", "M4 20l1.2-4.2L16 5a2 2 0 0 1 3 3L8.2 18.8zM14 7l3 3")
    val Marker = line("marker", "M9 15l-3 3v2h4l2-2M9 15l7.5-7.5 3 3L12 18zM15 6l1.5-1.5 3 3L18 9")
    val Eraser = line("eraser", "M8 20h12M5.6 14.4l8-8a2 2 0 0 1 2.8 0l2.2 2.2a2 2 0 0 1 0 2.8L11 19H8.4z")
    val Text = line("text", "M5 7V5h14v2M12 5v14M9 19h6")
    val Sign = line("sign", "M3 16c3-6 5-9 6-7s-2 8 0 8 3-6 5-6 1 4 3 4 2-2 4-2M3 21h18")
    val Undo = line("undo", "M9 14L4 9l5-5M4 9h10a6 6 0 0 1 0 12h-3")
    val Redo = line("redo", "M15 14l5-5-5-5M20 9H10a6 6 0 0 0 0 12h3")
    val Check = line("check", "M5 12.5l4.5 4.5L19 7")
    val Close = line("close", "M6 6l12 12M18 6L6 18")
    val Rotate = line("rotate", "M20 11a8 8 0 1 0-2.3 5.7M20 4v7h-7")
    val Trash = line("trash", "M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3")
    val Extract = line("extract", "M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5")
    val Share = line("share", "M12 3v12M8 7l4-4 4 4M5 13v6a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-6")
    val Export = line("export", "M12 4v11M8 11l4 4 4-4M5 19h14")
    val Lock = line("lock", "M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3")
    val Compress = line("compress", "M4 14h6v6M20 10h-6V4M14 10l7-7M3 21l7-7")
    val Form = line("form", "M5 4h14v16H5zM8 8h8M8 12h8M8 16h5")
    val Grid = line("grid", "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z")
    val Moon = line("moon", "M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z")
    val Speaker = line("speaker", "M4 9v6h4l5 4V5L8 9zM16.5 8.5a5 5 0 0 1 0 7M19 6a8.5 8.5 0 0 1 0 12")
    val Restore = line("restore", "M4 4v6h6M4.5 15a8 8 0 1 0 1.9-8.3L4 10")
    val Doc = line("doc", "M6 3h8l4 4v14H6zM14 3v4h4")
    val Screen = line("screen", "M7 2.5h10v19H7zM11 18.5h2")
    val Eye = line("eye", "M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12zM12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z")
    val Rename = line("rename", "M4 20h4L18 10l-4-4L4 16zM13 7l4 4M14 20h6")
    val Up = line("up", "M5 15l7-7 7 7")
    val Down = line("down", "M5 9l7 7 7-7")
    val Sliders = line("sliders", "M4 7h9M17 7h3M4 17h3M11 17h9M15 5v4M9 15v4")
    val Copy = line("copy", "M9 9h10v11H9zM5 15V4h10")
    val Underline = line("underline", "M7 4v6a5 5 0 0 0 10 0V4M5 20h14")
    val Strike = line("strike", "M4 12h16M16.5 7C15.6 5.5 14 4.8 12 4.8c-2.6 0-4.3 1.3-4.3 3.1M7.5 16.8c.9 1.5 2.6 2.4 4.6 2.4 2.6 0 4.3-1.3 4.3-3.2")
    val Print = line("print", "M7 9V4h10v5M7 17H5a1 1 0 0 1-1-1v-6a1 1 0 0 1 1-1h14a1 1 0 0 1 1 1v6a1 1 0 0 1-1 1h-2M7 14h10v6H7z")
    val Blank = line("blank", "M6 3h8l4 4v14H6zM14 3v4h4M12 11v6M9 14h6")
    val Pages = line("pages", "M5 4h6v7H5zM13 4h6v7h-6zM5 13h6v7H5zM13 13h6v7h-6z")
}
