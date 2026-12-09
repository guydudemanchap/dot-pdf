package app.glyph4a.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
 * Sleek compact 56dp sticky top hardware strip shown across Home and every drill-down sheet.
 * Leaves >80% of the screen free for breathable controls while showing live 6-segment 12-bit preview,
 * active status, SFX toggle, and working On / Off power control.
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
    onTogglePower: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLive = owner != GlyphOwner.IDLE
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(GlyphTokens.Bg)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(GlyphTokens.Card)
                .border(1.dp, GlyphTokens.Hairline, RoundedCornerShape(18.dp))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Compact live 6-segment Glyph Bar preview (A1 top .. A6 bottom)
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                for (i in 0 until GlyphMath.ZONES) {
                    val hw = hwLevels.getOrNull(i) ?: 0
                    Box(
                        modifier = Modifier
                            .width(12.dp)
                            .height(3.5.dp)
                            .clip(RoundedCornerShape(1.5.dp))
                            .background(GlyphTokens.ledColorHw(hw)),
                    )
                }
            }

            // Active status + hardware link badge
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
                }
                Text(
                    text = "${hardwareLink.badge} · ${GlyphMath.formatVector(levels)}",
                    color = GlyphTokens.Subtle,
                    style = MonoTelemetryStyle.copy(fontSize = 10.sp),
                    maxLines = 1,
                )
            }

            // SFX On / Muted pill
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(GlyphTokens.PillRadius))
                    .background(GlyphTokens.Pill)
                    .border(1.dp, GlyphTokens.PillBorder, RoundedCornerShape(GlyphTokens.PillRadius))
                    .clickable(onClick = onToggleMute)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (sfxMuted) GlyphIcons.SoundMuted else GlyphIcons.SoundOn,
                    contentDescription = if (sfxMuted) "Muted" else "SFX On",
                    tint = if (sfxMuted) GlyphTokens.Muted else GlyphTokens.Ink,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = if (sfxMuted) "Mute" else "SFX",
                    color = if (sfxMuted) GlyphTokens.Muted else GlyphTokens.Ink,
                    fontFamily = GeistSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                )
            }

            // Working On / Off control: Red "Off" when active; subtle "On" when idle to lamp-check A1-A6
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(GlyphTokens.PillRadius))
                    .background(if (isLive) GlyphTokens.Red else GlyphTokens.Pill)
                    .border(
                        1.dp,
                        if (isLive) GlyphTokens.Red else GlyphTokens.PillBorder,
                        RoundedCornerShape(GlyphTokens.PillRadius),
                    )
                    .clickable(onClick = onTogglePower)
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = GlyphIcons.PowerOff,
                    contentDescription = if (isLive) "Off" else "On",
                    tint = if (isLive) Color.White else GlyphTokens.Ink,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (isLive) "Off" else "On",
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
 * Full Phone (4a) rear Glyph Bar hardware preview — displayed ONLY on Home (never inside drill-down sheets).
 */
@Composable
fun HomePhonePreviewCard(
    levels: IntArray,
    hwLevels: IntArray,
    hardwareLink: HardwareLink,
    statusText: String,
    isLive: Boolean,
    onToggleLamp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SwissCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "NOTHING PHONE (4a) · ${hardwareLink.badge}",
                    color = GlyphTokens.Subtle,
                    style = MonoTelemetryStyle.copy(fontSize = 11.sp),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = statusText,
                    color = GlyphTokens.Ink,
                    fontFamily = GeistSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 16.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${GlyphMath.formatVector(levels)} · #${GlyphMath.stateCode(levels).toString().padStart(5, '0')}",
                    color = GlyphTokens.Muted,
                    style = MonoTelemetryStyle.copy(fontSize = 11.sp),
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .heightIn(min = 38.dp)
                        .clip(RoundedCornerShape(GlyphTokens.PillRadius))
                        .background(if (isLive) GlyphTokens.Red else GlyphTokens.Pill)
                        .border(1.dp, if (isLive) GlyphTokens.Red else GlyphTokens.PillBorder, RoundedCornerShape(GlyphTokens.PillRadius))
                        .clickable(onClick = onToggleLamp)
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (isLive) "Turn Bar Off" else "Light Bar On",
                        color = if (isLive) Color.White else GlyphTokens.Ink,
                        fontFamily = GeistSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.5.sp,
                    )
                }
            }

            Spacer(Modifier.width(14.dp))

            // Minimal Phone (4a) rear backplate silhouette with 6-zone vertical Glyph Bar + red indicator dot
            Box(
                modifier = Modifier
                    .width(74.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(GlyphTokens.Bg)
                    .border(1.dp, GlyphTokens.PillBorder, RoundedCornerShape(18.dp))
                    .clickable(onClick = onToggleLamp)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (isLive) GlyphTokens.Red else GlyphTokens.RedDim),
                )
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    for (i in 0 until GlyphMath.ZONES) {
                        val hw = (hwLevels.getOrNull(i) ?: 0).coerceIn(0, 4000)
                        Box(
                            modifier = Modifier
                                .width(26.dp)
                                .height(6.5.dp)
                                .clip(RoundedCornerShape(3.5.dp))
                                .background(GlyphTokens.ledColorHw(hw)),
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
        color = GlyphTokens.Subtle,
        style = MonoTelemetryStyle.copy(fontSize = 11.sp, letterSpacing = 1.1.sp),
        modifier = modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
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
                .heightIn(min = 40.dp)
                .clip(RoundedCornerShape(GlyphTokens.PillRadius))
                .background(GlyphTokens.Pill)
                .border(1.dp, GlyphTokens.PillBorder, RoundedCornerShape(GlyphTokens.PillRadius))
                .clickable(onClick = onBack)
                .padding(horizontal = 14.dp, vertical = 8.dp),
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
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            color = GlyphTokens.Ink,
            fontFamily = GeistSans,
            fontWeight = FontWeight.Medium,
            fontSize = 23.sp,
            letterSpacing = (-0.4).sp,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = subtitle,
            color = GlyphTokens.Muted,
            fontFamily = GeistSans,
            fontWeight = FontWeight.Normal,
            fontSize = 12.5.sp,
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
            .heightIn(min = 48.dp)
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
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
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

/**
 * Horizontal `LazyRow` pill strip so discrete options (`80% / 85% / 90% / 95% / 100%`)
 * NEVER squash or wrap awkwardly on Phone (4a)'s display width.
 */
@Composable
fun <T> ChoiceChipsRow(
    items: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items) { item ->
            val isSel = item == selected
            Box(
                modifier = Modifier
                    .heightIn(min = 42.dp)
                    .clip(RoundedCornerShape(GlyphTokens.PillRadius))
                    .background(if (isSel) GlyphTokens.Ink else GlyphTokens.Pill)
                    .border(
                        1.dp,
                        if (isSel) GlyphTokens.Ink else GlyphTokens.PillBorder,
                        RoundedCornerShape(GlyphTokens.PillRadius),
                    )
                    .clickable { onSelect(item) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = labelOf(item),
                    color = if (isSel) GlyphTokens.Bg else GlyphTokens.Ink,
                    fontFamily = GeistMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Pattern radio list with 48dp min touch targets and optional 1-line captions.
 * Nothing Red (#D71921) marks strictly the selected radio dot.
 */
@Composable
fun <T> PatternRadioList(
    items: List<T>,
    selected: T,
    labelOf: (T) -> String,
    captionOf: ((T) -> String)? = null,
    onSelectAndPreview: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((index, item) in items.withIndex()) {
            val isSel = item == selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(GlyphTokens.InnerRadius))
                    .background(if (isSel) GlyphTokens.Pill else Color.Transparent)
                    .border(
                        1.dp,
                        if (isSel) GlyphTokens.PillBorder else GlyphTokens.Hairline,
                        RoundedCornerShape(GlyphTokens.InnerRadius),
                    )
                    .clickable { onSelectAndPreview(item) }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = labelOf(item),
                        color = if (isSel) GlyphTokens.Ink else GlyphTokens.Muted,
                        fontFamily = GeistSans,
                        fontWeight = if (isSel) FontWeight.Medium else FontWeight.Normal,
                        fontSize = 15.sp,
                    )
                    if (captionOf != null) {
                        Text(
                            text = captionOf(item),
                            color = GlyphTokens.Subtle,
                            fontFamily = GeistSans,
                            fontSize = 12.sp,
                        )
                    }
                }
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
            .heightIn(min = 48.dp)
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
            maxLines = 1,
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
                fontSize = 15.sp,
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
