package ru.nsu.vrmp.shaman.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.math.Vec3
import kotlin.math.PI

class SensorsControllerTest {

    private companion object {
        const val MS = 1_000_000L
    }

    private class FakeImuStream(
        private val availability: ImuSensorAvailability = ImuSensorAvailability(true, true, true),
    ) : ImuStream {
        private val engine = ImuTelemetryEngine()
        override var samplingRate: ImuSamplingRate = ImuSamplingRate.GAME
            private set
        var listening: Boolean = false
            private set
        var startCalls = 0
        var stopCalls = 0

        override fun availability(): ImuSensorAvailability = availability

        override fun start() {
            listening = true
            startCalls += 1
        }

        override fun stop() {
            listening = false
            stopCalls += 1
        }

        override fun setSamplingRate(rate: ImuSamplingRate) {
            samplingRate = rate
            engine.reset()
        }

        override fun clearHistory() {
            engine.reset()
        }

        override fun snapshot(referenceNanos: Long): ImuStreamSnapshot =
            engine.snapshot(referenceNanos, availability, samplingRate, listening)

        override fun currentRotation(): Quat = engine.currentRotation()

        fun emitSample(tMs: Long, acc: Vec3, gyro: Vec3, rot: Quat) {
            val t = tMs * MS
            engine.onGyroscope(t, gyro)
            engine.onRotation(t, rot)
            engine.onLinearAcceleration(t, acc)
        }

        fun emitRotationOnly(tMs: Long, rot: Quat) {
            engine.onRotation(tMs * MS, rot)
        }
    }

    @Test
    fun `start and refresh expose live frames, actual rates, and heading relative to zero`() {
        var nowMs = 0L
        val stream = FakeImuStream()
        val controller = SensorsController(
            stream = stream,
            clockNanos = { nowMs * MS },
        )

        controller.start()
        assertTrue(controller.uiState.isListening)
        assertEquals(1, stream.startCalls)

        // Turn 90 degrees clockwise around Z-up world yaw (in device upright / flat orientation: rotate +Y toward +X = -90 deg around Z).
        val zeroRot = Quat.IDENTITY
        stream.emitSample(0L, Vec3(0.0, 1.0, 0.0), Vec3.ZERO, zeroRot)
        stream.emitSample(20L, Vec3(0.0, 2.0, 0.0), Vec3(0.0, 0.0, 1.0), zeroRot)
        nowMs = 20L
        controller.refresh()
        controller.calibrateZeroHeading()

        val turnedRot = Quat.fromAxisAngle(Vec3.UNIT_Z, -PI / 2.0)
        stream.emitSample(40L, Vec3(0.0, 3.0, 0.0), Vec3(0.0, 0.0, 2.0), turnedRot)
        nowMs = 40L
        controller.refresh()

        val state = controller.uiState
        assertEquals(3, state.frames.size)
        assertEquals(50.0, state.rates.syncedHz!!, 1e-6)
        assertEquals(90.0, state.relativeYawDeg, 1e-3)

        controller.stop()
        assertFalse(controller.uiState.isListening)
        assertEquals(1, stream.stopCalls)
    }

    @Test
    fun `pause freezes UI frames until resumed and sampling rate switch updates stream`() {
        var nowMs = 0L
        val stream = FakeImuStream()
        val controller = SensorsController(
            stream = stream,
            clockNanos = { nowMs * MS },
        )

        controller.start()
        stream.emitSample(10L, Vec3(1.0, 0.0, 0.0), Vec3.ZERO, Quat.IDENTITY)
        nowMs = 10L
        controller.refresh()
        assertEquals(1, controller.uiState.frames.size)

        controller.togglePause()
        assertTrue(controller.uiState.isPaused)

        stream.emitSample(30L, Vec3(5.0, 0.0, 0.0), Vec3.ZERO, Quat.IDENTITY)
        nowMs = 30L
        controller.refresh()
        assertEquals(1, controller.uiState.frames.size)

        controller.togglePause()
        assertFalse(controller.uiState.isPaused)
        controller.refresh()
        assertEquals(2, controller.uiState.frames.size)

        controller.selectSamplingRate(ImuSamplingRate.FASTEST)
        assertEquals(ImuSamplingRate.FASTEST, stream.samplingRate)
        assertEquals(ImuSamplingRate.FASTEST, controller.uiState.samplingRate)
        assertTrue(controller.uiState.frames.isEmpty())
    }

    @Test
    fun `calibrateZeroHeading stays at zero on refresh when rotation leads latest synced frame`() {
        var nowMs = 0L
        val stream = FakeImuStream()
        val controller = SensorsController(
            stream = stream,
            clockNanos = { nowMs * MS },
        )

        controller.start()
        stream.emitSample(0L, Vec3.ZERO, Vec3.ZERO, Quat.IDENTITY)
        val turnedRot = Quat.fromAxisAngle(Vec3.UNIT_Z, -PI / 2.0)
        stream.emitRotationOnly(20L, turnedRot)
        nowMs = 20L

        controller.calibrateZeroHeading()
        assertEquals(0.0, controller.uiState.relativeYawDeg, 1e-6)

        controller.refresh()
        assertEquals(0.0, controller.uiState.relativeYawDeg, 1e-3)
    }
}
