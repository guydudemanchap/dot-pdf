package com.dot.wall.data

enum class MachineId(
    val code: String,
    val title: String,
    val shortTitle: String,
    val subtitle: String,
    val heroYaw: Float,
    val heroPitch: Float,
) {
    CEILING_FAN(
        code = "01",
        title = "3D Side Ceiling Fan & Pull-Rod",
        shortTitle = "Ceiling Fan",
        subtitle = "3-blade pitched airfoil · left pull-rod crank",
        heroYaw = -0.34f,
        heroPitch = 0.22f,
    ),
    DA_VINCI_WHEEL(
        code = "02",
        title = "3D Da Vinci Overbalanced Wheel",
        shortTitle = "Da Vinci Wheel",
        subtitle = "12 gravity-hinged hammer arms · twin rims",
        heroYaw = 0.36f,
        heroPitch = 0.18f,
    ),
    THEO_JANSEN(
        code = "03",
        title = "3D Theo Jansen Walking Linkage",
        shortTitle = "Jansen Linkage",
        subtitle = "3 phased 11-bar analytical legs · shared crank",
        heroYaw = 0.45f,
        heroPitch = 0.22f,
    ),
    GENEVA_DRIVE(
        code = "04",
        title = "3D Swiss Geneva Indexing Drive",
        shortTitle = "Geneva Drive",
        subtitle = "6-slot Maltese cross · 60° intermittent lock",
        heroYaw = 0.34f,
        heroPitch = 0.22f,
    ),
    V6_ENGINE(
        code = "05",
        title = "3D 6-Piston V6 Engine",
        shortTitle = "6-Piston V6",
        subtitle = "60° banks · dual half-speed cams · TDC sparks",
        heroYaw = 0.56f,
        heroPitch = 0.28f,
    ),
}

enum class MotionPolicy(val label: String, val caption: String) {
    INTERACT_ONLY("Interact Only", "Sleeps at 0 FPS until touched or flicked, then coasts to rest"),
    LOCKED_STATIC("Locked Static", "Freezes exact 3D pose in perpetuity (0% GPU / 0 FPS)"),
    SLOW_IDLE("Slow Idle", "Calm low-RPM mechanical cadence on the home screen"),
}

enum class DotSpacing(val label: String, val dp: Float) {
    FINE("Fine", 20f),
    STANDARD("Standard", 28f),
    WIDE("Wide", 38f),
}

enum class DotStyle(val label: String) {
    PURE_DOTS("Pure Dots"),
    RED_CROSSHAIR("Red Crosshair"),
}

enum class CameraPreset(val label: String) {
    HERO("Hero"),
    FRONT("Front"),
    SIDE("Side"),
    TOP("Top"),
}

data class WallConfig(
    val machine: MachineId = MachineId.CEILING_FAN,
    val scalePct: Int = 78,
    val verticalOffset: Float = -0.14f,
    val yaw: Float = MachineId.CEILING_FAN.heroYaw,
    val pitch: Float = MachineId.CEILING_FAN.heroPitch,
    val frozenAngle: Float = 0f,
    // Background Dot Matrix Underlay
    val dotGridEnabled: Boolean = true,
    val dotSpacing: DotSpacing = DotSpacing.STANDARD,
    val dotOpacityPct: Int = 12,
    val dotStyle: DotStyle = DotStyle.PURE_DOTS,
    // Lock & Power Policy
    val motionPolicy: MotionPolicy = MotionPolicy.INTERACT_ONLY,
    val lockAngleAndTouch: Boolean = false,
    val lockScaleAndPosition: Boolean = false,
    val autoFreezeLowBattery: Boolean = true,
    val pauseOnLockAndAod: Boolean = true,
) {
    fun presetAngles(preset: CameraPreset): Pair<Float, Float> = when (preset) {
        CameraPreset.HERO -> machine.heroYaw to machine.heroPitch
        CameraPreset.FRONT -> 0f to 0f
        CameraPreset.SIDE -> 1.52f to 0.08f
        CameraPreset.TOP -> 0f to 1.28f
    }
}
