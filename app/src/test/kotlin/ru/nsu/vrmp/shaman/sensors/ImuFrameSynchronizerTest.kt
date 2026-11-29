package ru.nsu.vrmp.shaman.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.math.Vec3
import kotlin.math.PI
import kotlin.math.abs

class ImuFrameSynchronizerTest {

    private companion object {
        const val MS = 1_000_000L
    }

    @Test
    fun `rejects invalid config bounds`() {
        assertThrows<IllegalArgumentException> { SynchronizerConfig(maxInterpolationGapNanos = 0L) }
        assertThrows<IllegalArgumentException> { SynchronizerConfig(maxExtrapolationGapNanos = -1L) }
        assertThrows<IllegalArgumentException> { SynchronizerConfig(maxSyncWaitNanos = 0L) }
        assertThrows<IllegalArgumentException> { SynchronizerConfig(maxBufferSamples = 1) }
    }

    @Test
    fun `waits for all three sensors before emitting initial ImuFrame`() {
        val sync = ImuFrameSynchronizer()
        val acc = Vec3(0.0, 4.0, 0.0)
        val gyro = Vec3(0.0, 0.0, 1.5)
        val rot = Quat.fromAxisAngle(Vec3.UNIT_Z, PI / 4.0)

        assertTrue(sync.onLinearAcceleration(100L * MS, acc).isEmpty())
        assertTrue(sync.onGyroscope(100L * MS, gyro).isEmpty())

        val emitted = sync.onRotation(100L * MS, rot)
        assertEquals(1, emitted.size)
        val frame = emitted.single()
        assertEquals(100L * MS, frame.tNanos)
        assertEquals(acc, frame.linAcc)
        assertEquals(gyro, frame.gyro)
        assertQuatEquals(rot, frame.rotation)
    }

    @Test
    fun `synchronizes exact matching timestamps regardless of sensor arrival order`() {
        val sync = ImuFrameSynchronizer()
        val acc1 = Vec3(1.0, 2.0, 3.0)
        val gyro1 = Vec3(0.1, 0.2, 0.3)
        val rot1 = Quat.fromAxisAngle(Vec3.UNIT_Y, 0.5)

        assertTrue(sync.onGyroscope(10L * MS, gyro1).isEmpty())
        assertTrue(sync.onRotation(10L * MS, rot1).isEmpty())
        val first = sync.onLinearAcceleration(10L * MS, acc1)
        assertEquals(1, first.size)
        assertEquals(10L * MS, first[0].tNanos)
        assertEquals(gyro1, first[0].gyro)
        assertQuatEquals(rot1, first[0].rotation)

        val acc2 = Vec3(4.0, 5.0, 6.0)
        val gyro2 = Vec3(0.4, 0.5, 0.6)
        val rot2 = Quat.fromAxisAngle(Vec3.UNIT_X, 0.7)

        assertTrue(sync.onLinearAcceleration(20L * MS, acc2).isEmpty())
        assertTrue(sync.onRotation(20L * MS, rot2).isEmpty())
        val second = sync.onGyroscope(20L * MS, gyro2)
        assertEquals(1, second.size)
        assertEquals(20L * MS, second[0].tNanos)
        assertEquals(acc2, second[0].linAcc)
        assertEquals(gyro2, second[0].gyro)
        assertQuatEquals(rot2, second[0].rotation)
    }

    @Test
    fun `pairs batched out-of-order sensor deliveries by timestamp instead of latest value`() {
        val sync = ImuFrameSynchronizer()

        assertTrue(sync.onGyroscope(10L * MS, Vec3(0.0, 0.0, 1.0)).isEmpty())
        assertTrue(sync.onGyroscope(20L * MS, Vec3(0.0, 0.0, 9.0)).isEmpty())
        assertTrue(sync.onRotation(10L * MS, Quat.IDENTITY).isEmpty())
        assertTrue(sync.onRotation(20L * MS, Quat.fromAxisAngle(Vec3.UNIT_Z, 1.0)).isEmpty())

        val frame10 = sync.onLinearAcceleration(10L * MS, Vec3(0.0, 3.0, 0.0)).single()
        assertEquals(10L * MS, frame10.tNanos)
        assertEquals(Vec3(0.0, 0.0, 1.0), frame10.gyro)
        assertQuatEquals(Quat.IDENTITY, frame10.rotation)

        val frame20 = sync.onLinearAcceleration(20L * MS, Vec3(0.0, 6.0, 0.0)).single()
        assertEquals(20L * MS, frame20.tNanos)
        assertEquals(Vec3(0.0, 0.0, 9.0), frame20.gyro)
        assertQuatEquals(Quat.fromAxisAngle(Vec3.UNIT_Z, 1.0), frame20.rotation)
    }

    @Test
    fun `interpolates gyro linearly and slerps rotation shortest path across different rates`() {
        val sync = ImuFrameSynchronizer()
        val rot0 = Quat.IDENTITY
        val rot20 = Quat.fromAxisAngle(Vec3.UNIT_Z, PI / 2.0)
        // Negate q20 to test antipodal double-cover shortest-path SLERP.
        val rot20Negated = Quat(-rot20.w, -rot20.x, -rot20.y, -rot20.z)

        assertTrue(sync.onGyroscope(0L * MS, Vec3(0.0, 0.0, 0.0)).isEmpty())
        assertTrue(sync.onRotation(0L * MS, rot0).isEmpty())
        val f0 = sync.onLinearAcceleration(0L * MS, Vec3(0.0, 1.0, 0.0))
        assertEquals(1, f0.size)

        // Linear acceleration at 10 ms waits until gyro and rotation pass 10 ms.
        assertTrue(sync.onLinearAcceleration(10L * MS, Vec3(0.0, 2.0, 0.0)).isEmpty())
        assertTrue(sync.onLinearAcceleration(20L * MS, Vec3(0.0, 3.0, 0.0)).isEmpty())
        assertTrue(sync.onGyroscope(20L * MS, Vec3(2.0, 0.0, 4.0)).isEmpty())

        val emitted = sync.onRotation(20L * MS, rot20Negated)
        assertEquals(2, emitted.size)

        val f10 = emitted[0]
        assertEquals(10L * MS, f10.tNanos)
        assertEquals(1.0, f10.gyro.x, 1e-6)
        assertEquals(0.0, f10.gyro.y, 1e-6)
        assertEquals(2.0, f10.gyro.z, 1e-6)
        assertQuatSameOrientation(Quat.fromAxisAngle(Vec3.UNIT_Z, PI / 4.0), f10.rotation)

        val f20 = emitted[1]
        assertEquals(20L * MS, f20.tNanos)
        assertEquals(Vec3(2.0, 0.0, 4.0), f20.gyro)
        assertQuatSameOrientation(rot20, f20.rotation)
    }

    @Test
    fun `drops stale startup acceleration frames far earlier than other sensors`() {
        val sync = ImuFrameSynchronizer(
            SynchronizerConfig(maxExtrapolationGapNanos = 40L * MS),
        )

        assertTrue(sync.onLinearAcceleration(0L * MS, Vec3(0.0, 1.0, 0.0)).isEmpty())
        assertTrue(sync.onLinearAcceleration(20L * MS, Vec3(0.0, 2.0, 0.0)).isEmpty())
        assertTrue(sync.onLinearAcceleration(100L * MS, Vec3(0.0, 5.0, 0.0)).isEmpty())
        assertTrue(sync.onGyroscope(100L * MS, Vec3(0.0, 0.0, 1.0)).isEmpty())

        val emitted = sync.onRotation(100L * MS, Quat.IDENTITY)
        assertEquals(1, emitted.size)
        assertEquals(100L * MS, emitted.single().tNanos)
        assertEquals(5.0, emitted.single().linAcc.y, 1e-9)
    }

    @Test
    fun `unblocks lagging sensor after maxSyncWaitNanos using bounded hold`() {
        val sync = ImuFrameSynchronizer(
            SynchronizerConfig(maxSyncWaitNanos = 50L * MS, maxStaleHoldNanos = 200L * MS),
        )
        val rot0 = Quat.fromAxisAngle(Vec3.UNIT_Z, 0.3)

        sync.onGyroscope(0L * MS, Vec3.ZERO)
        sync.onRotation(0L * MS, rot0)
        assertEquals(1, sync.onLinearAcceleration(0L * MS, Vec3.ZERO).size)

        // Rotation stalls while acc and gyro continue at 20, 40, 80 ms.
        assertTrue(sync.onGyroscope(20L * MS, Vec3(0.0, 0.0, 1.0)).isEmpty())
        assertTrue(sync.onLinearAcceleration(20L * MS, Vec3(0.0, 2.0, 0.0)).isEmpty())

        assertTrue(sync.onGyroscope(40L * MS, Vec3(0.0, 0.0, 2.0)).isEmpty())
        assertTrue(sync.onLinearAcceleration(40L * MS, Vec3(0.0, 4.0, 0.0)).isEmpty())

        val unblocked = sync.onGyroscope(80L * MS, Vec3(0.0, 0.0, 3.0))
        // At 80ms, 20ms (60ms old > 50ms) unblocks immediately with held rot0; 40ms is only 40ms old.
        assertEquals(1, unblocked.size)
        assertEquals(20L * MS, unblocked[0].tNanos)
        assertQuatEquals(rot0, unblocked[0].rotation)
        assertTrue(sync.onLinearAcceleration(80L * MS, Vec3(0.0, 8.0, 0.0)).isEmpty())
    }

    @Test
    fun `ignores non-finite inputs and non-increasing same-channel timestamps`() {
        val sync = ImuFrameSynchronizer()
        assertTrue(sync.onLinearAcceleration(10L * MS, Vec3(Double.NaN, 0.0, 0.0)).isEmpty())
        assertTrue(sync.onGyroscope(10L * MS, Vec3(0.0, Double.POSITIVE_INFINITY, 0.0)).isEmpty())
        assertTrue(sync.onRotation(10L * MS, Quat(Double.NaN, 0.0, 0.0, 0.0)).isEmpty())

        sync.onGyroscope(20L * MS, Vec3(1.0, 0.0, 0.0))
        sync.onGyroscope(15L * MS, Vec3(99.0, 0.0, 0.0)) // out-of-order older gyro ignored
        sync.onRotation(20L * MS, Quat.IDENTITY)
        val emitted = sync.onLinearAcceleration(20L * MS, Vec3(0.0, 1.0, 0.0))
        assertEquals(1, emitted.size)
        assertEquals(1.0, emitted.single().gyro.x, 1e-9)

        // Non-increasing acc timestamp ignored
        assertTrue(sync.onLinearAcceleration(20L * MS, Vec3(0.0, 9.0, 0.0)).isEmpty())
        assertTrue(sync.onLinearAcceleration(15L * MS, Vec3(0.0, 9.0, 0.0)).isEmpty())
    }

    @Test
    fun `flush emits trailing skewed anchor and reset clears state`() {
        val sync = ImuFrameSynchronizer(
            SynchronizerConfig(maxExtrapolationGapNanos = 25L * MS),
        )
        assertTrue(sync.onGyroscope(9L * MS, Vec3(0.0, 0.0, 2.5)).isEmpty())
        assertTrue(sync.onRotation(10L * MS, Quat.IDENTITY).isEmpty())
        assertTrue(sync.onLinearAcceleration(10L * MS, Vec3(0.0, 3.0, 0.0)).isEmpty())

        val flushed = sync.flush()
        assertEquals(1, flushed.size)
        assertEquals(10L * MS, flushed.single().tNanos)
        assertEquals(2.5, flushed.single().gyro.z, 1e-9)

        sync.reset()
        sync.onGyroscope(1L * MS, Vec3.ZERO)
        sync.onRotation(1L * MS, Quat.IDENTITY)
        val afterReset = sync.onLinearAcceleration(1L * MS, Vec3.ZERO)
        assertEquals(1, afterReset.size)
        assertEquals(1L * MS, afterReset.single().tNanos)
    }

    private fun assertQuatEquals(expected: Quat, actual: Quat) {
        assertEquals(expected.w, actual.w, 1e-5)
        assertEquals(expected.x, actual.x, 1e-5)
        assertEquals(expected.y, actual.y, 1e-5)
        assertEquals(expected.z, actual.z, 1e-5)
    }

    private fun assertQuatSameOrientation(expected: Quat, actual: Quat) {
        val dot = expected.w * actual.w + expected.x * actual.x + expected.y * actual.y + expected.z * actual.z
        assertTrue(abs(dot) > 0.9999, "Expected same orientation, dot=$dot, expected=$expected, actual=$actual")
    }
}
