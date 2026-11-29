package ru.nsu.vrmp.shaman.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SensorRateTrackerTest {

    private companion object {
        const val MS = 1_000_000L
    }

    @Test
    fun `returns null until at least two samples are recorded`() {
        val tracker = SensorRateTracker()
        assertNull(tracker.rateHz())
        tracker.record(100L * MS)
        assertNull(tracker.rateHz())
    }

    @Test
    fun `computes exact frequency in Hz from timestamps`() {
        val tracker50 = SensorRateTracker(windowNanos = 1_000L * MS)
        for (i in 0..50) {
            tracker50.record(i * 20L * MS)
        }
        assertEquals(50.0, tracker50.rateHz()!!, 1e-6)

        val tracker100 = SensorRateTracker(windowNanos = 1_000L * MS)
        for (i in 0..100) {
            tracker100.record(i * 10L * MS)
        }
        assertEquals(100.0, tracker100.rateHz()!!, 1e-6)
    }

    @Test
    fun `sliding window adapts when sampling rate changes`() {
        val tracker = SensorRateTracker(windowNanos = 1_000L * MS)
        var t = 0L
        repeat(51) {
            tracker.record(t)
            t += 20L * MS // 50 Hz for 1 s
        }
        assertEquals(50.0, tracker.rateHz()!!, 1e-6)

        repeat(120) {
            tracker.record(t)
            t += 10L * MS // switch to 100 Hz for 1.2 s
        }
        assertEquals(100.0, tracker.rateHz()!!, 1e-3)
    }

    @Test
    fun `reports zero Hz when stream stalls past stale timeout`() {
        val tracker = SensorRateTracker(
            windowNanos = 1_000L * MS,
            staleTimeoutNanos = 1_500L * MS,
        )
        for (i in 0..50) {
            tracker.record(i * 20L * MS)
        }
        assertEquals(50.0, tracker.rateHz(referenceNanos = 1_200L * MS)!!, 1e-6)
        assertEquals(0.0, tracker.rateHz(referenceNanos = 2_600L * MS)!!, 1e-6)
    }

    @Test
    fun `ImuMetricsTracker reports per-sensor and synced rates independently`() {
        val metrics = ImuMetricsTracker()
        for (i in 0..100) {
            val tAcc = i * 10L * MS // 100 Hz
            metrics.recordRaw(ImuSensorType.LINEAR_ACCELERATION, tAcc)
            metrics.recordSyncedFrame(tAcc)
        }
        for (i in 0..200) {
            metrics.recordRaw(ImuSensorType.GYROSCOPE, i * 5L * MS) // 200 Hz
        }
        for (i in 0..50) {
            metrics.recordRaw(ImuSensorType.GAME_ROTATION_VECTOR, i * 20L * MS) // 50 Hz
        }

        val snap = metrics.snapshot(referenceNanos = 1_000L * MS)
        assertEquals(100.0, snap.linearAccHz!!, 1e-6)
        assertEquals(200.0, snap.gyroHz!!, 1e-6)
        assertEquals(50.0, snap.rotationHz!!, 1e-6)
        assertEquals(100.0, snap.syncedHz!!, 1e-6)
        assertEquals(10.0, snap.syncedPeriodMs!!, 1e-6)
        assertEquals(101L, snap.syncedFrameCount)
        assertEquals(101L, snap.linearAccCount)
        assertEquals(201L, snap.gyroCount)
        assertEquals(51L, snap.rotationCount)
    }
}
