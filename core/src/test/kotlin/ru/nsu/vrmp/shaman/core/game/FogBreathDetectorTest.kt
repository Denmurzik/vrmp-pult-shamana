package ru.nsu.vrmp.shaman.core.game

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FogBreathDetectorTest {
    @Test
    fun `fires at 300 ms at the RMS threshold across partial reads`() {
        val detector = FogBreathDetector()

        assertFalse(detector.accept(ShortArray(4_799) { (-3277).toShort() }, 4_799))
        assertTrue(detector.accept(shortArrayOf(3277, 0), 1))
    }

    @Test
    fun `fires after 300 ms at the RMS threshold starting partway through an audio window`() {
        val detector = FogBreathDetector()

        assertFalse(detector.accept(ShortArray(137), 137))
        assertFalse(detector.accept(ShortArray(4_799) { 3277 }, 4_799))
        assertTrue(detector.accept(shortArrayOf(3277), 1))
    }

    @Test
    fun `a quiet window resets the duration and rearms the detector`() {
        val detector = FogBreathDetector()

        assertFalse(detector.accept(ShortArray(4_480) { 3277 }, 4_480))
        assertFalse(detector.accept(ShortArray(320) { 3276 }, 320))
        assertFalse(detector.accept(ShortArray(4_480) { 3277 }, 4_480))
        assertTrue(detector.accept(ShortArray(320) { 3277 }, 320))
        assertFalse(detector.accept(ShortArray(4_800) { 3277 }, 4_800))
        assertFalse(detector.accept(ShortArray(320) { 3276 }, 320))
        assertTrue(detector.accept(ShortArray(4_800) { 3277 }, 4_800))
    }

    @Test
    fun `isolated peaks do not count as sustained loudness`() {
        val detector = FogBreathDetector()
        val onePeakPerWindow = ShortArray(4_800) { index ->
            if (index % 320 == 0) Short.MIN_VALUE else 0
        }

        assertFalse(detector.accept(onePeakPerWindow, onePeakPerWindow.size))
    }
}
