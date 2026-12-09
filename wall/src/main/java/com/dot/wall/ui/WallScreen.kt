package com.dot.wall.ui

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dot.wall.data.CameraPreset
import com.dot.wall.data.DotSpacing
import com.dot.wall.data.DotStyle
import com.dot.wall.data.MachineId
import com.dot.wall.data.MotionPolicy
import com.dot.wall.data.WallConfig
import com.dot.wall.data.WallPrefs
import com.dot.wall.gl.DotWallGLView
import com.dot.wall.hardware.WallHaptics
import com.dot.wall.service.DotWallService
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class WallTab(val label: String) {
    MACHINES("Machines (5)"),
    TUNE("Tune & Pose"),
    LOCK("Lock & Power"),
}

@Composable
fun DotWallScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cfg by WallPrefs.config.collectAsState()

    var selectedTab by remember { mutableStateOf(WallTab.MACHINES) }
    var showSafeGuides by remember { mutableStateOf(false) }
    var fullScreenPreview by remember { mutableStateOf(false) }
    var driveHeld by remember { mutableStateOf(false) }
    var isLiveOnHome by remember { mutableStateOf(isDotWallActiveOnHome(context)) }

    var liveRpm by remember { mutableFloatStateOf(0f) }
    var liveYawDeg by remember { mutableIntStateOf(0) }
    var livePitchDeg by remember { mutableIntStateOf(0) }
    var liveActive by remember { mutableStateOf(false) }

    // Non-intrusive Nothing-style mono status toast inside preview bar
    var toastMsg by remember { mutableStateOf<String?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }
    fun showToast(msg: String) {
        toastMsg = msg
        toastSeq++
    }

    LaunchedEffect(toastSeq) {
        if (toastMsg != null) {
            delay(1500L)
            toastMsg = null
        }
    }

    BackHandler(enabled = fullScreenPreview) {
        WallHaptics.tick()
        fullScreenPreview = false
    }

    val glView = remember(context) {
        DotWallGLView(
            context = context,
            onTelemetry = { rpm, yawDeg, pitchDeg, active ->
                liveRpm = rpm
                liveYawDeg = yawDeg
                livePitchDeg = pitchDeg
                liveActive = active
            },
            onCameraSettled = { yaw, pitch ->
                WallPrefs.update { cur ->
                    if (cur.lockAngleAndTouch) cur else cur.copy(yaw = yaw, pitch = pitch)
                }
            },
        )
    }

    LaunchedEffect(cfg) {
        glView.updateConfig(cfg)
    }

    DisposableEffect(lifecycleOwner, glView) {
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    glView.onResume()
                    isLiveOnHome = isDotWallActiveOnHome(context)
                }
                Lifecycle.Event.ON_PAUSE -> {
                    glView.setDriveHeld(false)
                    driveHeld = false
                    glView.onPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            glView.setDriveHeld(false)
            glView.onPause()
        }
    }

    val isFrozen = cfg.motionPolicy == MotionPolicy.LOCKED_STATIC

    fun toggleFreeze() {
        WallHaptics.click()
        if (isFrozen) {
            WallPrefs.update { it.copy(motionPolicy = MotionPolicy.INTERACT_ONLY) }
            showToast("UNFROZEN · INTERACT ONLY")
        } else {
            glView.captureCurrentPose { angle, yaw, pitch ->
                WallPrefs.update {
                    it.copy(
                        motionPolicy = MotionPolicy.LOCKED_STATIC,
                        frozenAngle = angle,
                        yaw = yaw,
                        pitch = pitch,
                    )
                }
                showToast("POSE LOCKED · 0 FPS")
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WallColors.Black)
            .then(
                if (fullScreenPreview) Modifier else Modifier.statusBarsPadding().navigationBarsPadding(),
            ),
    ) {
        // ------------------------------------------------------------------ Live 3D OpenGL Viewport
        // Single persistent AndroidView seamlessly expands to true 9:20 edge-to-edge full-screen preview
        // with zero EGL context teardown or black flash.
        val previewShape = if (fullScreenPreview) RoundedCornerShape(0.dp) else RoundedCornerShape(22.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (fullScreenPreview) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .weight(0.43f)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .clip(previewShape)
                            .border(1.dp, WallColors.Hairline, previewShape)
                    },
                )
                .background(WallColors.Black),
        ) {
            AndroidView(
                factory = { glView },
                modifier = Modifier.fillMaxSize(),
            )

            if (showSafeGuides) {
                NothingSafeZoneOverlay(isFullScreen = fullScreenPreview)
            }

            // Top HUD bar (respects status bar inset when in true 9:20 full-screen mode)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .then(if (fullScreenPreview) Modifier.statusBarsPadding() else Modifier)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val statusText = when {
                    isFrozen -> "${cfg.machine.code} · FROZEN · 0 FPS"
                    liveActive -> String.format(Locale.US, "%s · %2.0f RPM · LIVE", cfg.machine.code, liveRpm)
                    else -> "${cfg.machine.code} · 0 RPM · 0 FPS"
                }
                TelemetryBadge(
                    text = statusText,
                    activeDot = liveActive && !isFrozen,
                    frozenDot = isFrozen,
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Toggle Nothing OS Clock + Safe-Zone Guides overlay
                    HudPillButton(
                        label = "GUIDES",
                        active = showSafeGuides,
                        onClick = {
                            WallHaptics.tick()
                            showSafeGuides = !showSafeGuides
                        },
                    )
                    // Toggle true 9:20 edge-to-edge Full-Screen Preview
                    HudPillButton(
                        label = if (fullScreenPreview) "EXIT" else "9:20",
                        active = fullScreenPreview,
                        accentWhenActive = true,
                        onClick = {
                            WallHaptics.click(0.65f)
                            fullScreenPreview = !fullScreenPreview
                        },
                    )
                }
            }

            // Transient Nothing-style mono feedback toast pill
            androidx.compose.animation.AnimatedVisibility(
                visible = toastMsg != null,
                enter = fadeIn() + slideInVertically { -it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .then(if (fullScreenPreview) Modifier.statusBarsPadding() else Modifier)
                    .padding(top = 48.dp),
            ) {
                toastMsg?.let { msg ->
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xE60A0A0A))
                            .border(1.dp, WallColors.Red.copy(alpha = 0.72f), CircleShape)
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(WallColors.Red),
                        )
                        Text(text = msg, style = MonoStyle(10.5.sp, WallColors.White))
                    }
                }
            }

            // Bottom viewport chrome: compact telemetry in studio mode, floating action strip in 9:20 full-screen mode
            if (fullScreenPreview) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val hint = when {
                            cfg.lockAngleAndTouch -> "ANGLE LOCKED · 9:20 PREVIEW"
                            cfg.machine == MachineId.CEILING_FAN -> "PULL ROD ← · ORBIT → · 9:20"
                            else -> "ORBIT 360° · TAP IMPULSE · 9:20"
                        }
                        MonoGlassTag(hint)
                        MonoGlassTag(
                            String.format(
                                Locale.US,
                                "%d%% · Y %+d° · P %+d°",
                                cfg.scalePct,
                                liveYawDeg,
                                livePitchDeg,
                            ),
                        )
                    }
                    DirectActionStrip(
                        isFrozen = isFrozen,
                        driveHeld = driveHeld,
                        isLiveOnHome = isLiveOnHome,
                        onDriveChanged = { held ->
                            driveHeld = held
                            glView.setDriveHeld(held)
                        },
                        onToggleFreeze = ::toggleFreeze,
                        onSetWallpaper = {
                            WallHaptics.click()
                            launchLiveWallpaperPicker(context)
                        },
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val gestureHint = when {
                        cfg.lockAngleAndTouch -> "ANGLE LOCKED"
                        cfg.machine == MachineId.CEILING_FAN -> "PULL ROD ← · ORBIT →"
                        else -> "ORBIT 360° · TAP IMPULSE"
                    }
                    MonoGlassTag(gestureHint)
                    MonoGlassTag(String.format(Locale.US, "Y %+d° · P %+d°", liveYawDeg, livePitchDeg))
                }
            }
        }

        if (!fullScreenPreview) {
            // ------------------------------------------------------------------ Direct Action Strip
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                DirectActionStrip(
                    isFrozen = isFrozen,
                    driveHeld = driveHeld,
                    isLiveOnHome = isLiveOnHome,
                    onDriveChanged = { held ->
                        driveHeld = held
                        glView.setDriveHeld(held)
                    },
                    onToggleFreeze = ::toggleFreeze,
                    onSetWallpaper = {
                        WallHaptics.click()
                        launchLiveWallpaperPicker(context)
                    },
                )
            }

            // ------------------------------------------------------------------ 3 Clean Tabs
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .clip(CircleShape)
                    .background(WallColors.Card)
                    .border(1.dp, WallColors.Hairline, CircleShape)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                WallTab.entries.forEach { tab ->
                    val selected = tab == selectedTab
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(CircleShape)
                            .background(if (selected) WallColors.Elevated else Color.Transparent)
                            .border(
                                width = if (selected) 1.dp else 0.dp,
                                color = if (selected) WallColors.Hairline else Color.Transparent,
                                shape = CircleShape,
                            )
                            .clickable {
                                if (!selected) {
                                    WallHaptics.tick()
                                    selectedTab = tab
                                }
                            },
                    ) {
                        Text(
                            text = tab.label,
                            style = TextStyle(
                                fontFamily = GeistSans,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.5.sp,
                                color = if (selected) WallColors.White else WallColors.Secondary,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // ------------------------------------------------------------------ Scrollable Tab Content
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.57f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (selectedTab) {
                    WallTab.MACHINES -> MachinesTab(cfg = cfg, onToast = ::showToast)
                    WallTab.TUNE -> TuneAndPoseTab(cfg = cfg, onToast = ::showToast)
                    WallTab.LOCK -> LockAndPowerTab(cfg = cfg, glView = glView, onToast = ::showToast)
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

// ========================================================================= Direct Bottom Action Strip

@Composable
private fun DirectActionStrip(
    isFrozen: Boolean,
    driveHeld: Boolean,
    isLiveOnHome: Boolean,
    onDriveChanged: (Boolean) -> Unit,
    onToggleFreeze: () -> Unit,
    onSetWallpaper: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // HOLD TO DRIVE
        val driveBorder by animateColorAsState(
            targetValue = if (driveHeld) WallColors.Red else WallColors.Hairline,
            label = "driveBorder",
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .weight(1.12f)
                .height(46.dp)
                .clip(CircleShape)
                .background(if (driveHeld) Color(0x33D71921) else Color(0xE60A0A0A))
                .border(1.dp, driveBorder, CircleShape)
                .alpha(if (isFrozen) 0.40f else 1f)
                .pointerInput(isFrozen) {
                    if (!isFrozen) {
                        detectTapGestures(
                            onPress = {
                                WallHaptics.tick()
                                onDriveChanged(true)
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    onDriveChanged(false)
                                }
                            },
                        )
                    }
                },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (driveHeld) WallColors.Red else WallColors.White),
                )
                Text(
                    text = "HOLD TO DRIVE",
                    style = MonoStyle(11.sp, WallColors.White),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // FREEZE quick toggle
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .weight(0.74f)
                .height(46.dp)
                .clip(CircleShape)
                .background(if (isFrozen) Color(0x33D71921) else Color(0xE60A0A0A))
                .border(1.dp, if (isFrozen) WallColors.Red else WallColors.Hairline, CircleShape)
                .clickable(onClick = onToggleFreeze),
        ) {
            Text(
                text = if (isFrozen) "FROZEN" else "FREEZE",
                style = MonoStyle(11.sp, if (isFrozen) WallColors.Red else WallColors.White),
                maxLines = 1,
            )
        }

        // Primary SET WALLPAPER / LIVE ON HOME CTA
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .weight(1.22f)
                .height(46.dp)
                .clip(CircleShape)
                .background(if (isLiveOnHome) Color(0xE6141416) else WallColors.Red)
                .border(
                    width = if (isLiveOnHome) 1.dp else 0.dp,
                    color = if (isLiveOnHome) WallColors.Red else Color.Transparent,
                    shape = CircleShape,
                )
                .clickable(onClick = onSetWallpaper),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isLiveOnHome) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(WallColors.Red),
                    )
                }
                Text(
                    text = if (isLiveOnHome) "LIVE ON HOME" else "SET WALLPAPER",
                    style = MonoStyle(11.sp, WallColors.White),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ========================================================================= Tab 1: Machines (5)

@Composable
private fun MachinesTab(cfg: WallConfig, onToast: (String) -> Unit) {
    GroupedCard {
        MachineId.entries.forEachIndexed { idx, machine ->
            val selected = cfg.machine == machine
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 58.dp)
                    .clickable {
                        WallHaptics.click()
                        WallPrefs.update { cur ->
                            cur.copy(
                                machine = machine,
                                yaw = machine.heroYaw,
                                pitch = machine.heroPitch,
                            )
                        }
                        onToast("${machine.code} · ${machine.shortTitle.uppercase(Locale.US)}")
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = machine.code,
                    style = MonoStyle(12.sp, if (selected) WallColors.Red else WallColors.Muted),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = machine.title,
                        style = TextStyle(
                            fontFamily = GeistSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.5.sp,
                            color = WallColors.White,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = machine.subtitle,
                        style = TextStyle(
                            fontFamily = GeistSans,
                            fontWeight = FontWeight.Normal,
                            fontSize = 12.sp,
                            color = WallColors.Secondary,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                RadioDot(selected = selected)
            }
            if (idx < MachineId.entries.lastIndex) {
                HorizontalDivider(color = WallColors.Divider, thickness = 0.75.dp)
            }
        }
    }
}

// ========================================================================= Tab 2: Tune & Pose

@Composable
private fun TuneAndPoseTab(cfg: WallConfig, onToast: (String) -> Unit) {
    val bothLocked = cfg.lockScaleAndPosition && cfg.lockAngleAndTouch
    val framingBadge = when {
        bothLocked -> "ALL LOCKED"
        cfg.lockScaleAndPosition -> "SCALE LOCKED"
        cfg.lockAngleAndTouch -> "ANGLE LOCKED"
        else -> null
    }

    // Track last 5% detent buckets for tactile slider micro-haptics
    var lastScaleDetent by remember { mutableIntStateOf(cfg.scalePct / 5) }
    var lastVertDetent by remember { mutableIntStateOf(((cfg.verticalOffset * 100f).roundToInt()) / 5) }
    var lastVertWasZero by remember { mutableStateOf(abs((cfg.verticalOffset * 100f).roundToInt()) <= 1) }
    var lastOpacityDetent by remember { mutableIntStateOf(cfg.dotOpacityPct / 5) }

    // 1. Framing & 3D Pose
    SectionHeader(title = "FRAMING & 3D POSE", badge = framingBadge)
    GroupedCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Scale slider (52% - 105%) with 5% haptic detents
            SliderRow(
                label = "Scale",
                valueLabel = "${cfg.scalePct}%",
                value = cfg.scalePct.toFloat(),
                range = 52f..105f,
                enabled = !cfg.lockScaleAndPosition,
                onValueChange = { v ->
                    val nextPct = v.roundToInt()
                    val bucket = nextPct / 5
                    if (bucket != lastScaleDetent) {
                        lastScaleDetent = bucket
                        WallHaptics.detent()
                    }
                    WallPrefs.update { it.copy(scalePct = nextPct) }
                },
            )

            HorizontalDivider(color = WallColors.Divider, thickness = 0.75.dp)

            // Vertical Position slider (-45% .. +45%) with 5% detents, center 0% click, & 1-tap SNAP 0%
            val posPct = (cfg.verticalOffset * 100f).roundToInt()
            SliderRow(
                label = "Vertical Position",
                valueLabel = String.format(Locale.US, "%+d%%", posPct),
                actionLabel = if (posPct != 0) "SNAP 0%" else null,
                onActionClick = {
                    if (!cfg.lockScaleAndPosition) {
                        WallHaptics.click(0.6f)
                        lastVertDetent = 0
                        lastVertWasZero = true
                        WallPrefs.update { it.copy(verticalOffset = 0f) }
                        onToast("CENTERED · 0%")
                    }
                },
                value = cfg.verticalOffset,
                range = -0.45f..0.45f,
                enabled = !cfg.lockScaleAndPosition,
                onValueChange = { v ->
                    val pct = (v * 100f).roundToInt()
                    val nearZero = abs(pct) <= 1
                    val snapped = if (nearZero) 0f else v
                    if (nearZero && !lastVertWasZero) {
                        WallHaptics.click(0.55f)
                        lastVertWasZero = true
                        lastVertDetent = 0
                    } else if (!nearZero) {
                        lastVertWasZero = false
                        val bucket = pct / 5
                        if (bucket != lastVertDetent) {
                            lastVertDetent = bucket
                            WallHaptics.detent()
                        }
                    }
                    WallPrefs.update { it.copy(verticalOffset = snapped) }
                },
            )

            HorizontalDivider(color = WallColors.Divider, thickness = 0.75.dp)

            // 3D Angle Presets + Lock-aware Reset Default
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "3D Angle Presets",
                        style = TextStyle(
                            fontFamily = GeistSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.5.sp,
                            color = WallColors.White,
                        ),
                    )
                    if (cfg.lockAngleAndTouch) {
                        Text(
                            text = "LOCKED",
                            style = MonoStyle(9.5.sp, WallColors.Red),
                        )
                    }
                }
                Text(
                    text = if (bothLocked) "LOCKED" else "RESET DEFAULT",
                    style = MonoStyle(10.5.sp, if (bothLocked) WallColors.Muted else WallColors.Red),
                    modifier = Modifier
                        .alpha(if (bothLocked) 0.45f else 1f)
                        .clip(CircleShape)
                        .clickable(enabled = !bothLocked) {
                            WallHaptics.click()
                            WallPrefs.update { cur ->
                                cur.copy(
                                    scalePct = if (cur.lockScaleAndPosition) cur.scalePct else 78,
                                    verticalOffset = if (cur.lockScaleAndPosition) cur.verticalOffset else -0.14f,
                                    yaw = if (cur.lockAngleAndTouch) cur.yaw else cur.machine.heroYaw,
                                    pitch = if (cur.lockAngleAndTouch) cur.pitch else cur.machine.heroPitch,
                                )
                            }
                            val msg = when {
                                cfg.lockScaleAndPosition -> "ANGLE RESET · SCALE LOCKED"
                                cfg.lockAngleAndTouch -> "FRAMING RESET · ANGLE LOCKED"
                                else -> "FRAMING RESET"
                            }
                            onToast(msg)
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CameraPreset.entries.forEach { preset ->
                    val (py, pp) = cfg.presetAngles(preset)
                    val isNear = abs(cfg.yaw - py) < 0.08f && abs(cfg.pitch - pp) < 0.08f
                    PillChip(
                        label = preset.label,
                        selected = isNear,
                        enabled = !cfg.lockAngleAndTouch,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            WallHaptics.tick()
                            WallPrefs.update { it.copy(yaw = py, pitch = pp) }
                        },
                    )
                }
            }
        }
    }

    // 2. Background Dot Matrix Underlay
    SectionHeader(title = "BACKGROUND DOT GRID")
    GroupedCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ToggleRow(
                title = "Background Dot Grid",
                caption = "Masked cleanly behind 3D OLED occluders",
                checked = cfg.dotGridEnabled,
                onCheckedChange = { on ->
                    WallHaptics.tick()
                    WallPrefs.update { it.copy(dotGridEnabled = on) }
                },
            )

            if (cfg.dotGridEnabled) {
                HorizontalDivider(color = WallColors.Divider, thickness = 0.75.dp)

                Text(
                    text = "Dot Spacing",
                    style = TextStyle(
                        fontFamily = GeistSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.5.sp,
                        color = WallColors.White,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DotSpacing.entries.forEach { spacing ->
                        PillChip(
                            label = "${spacing.label} · ${spacing.dp.toInt()}dp",
                            selected = cfg.dotSpacing == spacing,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                WallHaptics.tick()
                                WallPrefs.update { it.copy(dotSpacing = spacing) }
                            },
                        )
                    }
                }

                HorizontalDivider(color = WallColors.Divider, thickness = 0.75.dp)

                SliderRow(
                    label = "Dot Opacity",
                    valueLabel = "${cfg.dotOpacityPct}%",
                    value = cfg.dotOpacityPct.toFloat(),
                    range = 5f..35f,
                    enabled = true,
                    onValueChange = { v ->
                        val nextOp = v.roundToInt()
                        val bucket = nextOp / 5
                        if (bucket != lastOpacityDetent) {
                            lastOpacityDetent = bucket
                            WallHaptics.detent()
                        }
                        WallPrefs.update { it.copy(dotOpacityPct = nextOp) }
                    },
                )

                HorizontalDivider(color = WallColors.Divider, thickness = 0.75.dp)

                Text(
                    text = "Dot Style",
                    style = TextStyle(
                        fontFamily = GeistSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.5.sp,
                        color = WallColors.White,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DotStyle.entries.forEach { style ->
                        PillChip(
                            label = style.label,
                            selected = cfg.dotStyle == style,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                WallHaptics.tick()
                                WallPrefs.update { it.copy(dotStyle = style) }
                            },
                        )
                    }
                }
            }
        }
    }
}

// ========================================================================= Tab 3: Lock & Power

@Composable
private fun LockAndPowerTab(
    cfg: WallConfig,
    glView: DotWallGLView,
    onToast: (String) -> Unit,
) {
    SectionHeader(title = "MOTION POLICY")
    GroupedCard {
        MotionPolicy.entries.forEachIndexed { idx, policy ->
            val selected = cfg.motionPolicy == policy
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 58.dp)
                    .clickable {
                        WallHaptics.click()
                        if (policy == MotionPolicy.LOCKED_STATIC) {
                            glView.captureCurrentPose { angle, yaw, pitch ->
                                WallPrefs.update {
                                    it.copy(
                                        motionPolicy = MotionPolicy.LOCKED_STATIC,
                                        frozenAngle = angle,
                                        yaw = yaw,
                                        pitch = pitch,
                                    )
                                }
                                onToast("POSE LOCKED · 0 FPS")
                            }
                        } else {
                            WallPrefs.update { it.copy(motionPolicy = policy) }
                            onToast(
                                if (policy == MotionPolicy.SLOW_IDLE) "SLOW IDLE ACTIVE" else "INTERACT ONLY · 0 FPS IDLE",
                            )
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = policy.label,
                        style = TextStyle(
                            fontFamily = GeistSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.5.sp,
                            color = WallColors.White,
                        ),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = policy.caption,
                        style = TextStyle(
                            fontFamily = GeistSans,
                            fontWeight = FontWeight.Normal,
                            fontSize = 12.sp,
                            color = WallColors.Secondary,
                        ),
                    )
                }
                RadioDot(selected = selected)
            }
            if (idx < MotionPolicy.entries.lastIndex) {
                HorizontalDivider(color = WallColors.Divider, thickness = 0.75.dp)
            }
        }
    }

    SectionHeader(title = "GRANULAR LOCKS & BATTERY")
    GroupedCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ToggleRow(
                title = "Lock 3D Angle & Touch",
                caption = "Ignore home-screen swipes so paging never nudges the machine",
                checked = cfg.lockAngleAndTouch,
                onCheckedChange = { on ->
                    WallHaptics.tick()
                    WallPrefs.update { it.copy(lockAngleAndTouch = on) }
                    onToast(if (on) "ANGLE & TOUCH LOCKED" else "ANGLE & TOUCH UNLOCKED")
                },
            )
            HorizontalDivider(color = WallColors.Divider, thickness = 0.75.dp)
            ToggleRow(
                title = "Lock Scale & Position",
                caption = "Lock framing sliders once aligned around widgets",
                checked = cfg.lockScaleAndPosition,
                onCheckedChange = { on ->
                    WallHaptics.tick()
                    WallPrefs.update { it.copy(lockScaleAndPosition = on) }
                    onToast(if (on) "SCALE & POSITION LOCKED" else "SCALE & POSITION UNLOCKED")
                },
            )
            HorizontalDivider(color = WallColors.Divider, thickness = 0.75.dp)
            ToggleRow(
                title = "Auto-Freeze Below 20% Battery",
                caption = "Drop automatically to 0 FPS static sculpture on low battery",
                checked = cfg.autoFreezeLowBattery,
                onCheckedChange = { on ->
                    WallHaptics.tick()
                    WallPrefs.update { it.copy(autoFreezeLowBattery = on) }
                },
            )
            HorizontalDivider(color = WallColors.Divider, thickness = 0.75.dp)
            ToggleRow(
                title = "Pause on Lock Screen & AOD",
                caption = "Hold 1 static frame at 0 FPS while locked or dimmed",
                checked = cfg.pauseOnLockAndAod,
                onCheckedChange = { on ->
                    WallHaptics.tick()
                    WallPrefs.update { it.copy(pauseOnLockAndAod = on) }
                },
            )
        }
    }
}

// ========================================================================= Reusable Components

@Composable
private fun GroupedCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(WallColors.Card)
            .border(1.dp, WallColors.Hairline, RoundedCornerShape(22.dp)),
        content = content,
    )
}

@Composable
private fun SectionHeader(title: String, badge: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = title, style = MonoStyle(10.5.sp, WallColors.Secondary))
        if (badge != null) {
            Text(text = badge, style = MonoStyle(10.sp, WallColors.Red))
        }
    }
}

@Composable
private fun TelemetryBadge(text: String, activeDot: Boolean, frozenDot: Boolean) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(Color(0xC2000000))
            .border(1.dp, WallColors.Hairline, CircleShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val dotColor = when {
            activeDot -> WallColors.Red
            frozenDot -> WallColors.White
            else -> WallColors.Muted
        }
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(text = text, style = MonoStyle(10.5.sp, WallColors.White))
    }
}

@Composable
private fun HudPillButton(
    label: String,
    active: Boolean,
    accentWhenActive: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = when {
            active && accentWhenActive -> Color(0x38D71921)
            active -> WallColors.Elevated
            else -> Color(0xC2000000)
        },
        border = BorderStroke(
            1.dp,
            when {
                active && accentWhenActive -> WallColors.Red
                active -> WallColors.White.copy(alpha = 0.35f)
                else -> WallColors.Hairline
            },
        ),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(if (active) WallColors.Red else WallColors.Muted),
            )
            Text(
                text = label,
                style = MonoStyle(10.sp, if (active) WallColors.White else WallColors.Secondary),
            )
        }
    }
}

@Composable
private fun MonoGlassTag(text: String) {
    Text(
        text = text,
        style = MonoStyle(10.sp, WallColors.Secondary),
        modifier = Modifier
            .clip(CircleShape)
            .background(Color(0xB3000000))
            .border(1.dp, WallColors.Divider, CircleShape)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

@Composable
private fun RadioDot(selected: Boolean) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .border(
                width = 1.5.dp,
                color = if (selected) WallColors.Red else WallColors.Muted,
                shape = CircleShape,
            ),
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(WallColors.Red),
            )
        }
    }
}

@Composable
private fun PillChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(38.dp)
            .alpha(if (enabled) 1f else 0.38f)
            .clip(CircleShape)
            .background(if (selected) WallColors.Elevated else WallColors.Black)
            .border(
                width = 1.dp,
                color = if (selected) WallColors.Red else WallColors.Hairline,
                shape = CircleShape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
    ) {
        Text(
            text = label,
            style = MonoStyle(10.5.sp, if (selected) WallColors.White else WallColors.Secondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.alpha(if (enabled) 1f else 0.38f)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = TextStyle(
                    fontFamily = GeistSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.5.sp,
                    color = WallColors.White,
                ),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (actionLabel != null && onActionClick != null) {
                    Text(
                        text = actionLabel,
                        style = MonoStyle(9.5.sp, WallColors.Red),
                        modifier = Modifier
                            .clip(CircleShape)
                            .border(1.dp, WallColors.Red.copy(alpha = 0.55f), CircleShape)
                            .clickable(enabled = enabled, onClick = onActionClick)
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
                Text(text = valueLabel, style = MonoStyle(12.sp, WallColors.White))
            }
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = WallColors.Red,
                activeTrackColor = WallColors.White,
                inactiveTrackColor = WallColors.Hairline,
                disabledThumbColor = WallColors.Muted,
                disabledActiveTrackColor = WallColors.Muted,
                disabledInactiveTrackColor = WallColors.Divider,
            ),
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    caption: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = TextStyle(
                    fontFamily = GeistSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = WallColors.White,
                ),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = caption,
                style = TextStyle(
                    fontFamily = GeistSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 12.sp,
                    color = WallColors.Secondary,
                ),
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = WallColors.White,
                checkedTrackColor = WallColors.Red,
                uncheckedThumbColor = WallColors.Secondary,
                uncheckedTrackColor = WallColors.Elevated,
                uncheckedBorderColor = WallColors.Hairline,
            ),
        )
    }
}

/**
 * Architectural Nothing OS safe-zone alignment guide:
 * - Status bar hairline
 * - Top Clock + Widget safe zone with corner brackets & red center tick
 * - Horizontal 0% center datum line
 * - Bottom 4-icon Dock safe zone
 */
@Composable
private fun NothingSafeZoneOverlay(isFullScreen: Boolean) {
    Box(modifier = Modifier.fillMaxSize()) {
        // Architectural hairline safe-zone canvas
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 8f), 0f)
            val subtle = Color.White.copy(alpha = 0.14f)
            val bracket = Color.White.copy(alpha = 0.28f)
            val redTick = WallColors.Red.copy(alpha = 0.62f)

            val padX = w * 0.08f
            val statusY = if (isFullScreen) h * 0.06f else h * 0.10f
            val clockTop = if (isFullScreen) h * 0.11f else h * 0.14f
            val clockBot = if (isFullScreen) h * 0.29f else h * 0.42f
            val dockTop = if (isFullScreen) h * 0.80f else h * 0.78f
            val dockBot = if (isFullScreen) h * 0.89f else h * 0.90f

            // Status bar hairline
            drawLine(subtle, Offset(padX, statusY), Offset(w - padX, statusY), strokeWidth = 1f, pathEffect = dash)

            // Horizontal 0% center datum line + surgical red ticks at outer edges
            drawLine(
                Color.White.copy(alpha = 0.09f),
                Offset(padX, h * 0.5f),
                Offset(w - padX, h * 0.5f),
                strokeWidth = 1f,
                pathEffect = dash,
            )
            drawLine(redTick, Offset(padX, h * 0.5f), Offset(padX + 12f, h * 0.5f), strokeWidth = 1.6f)
            drawLine(redTick, Offset(w - padX - 12f, h * 0.5f), Offset(w - padX, h * 0.5f), strokeWidth = 1.6f)

            // Helper for crisp 4-corner architectural brackets
            fun drawZoneBrackets(top: Float, bot: Float) {
                val len = 14f
                // Top-left
                drawLine(bracket, Offset(padX, top), Offset(padX + len, top), 1.4f)
                drawLine(bracket, Offset(padX, top), Offset(padX, top + len), 1.4f)
                // Top-right
                drawLine(bracket, Offset(w - padX - len, top), Offset(w - padX, top), 1.4f)
                drawLine(bracket, Offset(w - padX, top), Offset(w - padX, top + len), 1.4f)
                // Bottom-left
                drawLine(bracket, Offset(padX, bot), Offset(padX + len, bot), 1.4f)
                drawLine(bracket, Offset(padX, bot - len), Offset(padX, bot), 1.4f)
                // Bottom-right
                drawLine(bracket, Offset(w - padX - len, bot), Offset(w - padX, bot), 1.4f)
                drawLine(bracket, Offset(w - padX, bot - len), Offset(w - padX, bot), 1.4f)
                // Subtle vertical side hairlines
                drawLine(subtle, Offset(padX, top + len), Offset(padX, bot - len), 0.9f, pathEffect = dash)
                drawLine(subtle, Offset(w - padX, top + len), Offset(w - padX, bot - len), 0.9f, pathEffect = dash)
            }

            drawZoneBrackets(clockTop, clockBot)
            drawZoneBrackets(dockTop, dockBot)
        }

        // Simulated Nothing OS Clock inside Top Widget Safe Zone
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = if (isFullScreen) 104.dp else 44.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "10:09",
                style = TextStyle(
                    fontFamily = GeistMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = if (isFullScreen) 64.sp else 40.sp,
                    letterSpacing = 2.sp,
                    fontFeatureSettings = "tnum",
                    color = WallColors.White.copy(alpha = 0.86f),
                ),
            )
            Text(
                text = "TUE · 09 DEC · CLOCK ZONE",
                style = MonoStyle(9.5.sp, WallColors.White.copy(alpha = 0.50f)),
            )
        }

        // Minimal 4-icon monochrome dock silhouette inside Dock Safe Zone
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = if (isFullScreen) 118.dp else 38.dp),
            horizontalArrangement = Arrangement.spacedBy(if (isFullScreen) 24.dp else 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val iconSize = if (isFullScreen) 40.dp else 26.dp
            repeat(4) { idx ->
                Canvas(modifier = Modifier.size(iconSize)) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.13f),
                        radius = size.minDimension * 0.5f,
                    )
                    drawCircle(
                        color = if (idx == 0) WallColors.Red.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.45f),
                        radius = size.minDimension * 0.14f,
                        center = Offset(size.width * 0.5f, size.height * 0.5f),
                    )
                }
            }
        }
    }
}

private fun MonoStyle(size: androidx.compose.ui.unit.TextUnit, color: Color) = TextStyle(
    fontFamily = GeistMono,
    fontWeight = FontWeight.Medium,
    fontSize = size,
    letterSpacing = 0.7.sp,
    fontFeatureSettings = "tnum",
    color = color,
)

private fun isDotWallActiveOnHome(context: Context): Boolean = runCatching {
    val info = WallpaperManager.getInstance(context).wallpaperInfo ?: return false
    info.packageName == context.packageName && info.serviceName == DotWallService::class.java.name
}.getOrDefault(false)

private fun launchLiveWallpaperPicker(context: Context) {
    val specific = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
        putExtra(
            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
            ComponentName(context, DotWallService::class.java),
        )
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val ok = runCatching { context.startActivity(specific) }.isSuccess
    if (!ok) {
        val fallback = Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(fallback) }
    }
}
