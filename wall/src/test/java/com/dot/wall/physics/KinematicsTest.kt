package com.dot.wall.physics

import com.dot.wall.data.CameraPreset
import com.dot.wall.data.MachineId
import com.dot.wall.data.WallConfig
import com.dot.wall.gl.MeshBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class KinematicsTest {

    @Test
    fun ceilingFan_maintainsExactCrankAndLinkLengths() {
        for (deg in 0 until 360 step 5) {
            val theta = (deg * PI / 180.0).toFloat()
            val pose = CeilingFanKinematics.solve(theta)
            val hub = Vec2(CeilingFanKinematics.HUB_X, CeilingFanKinematics.HUB_Y)
            val rCrank = (pose.crankPin - hub).length()
            val lLink = (pose.sleevePos - pose.crankPin).length()
            assertEquals("Crank radius at $deg deg", CeilingFanKinematics.CRANK_R, rCrank, 1e-3f)
            assertEquals("Connecting link at $deg deg", CeilingFanKinematics.LINK_L, lLink, 1e-3f)
            assertEquals("Sleeve locked to left guide rail", CeilingFanKinematics.RAIL_X, pose.sleevePos.x, 1e-4f)
        }
    }

    @Test
    fun daVinciWheel_respectsHardStopsAndCascadesOutwardOnDescendingSide() {
        val wheel = DaVinciWheelPhysics()
        wheel.settleStatic(0f)
        for (i in 0 until DaVinciWheelPhysics.ARM_COUNT) {
            assertTrue(
                "Arm $i below STOP_MIN",
                wheel.relAngle[i] >= DaVinciWheelPhysics.STOP_MIN - 1e-4f,
            )
            assertTrue(
                "Arm $i above STOP_MAX",
                wheel.relAngle[i] <= DaVinciWheelPhysics.STOP_MAX + 1e-4f,
            )
        }
        // Step through a full rotation and confirm hard stops never violate
        var angle = 0f
        repeat(400) {
            angle += 0.03f
            wheel.step(angle, 0.016f)
            for (i in 0 until DaVinciWheelPhysics.ARM_COUNT) {
                assertTrue(wheel.relAngle[i] in DaVinciWheelPhysics.STOP_MIN..DaVinciWheelPhysics.STOP_MAX)
            }
        }
        // After static settle at 0, descending-side arm (index 6 -> phi = PI, cos(phi) = -1) opens wider than climbing arm (index 0 -> phi = 0)
        wheel.settleStatic(0f)
        assertTrue(
            "Descending side arm should extend further than climbing side arm",
            wheel.relAngle[6] > wheel.relAngle[0] + 0.5f,
        )
    }

    @Test
    fun theoJansen_maintainsAll11ExactBarLengthsAcrossFullRotation() {
        for (deg in 0 until 360 step 3) {
            val theta = (deg * PI / 180.0).toFloat()
            val leg = JansenKinematics.solveLeg(theta)
            assertEquals("|OA|=m", JansenKinematics.M, (leg.a - leg.o).length(), 1e-3f)
            assertEquals("|PB|=b", JansenKinematics.B, (leg.b - leg.p).length(), 1e-3f)
            assertEquals("|AB|=j", JansenKinematics.J, (leg.b - leg.a).length(), 1e-3f)
            assertEquals("|PC|=c", JansenKinematics.C, (leg.c - leg.p).length(), 1e-3f)
            assertEquals("|AC|=k", JansenKinematics.K, (leg.c - leg.a).length(), 1e-3f)
            assertEquals("|PD|=d", JansenKinematics.D, (leg.d - leg.p).length(), 1e-3f)
            assertEquals("|BD|=e", JansenKinematics.E, (leg.d - leg.b).length(), 1e-3f)
            assertEquals("|DF|=f", JansenKinematics.F, (leg.f - leg.d).length(), 1e-3f)
            assertEquals("|CF|=g", JansenKinematics.G, (leg.f - leg.c).length(), 1e-3f)
            assertEquals("|FG|=h", JansenKinematics.H, (leg.g - leg.f).length(), 1e-3f)
            assertEquals("|CG|=i", JansenKinematics.I, (leg.g - leg.c).length(), 1e-3f)
            assertTrue("Foot g must sit below frame pivot p at $deg deg", leg.g.y < leg.p.y)
        }
    }

    @Test
    fun genevaDrive_locksOutside60DegAndAdvancesExactly60DegPerRevolution() {
        val p0 = GenevaKinematics.solve(0f)
        assertTrue(p0.engaged)
        assertEquals(0f, p0.wheelAngle, 1e-4f)

        // Outside ±60° (e.g., 90° and 150°), wheel must be dead-locked at -30° (-π/6)
        val p90 = GenevaKinematics.solve((PI / 2.0).toFloat())
        val p150 = GenevaKinematics.solve((5.0 * PI / 6.0).toFloat())
        assertFalse(p90.engaged)
        assertFalse(p150.engaged)
        assertEquals((-PI / 6.0).toFloat(), p90.wheelAngle, 1e-4f)
        assertEquals(p90.wheelAngle, p150.wheelAngle, 1e-5f)

        // Continuity across ±π wrap
        val justBeforePi = GenevaKinematics.solve((PI - 1e-4).toFloat())
        val justAfterPi = GenevaKinematics.solve((PI + 1e-4).toFloat())
        assertEquals("Wheel angle must stay continuous across ±π", justBeforePi.wheelAngle, justAfterPi.wheelAngle, 1e-3f)

        // Exact 60° (π/3) index advance per full 360° revolution
        val pOneRev = GenevaKinematics.solve((2.0 * PI).toFloat())
        assertEquals((-PI / 3.0).toFloat(), pOneRev.wheelAngle, 1e-4f)
    }

    @Test
    fun v6Engine_maintainsRodAndCrankLengthsAndSparksOnlyAtPhysicalTdc() {
        val maxTdc = V6Kinematics.CRANK_R + V6Kinematics.ROD_LEN
        val sparksSeen = BooleanArray(6)

        for (deg in 0 until 720 step 2) {
            val theta = (deg * PI / 180.0).toFloat()
            val cyls = V6Kinematics.solveAll(theta)
            assertEquals(6, cyls.size)
            for (c in cyls) {
                assertEquals("Crankpin radius", V6Kinematics.CRANK_R, c.crankPin.length(), 1e-3f)
                assertEquals("Connecting rod length", V6Kinematics.ROD_LEN, (c.wristPin - c.crankPin).length(), 1e-3f)
                if (c.sparkIntensity > 0.9f) {
                    sparksSeen[c.index] = true
                    // Peak spark must occur right at physical TDC!
                    assertEquals("Spark must align with physical TDC", maxTdc, c.strokeDist, 0.03f)
                }
            }
        }
        assertTrue("All 6 cylinders must fire once per 720-deg cycle", sparksSeen.all { it })
    }

    @Test
    fun meshBuilder_generatesSolidOccludersAndHardCreaseEdges() {
        val meshes = listOf(
            MeshBuilder.box(1f, 1f, 1f),
            MeshBuilder.ceilingFanBlade(CeilingFanKinematics.BLADE_START, CeilingFanKinematics.BLADE_END),
            MeshBuilder.genevaWheel6Slot(2.1f, 0.2f),
            MeshBuilder.crankCounterweight(0.5f, 0.12f),
            MeshBuilder.hollowRing(1.0f, 0.8f, 0.1f, 24),
            MeshBuilder.torus(0.5f, 0.05f, 24, 10),
        )
        for (m in meshes) {
            assertTrue("Occluder triangles must be non-empty", m.triVerts.isNotEmpty())
            assertEquals("Triangles must be multiples of 9 floats (3 verts)", 0, m.triVerts.size % 9)
            assertTrue("Crease edges must be non-empty", m.edgeVerts.isNotEmpty())
            assertEquals("Edges must be multiples of 6 floats (2 verts)", 0, m.edgeVerts.size % 6)
        }
    }

    @Test
    fun wallConfig_defaultsAndHeroPresetsMatchSpecification() {
        val cfg = WallConfig()
        assertEquals(MachineId.CEILING_FAN, cfg.machine)
        assertEquals(78, cfg.scalePct)
        assertTrue(cfg.dotGridEnabled)
        assertEquals(12, cfg.dotOpacityPct)
        assertEquals(5, MachineId.entries.size)
        val (heroYaw, heroPitch) = cfg.presetAngles(CameraPreset.HERO)
        assertEquals(-0.34f, heroYaw, 1e-4f)
        assertEquals(0.22f, heroPitch, 1e-4f)
    }

    @Test
    fun portraitFraming_keepsDaVinciGenevaAndFanRailInsidePhone4aFrustum() {
        val aspect = 1224f / 2720f // Nothing Phone (4a) exact aspect = 0.45
        val defaultScale = 0.78f

        // 02 Da Vinci Wheel: outer extended hammer radius = PIVOT_R (1.74) + ARM_LEN (0.84) = 2.58
        val dvCam = com.dot.wall.gl.DotWallRenderer.computeCameraDistance(MachineId.DA_VINCI_WHEEL, aspect)
        val dvHalfW = com.dot.wall.gl.DotWallRenderer.visibleHalfWidthAtOrigin(dvCam, aspect)
        val dvMaxX = (DaVinciWheelPhysics.PIVOT_R + DaVinciWheelPhysics.ARM_LEN) * defaultScale
        assertTrue(
            "Da Vinci Wheel ($dvMaxX) must sit cleanly inside portrait frustum ($dvHalfW)",
            dvHalfW > dvMaxX + 0.35f,
        )

        // 04 Swiss Geneva Drive: right edge = WHEEL_X (1.225) + WHEEL_R (2.122) = 3.347
        val gvCam = com.dot.wall.gl.DotWallRenderer.computeCameraDistance(MachineId.GENEVA_DRIVE, aspect)
        val gvHalfW = com.dot.wall.gl.DotWallRenderer.visibleHalfWidthAtOrigin(gvCam, aspect)
        val gvMaxX = (GenevaKinematics.WHEEL_X + GenevaKinematics.WHEEL_R) * defaultScale
        assertTrue(
            "Swiss Geneva Drive ($gvMaxX) must sit cleanly inside portrait frustum ($gvHalfW)",
            gvHalfW > gvMaxX + 0.30f,
        )

        // 01 Ceiling Fan: left pull-rod rail (-1.55) comfortably inside left margin while hub stays right-mounted
        val fanCam = com.dot.wall.gl.DotWallRenderer.computeCameraDistance(MachineId.CEILING_FAN, aspect)
        val fanHalfW = com.dot.wall.gl.DotWallRenderer.visibleHalfWidthAtOrigin(fanCam, aspect)
        val fanRailX = abs(CeilingFanKinematics.RAIL_X) * defaultScale
        assertTrue(
            "Ceiling Fan left pull-rod ($fanRailX) must sit well inside portrait frustum ($fanHalfW)",
            fanHalfW > fanRailX + 0.75f,
        )

        // Square/landscape preview keeps base camera distance unchanged
        assertEquals(
            com.dot.wall.gl.DotWallRenderer.BASE_CAM_DIST,
            com.dot.wall.gl.DotWallRenderer.computeCameraDistance(MachineId.DA_VINCI_WHEEL, 1.0f),
            1e-4f,
        )
    }
}
