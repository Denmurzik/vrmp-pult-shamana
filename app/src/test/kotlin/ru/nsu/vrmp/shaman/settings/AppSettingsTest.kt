package ru.nsu.vrmp.shaman.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.nsu.vrmp.shaman.core.calibration.CalibrationProfile
import ru.nsu.vrmp.shaman.core.calibration.ImuTemplate
import ru.nsu.vrmp.shaman.core.experiment.InputCondition
import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.math.Vec3
import ru.nsu.vrmp.shaman.core.recognition.CameraRecognizer
import ru.nsu.vrmp.shaman.core.recognition.DtwRecognizer
import ru.nsu.vrmp.shaman.core.recognition.Gesture
import ru.nsu.vrmp.shaman.core.recognition.RecognizerEvent
import ru.nsu.vrmp.shaman.core.recognition.ThresholdRecognizer
import ru.nsu.vrmp.shaman.core.recognition.TouchRecognizer
import java.io.File
import java.nio.file.Path

class AppSettingsTest {

    @Test
    fun `file settings store persists and restores all fields`(@TempDir tempDir: Path) {
        val file = File(tempDir.toFile(), "app_settings.properties")
        val store = FileSettingsStore(file)

        // Missing file returns defaults
        val defaults = store.load()
        assertEquals(InputCondition.TOUCH, defaults.inputMode)
        assertEquals(ThresholdRecognizer.Config().catchStartThreshold, defaults.flickStartThreshold, 1e-6)
        assertEquals(300.0, defaults.banishAngleDeg, 1e-6)
        assertEquals(DtwRecognizer.Config().rejectThreshold, defaults.dtwRejectThreshold, 1e-6)
        assertFalse(defaults.debugOverlayEnabled)

        val custom = AppSettings(
            inputMode = InputCondition.DTW,
            flickStartThreshold = 11.5,
            banishAngleDeg = 270.0,
            dtwRejectThreshold = 0.85,
            debugOverlayEnabled = true,
        )
        store.save(custom)

        val loaded = store.load()
        assertEquals(custom, loaded)
    }

    @Test
    fun `createRecognizer builds all 4 recognizer types with custom settings and calibration templates`() {
        val settings = AppSettings(
            inputMode = InputCondition.THRESHOLD,
            flickStartThreshold = 12.0,
            banishAngleDeg = 240.0,
            dtwRejectThreshold = 0.75,
        )

        val touch = createRecognizer(InputCondition.TOUCH, settings, null)
        assertTrue(touch is TouchRecognizer)
        assertEquals("touch", touch.id)

        val threshold = createRecognizer(InputCondition.THRESHOLD, settings, null)
        assertTrue(threshold is ThresholdRecognizer)
        assertEquals("threshold", threshold.id)

        // Verify custom flickStartThreshold (12.0) is applied: a 7.0 m/s^2 pulse should NOT trigger CATCH
        val weakEvents = mutableListOf<RecognizerEvent>()
        for (i in 0..10) {
            val t = i * 20_000_000L
            val ay = if (i in 1..6) 7.0 else 0.0
            weakEvents += threshold.onFrame(ImuFrame(t, Vec3(0.0, ay, 0.0), Vec3.ZERO, Quat.IDENTITY))
        }
        assertTrue(weakEvents.filterIsInstance<RecognizerEvent.Detected>().isEmpty())

        // Strong 16.0 m/s^2 pulse SHOULD trigger CATCH
        threshold.reset()
        val strongEvents = mutableListOf<RecognizerEvent>()
        for (i in 0..15) {
            val t = i * 20_000_000L
            val ay = if (i in 1..6) 16.0 else 0.0
            strongEvents += threshold.onFrame(ImuFrame(t, Vec3(0.0, ay, 0.0), Vec3.ZERO, Quat.IDENTITY))
        }
        assertTrue(
            strongEvents.filterIsInstance<RecognizerEvent.Detected>().any { it.gesture == Gesture.CATCH },
        )

        // DTW with calibration templates
        val sampleFrames = (0 until 15).map { i ->
            ImuFrame(
                tNanos = i * 20_000_000L,
                linAcc = Vec3(0.0, if (i in 2..10) 10.0 else 0.0, 0.0),
                gyro = Vec3.ZERO,
                rotation = Quat.IDENTITY,
            )
        }
        val profile = CalibrationProfile(
            zeroHeadingRotation = Quat.IDENTITY,
            templates = mapOf(Gesture.CATCH to listOf(ImuTemplate(Gesture.CATCH, sampleFrames))),
            cameraVerified = false,
        )
        val dtw = createRecognizer(InputCondition.DTW, settings, profile)
        assertTrue(dtw is DtwRecognizer)
        assertEquals("dtw", dtw.id)

        val camera = createRecognizer(InputCondition.CAMERA, settings, profile)
        assertTrue(camera is CameraRecognizer)
        assertEquals("camera", camera.id)
    }
}
