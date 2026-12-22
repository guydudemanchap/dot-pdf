package com.dot.wall.gl

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin 3D solid + hard-edge crease geometry container.
 * - [triVerts]: Unindexed triangle positions (3 floats × 3 verts per tri) for Pass 1 `#000000` hidden-line occlusion.
 * - [edgeVerts]: Unindexed line segments (3 floats × 2 verts per edge) extracted via dihedral crease threshold (`24°`) for Pass 2 `#FFFFFF` / `#D71921` vector lines.
 */
class MeshData(
    val triVerts: FloatArray,
    val edgeVerts: FloatArray,
)

/**
 * Procedural Swiss industrial 3D mesh generator with automatic crease-angle edge extraction (`24°` default).
 * Runs once on GL context creation so runtime rendering performs zero heap allocations.
 */
object MeshBuilder {
    private const val DEFAULT_CREASE_DEG = 24f

    private data class V3(val x: Float, val y: Float, val z: Float) {
        operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
        fun cross(o: V3) = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
        fun dot(o: V3) = x * o.x + y * o.y + z * o.z
        fun norm(): V3 {
            val l = sqrt(x * x + y * y + z * z)
            return if (l > 1e-7f) V3(x / l, y / l, z / l) else V3(0f, 0f, 1f)
        }
    }

    private data class VKey(val xi: Int, val yi: Int, val zi: Int)
    private data class EdgeKey(val a: VKey, val b: VKey)

    private fun keyOf(v: V3): VKey = VKey(
        (v.x * 2000f).roundToInt(),
        (v.y * 2000f).roundToInt(),
        (v.z * 2000f).roundToInt(),
    )

    private fun orderedEdge(a: VKey, b: VKey): EdgeKey {
        val cmp = when {
            a.xi != b.xi -> a.xi - b.xi
            a.yi != b.yi -> a.yi - b.yi
            else -> a.zi - b.zi
        }
        return if (cmp <= 0) EdgeKey(a, b) else EdgeKey(b, a)
    }

    private class Accumulator {
        val tris = ArrayList<Triple<V3, V3, V3>>()
        val explicitEdges = ArrayList<Pair<V3, V3>>()

        fun tri(a: V3, b: V3, c: V3) {
            tris.add(Triple(a, b, c))
        }

        fun quad(a: V3, b: V3, c: V3, d: V3) {
            tris.add(Triple(a, b, c))
            tris.add(Triple(a, c, d))
        }

        fun line(a: V3, b: V3) {
            explicitEdges.add(a to b)
        }

        fun build(creaseDeg: Float = DEFAULT_CREASE_DEG): MeshData {
            val cosThresh = cos(Math.toRadians(creaseDeg.toDouble())).toFloat()
            val triOut = FloatArray(tris.size * 9)
            val edgeMap = HashMap<EdgeKey, MutableList<Pair<V3, Pair<V3, V3>>>>(tris.size * 2)

            var ti = 0
            for ((a, b, c) in tris) {
                triOut[ti++] = a.x; triOut[ti++] = a.y; triOut[ti++] = a.z
                triOut[ti++] = b.x; triOut[ti++] = b.y; triOut[ti++] = b.z
                triOut[ti++] = c.x; triOut[ti++] = c.y; triOut[ti++] = c.z
                val n = (b - a).cross(c - a).norm()
                val verts = arrayOf(a, b, c)
                for (e in 0..2) {
                    val v0 = verts[e]
                    val v1 = verts[(e + 1) % 3]
                    val ek = orderedEdge(keyOf(v0), keyOf(v1))
                    edgeMap.getOrPut(ek) { ArrayList(2) }.add(n to (v0 to v1))
                }
            }

            val edges = ArrayList<Pair<V3, V3>>(edgeMap.size / 2 + explicitEdges.size)
            for ((_, faces) in edgeMap) {
                if (faces.size == 1) {
                    edges.add(faces[0].second)
                } else {
                    val n0 = faces[0].first
                    var isHard = false
                    for (k in 1 until faces.size) {
                        if (n0.dot(faces[k].first) < cosThresh) {
                            isHard = true
                            break
                        }
                    }
                    if (isHard) edges.add(faces[0].second)
                }
            }
            edges.addAll(explicitEdges)

            val edgeOut = FloatArray(edges.size * 6)
            var ei = 0
            for ((p0, p1) in edges) {
                edgeOut[ei++] = p0.x; edgeOut[ei++] = p0.y; edgeOut[ei++] = p0.z
                edgeOut[ei++] = p1.x; edgeOut[ei++] = p1.y; edgeOut[ei++] = p1.z
            }
            return MeshData(triOut, edgeOut)
        }
    }

    /** Centered solid box (`sx × sy × sz`). */
    fun box(sx: Float, sy: Float, sz: Float): MeshData {
        val hx = sx * 0.5f; val hy = sy * 0.5f; val hz = sz * 0.5f
        val acc = Accumulator()
        val p000 = V3(-hx, -hy, -hz); val p100 = V3(hx, -hy, -hz)
        val p110 = V3(hx, hy, -hz); val p010 = V3(-hx, hy, -hz)
        val p001 = V3(-hx, -hy, hz); val p101 = V3(hx, -hy, hz)
        val p111 = V3(hx, hy, hz); val p011 = V3(-hx, hy, hz)
        acc.quad(p001, p101, p111, p011) // +Z
        acc.quad(p100, p000, p010, p110) // -Z
        acc.quad(p011, p111, p110, p010) // +Y
        acc.quad(p000, p100, p101, p001) // -Y
        acc.quad(p101, p100, p110, p111) // +X
        acc.quad(p000, p001, p011, p010) // -X
        return acc.build()
    }

    /** Centered cylinder along axis `'X'`, `'Y'`, or `'Z'`, optionally open-ended (e.g. cylinder sleeves). */
    fun cylinder(
        radius: Float,
        length: Float,
        segments: Int = 24,
        axis: Char = 'Z',
        capped: Boolean = true,
        addAxialGuides: Int = 0,
    ): MeshData {
        val acc = Accumulator()
        val hl = length * 0.5f
        fun pt(ang: Float, along: Float): V3 {
            val c = radius * cos(ang)
            val s = radius * sin(ang)
            return when (axis) {
                'X' -> V3(along, c, s)
                'Y' -> V3(c, along, s)
                else -> V3(c, s, along)
            }
        }
        val cNeg = when (axis) { 'X' -> V3(-hl, 0f, 0f); 'Y' -> V3(0f, -hl, 0f); else -> V3(0f, 0f, -hl) }
        val cPos = when (axis) { 'X' -> V3(hl, 0f, 0f); 'Y' -> V3(0f, hl, 0f); else -> V3(0f, 0f, hl) }
        val step = (2.0 * PI / segments).toFloat()
        for (i in 0 until segments) {
            val a0 = i * step
            val a1 = ((i + 1) % segments) * step
            val b0 = pt(a0, -hl); val b1 = pt(a1, -hl)
            val t0 = pt(a0, hl); val t1 = pt(a1, hl)
            acc.quad(b0, b1, t1, t0)
            if (capped) {
                acc.tri(cPos, t0, t1)
                acc.tri(cNeg, b1, b0)
            }
        }
        if (addAxialGuides > 0) {
            val gStep = (2.0 * PI / addAxialGuides).toFloat()
            for (k in 0 until addAxialGuides) {
                acc.line(pt(k * gStep, -hl), pt(k * gStep, hl))
            }
        }
        return acc.build()
    }

    /** Hollow extruded ring / annulus centered in XY plane with thickness [depth] along Z. */
    fun hollowRing(outerR: Float, innerR: Float, depth: Float, segments: Int = 36): MeshData {
        val acc = Accumulator()
        val hz = depth * 0.5f
        val step = (2.0 * PI / segments).toFloat()
        for (i in 0 until segments) {
            val a0 = i * step
            val a1 = ((i + 1) % segments) * step
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)
            val of0 = V3(outerR * c0, outerR * s0, hz); val of1 = V3(outerR * c1, outerR * s1, hz)
            val ob0 = V3(outerR * c0, outerR * s0, -hz); val ob1 = V3(outerR * c1, outerR * s1, -hz)
            val if0 = V3(innerR * c0, innerR * s0, hz); val if1 = V3(innerR * c1, innerR * s1, hz)
            val ib0 = V3(innerR * c0, innerR * s0, -hz); val ib1 = V3(innerR * c1, innerR * s1, -hz)
            acc.quad(if0, of0, of1, if1) // front
            acc.quad(ob0, ib0, ib1, ob1) // back
            acc.quad(ob0, ob1, of1, of0) // outer wall
            acc.quad(if0, if1, ib1, ib0) // inner wall
        }
        return acc.build()
    }

    /** Clean torus in XY plane (used for V6 spark rings and motor accent rings). */
    fun torus(majorR: Float, minorR: Float, majorSeg: Int = 28, minorSeg: Int = 8): MeshData {
        val acc = Accumulator()
        val dU = (2.0 * PI / majorSeg).toFloat()
        val dV = (2.0 * PI / minorSeg).toFloat()
        fun pt(u: Float, v: Float): V3 {
            val rr = majorR + minorR * cos(v)
            return V3(rr * cos(u), rr * sin(u), minorR * sin(v))
        }
        for (i in 0 until majorSeg) {
            val u0 = i * dU; val u1 = ((i + 1) % majorSeg) * dU
            for (j in 0 until minorSeg) {
                val v0 = j * dV; val v1 = ((j + 1) % minorSeg) * dV
                acc.quad(pt(u0, v0), pt(u1, v0), pt(u1, v1), pt(u0, v1))
            }
            // Crisp centerline ring edge
            acc.line(V3(majorR * cos(u0), majorR * sin(u0), 0f), V3(majorR * cos(u1), majorR * sin(u1), 0f))
        }
        return acc.build(creaseDeg = 40f)
    }

    /** Crisp low-poly architectural sphere (pins, Jansen foot tips). */
    fun sphere(radius: Float, latSeg: Int = 10, lonSeg: Int = 16): MeshData {
        val acc = Accumulator()
        fun pt(lat: Int, lon: Int): V3 {
            val phi = (-PI * 0.5 + PI * lat / latSeg).toFloat()
            val th = (2.0 * PI * lon / lonSeg).toFloat()
            val cp = cos(phi)
            return V3(radius * cp * cos(th), radius * sin(phi), radius * cp * sin(th))
        }
        for (lat in 0 until latSeg) {
            for (lon in 0 until lonSeg) {
                val a = pt(lat, lon)
                val b = pt(lat, (lon + 1) % lonSeg)
                val c = pt(lat + 1, (lon + 1) % lonSeg)
                val d = pt(lat + 1, lon)
                if (lat > 0) acc.tri(a, b, c)
                if (lat < latSeg - 1) acc.tri(a, c, d)
            }
        }
        // Clean equatorial & meridian crisp vector rings
        for (lon in 0 until lonSeg) {
            val th0 = (2.0 * PI * lon / lonSeg).toFloat()
            val th1 = (2.0 * PI * ((lon + 1) % lonSeg) / lonSeg).toFloat()
            acc.line(V3(radius * cos(th0), radius * sin(th0), 0f), V3(radius * cos(th1), radius * sin(th1), 0f))
            acc.line(V3(radius * cos(th0), 0f, radius * sin(th0)), V3(radius * cos(th1), 0f, radius * sin(th1)))
        }
        return acc.build(creaseDeg = 60f)
    }

    /** Extruded 2D polygon along Z (`-depth/2 .. +depth/2`) with crisp front/back/side hard edges. */
    fun extrudedPolygon(points2d: List<Pair<Float, Float>>, depth: Float): MeshData {
        val acc = Accumulator()
        val hz = depth * 0.5f
        val n = points2d.size
        // Compute centroid for fan triangulation (exact for star-shaped polygons like Geneva cross & counterweights)
        var cx = 0f; var cy = 0f
        for ((x, y) in points2d) { cx += x; cy += y }
        cx /= n; cy /= n
        val cFront = V3(cx, cy, hz)
        val cBack = V3(cx, cy, -hz)

        for (i in 0 until n) {
            val (x0, y0) = points2d[i]
            val (x1, y1) = points2d[(i + 1) % n]
            val f0 = V3(x0, y0, hz); val f1 = V3(x1, y1, hz)
            val b0 = V3(x0, y0, -hz); val b1 = V3(x1, y1, -hz)
            acc.tri(cFront, f0, f1)
            acc.tri(cBack, b1, b0)
            acc.quad(b0, b1, f1, f0)
        }
        return acc.build(creaseDeg = 22f)
    }

    /**
     * 01 · Extruded tapered airfoil blade for the 3D Side Ceiling Fan (`rStart=0.62 -> rEnd=3.16`, pitched `0.22 rad`).
     */
    fun ceilingFanBlade(
        rStart: Float,
        rEnd: Float,
        rootChord: Float = 0.24f,
        tipChord: Float = 0.44f,
        thickness: Float = 0.045f,
        pitchRad: Float = 0.22f,
    ): MeshData {
        val acc = Accumulator()
        val cp = cos(pitchRad)
        val sp = sin(pitchRad)
        fun section(r: Float, chord: Float, thick: Float): List<V3> {
            val hc = chord * 0.5f
            val ht = thick * 0.5f
            // 6-point sleek faceted airfoil cross section in YZ, rotated by pitchRad
            val pts = listOf(
                -hc to 0f,
                -hc * 0.45f to ht,
                hc * 0.55f to ht * 0.75f,
                hc to 0f,
                hc * 0.55f to -ht * 0.75f,
                -hc * 0.45f to -ht,
            )
            return pts.map { (y, z) ->
                V3(r, y * cp - z * sp, y * sp + z * cp)
            }
        }

        val stations = 5
        val rings = List(stations) { s ->
            val u = s / (stations - 1f)
            val r = rStart + (rEnd - rStart) * u
            // Gentle aerodynamic taper widening toward mid-outer blade then tapering cleanly at tip
            val chord = rootChord + (tipChord - rootChord) * sin(u * PI * 0.78).toFloat()
            val th = thickness * (1f - 0.35f * u)
            section(r, chord, th)
        }
        val m = rings[0].size
        for (s in 0 until stations - 1) {
            val r0 = rings[s]; val r1 = rings[s + 1]
            for (i in 0 until m) {
                val j = (i + 1) % m
                acc.quad(r0[i], r1[i], r1[j], r0[j])
            }
        }
        // Cap root & tip
        val root = rings.first(); val tip = rings.last()
        for (i in 1 until m - 1) {
            acc.tri(root[0], root[i + 1], root[i])
            acc.tri(tip[0], tip[i], tip[i + 1])
        }
        return acc.build(creaseDeg = 22f)
    }

    /** Thin `#D71921` aerodynamic spine rib running along the ceiling fan blade centerline. */
    fun bladeSpineRib(rStart: Float, rEnd: Float, pitchRad: Float = 0.22f): MeshData {
        val acc = Accumulator()
        val zOff = 0.030f * cos(pitchRad)
        val yOff = -0.030f * sin(pitchRad)
        val a = V3(rStart + 0.08f, yOff, zOff)
        val b = V3(rEnd - 0.14f, yOff, zOff)
        val c = V3(rStart + 0.08f, -yOff, -zOff)
        val d = V3(rEnd - 0.14f, -yOff, -zOff)
        acc.line(a, b)
        acc.line(c, d)
        return acc.build()
    }

    /**
     * 04 · Authentic 6-slot Swiss Maltese Geneva Wheel (`radius`, `depth`, 6 radial drive slots + 6 concave locking arcs).
     */
    fun genevaWheel6Slot(
        radius: Float,
        depth: Float = 0.22f,
        slotInnerR: Float = radius * 0.44f,
        slotHalfWidth: Float = 0.12f,
    ): MeshData {
        val pts = ArrayList<Pair<Float, Float>>()
        val slots = 6
        val sector = (2.0 * PI / slots).toFloat()
        val halfSlotAng = kotlin.math.asin((slotHalfWidth / radius).coerceIn(0.02f, 0.25f))
        val halfInnerAng = kotlin.math.asin((slotHalfWidth / slotInnerR).coerceIn(0.04f, 0.45f))

        for (i in 0 until slots) {
            val base = i * sector
            // 1. Enter radial slot on right edge, go inward to rounded slot base, return out left edge
            pts.add(radius * cos(base - halfSlotAng) to radius * sin(base - halfSlotAng))
            pts.add(slotInnerR * cos(base - halfInnerAng) to slotInnerR * sin(base - halfInnerAng))
            pts.add((slotInnerR - 0.05f) * cos(base) to (slotInnerR - 0.05f) * sin(base))
            pts.add(slotInnerR * cos(base + halfInnerAng) to slotInnerR * sin(base + halfInnerAng))
            pts.add(radius * cos(base + halfSlotAng) to radius * sin(base + halfSlotAng))

            // 2. Concave locking scallop between slot i and slot i+1
            val aStart = base + halfSlotAng + 0.07f
            val aEnd = (i + 1) * sector - halfSlotAng - 0.07f
            val steps = 5
            for (k in 0..steps) {
                val u = k / steps.toFloat()
                val ang = aStart + (aEnd - aStart) * u
                // Slight concave Maltese dip at midpoint (u = 0.5)
                val dip = sin(u * PI).toFloat() * (radius * 0.12f)
                val r = radius - dip
                pts.add(r * cos(ang) to r * sin(ang))
            }
        }
        return extrudedPolygon(pts, depth)
    }

    /** 05 · Semicircular V6 crank counterweight web centered at crank axis, bulging opposite crankpin (`-Y`). */
    fun crankCounterweight(radius: Float = 0.72f, depth: Float = 0.14f): MeshData {
        val pts = ArrayList<Pair<Float, Float>>()
        // Counterweight fan spanning -155° to -25° (opposite +Y crankpin) + tapered neck toward +Y
        pts.add(-0.18f to 0.28f)
        pts.add(0.18f to 0.28f)
        val steps = 12
        val a0 = (-22.0 * PI / 180.0).toFloat()
        val a1 = (-158.0 * PI / 180.0).toFloat()
        for (k in 0..steps) {
            val ang = a0 + (a1 - a0) * (k / steps.toFloat())
            pts.add(radius * cos(ang) to radius * sin(ang))
        }
        return extrudedPolygon(pts, depth)
    }

    /** Architectural structural link bar spanning from `x = 0` to `x = length`. */
    fun linkBar(length: Float, width: Float, thickness: Float): MeshData {
        val hw = width * 0.5f
        val pts = listOf(
            0f to -hw,
            length to -hw,
            length to hw,
            0f to hw,
        )
        return extrudedPolygon(pts, thickness)
    }

    /** Pure wireframe-only 3D grid / line helper (used for minimal architectural guide lines). */
    fun lineSegment(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float): MeshData =
        MeshData(FloatArray(0), floatArrayOf(x0, y0, z0, x1, y1, z1))
}
