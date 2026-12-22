package app.dottools.panel

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.pill.PayloadClassifier
import app.dottools.pill.PillStashRepository
import app.dottools.pill.StashItem
import app.dottools.pill.StashKind
import app.dottools.pill.UrlCleaner
import app.dottools.ui.DotoFamily
import app.dottools.ui.GeistFamily
import app.dottools.ui.Icons
import app.dottools.ui.MonoFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

internal object StashTokens {
    val Obsidian = Color(0xFF101014)
    val Card = Color(0xFF17171D)
    val Chip = Color(0xFF22222B)
    val Border = Color(0xFF2E2E38)
    val WarmBone = Color(0xFFF4F4F2)
    val MutedBone = Color(0xFF9C9CA6)
    val NothingRed = Color(0xFFD71921)
}

private val CardShape = RoundedCornerShape(14.dp)
private val ChipShape = RoundedCornerShape(8.dp)

/**
 * Stash & Portal view rendered natively inside the Side Edge Capsule (`ShelfMode.STASH`).
 * Supports Catch Clipboard, long-press Global Drag-Out (`DRAG_FLAG_GLOBAL`), and per-item actions.
 */
@Composable
fun StashShelfView(
    state: PanelState,
    actions: PanelActions,
) {
    val items by PillStashRepository.items.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StashTokens.Obsidian)
            .padding(12.dp),
    ) {
        // Header: Back to shelf, STASH ● N, Catch Clipboard chip.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(StashTokens.Card)
                    .border(1.dp, StashTokens.Border, CircleShape)
                    .clickable { actions.setShelfMode(state.returnMode) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Back, "Back to shelf", tint = StashTokens.WarmBone, modifier = Modifier.size(15.dp))
            }

            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    "STASH",
                    style = TextStyle(
                        fontFamily = DotoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = StashTokens.WarmBone,
                    ),
                    maxLines = 1,
                )
                if (items.isNotEmpty()) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(StashTokens.NothingRed))
                    Text(
                        "${items.size}",
                        style = TextStyle(
                            fontFamily = MonoFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp,
                            color = StashTokens.NothingRed,
                        ),
                    )
                }
            }

            // Path C: Android 10–16 safe Tap-to-Catch Clipboard chip.
            Row(
                modifier = Modifier
                    .height(30.dp)
                    .clip(ChipShape)
                    .background(StashTokens.Chip)
                    .border(1.dp, StashTokens.NothingRed.copy(alpha = 0.65f), ChipShape)
                    .clickable(onClick = actions::catchClipboard)
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(Icons.Copy, contentDescription = null, tint = StashTokens.WarmBone, modifier = Modifier.size(13.dp))
                Text(
                    "CATCH",
                    style = TextStyle(
                        fontFamily = MonoFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 9.5.sp,
                        letterSpacing = 0.8.sp,
                        color = StashTokens.WarmBone,
                    ),
                    maxLines = 1,
                )
            }
        }

        AnimatedVisibility(
            visible = state.stashBanner != null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(180)),
        ) {
            val msg = state.stashBanner
            if (msg != null) {
                Box(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth()
                        .clip(ChipShape)
                        .background(StashTokens.NothingRed.copy(alpha = 0.18f))
                        .border(1.dp, StashTokens.NothingRed.copy(alpha = 0.65f), ChipShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        msg,
                        style = TextStyle(
                            fontFamily = MonoFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 10.sp,
                            letterSpacing = 1.1.sp,
                            color = StashTokens.WarmBone,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        if (items.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(StashTokens.Card)
                    .border(1.dp, StashTokens.Border, CardShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "PORTAL READY",
                    style = TextStyle(
                        fontFamily = MonoFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.sp,
                        letterSpacing = 1.3.sp,
                        color = StashTokens.WarmBone,
                    ),
                )
                Text(
                    "Drag text, links, images or PDFs onto the edge handle, pick \"→ Dot Stash\" in any selection menu, or tap Catch to grab your clipboard.",
                    style = TextStyle(
                        fontFamily = GeistFamily,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = StashTokens.MutedBone,
                    ),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "HOLD ITEM TO DRAG OUT",
                    style = TextStyle(
                        fontFamily = MonoFamily,
                        fontSize = 9.sp,
                        letterSpacing = 1.0.sp,
                        color = StashTokens.MutedBone,
                    ),
                )
                Text(
                    "CLEAR",
                    modifier = Modifier
                        .clip(ChipShape)
                        .clickable(onClick = actions::clearStash)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    style = TextStyle(
                        fontFamily = MonoFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 9.sp,
                        letterSpacing = 1.0.sp,
                        color = StashTokens.NothingRed,
                    ),
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items.forEach { item ->
                    StashCard(item = item, actions = actions)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StashCard(
    item: StashItem,
    actions: PanelActions,
) {
    val kindBadge = when (item.kind) {
        StashKind.TEXT -> "TEXT"
        StashKind.URL -> "URL"
        StashKind.IMAGE -> "IMAGE"
        StashKind.FILE -> if (item.mimeType.equals("application/pdf", ignoreCase = true)) "PDF" else "FILE"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(StashTokens.Card)
            .border(1.dp, StashTokens.Border, CardShape)
            .combinedClickable(
                onClick = { actions.copyStashItem(item) },
                onLongClick = { actions.startStashDragOut(item) },
            )
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (item.kind == StashKind.IMAGE && item.cachedFilePath != null) {
                StashThumbnail(path = item.cachedFilePath)
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (item.kind == StashKind.URL || item.kind == StashKind.IMAGE) {
                                    StashTokens.NothingRed.copy(alpha = 0.2f)
                                } else {
                                    StashTokens.Chip
                                },
                            )
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text(
                            kindBadge,
                            style = TextStyle(
                                fontFamily = MonoFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 8.5.sp,
                                letterSpacing = 0.9.sp,
                                color = if (item.kind == StashKind.URL || item.kind == StashKind.IMAGE) {
                                    StashTokens.NothingRed
                                } else {
                                    StashTokens.MutedBone
                                },
                            ),
                        )
                    }
                    if (item.kind == StashKind.URL) {
                        Text(
                            item.displayName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(
                                fontFamily = MonoFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 10.sp,
                                color = StashTokens.WarmBone,
                            ),
                        )
                    } else if (item.kind == StashKind.IMAGE || item.kind == StashKind.FILE) {
                        val sizeText = PayloadClassifier.formatBytes(item.sizeBytes)
                        if (sizeText.isNotEmpty()) {
                            Text(
                                sizeText,
                                style = TextStyle(
                                    fontFamily = MonoFamily,
                                    fontSize = 9.5.sp,
                                    color = StashTokens.MutedBone,
                                ),
                            )
                        }
                    }
                }

                val preview = remember(item.id, item.content, item.displayName) {
                    when (item.kind) {
                        StashKind.URL -> item.content.take(240)
                        StashKind.TEXT -> item.content.take(320)
                        StashKind.IMAGE, StashKind.FILE -> item.displayName.take(120)
                    }
                }
                Text(
                    text = preview,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        fontFamily = if (item.kind == StashKind.URL) MonoFamily else GeistFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = if (item.kind == StashKind.URL) 11.sp else 12.5.sp,
                        lineHeight = 16.sp,
                        color = if (item.kind == StashKind.URL) StashTokens.MutedBone else StashTokens.WarmBone,
                    ),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            when (item.kind) {
                StashKind.TEXT -> {
                    StashChip("Copy") { actions.copyStashItem(item) }
                    StashChip("Share") { actions.shareStashItem(item) }
                    StashChip("Search") { actions.searchStashItem(item) }
                    Spacer(Modifier.weight(1f))
                    StashChip("Remove", quiet = true) { actions.removeStashItem(item) }
                }
                StashKind.URL -> {
                    val dirty = UrlCleaner.hasTrackingParams(item.content)
                    StashChip("Clean URL", accent = dirty) { actions.cleanStashUrl(item) }
                    StashChip("Open") { actions.openStashItem(item) }
                    StashChip("Copy") { actions.copyStashItem(item) }
                    Spacer(Modifier.weight(1f))
                    StashChip("Remove", quiet = true) { actions.removeStashItem(item) }
                }
                StashKind.IMAGE, StashKind.FILE -> {
                    StashChip("Share") { actions.shareStashItem(item) }
                    StashChip("Open") { actions.openStashItem(item) }
                    Spacer(Modifier.weight(1f))
                    StashChip("Remove", quiet = true) { actions.removeStashItem(item) }
                }
            }
        }
    }
}

@Composable
private fun StashChip(
    label: String,
    accent: Boolean = false,
    quiet: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        accent -> StashTokens.NothingRed
        quiet -> StashTokens.Obsidian
        else -> StashTokens.Chip
    }
    val fg = when {
        accent -> StashTokens.WarmBone
        quiet -> StashTokens.MutedBone
        else -> StashTokens.WarmBone
    }
    Box(
        modifier = Modifier
            .height(25.dp)
            .clip(ChipShape)
            .background(bg)
            .border(1.dp, if (accent) StashTokens.NothingRed else StashTokens.Border, ChipShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label.uppercase(Locale.US),
            style = TextStyle(
                fontFamily = MonoFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 8.5.sp,
                letterSpacing = 0.6.sp,
                color = fg,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun StashThumbnail(path: String) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = path) {
        value = withContext(Dispatchers.IO) { decodeThumb(path, maxPx = 104) }
    }
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(StashTokens.Chip)
            .border(1.dp, StashTokens.Border, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val img = bitmap
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = "Stashed image",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                "IMG",
                style = TextStyle(fontFamily = MonoFamily, fontSize = 8.5.sp, color = StashTokens.MutedBone),
            )
        }
    }
}

private fun decodeThumb(path: String, maxPx: Int): ImageBitmap? {
    val file = File(path)
    if (!file.exists()) return null
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxDim / sample > maxPx * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
    } catch (_: Exception) {
        null
    }
}
