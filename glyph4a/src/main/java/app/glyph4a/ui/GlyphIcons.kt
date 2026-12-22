package app.glyph4a.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Uniform monochrome 24×24 stroke icon set (1.8dp stroke, rounded caps).
 * Zero color emojis anywhere in Glyph (4a).
 */
object GlyphIcons {
    private fun strokeIcon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathFillType = PathFillType.NonZero,
                pathBuilder = block,
            )
        }.build()

    val ArrowBack: ImageVector by lazy {
        strokeIcon("ArrowBack") {
            moveTo(15f, 6f); lineTo(9f, 12f); lineTo(15f, 18f)
        }
    }

    val PowerOff: ImageVector by lazy {
        strokeIcon("PowerOff") {
            moveTo(12f, 4f); lineTo(12f, 11f)
            moveTo(7.5f, 6.8f)
            arcTo(7f, 7f, 0f, true, false, 16.5f, 6.8f)
        }
    }

    val SoundOn: ImageVector by lazy {
        strokeIcon("SoundOn") {
            moveTo(4f, 9.5f); lineTo(8f, 9.5f); lineTo(13f, 5.5f); lineTo(13f, 18.5f); lineTo(8f, 14.5f); lineTo(4f, 14.5f); close()
            moveTo(16.5f, 9f); quadTo(18.5f, 12f, 16.5f, 15f)
            moveTo(19f, 6.8f); quadTo(22f, 12f, 19f, 17.2f)
        }
    }

    val SoundMuted: ImageVector by lazy {
        strokeIcon("SoundMuted") {
            moveTo(4f, 9.5f); lineTo(8f, 9.5f); lineTo(13f, 5.5f); lineTo(13f, 18.5f); lineTo(8f, 14.5f); lineTo(4f, 14.5f); close()
            moveTo(16.5f, 9.5f); lineTo(21f, 14.5f)
            moveTo(21f, 9.5f); lineTo(16.5f, 14.5f)
        }
    }

    val Charge: ImageVector by lazy {
        strokeIcon("Charge") {
            moveTo(13.5f, 3f); lineTo(6.5f, 13f); lineTo(12f, 13f); lineTo(10.5f, 21f); lineTo(17.5f, 11f); lineTo(12f, 11f); close()
        }
    }

    val LowBattery: ImageVector by lazy {
        strokeIcon("LowBattery") {
            moveTo(6f, 6f); lineTo(16f, 6f); lineTo(16f, 19f); lineTo(6f, 19f); close()
            moveTo(9f, 3.5f); lineTo(13f, 3.5f)
            moveTo(9f, 15.5f); lineTo(13f, 15.5f)
            moveTo(19.5f, 9f); lineTo(19.5f, 13.5f)
            moveTo(19.5f, 16.5f); lineTo(19.5f, 16.8f)
        }
    }

    val ReverseShare: ImageVector by lazy {
        strokeIcon("ReverseShare") {
            moveTo(7f, 4f); lineTo(17f, 4f); lineTo(17f, 13f); lineTo(7f, 13f); close()
            moveTo(12f, 13f); lineTo(12f, 20.5f)
            moveTo(9f, 17.5f); lineTo(12f, 20.5f); lineTo(15f, 17.5f)
            moveTo(10f, 8.5f); lineTo(14f, 8.5f)
        }
    }

    val VolumeProgress: ImageVector by lazy {
        strokeIcon("VolumeProgress") {
            moveTo(5f, 18f); lineTo(5f, 14f)
            moveTo(9.5f, 18f); lineTo(9.5f, 11f)
            moveTo(14f, 18f); lineTo(14f, 8f)
            moveTo(18.5f, 18f); lineTo(18.5f, 5f)
        }
    }

    val SoundRoom: ImageVector by lazy {
        strokeIcon("SoundRoom") {
            moveTo(4f, 12f); lineTo(4f, 12.1f)
            moveTo(7.2f, 9f); lineTo(7.2f, 15f)
            moveTo(10.4f, 5.5f); lineTo(10.4f, 18.5f)
            moveTo(13.6f, 8f); lineTo(13.6f, 16f)
            moveTo(16.8f, 6.5f); lineTo(16.8f, 17.5f)
            moveTo(20f, 10.5f); lineTo(20f, 13.5f)
        }
    }

    val ShakePeek: ImageVector by lazy {
        strokeIcon("ShakePeek") {
            moveTo(8f, 4.5f); lineTo(16f, 4.5f); lineTo(16f, 19.5f); lineTo(8f, 19.5f); close()
            moveTo(12f, 8f); lineTo(12f, 16f)
            moveTo(4.5f, 8.5f); lineTo(3.5f, 12f); lineTo(4.5f, 15.5f)
            moveTo(19.5f, 8.5f); lineTo(20.5f, 12f); lineTo(19.5f, 15.5f)
        }
    }

    val LevelTuner: ImageVector by lazy {
        strokeIcon("LevelTuner") {
            moveTo(3.5f, 12f); lineTo(20.5f, 12f)
            moveTo(12f, 6f); lineTo(12f, 18f)
            moveTo(8.5f, 12f)
            arcTo(3.5f, 3.5f, 0f, true, false, 15.5f, 12f)
            arcTo(3.5f, 3.5f, 0f, true, false, 8.5f, 12f)
        }
    }

    val FocusBreath: ImageVector by lazy {
        strokeIcon("FocusBreath") {
            moveTo(12f, 4f)
            arcTo(8f, 8f, 0f, true, false, 12f, 20f)
            arcTo(8f, 8f, 0f, true, false, 12f, 4f)
            moveTo(12f, 8.5f)
            arcTo(3.5f, 3.5f, 0f, true, false, 12f, 15.5f)
            arcTo(3.5f, 3.5f, 0f, true, false, 12f, 8.5f)
        }
    }

    val MetronomeDb: ImageVector by lazy {
        strokeIcon("MetronomeDb") {
            moveTo(6f, 19.5f); lineTo(10.5f, 4.5f); lineTo(13.5f, 4.5f); lineTo(18f, 19.5f); close()
            moveTo(12f, 17f); lineTo(17.5f, 8f)
            moveTo(8.5f, 15f); lineTo(15.5f, 15f)
        }
    }

    val Arcade: ImageVector by lazy {
        strokeIcon("Arcade") {
            moveTo(4.5f, 8f); lineTo(19.5f, 8f); lineTo(19.5f, 16.5f); lineTo(4.5f, 16.5f); close()
            moveTo(8.5f, 10.5f); lineTo(8.5f, 14f)
            moveTo(6.8f, 12.25f); lineTo(10.2f, 12.25f)
            moveTo(15.2f, 11.2f); lineTo(15.3f, 11.2f)
            moveTo(17f, 13.3f); lineTo(17.1f, 13.3f)
        }
    }

    val Composer: ImageVector by lazy {
        strokeIcon("Composer") {
            moveTo(4.5f, 5.5f); lineTo(8.5f, 5.5f); lineTo(8.5f, 9.5f); lineTo(4.5f, 9.5f); close()
            moveTo(10.5f, 5.5f); lineTo(14.5f, 5.5f); lineTo(14.5f, 9.5f); lineTo(10.5f, 9.5f); close()
            moveTo(16.5f, 11.5f); lineTo(20.5f, 11.5f); lineTo(20.5f, 15.5f); lineTo(16.5f, 15.5f); close()
            moveTo(4.5f, 14.5f); lineTo(8.5f, 14.5f); lineTo(8.5f, 18.5f); lineTo(4.5f, 18.5f); close()
            moveTo(10.5f, 14.5f); lineTo(14.5f, 14.5f); lineTo(14.5f, 18.5f); lineTo(10.5f, 18.5f); close()
        }
    }

    val Play: ImageVector by lazy {
        strokeIcon("Play") {
            moveTo(8f, 5.5f); lineTo(18.5f, 12f); lineTo(8f, 18.5f); close()
        }
    }

    val Stop: ImageVector by lazy {
        strokeIcon("Stop") {
            moveTo(6.5f, 6.5f); lineTo(17.5f, 6.5f); lineTo(17.5f, 17.5f); lineTo(6.5f, 17.5f); close()
        }
    }

    val Copy: ImageVector by lazy {
        strokeIcon("Copy") {
            moveTo(9f, 9f); lineTo(19f, 9f); lineTo(19f, 19f); lineTo(9f, 19f); close()
            moveTo(15f, 9f); lineTo(15f, 5f); lineTo(5f, 5f); lineTo(5f, 15f); lineTo(9f, 15f)
        }
    }

    val Settings: ImageVector by lazy {
        strokeIcon("Settings") {
            moveTo(12f, 8.8f)
            arcTo(3.2f, 3.2f, 0f, true, false, 12f, 15.2f)
            arcTo(3.2f, 3.2f, 0f, true, false, 12f, 8.8f)
            moveTo(12f, 3.5f); lineTo(12f, 5.5f)
            moveTo(12f, 18.5f); lineTo(12f, 20.5f)
            moveTo(3.5f, 12f); lineTo(5.5f, 12f)
            moveTo(18.5f, 12f); lineTo(20.5f, 12f)
            moveTo(6f, 6f); lineTo(7.4f, 7.4f)
            moveTo(16.6f, 16.6f); lineTo(18f, 18f)
            moveTo(18f, 6f); lineTo(16.6f, 7.4f)
            moveTo(7.4f, 16.6f); lineTo(6f, 18f)
        }
    }

    val AudioFile: ImageVector by lazy {
        strokeIcon("AudioFile") {
            moveTo(9f, 18f); lineTo(9f, 6f); lineTo(19f, 4.5f); lineTo(19f, 16.5f)
            moveTo(6.5f, 18f)
            arcTo(2.5f, 2.5f, 0f, true, false, 11.5f, 18f)
            arcTo(2.5f, 2.5f, 0f, true, false, 6.5f, 18f)
            moveTo(16.5f, 16.5f)
            arcTo(2.5f, 2.5f, 0f, true, false, 21.5f, 16.5f)
            arcTo(2.5f, 2.5f, 0f, true, false, 16.5f, 16.5f)
        }
    }

    val ChevronRight: ImageVector by lazy {
        strokeIcon("ChevronRight") {
            moveTo(9.5f, 6.5f); lineTo(15f, 12f); lineTo(9.5f, 17.5f)
        }
    }
}
