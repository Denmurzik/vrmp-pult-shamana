package ru.nsu.vrmp.shaman.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.math.Vec3
import kotlin.math.PI

class ImuTelemetryEngineTest {

    private companion object {
        const val MS = 1_000_000L
    }

    @Test
    fun `processes raw sensor samples into synchronized buffer and rate snapshot`() {
        val engine = ImuTelemetryEngine()
        val availability = ImuSensorAvailability(
            hasLinearAcceleration = true,
            hasGyroscope = true,
            hasGameRotationVector = true,
        )

        for (i in 0..50) {
            val tAcc = i * 20L * MS // 50 Hz
            engine.onGyroscope(tAcc, Vec3(0.0, 0.0, 1.5))
            engine.onGyroscope(tAcc + 10L * MS, Vec3(0.0, 0.0, 2.5)) // 100 Hz gyro
            engine.onRotation(tAcc, Quat.IDENTITY)
            engine.onLinearAcceleration(tAcc, Vec3(0.0, i.toDouble(), 0.0))
        }

        val snap = engine.snapshot(
            referenceNanos = 1_000L * MS,
            availability = availability,
            samplingRate = ImuSamplingRate.GAME,
            isListening = true,
        )

        assertEquals(51, snap.frames.size)
        assertEquals(1.5, snap.frames.last().gyro.z, 1e-6)
        assertEquals(50.0, snap.rates.syncedHz!!, 1e-6)
        assertEquals(50.0, snap.rates.linearAccHz!!, 1e-6)
        assertEquals(100.0, snap.rates.gyroHz!!, 0.5)
        assertEquals(50.0, snap.rates.rotationHz!!, 1e-6)
        assertEquals(51L, snap.rates.syncedFrameCount)
        assertEquals(50.0, snap.frames.last().linAcc.y, 1e-6)
    }

    @Test
    fun `interpolating a delayed frame preserves the latest raw rotation for calibration`() {
        val engine = ImuTelemetryEngine()
        val latestRotation = Quat.fromAxisAngle(Vec3.UNIT_Z, PI)
        engine.onRotation(100L * MS, Quat.IDENTITY)
        engine.onRotation(140L * MS, latestRotation)
        engine.onGyroscope(100L * MS, Vec3.ZERO)
        engine.onGyroscope(140L * MS, Vec3.ZERO)

        val frame = engine.onLinearAcceleration(120L * MS, Vec3.ZERO).single()

        assertEquals(0.7071067812, frame.rotation.z, 1e-9)
        assertEquals(latestRotation, engine.currentRotation())
    }

    @Test
    fun `ignores duplicate and out of order timestamps for current rotation`() {
        val engine = ImuTelemetryEngine()
        val latestRotation = Quat.fromAxisAngle(Vec3.UNIT_Z, PI)
        engine.onRotation(140L * MS, latestRotation)

        engine.onRotation(140L * MS, Quat.IDENTITY)
        assertEquals(latestRotation, engine.currentRotation())

        engine.onRotation(130L * MS, Quat.IDENTITY)
        assertEquals(latestRotation, engine.currentRotation())
    }

    @Test
    fun `reset clears signal buffer, synchronizer, and rate counters`() {
        val engine = ImuTelemetryEngine()
        val availability = ImuSensorAvailability(true, true, true)
        engine.onGyroscope(10L * MS, Vec3.UNIT_Z)
        val rotation = Quat.fromAxisAngle(Vec3.UNIT_Z, PI)
        engine.onRotation(10L * MS, rotation)
        engine.onLinearAcceleration(10L * MS, Vec3.UNIT_Y)

        engine.reset()

        val snap = engine.snapshot(
            referenceNanos = 10L * MS,
            availability = availability,
            samplingRate = ImuSamplingRate.GAME,
            isListening = false,
        )
        assertTrue(snap.frames.isEmpty())
        assertEquals(0L, snap.rates.syncedFrameCount)
        assertEquals(0L, snap.rates.linearAccCount)
        assertEquals(Quat.IDENTITY, engine.currentRotation())

        engine.onRotation(5L * MS, rotation)
        assertEquals(rotation, engine.currentRotation())
    }
}
