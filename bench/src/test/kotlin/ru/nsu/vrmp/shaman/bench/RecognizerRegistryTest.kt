package ru.nsu.vrmp.shaman.bench

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.math.Vec3
import ru.nsu.vrmp.shaman.core.recognition.Gesture
import ru.nsu.vrmp.shaman.core.recognition.RecognizerEvent

class RecognizerRegistryTest {

    @Test
    fun `default registry instantiates all four recognizers`() {
        val registry = RecognizerRegistry.default()
        assertEquals(setOf("touch", "threshold", "dtw", "camera"), registry.availableIds())

        for (id in listOf("touch", "threshold", "dtw", "camera")) {
            val recognizer = registry.create(id)
            assertEquals(id, recognizer.id)
        }
    }

    @Test
    fun `dtw factory converts template segments and detects matching gesture`() {
        val registry = RecognizerRegistry.default()
        val templateFrames = syntheticFlickFrames(startNs = 1_000_000_000L)
        val segment = TemplateSegment(
            participantId = "P01",
            sessionId = "s01",
            label = LabelInterval(
                tStartNs = templateFrames.first().tNanos,
                tEndNs = templateFrames.last().tNanos,
                gesture = Gesture.CATCH,
                speed = GestureSpeed.NORMAL,
            ),
            frames = templateFrames,
        )

        val recognizer = registry.create("dtw", templates = listOf(segment))
        val queryFrames = syntheticFlickFrames(startNs = 5_000_000_000L)
        val events = queryFrames.flatMap { recognizer.onFrame(it) }
        val detected = events.filterIsInstance<RecognizerEvent.Detected>()

        assertEquals(1, detected.size)
        assertEquals(Gesture.CATCH, detected.single().gesture)
    }

    @Test
    fun `valid param overrides apply cleanly for threshold dtw and camera`() {
        val registry = RecognizerRegistry.default()

        val highFlickThreshold = registry.create(
            id = "threshold",
            params = mapOf("flickStart" to "20.0", "circleAngleDeg" to "320", "catchPeakForFullConfidence" to "25.0"),
        )
        val lowFlickEvents = syntheticFlickFrames(startNs = 1_000_000_000L, peakY = 10.0)
            .flatMap { highFlickThreshold.onFrame(it) }
            .filterIsInstance<RecognizerEvent.Detected>()
        assertTrue(lowFlickEvents.isEmpty())

        val dtw = registry.create(
            id = "dtw",
            params = mapOf(
                "bandRatio" to "0.2",
                "rejectThreshold" to "1.5",
                "featureSet" to "LIN_ACC_AND_GYRO",
            ),
        )
        assertEquals("dtw", dtw.id)

        val camera = registry.create(
            id = "camera",
            params = mapOf(
                "closedHandCurl" to "0.45",
                "circleWindowMs" to "1500",
            ),
        )
        assertEquals("camera", camera.id)
    }

    @Test
    fun `unknown param keys and malformed values fail fast`() {
        val registry = RecognizerRegistry.default()

        assertThrows(IllegalArgumentException::class.java) {
            registry.factoryFor("touch", mapOf("anything" to "1"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            registry.factoryFor("threshold", mapOf("unknownKey" to "1.0"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            registry.factoryFor("threshold", mapOf("flickStart" to "not_a_number"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            registry.factoryFor("dtw", mapOf("bandRatioTypo" to "0.2"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            registry.factoryFor("dtw", mapOf("featureSet" to "INVALID_SET"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            registry.factoryFor("camera", mapOf("nonexistent" to "0.5"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            registry.factoryFor("camera", mapOf("circleWindowMs" to "abc"))
        }
    }

    private fun syntheticFlickFrames(startNs: Long, peakY: Double = 10.0): List<ImuFrame> {
        val stepNs = 20_000_000L // 50 Hz
        val frames = mutableListOf<ImuFrame>()
        // 15 frames of flick (300 ms) + 12 quiet tail frames (240 ms) to close DTW segment
        for (i in 0 until 27) {
            val ay = when {
                i in 2..10 -> peakY
                else -> 0.0
            }
            frames += ImuFrame(
                tNanos = startNs + i * stepNs,
                linAcc = Vec3(0.0, ay, 0.0),
                gyro = Vec3.ZERO,
                rotation = Quat.IDENTITY,
            )
        }
        return frames
    }
}
