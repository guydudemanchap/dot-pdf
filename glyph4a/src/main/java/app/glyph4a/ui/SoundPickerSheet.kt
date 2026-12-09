package app.glyph4a.ui

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glyph4a.core.GlyphMath
import app.glyph4a.data.BuiltInChime
import app.glyph4a.data.EventSlot
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.data.SoundGroup
import app.glyph4a.data.SoundMaxDuration
import app.glyph4a.data.SoundSlotConfig
import app.glyph4a.data.SoundSourceType
import app.glyph4a.hardware.GlyphAudio
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphOwner
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Compact Apple HIG sound selector row that opens the universal [SoundPickerModalSheet]
 * for any sound-capable [EventSlot].
 */
@Composable
fun SoundPickerRow(
    slot: EventSlot,
    sound: SoundSlotConfig,
    modifier: Modifier = Modifier,
) {
    var openSheet by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(GlyphTokens.InnerRadius))
            .background(GlyphTokens.Pill)
            .border(1.dp, GlyphTokens.PillBorder, RoundedCornerShape(GlyphTokens.InnerRadius))
            .clickable { openSheet = true }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = GlyphIcons.AudioFile,
            contentDescription = null,
            tint = if (sound.isSilent) GlyphTokens.Muted else GlyphTokens.Ink,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Sound",
                color = GlyphTokens.Muted,
                style = MonoTelemetryStyle.copy(fontSize = 10.sp),
            )
            Text(
                text = sound.displayTitle + if (sound.syncGlyphToAudio && sound.sourceType != SoundSourceType.BUILT_IN) " · Sync" else "",
                color = GlyphTokens.Ink,
                fontFamily = GeistSans,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(GlyphTokens.PillRadius))
                .background(GlyphTokens.Card)
                .border(1.dp, GlyphTokens.Hairline, RoundedCornerShape(GlyphTokens.PillRadius))
                .clickable { previewSlotSound(sound) }
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                text = "Test",
                color = GlyphTokens.Ink,
                style = MonoTelemetryStyle.copy(fontSize = 11.sp),
            )
        }
        Icon(
            imageVector = GlyphIcons.ChevronRight,
            contentDescription = "Choose sound",
            tint = GlyphTokens.Muted,
            modifier = Modifier.size(16.dp),
        )
    }

    if (openSheet) {
        SoundPickerModalSheet(
            slot = slot,
            sound = sound,
            onDismiss = { openSheet = false },
        )
    }
}

private fun previewSlotSound(sound: SoundSlotConfig) {
    if (sound.syncGlyphToAudio && sound.sourceType != SoundSourceType.BUILT_IN && !sound.customUri.isNullOrBlank()) {
        GlyphEngine.playEventSequence(
            owner = GlyphOwner.PREVIEW,
            label = "Audio Sync · ${sound.displayTitle}",
            steps = emptyList(),
            soundOverride = sound,
            force = true,
        )
    } else {
        GlyphAudio.playSlot(sound)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoundPickerModalSheet(
    slot: EventSlot,
    sound: SoundSlotConfig,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeGroup by remember { mutableStateOf(sound.chime.group) }

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val title = queryDisplayName(context, uri) ?: "Imported Audio"
            GlyphPrefs.updateSound(slot) {
                it.copy(
                    sourceType = SoundSourceType.IMPORTED_FILE,
                    customUri = uri.toString(),
                    customTitle = title,
                )
            }
        }
    }

    val ringtoneLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) {
                res.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                res.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            if (uri != null) {
                val title = runCatching { RingtoneManager.getRingtone(context, uri)?.getTitle(context) }.getOrNull()
                    ?: "System Chime"
                GlyphPrefs.updateSound(slot) {
                    it.copy(
                        sourceType = SoundSourceType.SYSTEM_RINGTONE,
                        customUri = uri.toString(),
                        customTitle = title,
                    )
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = GlyphTokens.Bg,
        contentColor = GlyphTokens.Ink,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(GlyphTokens.PillBorder),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = slot.label,
                        color = GlyphTokens.Muted,
                        style = MonoTelemetryStyle.copy(fontSize = 11.sp),
                    )
                    Text(
                        text = "Sound Studio",
                        color = GlyphTokens.Ink,
                        fontFamily = GeistSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 20.sp,
                    )
                }
                SwissButton(
                    text = "Done",
                    primaryWhite = true,
                    onClick = onDismiss,
                )
            }

            // Custom File Import + System Notification Chime Picker
            SwissCard {
                Text(
                    text = "Custom Audio & System Chimes",
                    color = GlyphTokens.Ink,
                    fontFamily = GeistSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (sound.sourceType != SoundSourceType.BUILT_IN) {
                        "Active: ${sound.displayTitle}"
                    } else {
                        "Import .mp3, .wav, .ogg, .m4a, .flac or choose any stock Nothing OS chime."
                    },
                    color = GlyphTokens.Muted,
                    fontFamily = GeistSans,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SwissButton(
                        text = "Import File",
                        icon = GlyphIcons.AudioFile,
                        onClick = {
                            openDocLauncher.launch(arrayOf("audio/*", "audio/mpeg", "audio/wav", "audio/ogg", "audio/mp4", "audio/flac"))
                        },
                        modifier = Modifier.weight(1f),
                    )
                    SwissButton(
                        text = "System Chime",
                        onClick = {
                            val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                                putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                                sound.customUri?.let {
                                    putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(it))
                                }
                            }
                            runCatching { ringtoneLauncher.launch(intent) }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(Modifier.height(14.dp))
                SwissSliderRow(
                    label = "Volume Gain",
                    valueText = "${sound.gainPct}%",
                    value = sound.gainPct.toFloat(),
                    valueRange = 20f..150f,
                    onValueChange = { v -> GlyphPrefs.updateSound(slot) { it.copy(gainPct = v.roundToInt()) } },
                )

                if (sound.sourceType != SoundSourceType.BUILT_IN) {
                    Spacer(Modifier.height(8.dp))
                    SwissSliderRow(
                        label = "Trim Start",
                        valueText = String.format(Locale.US, "%.1fs", sound.trimStartMs / 1000f),
                        value = sound.trimStartMs / 1000f,
                        valueRange = 0f..10f,
                        onValueChange = { s ->
                            GlyphPrefs.updateSound(slot) { it.copy(trimStartMs = (s * 1000f).roundToInt().toLong()) }
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(text = "Max Duration (150 ms smooth fade-out)", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    ChoiceChipsRow(
                        items = SoundMaxDuration.entries,
                        selected = sound.maxDuration,
                        labelOf = { it.label },
                        onSelect = { dur -> GlyphPrefs.updateSound(slot) { it.copy(maxDuration = dur) } },
                    )
                    Spacer(Modifier.height(10.dp))
                    SwissSwitchRow(
                        title = "Sync Glyph to Imported Sound",
                        subtitle = "Drives A1–A6 natively (0..4000) in rhythm with your audio file.",
                        checked = sound.syncGlyphToAudio,
                        onCheckedChange = { sync -> GlyphPrefs.updateSound(slot) { it.copy(syncGlyphToAudio = sync) } },
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SwissButton(
                        text = "Test Play",
                        icon = GlyphIcons.Play,
                        primaryWhite = true,
                        onClick = { previewSlotSound(sound) },
                        modifier = Modifier.weight(1f),
                    )
                    if (sound.sourceType != SoundSourceType.BUILT_IN) {
                        SwissButton(
                            text = "Clear File",
                            activeRed = true,
                            onClick = {
                                GlyphAudio.stopAllPlayback()
                                GlyphPrefs.updateSound(slot) {
                                    it.copy(
                                        sourceType = SoundSourceType.BUILT_IN,
                                        customUri = null,
                                        customTitle = null,
                                        trimStartMs = 0L,
                                        syncGlyphToAudio = false,
                                    )
                                }
                            },
                            modifier = Modifier.weight(0.85f),
                        )
                    }
                }
            }

            // 16 Sculpted 48 kHz Stereo Built-In Chimes (4 Groups)
            SectionLabel("16 Sculpted Stereo Chimes (48 kHz)")
            ChoiceChipsRow(
                items = SoundGroup.entries,
                selected = activeGroup,
                labelOf = { it.label },
                onSelect = { activeGroup = it },
            )
            SwissCard {
                val groupChimes = BuiltInChime.entries.filter { it.group == activeGroup }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (chime in groupChimes) {
                        val isSel = sound.sourceType == SoundSourceType.BUILT_IN && sound.chime == chime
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
                                .clickable {
                                    GlyphPrefs.updateSound(slot) {
                                        it.copy(
                                            sourceType = SoundSourceType.BUILT_IN,
                                            chime = chime,
                                        )
                                    }
                                    GlyphAudio.playBuiltInChime(chime, sound.gainPct)
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .border(1.5.dp, if (isSel) GlyphTokens.Red else GlyphTokens.Subtle, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSel) {
                                    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(GlyphTokens.Red))
                                }
                            }
                            Text(
                                text = chime.label,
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
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.') else null
    }
}.getOrNull()
