package app.glyph4a.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glyph4a.core.GlyphMath
import app.glyph4a.hardware.GlyphOwner
import app.glyph4a.hardware.HardwareLink

/**
 * Persistent sticky top hardware bar visible on Home and every drill-down sheet.
 * Displays live 6-zone A1–A6 hardware twin, exact L[0..5] vector, 4a LIVE / SIM badge,
 * active owner status, global SFX On/Muted toggle, and Nothing Red immediate Off control.
 */
@Composable
fun PersistentHardwareBar(
    levels: IntArray,
    hwLevels: IntArray = GlyphMath.levelsToHw(levels),
    owner: GlyphOwner,
    statusText: String,
    hardwareLink: HardwareLink,
    sfxMuted: Boolean,
    onToggleMute: () -> Unit,
    onOff: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLive = owner != GlyphOwner.IDLE
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(GlyphTokens.Bg)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(GlyphTokens.Card)
                .border(1.dp, GlyphTokens.Hairline, RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Compact vertical 6-bar mini hardware twin (A1 top .. A6 bottom, smooth 12-bit phosphor melt)
            Column(
                verticalArrangement = Arrangement.spacedBy(2.5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                for (i in 0 until GlyphMath.ZONES) {
                    val hw = hwLevels.getOrNull(i) ?: 0
                    Box(
                        modifier = Modifier
                            .width(12.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(1.5.dp))
                            .background(GlyphTokens.ledColorHw(hw)),
                    )
                }
            }

            // Telemetry + Owner Status
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isLive) GlyphTokens.Red else GlyphTokens.Subtle),
                    )
                    Text(
                        text = statusText,
                        color = GlyphTokens.Ink,
                        fontFamily = GeistSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(GlyphTokens.Pill)
                            .border(1.dp, GlyphTokens.PillBorder, RoundedCornerShape(6.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = hardwareLink.badge,
                            color = if (hardwareLink == HardwareLink.PHONE_4A_LIVE) GlyphTokens.Ink else GlyphTokens.Muted,
                            style = MonoTelemetryStyle.copy(fontSize = 10.sp),
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = GlyphMath.formatVector(levels),
                    color = GlyphTokens.Muted,
                    style = MonoTelemetryStyle.copy(fontSize = 11.sp),
                    maxLines = 1,
                )
            }

            // Global SFX On / Muted pill
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(GlyphTokens.PillRadius))
                    .background(GlyphTokens.Pill)
                    .border(1.dp, GlyphTokens.PillBorder, RoundedCornerShape(GlyphTokens.PillRadius))
                    .clickable(onClick = onToggleMute)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (sfxMuted) GlyphIcons.SoundMuted else GlyphIcons.SoundOn,
                    contentDescription = if (sfxMuted) "SFX Muted" else "SFX On",
                    tint = if (sfxMuted) GlyphTokens.Muted else GlyphTokens.Ink,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = if (sfxMuted) "Muted" else "SFX",
                    color = if (sfxMuted) GlyphTokens.Muted else GlyphTokens.Ink,
                    fontFamily = GeistSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                )
            }

            // Immediate Nothing Red Off control
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(GlyphTokens.PillRadius))
                    .background(if (isLive) GlyphTokens.Red else GlyphTokens.RedDim)
                    .border(
                        1.dp,
                        if (isLive) GlyphTokens.Red else GlyphTokens.Red.copy(alpha = 0.45f),
                        RoundedCornerShape(GlyphTokens.PillRadius),
                    )
                    .clickable(onClick = onOff)
                    .padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = GlyphIcons.PowerOff,
                    contentDescription = "Off",
                    tint = if (isLive) Color.White else GlyphTokens.Ink,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = "Off",
                    color = if (isLive) Color.White else GlyphTokens.Ink,
                    fontFamily = GeistSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

/**
 * Sheet-level vertical 6-bar hardware twin matching Phone (4a)'s vertical backplate Glyph Bar (A1..A6).
 */
@Composable
fun HardwareTwinHero(
    levels: IntArray,
    subtitle: String,
    modifier: Modifier = Modifier,
    hwLevels: IntArray = GlyphMath.levelsToHw(levels),
) {
    SwissCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Phone (4a) Bar · A1–A6",
                    color = GlyphTokens.Muted,
                    style = MonoTelemetryStyle.copy(fontSize = 11.sp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    color = GlyphTokens.Ink,
                    fontFamily = GeistSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "${GlyphMath.formatVector(levels)}  ·  #${GlyphMath.stateCode(levels).toString().padStart(5, '0')}",
                    color = GlyphTokens.Muted,
                    style = MonoTelemetryStyle.copy(fontSize = 11.sp),
                )
            }
            Spacer(Modifier.width(12.dp))
            // Vertical 6-zone LED twin (A1 top .. A6 bottom, 12-bit smooth phosphor melt)
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(GlyphTokens.Bg)
                    .border(1.dp, GlyphTokens.Hairline, RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                for (i in 0 until GlyphMath.ZONES) {
                    val lv = (levels.getOrNull(i) ?: 0).coerceIn(0, 5)
                    val hw = (hwLevels.getOrNull(i) ?: 0).coerceIn(0, 4000)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "A${i + 1}",
                            color = GlyphTokens.Subtle,
                            style = MonoTelemetryStyle.copy(fontSize = 10.sp),
                        )
                        Box(
                            modifier = Modifier
                                .width(34.dp)
                                .height(8.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(GlyphTokens.ledColorHw(hw)),
                        )
                        Text(
                            text = "L$lv",
                            color = if (lv > 0) GlyphTokens.Ink else GlyphTokens.Subtle,
                            style = MonoTelemetryStyle.copy(fontSize = 10.sp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SwissCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(GlyphTokens.CardRadius))
            .background(GlyphTokens.Card)
            .border(1.dp, GlyphTokens.Hairline, RoundedCornerShape(GlyphTokens.CardRadius))
            .padding(18.dp),
        content = content,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        color = GlyphTokens.Muted,
        style = MonoTelemetryStyle.copy(fontSize = 11.sp, letterSpacing = 1.1.sp),
        modifier = modifier.padding(start = 4.dp, top = 8.dp, bottom = 6.dp),
    )
}

@Composable
fun SheetHeader(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(GlyphTokens.PillRadius))
                .background(GlyphTokens.Pill)
                .border(1.dp, GlyphTokens.PillBorder, RoundedCornerShape(GlyphTokens.PillRadius))
                .clickable(onClick = onBack)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = GlyphIcons.ArrowBack,
                contentDescription = "Home",
                tint = GlyphTokens.Ink,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "Home",
                color = GlyphTokens.Ink,
                fontFamily = GeistSans,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = title,
            color = GlyphTokens.Ink,
            fontFamily = GeistSans,
            fontWeight = FontWeight.Medium,
            fontSize = 24.sp,
            letterSpacing = (-0.4).sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            color = GlyphTokens.Muted,
            fontFamily = GeistSans,
            fontWeight = FontWeight.Normal,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
    }
}

@Composable
fun SwissSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                color = GlyphTokens.Ink,
                fontFamily = GeistSans,
                fontWeight = FontWeight.Medium,
                fontSize = 15.sp,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = GlyphTokens.Muted,
                    fontFamily = GeistSans,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = GlyphTokens.Red,
                uncheckedThumbColor = GlyphTokens.Muted,
                uncheckedTrackColor = GlyphTokens.Pill,
                uncheckedBorderColor = GlyphTokens.PillBorder,
            ),
        )
    }
}

@Composable
fun <T> ChoiceChipsRow(
    items: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (item in items) {
            val isSel = item == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(GlyphTokens.PillRadius))
                    .background(if (isSel) GlyphTokens.Ink else GlyphTokens.Pill)
                    .border(
                        1.dp,
                        if (isSel) GlyphTokens.Ink else GlyphTokens.PillBorder,
                        RoundedCornerShape(GlyphTokens.PillRadius),
                    )
                    .clickable { onSelect(item) }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            ) {
                Text(
                    text = labelOf(item),
                    color = if (isSel) GlyphTokens.Bg else GlyphTokens.Ink,
                    fontFamily = GeistMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

/**
 * Pattern radio list where Nothing Red (#D71921) marks ONLY the selected radio dot.
 * Tapping any row selects it and triggers its single clean preview cycle.
 */
@Composable
fun <T> PatternRadioList(
    items: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelectAndPreview: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((index, item) in items.withIndex()) {
            val isSel = item == selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(GlyphTokens.InnerRadius))
                    .background(if (isSel) GlyphTokens.Pill else Color.Transparent)
                    .border(
                        1.dp,
                        if (isSel) GlyphTokens.PillBorder else GlyphTokens.Hairline,
                        RoundedCornerShape(GlyphTokens.InnerRadius),
                    )
                    .clickable { onSelectAndPreview(item) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .border(
                            1.5.dp,
                            if (isSel) GlyphTokens.Red else GlyphTokens.Subtle,
                            CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSel) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(GlyphTokens.Red),
                        )
                    }
                }
                Text(
                    text = "${index + 1}".padStart(2, '0'),
                    color = GlyphTokens.Subtle,
                    style = MonoTelemetryStyle.copy(fontSize = 11.sp),
                )
                Text(
                    text = labelOf(item),
                    color = if (isSel) GlyphTokens.Ink else GlyphTokens.Muted,
                    fontFamily = GeistSans,
                    fontWeight = if (isSel) FontWeight.Medium else FontWeight.Normal,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
fun SwissButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    activeRed: Boolean = false,
    primaryWhite: Boolean = false,
) {
    val bg = when {
        activeRed -> GlyphTokens.Red
        primaryWhite -> GlyphTokens.Ink
        else -> GlyphTokens.Pill
    }
    val fg = when {
        activeRed -> Color.White
        primaryWhite -> GlyphTokens.Bg
        else -> GlyphTokens.Ink
    }
    val borderColor = when {
        activeRed -> GlyphTokens.Red
        primaryWhite -> GlyphTokens.Ink
        else -> GlyphTokens.PillBorder
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(GlyphTokens.PillRadius))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(GlyphTokens.PillRadius))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = text,
            color = fg,
            fontFamily = GeistSans,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
        )
    }
}

@Composable
fun SwissSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    steps: Int = 0,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = GlyphTokens.Ink,
                fontFamily = GeistSans,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
            )
            Text(
                text = valueText,
                color = GlyphTokens.Muted,
                style = MonoTelemetryStyle.copy(fontSize = 12.sp),
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = GlyphTokens.Ink,
                activeTrackColor = GlyphTokens.Ink,
                inactiveTrackColor = GlyphTokens.PillBorder,
                activeTickColor = GlyphTokens.Bg,
                inactiveTickColor = GlyphTokens.Subtle,
            ),
        )
    }
}
