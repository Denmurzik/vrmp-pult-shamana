package ru.nsu.vrmp.shaman.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.math.Vec3

class ImuSignalBufferTest {

    private companion object {
        const val MS = 1_000_000L
    }

    private fun frame(tMs: Long, ay: Double = 0.0) = ImuFrame(
        tNanos = tMs * MS,
        linAcc = Vec3(0.0, ay, 0.0),
        gyro = Vec3.ZERO,
        rotation = Quat.IDENTITY,
    )

    @Test
    fun `keeps only frames inside configured time window relative to latest frame`() {
        val buffer = ImuSignalBuffer(windowNanos = 4_000L * MS, maxSamples = 1000)
        for (tMs in 0L..6_000L step 100L) {
            buffer.append(frame(tMs, ay = tMs.toDouble()))
        }

        val snap = buffer.snapshot()
        assertEquals(2_000L * MS, snap.first().tNanos)
        assertEquals(6_000L * MS, snap.last().tNanos)
        assertEquals(41, snap.size)
    }

    @Test
    fun `enforces maxSamples cap even when all frames fit inside time window`() {
        val buffer = ImuSignalBuffer(windowNanos = 4_000L * MS, maxSamples = 100)
        for (i in 0 until 250) {
            buffer.append(frame(i * 4L, ay = i.toDouble()))
        }

        val snap = buffer.snapshot()
        assertEquals(100, snap.size)
        assertEquals(150.0, snap.first().linAcc.y, 1e-9)
        assertEquals(249.0, snap.last().linAcc.y, 1e-9)
    }

    @Test
    fun `clear removes all buffered frames`() {
        val buffer = ImuSignalBuffer()
        buffer.append(frame(100L))
        buffer.append(frame(120L))
        buffer.clear()
        assertTrue(buffer.snapshot().isEmpty())
    }
}
