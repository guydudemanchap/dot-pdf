package app.glyph4a.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glyph4a.data.GlyphConfig
import app.glyph4a.hardware.GlyphOwner
import app.glyph4a.hardware.HardwareLink
import app.glyph4a.ui.GeistSans
import app.glyph4a.ui.GlyphIcons
import app.glyph4a.ui.GlyphTokens
import app.glyph4a.ui.HomePhonePreviewCard
import app.glyph4a.ui.MonoTelemetryStyle
import app.glyph4a.ui.SectionLabel
import java.util.Locale

enum class GlyphRoute {
    HOME,
    SETTINGS,
    CHARGE_CEILING,
    LOW_BATTERY,
    REVERSE_SHARE,
    VOLUME_PROGRESS,
    SOUND_ROOM,
    SHAKE_PEEK,
    LEVEL_TUNER,
    FOCUS_BREATH,
    METRONOME_DB,
    ARCADE,
    COMPOSER,
}

private data class HomeWidgetSpec(
    val route: GlyphRoute,
    val title: String,
    val meta: String,
    val icon: ImageVector,
    val active: Boolean,
)

@Composable
fun HomeScreen(
    config: GlyphConfig,
    levels: IntArray,
    hwLevels: IntArray,
    hardwareLink: HardwareLink,
    statusText: String,
    activeOwner: GlyphOwner,
    batterySaverActive: Boolean = false,
    onToggleLamp: () -> Unit,
    onOpen: (GlyphRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val powerWidgets = listOf(
        HomeWidgetSpec(
            route = GlyphRoute.CHARGE_CEILING,
            title = "Charge & Ceiling",
            meta = if (config.chargeEnabled) "On · ${config.chargeCeilingPct}% cap" else "${config.chargeFillPattern.label}",
            icon = GlyphIcons.Charge,
            active = config.chargeEnabled || activeOwner == GlyphOwner.CHARGE || activeOwner == GlyphOwner.CEILING_FINALE,
        ),
        HomeWidgetSpec(
            route = GlyphRoute.LOW_BATTERY,
            title = "Low Battery",
            meta = if (config.lowBatteryEnabled) "On · ≤ ${config.lowBatteryThresholdPct}%" else "≤ ${config.lowBatteryThresholdPct}% alert",
            icon = GlyphIcons.LowBattery,
            active = config.lowBatteryEnabled || activeOwner == GlyphOwner.LOW_BATTERY,
        ),
        HomeWidgetSpec(
            route = GlyphRoute.REVERSE_SHARE,
            title = "Reverse Share",
            meta = if (config.reverseShareEnabled) "7.5W · ${config.reverseFloorPct}% floor" else "7.5W OTG guard",
            icon = GlyphIcons.ReverseShare,
            active = config.reverseShareEnabled || activeOwner == GlyphOwner.REVERSE_SHARE,
        ),
    )

    val mirrorWidgets = listOf(
        HomeWidgetSpec(
            route = GlyphRoute.VOLUME_PROGRESS,
            title = "Volume & Progress",
            meta = if (config.volumeMirrorEnabled || config.progressMirrorEnabled) "Live · 30-step" else "0–15 · 2/click",
            icon = GlyphIcons.VolumeProgress,
            active = config.volumeMirrorEnabled || config.progressMirrorEnabled || activeOwner == GlyphOwner.VOLUME || activeOwner == GlyphOwner.PROGRESS,
        ),
        HomeWidgetSpec(
            route = GlyphRoute.SOUND_ROOM,
            title = "Sound & Room",
            meta = config.soundMapping.label,
            icon = GlyphIcons.SoundRoom,
            active = activeOwner == GlyphOwner.SOUND,
        ),
        HomeWidgetSpec(
            route = GlyphRoute.SHAKE_PEEK,
            title = "Shake Peek",
            meta = if (config.shakePeekEnabled) String.format(Locale.US, "On · %.1fs hold", config.shakeHoldMs / 1000f) else "Face-down peek",
            icon = GlyphIcons.ShakePeek,
            active = config.shakePeekEnabled || activeOwner == GlyphOwner.SHAKE_PEEK,
        ),
    )

    val precisionWidgets = listOf(
        HomeWidgetSpec(
            route = GlyphRoute.LEVEL_TUNER,
            title = "Level & Tuner",
            meta = "±0.5° · ±2¢ lock",
            icon = GlyphIcons.LevelTuner,
            active = activeOwner == GlyphOwner.LEVEL_TUNER,
        ),
        HomeWidgetSpec(
            route = GlyphRoute.FOCUS_BREATH,
            title = "Focus & Breath",
            meta = "Silent · 30-step",
            icon = GlyphIcons.FocusBreath,
            active = activeOwner == GlyphOwner.FOCUS,
        ),
        HomeWidgetSpec(
            route = GlyphRoute.METRONOME_DB,
            title = "Metronome & dB",
            meta = "${config.metronomeBpm} BPM · ${config.dbGuardThreshold} dB",
            icon = GlyphIcons.MetronomeDb,
            active = activeOwner == GlyphOwner.METRONOME_DB,
        ),
    )

    val playCreateWidgets = listOf(
        HomeWidgetSpec(
            route = GlyphRoute.ARCADE,
            title = "Glyph Arcade",
            meta = "Best ${config.stopLightBest} / ${config.echoBest}",
            icon = GlyphIcons.Arcade,
            active = activeOwner == GlyphOwner.ARCADE,
        ),
        HomeWidgetSpec(
            route = GlyphRoute.COMPOSER,
            title = "6×16 Composer",
            meta = "6 slots · JSON/Kt",
            icon = GlyphIcons.Composer,
            active = activeOwner == GlyphOwner.COMPOSER,
        ),
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Glyph (4a)",
                    color = GlyphTokens.Ink,
                    fontFamily = GeistSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 28.sp,
                    letterSpacing = (-0.6).sp,
                )
                Text(
                    text = "DEVICE_25111 · 6-ZONE MATRIX",
                    color = GlyphTokens.Subtle,
                    style = MonoTelemetryStyle.copy(fontSize = 11.sp),
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(GlyphTokens.Card)
                    .border(1.dp, GlyphTokens.Hairline, CircleShape)
                    .clickable { onOpen(GlyphRoute.SETTINGS) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GlyphIcons.Settings,
                    contentDescription = "Settings",
                    tint = GlyphTokens.Ink,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        if (batterySaverActive) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(GlyphTokens.Card)
                    .border(1.dp, GlyphTokens.Red, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(GlyphTokens.Red))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "BATTERY SAVER ACTIVE",
                        color = GlyphTokens.Red,
                        style = MonoTelemetryStyle.copy(fontSize = 10.sp),
                    )
                    Text(
                        text = "Nothing OS may mute Glyph Bar LEDs while Battery Saver is on.",
                        color = GlyphTokens.Ink,
                        fontFamily = GeistSans,
                        fontSize = 12.5.sp,
                    )
                }
            }
        }

        // Full Phone (4a) rear preview lives on Home ONLY
        HomePhonePreviewCard(
            levels = levels,
            hwLevels = hwLevels,
            hardwareLink = hardwareLink,
            statusText = statusText,
            isLive = activeOwner != GlyphOwner.IDLE,
            onToggleLamp = onToggleLamp,
        )

        SectionLabel("Power")
        WidgetGrid(powerWidgets, onOpen)

        SectionLabel("Live Mirrors")
        WidgetGrid(mirrorWidgets, onOpen)

        SectionLabel("Desk & Precision")
        WidgetGrid(precisionWidgets, onOpen)

        SectionLabel("Play & Create")
        WidgetGrid(playCreateWidgets, onOpen)

        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun WidgetGrid(
    items: List<HomeWidgetSpec>,
    onOpen: (GlyphRoute) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val rows = items.chunked(2)
        for (row in rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                for (item in row) {
                    SwissWidgetTile(
                        spec = item,
                        onClick = { onOpen(item.route) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SwissWidgetTile(
    spec: HomeWidgetSpec,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .height(120.dp)
            .clip(RoundedCornerShape(GlyphTokens.CardRadius))
            .background(GlyphTokens.Card)
            .border(1.dp, GlyphTokens.Hairline, RoundedCornerShape(GlyphTokens.CardRadius))
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(GlyphTokens.Pill)
                    .border(1.dp, GlyphTokens.PillBorder, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = spec.icon,
                    contentDescription = spec.title,
                    tint = GlyphTokens.Ink,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (spec.active) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(GlyphTokens.Red),
                )
            }
        }

        Column {
            Text(
                text = spec.title,
                color = GlyphTokens.Ink,
                fontFamily = GeistSans,
                fontWeight = FontWeight.Medium,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = spec.meta,
                color = GlyphTokens.Muted,
                style = MonoTelemetryStyle.copy(fontSize = 11.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
