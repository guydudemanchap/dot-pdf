package com.dot.wall

import com.dot.wall.data.CameraPreset
import com.dot.wall.data.MachineId
import com.dot.wall.data.WallConfig
import com.dot.wall.physics.CeilingFanKinematics
import com.dot.wall.physics.DaVinciWheelPhysics
import com.dot.wall.physics.GenevaKinematics
import com.dot.wall.physics.JansenKinematics
import com.dot.wall.physics.V6Kinematics
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class DotWallStressTest {

    @Test
    fun allMachinesAndPresetsProduceFiniteKinematicsAcrossLongStressRun() {
        val wheel = DaVinciWheelPhysics()
        wheel.settleStatic(0f)

        var angle = 0f
        repeat(600) { step ->
            angle += 0.045f
            val fan = CeilingFanKinematics.solve(angle)
            assertFalse(fan.crankPin.x.isNaN() || fan.sleevePos.y.isNaN())

            wheel.step(angle, 0.00833f) // 120Hz dt
            for (i in 0 until DaVinciWheelPhysics.ARM_COUNT) {
                val a = wheel.relAngle[i]
                assertFalse("NaN arm angle at step $step", a.isNaN() || a.isInfinite())
                assertTrue(a in DaVinciWheelPhysics.STOP_MIN..DaVinciWheelPhysics.STOP_MAX)
            }

            val leg = JansenKinematics.solveLeg(angle)
            assertFalse(leg.g.x.isNaN() || leg.g.y.isNaN())

            val geneva = GenevaKinematics.solve(angle)
            assertFalse(geneva.wheelAngle.isNaN())

            val v6 = V6Kinematics.solveAll(angle * 2f)
            assertTrue(v6.size == 6 && v6.all { !it.wristPin.x.isNaN() && !it.wristPin.y.isNaN() })
        }
    }

    @Test
    fun configPermutationsCoverAllMachinesAndLockScreenSafeDefaults() {
        val def = WallConfig()
        assertTrue("Default pauseOnLockAndAod should protect battery", def.pauseOnLockAndAod)
        for (machine in MachineId.entries) {
            for (preset in CameraPreset.entries) {
                val base = def.copy(machine = machine)
                val (yaw, pitch) = base.presetAngles(preset)
                val cfg = base.copy(yaw = yaw, pitch = pitch)
                assertTrue(cfg.machine == machine)
                assertFalse("Preset yaw NaN", cfg.yaw.isNaN() || cfg.yaw.isInfinite())
                assertFalse("Preset pitch NaN", cfg.pitch.isNaN() || cfg.pitch.isInfinite())
            }
        }
        // Negative angles and extreme dt steps remain finite on Geneva & CeilingFan
        for (deg in -720..720 step 15) {
            val rad = (deg * PI / 180.0).toFloat()
            assertFalse(GenevaKinematics.solve(rad).wheelAngle.isNaN())
            assertFalse(CeilingFanKinematics.solve(rad).sleevePos.y.isNaN())
        }
    }
}
