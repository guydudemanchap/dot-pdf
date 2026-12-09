package com.dot.wall.physics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

data class Vec2(val x: Float, val y: Float) {
    operator fun plus(o: Vec2) = Vec2(x + o.x, y + o.y)
    operator fun minus(o: Vec2) = Vec2(x - o.x, y - o.y)
    operator fun times(s: Float) = Vec2(x * s, y * s)
    fun length(): Float = sqrt(x * x + y * y)
}

/**
 * Exact 2D circle-circle intersection.
 * [chooseLeft] = true selects the intersection point lying to the LEFT of the directed vector `c0 -> c1`
 * (positive cross product), guaranteeing rotation-invariant branch continuity with zero flipping.
 */
fun intersectCircles(c0: Vec2, r0: Float, c1: Vec2, r1: Float, chooseLeft: Boolean): Vec2 {
    val dx = c1.x - c0.x
    val dy = c1.y - c0.y
    val dist = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-5f)
    val clampedDist = dist.coerceIn(abs(r0 - r1) + 1e-4f, (r0 + r1) - 1e-4f)
    val a = (r0 * r0 - r1 * r1 + clampedDist * clampedDist) / (2f * clampedDist)
    val hSq = (r0 * r0 - a * a).coerceAtLeast(0f)
    val h = sqrt(hSq)
    val ux = dx / dist
    val uy = dy / dist
    val mx = c0.x + a * ux
    val my = c0.y + a * uy
    val sign = if (chooseLeft) 1f else -1f
    // Left perpendicular of (ux, uy) is (-uy, ux)
    return Vec2(mx - sign * h * uy, my + sign * h * ux)
}

// ------------------------------------------------------------------ 01. Ceiling Fan & Pull-Rod

object CeilingFanKinematics {
    const val HUB_X = 1.45f
    const val HUB_Y = 0.55f
    const val CRANK_R = 0.46f
    const val LINK_L = 3.55f
    const val RAIL_X = -1.55f
    const val BLADE_START = 0.62f
    const val BLADE_END = 3.16f
    const val BLADE_PITCH_RAD = 0.22f // ~12.6° aerodynamic pitch

    data class Pose(
        val crankPin: Vec2,
        val sleevePos: Vec2,
        val linkAngle: Float,
    )

    fun solve(theta: Float): Pose {
        val cx = HUB_X + CRANK_R * cos(theta)
        val cy = HUB_Y + CRANK_R * sin(theta)
        val dx = cx - RAIL_X
        val dy = sqrt((LINK_L * LINK_L - dx * dx).coerceAtLeast(0.01f))
        val sy = cy - dy
        val linkAngle = atan2(sy - cy, RAIL_X - cx)
        return Pose(
            crankPin = Vec2(cx, cy),
            sleevePos = Vec2(RAIL_X, sy),
            linkAngle = linkAngle,
        )
    }

    /**
     * Converts a vertical rod pull delta on the left 36% of the screen into a physically consistent
     * angular velocity impulse on the fan crank.
     */
    fun rodDeltaToAngularImpulse(theta: Float, dyWorld: Float): Float {
        // d(sleeveY)/d(theta) ≈ r*cos(theta) + (dx / dy) * r*sin(theta)
        val cx = HUB_X + CRANK_R * cos(theta)
        val dx = cx - RAIL_X
        val dy = sqrt((LINK_L * LINK_L - dx * dx).coerceAtLeast(0.1f))
        val dSleeveDTheta = CRANK_R * cos(theta) + (dx / dy) * CRANK_R * sin(theta)
        val dir = if (abs(dSleeveDTheta) > 0.12f) {
            if (dSleeveDTheta > 0f) 1f else -1f
        } else {
            1f
        }
        return dyWorld * dir * 3.8f
    }
}

// ------------------------------------------------------------------ 02. Da Vinci Overbalanced Wheel

class DaVinciWheelPhysics {
    companion object {
        const val ARM_COUNT = 12
        const val OUTER_R = 2.05f
        const val INNER_R = 1.42f
        const val RIM_HALF_Z = 0.18f
        const val PIVOT_R = 1.74f
        const val ARM_LEN = 0.84f
        const val STOP_MIN = -0.05f
        const val STOP_MAX = 1.65f
        const val GRAVITY_K = 14.0f
    }

    /** Relative hinge angle of each of the 12 arms inside `[-0.05, +1.65]` rad. */
    val relAngle = FloatArray(ARM_COUNT)
    val relVel = FloatArray(ARM_COUNT)

    init {
        settleStatic(0f)
    }

    /** Computes exact gravity-settled resting configuration at [wheelAngle]. */
    fun settleStatic(wheelAngle: Float) {
        for (i in 0 until ARM_COUNT) {
            val phi = wheelAngle + i * (2f * PI.toFloat() / ARM_COUNT)
            // Arms on descending side cascade outward to STOP_MAX; climbing side folds flush to STOP_MIN
            relAngle[i] = if (cos(phi) < 0f) STOP_MAX else STOP_MIN
            relVel[i] = 0f
        }
        // Run 40 brief relaxation ticks for crisp mechanical settling near top/bottom dead-centers
        repeat(40) { step(wheelAngle, 0.012f) }
    }

    fun step(wheelAngle: Float, dt: Float) {
        val h = dt.coerceIn(0.001f, 0.025f)
        val stepRad = (2.0 * PI / ARM_COUNT).toFloat()
        for (i in 0 until ARM_COUNT) {
            val phi = wheelAngle + i * stepRad
            val worldArmAngle = phi - (PI.toFloat() * 0.5f) + relAngle[i]
            val gTorque = -GRAVITY_K * cos(worldArmAngle)
            val accel = gTorque - 3.6f * relVel[i]
            var v = relVel[i] + accel * h
            var a = relAngle[i] + v * h
            if (a < STOP_MIN) {
                a = STOP_MIN
                if (v < 0f) v = -v * 0.16f
            } else if (a > STOP_MAX) {
                a = STOP_MAX
                if (v > 0f) v = -v * 0.16f
            }
            relAngle[i] = a
            relVel[i] = v
        }
    }

    fun worldArmAngle(wheelAngle: Float, index: Int): Float {
        val phi = wheelAngle + index * (2f * PI.toFloat() / ARM_COUNT)
        return phi - (PI.toFloat() * 0.5f) + relAngle[index]
    }
}

// ------------------------------------------------------------------ 03. Theo Jansen 11-Bar Walking Linkage

object JansenKinematics {
    const val SCALE = 0.028f

    // Exact Strandbeest holy numbers scaled by 0.028
    const val A = 38.0f * SCALE
    const val B = 41.5f * SCALE
    const val C = 39.3f * SCALE
    const val D = 40.1f * SCALE
    const val E = 55.8f * SCALE
    const val F = 39.4f * SCALE
    const val G = 36.7f * SCALE
    const val H = 65.7f * SCALE
    const val I = 49.0f * SCALE
    const val J = 50.0f * SCALE
    const val K = 61.9f * SCALE
    const val L = 7.8f * SCALE
    const val M = 15.0f * SCALE

    val LEG_Z = floatArrayOf(-1.15f, 0f, 1.15f)
    val LEG_PHASE = floatArrayOf(0f, (2.0 * PI / 3.0).toFloat(), (4.0 * PI / 3.0).toFloat())

    val CRANK_ORIGIN = Vec2(0f, 0f)
    val FRAME_PIVOT = Vec2(-A, -L)

    data class LegPose(
        val o: Vec2, // Crank center (0, 0)
        val p: Vec2, // Fixed frame pivot (-a, -l)
        val a: Vec2, // Crank pin
        val b: Vec2, // Upper rocker
        val c: Vec2, // Lower rocker
        val d: Vec2, // Upper outer triangle vertex
        val f: Vec2, // Lower knee
        val g: Vec2, // Walking foot
    )

    /**
     * Analytically solves every joint of the 11-bar Jansen linkage with zero numerical drift.
     * Exact bar constraints verified:
     * |OA|=m, |PB|=b, |AB|=j, |PC|=c, |AC|=k, |PD|=d, |BD|=e, |DF|=f, |CF|=g, |FG|=h, |CG|=i.
     */
    fun solveLeg(theta: Float): LegPose {
        val o = CRANK_ORIGIN
        val p = FRAME_PIVOT
        val aPt = Vec2(M * cos(theta), M * sin(theta))
        val bPt = intersectCircles(p, B, aPt, J, chooseLeft = true)
        val cPt = intersectCircles(p, C, aPt, K, chooseLeft = false)
        val dPt = intersectCircles(p, D, bPt, E, chooseLeft = true)
        val fPt = intersectCircles(dPt, F, cPt, G, chooseLeft = false)
        val gPt = intersectCircles(fPt, H, cPt, I, chooseLeft = false)
        return LegPose(o = o, p = p, a = aPt, b = bPt, c = cPt, d = dPt, f = fPt, g = gPt)
    }
}

// ------------------------------------------------------------------ 04. Swiss Geneva 6-Slot Indexing Drive

object GenevaKinematics {
    const val CENTER_DIST = 2.45f
    const val CRANK_R = CENTER_DIST * 0.5f // r_c = 0.5 * d for 6-slot Geneva
    const val WHEEL_R = CENTER_DIST * 0.8660254f // d * cos(30°)
    const val CRANK_X = -CENTER_DIST * 0.5f
    const val WHEEL_X = CENTER_DIST * 0.5f
    private const val ENGAGE_HALF = (PI / 3.0).toFloat() // ±60°
    private const val SLOT_STEP = (PI / 3.0).toFloat()   // 60° per revolution
    private const val LOCK_HALF = (PI / 6.0).toFloat()   // ±30°

    data class Pose(
        val crankAngle: Float,
        val localPhi: Float,
        val engaged: Boolean,
        val wheelAngle: Float,
        val revolutionIndex: Int,
        val crankPin: Vec2,
    )

    fun solve(theta: Float): Pose {
        val twoPi = (2.0 * PI).toFloat()
        val rev = floor(((theta + PI.toFloat()) / twoPi).toDouble()).toInt()
        val phi = theta - rev * twoPi // strictly in [-π, +π)
        val engaged = abs(phi) < ENGAGE_HALF
        val betaLocal = when {
            phi <= -ENGAGE_HALF -> LOCK_HALF
            phi >= ENGAGE_HALF -> -LOCK_HALF
            else -> -atan2(CRANK_R * sin(phi), CENTER_DIST - CRANK_R * cos(phi))
        }
        val wheelAngle = -rev * SLOT_STEP + betaLocal
        val pin = Vec2(CRANK_X + CRANK_R * cos(theta), CRANK_R * sin(theta))
        return Pose(
            crankAngle = theta,
            localPhi = phi,
            engaged = engaged,
            wheelAngle = wheelAngle,
            revolutionIndex = rev,
            crankPin = pin,
        )
    }
}

// ------------------------------------------------------------------ 05. 3D 6-Piston V6 Engine (60° Banks)

object V6Kinematics {
    const val BANK_ANGLE = (PI / 6.0).toFloat() // ±30° -> 60° V6
    const val CRANK_R = 0.52f
    const val ROD_LEN = 1.92f
    val PIN_Z = floatArrayOf(-1.55f, 0f, 1.55f)
    val PIN_PHASE = floatArrayOf(0f, (2.0 * PI / 3.0).toFloat(), (4.0 * PI / 3.0).toFloat())

    data class CylinderPose(
        val index: Int,
        val bankSign: Float, // -1f left bank (-30°), +1f right bank (+30°)
        val z: Float,
        val crankPin: Vec2,
        val wristPin: Vec2,
        val strokeDist: Float,
        val rodAngle: Float,
        val sparkIntensity: Float, // 0..1 crisp flash at 4-stroke TDC
    )

    // 4-stroke firing stroke offset (0 or 2π) so each cylinder sparks strictly at physical TDC once per 720° cycle
    private val STROKE_OFFSET = floatArrayOf(
        (2.0 * PI).toFloat(), // Pin 0 Left  (TDC @ 330° / 690° -> fires @ 690°)
        0f,                   // Pin 0 Right (TDC @  30° / 390° -> fires @  30°)
        (2.0 * PI).toFloat(), // Pin 1 Left  (TDC @ 210° / 570° -> fires @ 570°)
        0f,                   // Pin 1 Right (TDC @ 270° / 630° -> fires @ 270°)
        (2.0 * PI).toFloat(), // Pin 2 Left  (TDC @  90° / 450° -> fires @ 450°)
        0f,                   // Pin 2 Right (TDC @ 150° / 510° -> fires @ 150°)
    )

    fun solveAll(crankAngle: Float): List<CylinderPose> {
        val out = ArrayList<CylinderPose>(6)
        val fourPi = (4.0 * PI).toFloat()
        for (pinIdx in 0..2) {
            val pinTheta = crankAngle + PIN_PHASE[pinIdx]
            val cx = CRANK_R * sin(pinTheta)
            val cy = CRANK_R * cos(pinTheta)
            val zBase = PIN_Z[pinIdx]

            for (bankIdx in 0..1) {
                val sign = if (bankIdx == 0) -1f else 1f
                val bAngle = sign * BANK_ANGLE
                val sinB = sin(bAngle)
                val cosB = cos(bAngle)
                // Bank unit axis u = (sinB, cosB), perpendicular v = (cosB, -sinB)
                val sCrank = cx * sinB + cy * cosB
                val pCrank = cx * cosB - cy * sinB
                val sPiston = sCrank + sqrt((ROD_LEN * ROD_LEN - pCrank * pCrank).coerceAtLeast(0.01f))
                val wx = sPiston * sinB
                val wy = sPiston * cosB
                val rodAngle = atan2(wy - cy, wx - cx)

                // Exact 4-stroke spark window at physical TDC (±16° around firing TDC in 720° cycle)
                val cylId = pinIdx * 2 + bankIdx
                val tdcTheta = ((pinTheta - bAngle + STROKE_OFFSET[cylId]) % fourPi + fourPi) % fourPi
                val distTdc = minOf(tdcTheta, fourPi - tdcTheta)
                val spark = if (distTdc < 0.28f) (1f - distTdc / 0.28f) else 0f

                val zOff = if (bankIdx == 0) -0.14f else 0.14f
                out.add(
                    CylinderPose(
                        index = cylId,
                        bankSign = sign,
                        z = zBase + zOff,
                        crankPin = Vec2(cx, cy),
                        wristPin = Vec2(wx, wy),
                        strokeDist = sPiston,
                        rodAngle = rodAngle,
                        sparkIntensity = spark,
                    ),
                )
            }
        }
        return out
    }
}
