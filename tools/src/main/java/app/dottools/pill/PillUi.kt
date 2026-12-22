package app.dottools.pill

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.ui.DotToolsTheme
import app.dottools.ui.DotoFamily
import app.dottools.ui.GeistFamily
import app.dottools.ui.Icons
import app.dottools.ui.MonoFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Nothing industrial palette dedicated to the Dot Pill Stash & Portal. */
object PillTokens {
    val Obsidian = Color(0xFF101014)
    val ObsidianCard = Color(0xFF17171D)
    val ObsidianChip = Color(0xFF22222B)
    val Hairline = Color(0xFF2E2E38)
    val WarmBone = Color(0xFFF4F4F2)
    val MutedBone = Color(0xFF9C9CA6)
    val NothingRed = Color(0xFFD71921)
}

private val CapsuleShape = RoundedCornerShape(999.dp)
private val DropZoneShape = RoundedCornerShape(32.dp)
private val TrayShape = RoundedCornerShape(22.dp)
private val CardShape = RoundedCornerShape(14.dp)
private val ChipShape = RoundedCornerShape(9.dp)

@Composable
fun PillOverlayUi(state: PillOverlayState, actions: PillActions) {
    DotToolsTheme {
        val items by PillStashRepository.items.collectAsState()
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            when {
                state.dragState != PillDragState.IDLE -> {
                    DragDropZonePill(dragState = state.dragState)
                }
                state.trayOpen -> {
                    StashTray(
                        items = items,
                        statusBanner = state.statusBanner,
                        actions = actions,
                    )
                }
                else -> {
                    RestingPill(
                        count = items.size,
                        pulseTick = state.pulseTick,
                        onTap = actions::toggleTray,
                    )
                }
            }
        }
    }
}

@Composable
private fun RestingPill(
    count: Int,
    pulseTick: Int,
    onTap: () -> Unit,
) {
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(pulseTick) {
        if (pulseTick > 0) {
            pulse.snapTo(1f)
            pulse.animateTo(0f, tween(520))
        }
    }
    val pillWidth by animateDpAsState(
        targetValue = if (count > 0) 130.dp else 106.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 480f),
        label = "pillW",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            pulse.value > 0.15f -> PillTokens.NothingRed
            count > 0 -> PillTokens.NothingRed.copy(alpha = 0.55f)
            else -> PillTokens.Hairline
        },
        animationSpec = tween(180),
        label = "pillBorder",
    )
    val scale = 1f + pulse.value * 0.08f

    Row(
        modifier = Modifier
            .padding(top = 2.dp)
            .width(pillWidth)
            .height(28.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CapsuleShape)
            .background(PillTokens.Obsidian)
            .border(1.dp, borderColor, CapsuleShape)
            .semantics { contentDescription = "Dot Pill stash, $count items" }
            .clickable(onClick = onTap)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Left wing: minimal 3-dot portal glyph (leaves center clear for punch-hole camera).
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(3.5.dp).clip(CircleShape).background(PillTokens.WarmBone.copy(alpha = 0.9f)))
            Box(Modifier.size(3.5.dp).clip(CircleShape).background(PillTokens.WarmBone.copy(alpha = 0.45f)))
            Box(Modifier.size(3.5.dp).clip(CircleShape).background(PillTokens.WarmBone.copy(alpha = 0.25f)))
        }

        // Right wing: subtle Nothing Red count indicator (● N).
        if (count > 0) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(PillTokens.NothingRed))
                Text(
                    text = "$count",
                    style = TextStyle(
                        fontFamily = MonoFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        color = PillTokens.WarmBone,
                    ),
                    maxLines = 1,
                )
            }
        } else {
            Box(
                Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(if (pulse.value > 0.1f) PillTokens.NothingRed else PillTokens.Hairline),
            )
        }
    }
}

@Composable
private fun DragDropZonePill(dragState: PillDragState) {
    val hovering = dragState == PillDragState.DRAG_HOVER
    val dropped = dragState == PillDragState.DROPPED
    val scale by animateFloatAsState(
        targetValue = if (hovering) 1.03f else 1f,
        animationSpec = spring(dampingRatio = 0.64f, stiffness = 420f),
        label = "dropScale",
    )
    val width by animateDpAsState(
        targetValue = if (hovering) 264.dp else 258.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
        label = "dropW",
    )
    val borderColor by animateColorAsState(
        targetValue = if (hovering || dropped) PillTokens.NothingRed else PillTokens.WarmBone.copy(alpha = 0.35f),
        animationSpec = tween(140),
        label = "dropBorder",
    )
    val fillColor by animateColorAsState(
        targetValue = if (hovering) Color(0xFF1E1115) else PillTokens.Obsidian,
        animationSpec = tween(140),
        label = "dropFill",
    )

    Row(
        modifier = Modifier
            .padding(top = 6.dp)
            .width(width)
            .height(64.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(DropZoneShape)
            .background(fillColor)
            .border(if (hovering) 2.dp else 1.25.dp, borderColor, DropZoneShape)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(if (hovering) 9.dp else 7.dp)
                .clip(CircleShape)
                .background(if (hovering || dropped) PillTokens.NothingRed else PillTokens.WarmBone),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = when (dragState) {
                PillDragState.DRAG_HOVER -> "DROP TO STASH"
                PillDragState.DROPPED -> "STASHED"
                else -> "DRAG TO DOT PILL"
            },
            style = TextStyle(
                fontFamily = DotoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                letterSpacing = 1.4.sp,
                color = PillTokens.WarmBone,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun StashTray(
    items: List<StashItem>,
    statusBanner: String?,
    actions: PillActions,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .clip(TrayShape)
            .background(PillTokens.Obsidian)
            .border(1.dp, PillTokens.Hairline, TrayShape)
            .padding(12.dp),
    ) {
        // Header bar.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    "DOT",
                    style = TextStyle(
                        fontFamily = DotoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = PillTokens.WarmBone,
                    ),
                )
                Spacer(Modifier.width(4.dp))
                Box(Modifier.size(6.dp).clip(CircleShape).background(PillTokens.NothingRed))
                Spacer(Modifier.width(4.dp))
                Text(
                    "PILL",
                    style = TextStyle(
                        fontFamily = DotoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = PillTokens.MutedBone,
                    ),
                )
                if (items.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "● ${items.size}",
                        style = TextStyle(
                            fontFamily = MonoFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 10.sp,
                            color = PillTokens.NothingRed,
                        ),
                    )
                }
            }

            // Path C: Android 10–16 safe Tap-to-Catch Clipboard chip.
            Row(
                modifier = Modifier
                    .height(30.dp)
                    .clip(ChipShape)
                    .background(PillTokens.ObsidianChip)
                    .border(1.dp, PillTokens.NothingRed.copy(alpha = 0.6f), ChipShape)
                    .clickable(onClick = actions::catchClipboard)
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(Icons.Copy, contentDescription = null, tint = PillTokens.WarmBone, modifier = Modifier.size(13.dp))
                Text(
                    "CATCH CLIPBOARD",
                    style = TextStyle(
                        fontFamily = MonoFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 9.sp,
                        letterSpacing = 0.8.sp,
                        color = PillTokens.WarmBone,
                    ),
                    maxLines = 1,
                )
            }

            Spacer(Modifier.width(6.dp))

            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(ChipShape)
                    .background(PillTokens.ObsidianCard)
                    .border(1.dp, PillTokens.Hairline, ChipShape)
                    .clickable(onClick = actions::closeTray),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Close, contentDescription = "Close Dot Pill", tint = PillTokens.WarmBone, modifier = Modifier.size(14.dp))
            }
        }

        AnimatedVisibility(
            visible = statusBanner != null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(180)),
        ) {
            if (statusBanner != null) {
                Box(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth()
                        .clip(ChipShape)
                        .background(PillTokens.NothingRed.copy(alpha = 0.16f))
                        .border(1.dp, PillTokens.NothingRed.copy(alpha = 0.65f), ChipShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        statusBanner,
                        style = TextStyle(
                            fontFamily = MonoFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 10.sp,
                            letterSpacing = 1.2.sp,
                            color = PillTokens.WarmBone,
                        ),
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
                    .background(PillTokens.ObsidianCard)
                    .border(1.dp, PillTokens.Hairline, CardShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "STASH EMPTY",
                    style = TextStyle(
                        fontFamily = MonoFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.sp,
                        letterSpacing = 1.4.sp,
                        color = PillTokens.WarmBone,
                    ),
                )
                Text(
                    "Drag text, links, images or PDFs onto the Pill, pick \"→ Dot Pill\" from any selection menu, or tap Catch Clipboard.",
                    style = TextStyle(
                        fontFamily = GeistFamily,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = PillTokens.MutedBone,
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
                    "HOLD ANY ITEM TO DRAG OUT",
                    style = TextStyle(
                        fontFamily = MonoFamily,
                        fontSize = 9.sp,
                        letterSpacing = 1.1.sp,
                        color = PillTokens.MutedBone,
                    ),
                )
                Text(
                    "CLEAR ALL",
                    modifier = Modifier
                        .clip(ChipShape)
                        .clickable(onClick = actions::clearAll)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    style = TextStyle(
                        fontFamily = MonoFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 9.sp,
                        letterSpacing = 1.0.sp,
                        color = PillTokens.NothingRed,
                    ),
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items.forEach { item ->
                    StashItemCard(item = item, actions = actions)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StashItemCard(
    item: StashItem,
    actions: PillActions,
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
            .background(PillTokens.ObsidianCard)
            .border(1.dp, PillTokens.Hairline, CardShape)
            .combinedClickable(
                onClick = { actions.copyItem(item) },
                onLongClick = { actions.startDragOut(item) },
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
                ThumbnailPreview(path = item.cachedFilePath)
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
                                    PillTokens.NothingRed.copy(alpha = 0.2f)
                                } else {
                                    PillTokens.ObsidianChip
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
                                letterSpacing = 1.0.sp,
                                color = if (item.kind == StashKind.URL || item.kind == StashKind.IMAGE) {
                                    PillTokens.NothingRed
                                } else {
                                    PillTokens.MutedBone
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
                                color = PillTokens.WarmBone,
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
                                    color = PillTokens.MutedBone,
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
                        fontSize = if (item.kind == StashKind.URL) 11.sp else 13.sp,
                        lineHeight = 16.sp,
                        color = if (item.kind == StashKind.URL) PillTokens.MutedBone else PillTokens.WarmBone,
                    ),
                )
            }
        }

        // Per-item smart quick action chips.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (item.kind) {
                StashKind.TEXT -> {
                    ActionChip("Copy", onClick = { actions.copyItem(item) })
                    ActionChip("Share", onClick = { actions.shareItem(item) })
                    ActionChip("Search", onClick = { actions.searchItem(item) })
                    Spacer(Modifier.weight(1f))
                    ActionChip("Remove", danger = true, onClick = { actions.removeItem(item) })
                }
                StashKind.URL -> {
                    val dirty = UrlCleaner.hasTrackingParams(item.content)
                    ActionChip("Clean URL", accent = dirty, onClick = { actions.cleanUrl(item) })
                    ActionChip("Open", onClick = { actions.openItem(item) })
                    ActionChip("Copy", onClick = { actions.copyItem(item) })
                    Spacer(Modifier.weight(1f))
                    ActionChip("Remove", danger = true, onClick = { actions.removeItem(item) })
                }
                StashKind.IMAGE, StashKind.FILE -> {
                    ActionChip("Share", onClick = { actions.shareItem(item) })
                    ActionChip("Open", onClick = { actions.openItem(item) })
                    Spacer(Modifier.weight(1f))
                    ActionChip("Remove", danger = true, onClick = { actions.removeItem(item) })
                }
            }
        }
    }
}

@Composable
private fun ActionChip(
    label: String,
    accent: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        accent -> PillTokens.NothingRed
        danger -> PillTokens.Obsidian
        else -> PillTokens.ObsidianChip
    }
    val border = when {
        accent -> PillTokens.NothingRed
        danger -> PillTokens.Hairline
        else -> PillTokens.Hairline
    }
    val fg = when {
        accent -> PillTokens.WarmBone
        danger -> PillTokens.MutedBone
        else -> PillTokens.WarmBone
    }
    Box(
        modifier = Modifier
            .height(26.dp)
            .clip(ChipShape)
            .background(bg)
            .border(1.dp, border, ChipShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label.uppercase(Locale.US),
            style = TextStyle(
                fontFamily = MonoFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 9.sp,
                letterSpacing = 0.7.sp,
                color = fg,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun ThumbnailPreview(path: String) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = path) {
        value = withContext(Dispatchers.IO) { decodeThumbnail(path, maxPx = 112) }
    }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(PillTokens.ObsidianChip)
            .border(1.dp, PillTokens.Hairline, RoundedCornerShape(8.dp)),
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
                style = TextStyle(fontFamily = MonoFamily, fontSize = 9.sp, color = PillTokens.MutedBone),
            )
        }
    }
}

private fun decodeThumbnail(path: String, maxPx: Int): ImageBitmap? {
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
