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
import app.glyph4a.data.EventSlot
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.data.SoundMaxDuration
import app.glyph4a.data.SoundSlotConfig
import app.glyph4a.data.SoundSourceType
import app.glyph4a.hardware.GlyphAudio
import app.glyph4a.hardware.GlyphEngine
import app.glyph4a.hardware.GlyphOwner
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Primary Apple HIG Sound row (`Sound: Warm Resolve >`) that opens the curated
 * context-specific [SoundPickerModalSheet] for any [EventSlot].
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
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(GlyphTokens.CardRadius))
            .background(GlyphTokens.Card)
            .border(1.dp, GlyphTokens.Hairline, RoundedCornerShape(GlyphTokens.CardRadius))
            .clickable { openSheet = true }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = GlyphIcons.AudioFile,
            contentDescription = null,
            tint = if (sound.isSilent) GlyphTokens.Muted else GlyphTokens.Ink,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "Sound",
            color = GlyphTokens.Ink,
            fontFamily = GeistSans,
            fontWeight = FontWeight.Medium,
            fontSize = 15.sp,
        )
        Text(
            text = sound.displayTitle + if (sound.syncGlyphToAudio && sound.sourceType != SoundSourceType.BUILT_IN) " · Sync" else "",
            color = GlyphTokens.Muted,
            fontFamily = GeistSans,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = GlyphIcons.ChevronRight,
            contentDescription = "Choose sound",
            tint = GlyphTokens.Subtle,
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
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = slot.label.uppercase(),
                        color = GlyphTokens.Subtle,
                        style = MonoTelemetryStyle.copy(fontSize = 11.sp),
                    )
                    Text(
                        text = "Sound",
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

            // Curated Context-Specific Sounds (ONLY 3–5 emotionally accurate choices for this mode)
            SectionLabel("Curated for ${slot.label}")
            SwissCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (chime in slot.curatedChimes) {
                        val isSel = sound.sourceType == SoundSourceType.BUILT_IN && sound.chime == chime
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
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
                                .padding(horizontal = 14.dp, vertical = 10.dp),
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = chime.label,
                                    color = if (isSel) GlyphTokens.Ink else GlyphTokens.Muted,
                                    fontFamily = GeistSans,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 15.sp,
                                )
                                Text(
                                    text = chime.caption,
                                    color = GlyphTokens.Subtle,
                                    fontFamily = GeistSans,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }
            }

            // Clean CUSTOM section (Import Audio File + System Chime + trim/fade + Sync Glyph)
            SectionLabel("Custom")
            SwissCard {
                if (sound.sourceType != SoundSourceType.BUILT_IN) {
                    Text(
                        text = sound.displayTitle,
                        color = GlyphTokens.Ink,
                        fontFamily = GeistSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 15.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    text = "Import .mp3, .wav, .ogg, .m4a or pick any Nothing OS system chime.",
                    color = GlyphTokens.Muted,
                    fontFamily = GeistSans,
                    fontSize = 12.5.sp,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SwissButton(
                        text = "Import Audio",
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
                    label = "Volume",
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
                    Spacer(Modifier.height(10.dp))
                    Text(text = "Max Duration (150 ms fade-out)", color = GlyphTokens.Muted, fontFamily = GeistSans, fontSize = 12.5.sp)
                    Spacer(Modifier.height(8.dp))
                    ChoiceChipsRow(
                        items = SoundMaxDuration.entries,
                        selected = sound.maxDuration,
                        labelOf = { it.label },
                        onSelect = { dur -> GlyphPrefs.updateSound(slot) { it.copy(maxDuration = dur) } },
                    )
                    Spacer(Modifier.height(12.dp))
                    SwissSwitchRow(
                        title = "Sync Glyph to Imported Sound",
                        subtitle = "Drives A1–A6 natively (0..4000) in rhythm with your audio file.",
                        checked = sound.syncGlyphToAudio,
                        onCheckedChange = { sync -> GlyphPrefs.updateSound(slot) { it.copy(syncGlyphToAudio = sync) } },
                    )
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                            text = "Clear",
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
                            modifier = Modifier.weight(0.75f),
                        )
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
