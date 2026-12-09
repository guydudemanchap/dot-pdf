package com.dot.wall.ui

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import java.util.Locale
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
    var showNothingOverlay by remember { mutableStateOf(false) }
    var driveHeld by remember { mutableStateOf(false) }

    var liveRpm by remember { mutableFloatStateOf(0f) }
    var liveYawDeg by remember { mutableIntStateOf(0) }
    var livePitchDeg by remember { mutableIntStateOf(0) }
    var liveActive by remember { mutableStateOf(false) }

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
                Lifecycle.Event.ON_RESUME -> glView.onResume()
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WallColors.Black)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // ------------------------------------------------------------------ Live 3D OpenGL Preview
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.43f)
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(WallColors.Black)
                .border(1.dp, WallColors.Hairline, RoundedCornerShape(22.dp)),
        ) {
            AndroidView(
                factory = { glView },
                modifier = Modifier.fillMaxSize(),
            )

            if (showNothingOverlay) {
                NothingOsMockOverlay()
            }

            // Top telemetry bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val isFrozen = cfg.motionPolicy == MotionPolicy.LOCKED_STATIC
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

                // Simulated Nothing OS clock & dock overlay toggle
                Surface(
                    shape = CircleShape,
                    color = if (showNothingOverlay) WallColors.Elevated else Color(0xB8000000),
                    border = BorderStroke(
                        1.dp,
                        if (showNothingOverlay) WallColors.White.copy(alpha = 0.35f) else WallColors.Hairline,
                    ),
                    modifier = Modifier.clickable {
                        WallHaptics.tick()
                        showNothingOverlay = !showNothingOverlay
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(if (showNothingOverlay) WallColors.Red else WallColors.Muted),
                        )
                        Text(
                            text = "CLOCK",
                            style = MonoStyle(10.sp, if (showNothingOverlay) WallColors.White else WallColors.Secondary),
                        )
                    }
                }
            }

            // Bottom subtle angle & gesture telemetry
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
                Text(
                    text = gestureHint,
                    style = MonoStyle(10.sp, WallColors.Secondary),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xA6000000))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )

                Text(
                    text = String.format(Locale.US, "Y %+d° · P %+d°", liveYawDeg, livePitchDeg),
                    style = MonoStyle(10.sp, WallColors.Secondary),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xA6000000))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        // ------------------------------------------------------------------ Direct Action Strip
        val isFrozen = cfg.motionPolicy == MotionPolicy.LOCKED_STATIC
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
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
                    .weight(1.15f)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(if (driveHeld) Color(0x28D71921) else WallColors.Card)
                    .border(1.dp, driveBorder, CircleShape)
                    .alpha(if (isFrozen) 0.42f else 1f)
                    .pointerInput(isFrozen) {
                        if (!isFrozen) {
                            detectTapGestures(
                                onPress = {
                                    WallHaptics.tick()
                                    driveHeld = true
                                    glView.setDriveHeld(true)
                                    try {
                                        tryAwaitRelease()
                                    } finally {
                                        driveHeld = false
                                        glView.setDriveHeld(false)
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
            val freezeBg = if (isFrozen) Color(0x28D71921) else WallColors.Card
            val freezeBorder = if (isFrozen) WallColors.Red else WallColors.Hairline
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(0.75f)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(freezeBg)
                    .border(1.dp, freezeBorder, CircleShape)
                    .clickable {
                        WallHaptics.click()
                        if (isFrozen) {
                            WallPrefs.update { it.copy(motionPolicy = MotionPolicy.INTERACT_ONLY) }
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
                            }
                        }
                    },
            ) {
                Text(
                    text = if (isFrozen) "FROZEN" else "FREEZE",
                    style = MonoStyle(11.sp, if (isFrozen) WallColors.Red else WallColors.White),
                    maxLines = 1,
                )
            }

            // Primary SET WALLPAPER button
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1.2f)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(WallColors.Red)
                    .clickable {
                        WallHaptics.click()
                        launchLiveWallpaperPicker(context)
                    },
            ) {
                Text(
                    text = "SET WALLPAPER",
                    style = MonoStyle(11.sp, WallColors.White),
                    maxLines = 1,
                )
            }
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
                        .height(34.dp)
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
                            fontSize = 12.sp,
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
                WallTab.MACHINES -> MachinesTab(cfg = cfg)
                WallTab.TUNE -> TuneAndPoseTab(cfg = cfg)
                WallTab.LOCK -> LockAndPowerTab(cfg = cfg, glView = glView)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ========================================================================= Tab 1: Machines (5)

@Composable
private fun MachinesTab(cfg: WallConfig) {
    GroupedCard {
        MachineId.entries.forEachIndexed { idx, machine ->
            val selected = cfg.machine == machine
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        WallHaptics.click()
                        WallPrefs.update { cur ->
                            cur.copy(
                                machine = machine,
                                yaw = machine.heroYaw,
                                pitch = machine.heroPitch,
                            )
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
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
private fun TuneAndPoseTab(cfg: WallConfig) {
    // 1. Framing & 3D Pose
    SectionHeader(
        title = "FRAMING & 3D POSE",
        badge = if (cfg.lockScaleAndPosition) "LOCKED" else null,
    )
    GroupedCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Scale slider (52% - 105%)
            SliderRow(
                label = "Scale",
                valueLabel = "${cfg.scalePct}%",
                value = cfg.scalePct.toFloat(),
                range = 52f..105f,
                enabled = !cfg.lockScaleAndPosition,
                onValueChange = { v ->
                    WallPrefs.update { it.copy(scalePct = v.roundToInt()) }
                },
            )

            HorizontalDivider(color = WallColors.Divider, thickness = 0.75.dp)

            // Vertical Position slider (-45% .. +45%)
            val posPct = (cfg.verticalOffset * 100f).roundToInt()
            SliderRow(
                label = "Vertical Position",
                valueLabel = String.format(Locale.US, "%+d%%", posPct),
                value = cfg.verticalOffset,
                range = -0.45f..0.45f,
                enabled = !cfg.lockScaleAndPosition,
                onValueChange = { v ->
                    WallPrefs.update { it.copy(verticalOffset = v) }
                },
            )

            HorizontalDivider(color = WallColors.Divider, thickness = 0.75.dp)

            // 3D Angle Presets + Reset Default
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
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
                Text(
                    text = "RESET DEFAULT",
                    style = MonoStyle(10.5.sp, WallColors.Red),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            WallHaptics.click()
                            WallPrefs.update { cur ->
                                cur.copy(
                                    scalePct = 78,
                                    verticalOffset = -0.14f,
                                    yaw = cur.machine.heroYaw,
                                    pitch = cur.machine.heroPitch,
                                )
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CameraPreset.entries.forEach { preset ->
                    val (py, pp) = cfg.presetAngles(preset)
                    val isNear = kotlin.math.abs(cfg.yaw - py) < 0.08f && kotlin.math.abs(cfg.pitch - pp) < 0.08f
                    PillChip(
                        label = preset.label,
                        selected = isNear,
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
                        WallPrefs.update { it.copy(dotOpacityPct = v.roundToInt()) }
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
private fun LockAndPowerTab(cfg: WallConfig, glView: DotWallGLView) {
    SectionHeader(title = "MOTION POLICY")
    GroupedCard {
        MotionPolicy.entries.forEachIndexed { idx, policy ->
            val selected = cfg.motionPolicy == policy
            Row(
                modifier = Modifier
                    .fillMaxWidth()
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
                            }
                        } else {
                            WallPrefs.update { it.copy(motionPolicy = policy) }
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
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
                caption = "Zero GPU ticks while screen is locked or dimmed",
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
            .clip(RoundedCornerShape(20.dp))
            .background(WallColors.Card)
            .border(1.dp, WallColors.Hairline, RoundedCornerShape(20.dp)),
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
            .background(Color(0xB8000000))
            .border(1.dp, WallColors.Hairline, CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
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
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(if (selected) WallColors.Elevated else WallColors.Black)
            .border(
                width = 1.dp,
                color = if (selected) WallColors.Red else WallColors.Hairline,
                shape = CircleShape,
            )
            .clickable(onClick = onClick)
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
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.alpha(if (enabled) 1f else 0.42f)) {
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
            Text(text = valueLabel, style = MonoStyle(12.sp, WallColors.White))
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
 * Simulated Nothing OS clock & 4-dot dock overlay so the user can align Scale & Vertical Position
 * precisely around Nothing OS widgets before applying the wallpaper.
 */
@Composable
private fun NothingOsMockOverlay() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 42.dp, bottom = 36.dp),
    ) {
        Column(
            modifier = Modifier.align(Alignment.TopCenter),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "10:09",
                style = TextStyle(
                    fontFamily = GeistMono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 44.sp,
                    letterSpacing = 2.sp,
                    fontFeatureSettings = "tnum",
                    color = WallColors.White.copy(alpha = 0.86f),
                ),
            )
            Text(
                text = "TUE · 09 DEC",
                style = MonoStyle(10.5.sp, WallColors.White.copy(alpha = 0.56f)),
            )
        }

        // Minimal 4-icon monochrome dock silhouette
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(4) { idx ->
                Canvas(modifier = Modifier.size(28.dp)) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.14f),
                        radius = size.minDimension * 0.5f,
                    )
                    drawCircle(
                        color = if (idx == 0) WallColors.Red.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.45f),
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
