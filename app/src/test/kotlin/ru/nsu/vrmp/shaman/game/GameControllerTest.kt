package ru.nsu.vrmp.shaman.game

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.nsu.vrmp.shaman.core.arbiter.ArbiterPhase
import ru.nsu.vrmp.shaman.core.calibration.CalibrationProfile
import ru.nsu.vrmp.shaman.core.experiment.InputCondition
import ru.nsu.vrmp.shaman.core.game.GameConfig
import ru.nsu.vrmp.shaman.core.game.TrapType
import ru.nsu.vrmp.shaman.core.input.HandFrame
import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.math.Vec3
import ru.nsu.vrmp.shaman.core.recognition.Gesture
import ru.nsu.vrmp.shaman.settings.AppSettings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class GameControllerTest {
    @Test
    fun `regular game starts with extra actions enabled`() {
        val controller = GameController(clockNanos = { 0L })

        assertFalse(controller.uiState.game.experimentMode)
    }

    @Test
    fun `proximity sets and clears hiding and volume presses toggle the trap`() {
        val controller = GameController(clockNanos = { 0L })

        controller.onProximityChanged(true)
        assertTrue(controller.uiState.game.isHidden)
        controller.onProximityChanged(false)
        assertFalse(controller.uiState.game.isHidden)

        assertTrue(controller.onVolumePressed())
        assertEquals(TrapType.AZURE, controller.uiState.game.activeTrap)
        assertTrue(controller.onVolumePressed())
        assertEquals(TrapType.AMBER, controller.uiState.game.activeTrap)
    }

    @Test
    fun `only a breath from the current round can clear fog`() {
        var now = 0L
        val controller = GameController(clockNanos = { now })
        val previousRoundStarted = controller.uiState.game.roundStartedAtNanos
        now = 1_000_000_000L
        controller.startNewRound()
        now = 19_000_000_000L
        controller.tick()
        assertTrue(controller.uiState.game.fogActive)

        controller.onBreathDetected(previousRoundStarted)
        assertTrue(controller.uiState.game.fogActive)
        controller.onBreathDetected(1_000_000_000L)
        assertFalse(controller.uiState.game.fogActive)
    }

    @Test
    fun `power refills mana between rounds and the next round keeps that mana`() {
        var now = 0L
        val controller = GameController(
            clockNanos = { now },
            config = GameConfig(roundDurationNanos = 1_000_000_000L, initialMana = 1, maxMana = 3),
        )

        controller.onChargerConnected()
        assertEquals(1, controller.uiState.game.mana)
        now = 1_000_000_000L
        controller.tick()
        assertTrue(controller.uiState.game.finished)
        assertFalse(controller.onVolumePressed())
        controller.startNewRound()
        assertEquals(1, controller.uiState.game.mana)

        now = 2_000_000_000L
        controller.onChargerConnected()
        assertEquals(3, controller.uiState.game.mana)
        controller.startNewRound()
        assertEquals(3, controller.uiState.game.mana)
    }

    @Test
    fun `volume keys fall through to Android in experiment mode`() {
        val controller = GameController(clockNanos = { 0L }, config = GameConfig(experimentMode = true))

        assertFalse(controller.onVolumePressed())
        assertEquals(TrapType.AMBER, controller.uiState.game.activeTrap)
    }

    @Test
    fun `threshold mode updates heading from IMU and routes flick through arbiter to engine`() {
        var now = 1_000_000_000L
        val zeroRot = Quat.IDENTITY
        val controller = GameController(
            clockNanos = { now },
            inputMode = InputCondition.THRESHOLD,
            settings = AppSettings(inputMode = InputCondition.THRESHOLD, debugOverlayEnabled = true),
            calibrationProfile = CalibrationProfile(
                zeroHeadingRotation = zeroRot,
                templates = emptyMap(),
                cameraVerified = false,
            ),
        )

        // Rotate phone 90 deg clockwise around world Z -> yaw should move to +PI/2
        val halfAngle = -PI / 4.0 // right-handed -PI/2 around +Z = clockwise +90 deg
        val turnedQuat = Quat(cos(halfAngle), 0.0, 0.0, sin(halfAngle))
        now += 20_000_000L
        controller.onImuFrame(ImuFrame(now, Vec3.ZERO, Vec3.ZERO, turnedQuat))
        assertTrue(abs(controller.uiState.game.scannerYawRad - PI / 2.0) < 0.05)

        // Perform upward flick (+Y acceleration pulse then release)
        for (i in 1..15) {
            now += 20_000_000L
            val ay = if (i in 1..6) 15.0 else 0.0
            controller.onImuFrame(ImuFrame(now, Vec3(0.0, ay, 0.0), Vec3.ZERO, turnedQuat))
        }
        assertEquals(ArbiterPhase.CONFIRMED, controller.uiState.arbiter.phase)
        assertEquals(Gesture.CATCH, controller.uiState.arbiter.lastGesture)
        assertTrue(controller.uiState.debugOverlayEnabled)
        assertTrue(controller.uiState.debugTelemetry.linAccNorm != null)
    }

    @Test
    fun `camera mode routes HandFrame fist gesture through arbiter into game`() {
        var now = 1_000_000_000L
        val controller = GameController(
            clockNanos = { now },
            inputMode = InputCondition.CAMERA,
            settings = AppSettings(inputMode = InputCondition.CAMERA),
        )

        // Feed open hand frame first, then closed fist frame
        controller.onHandFrame(openHandFrame(now))
        now += 60_000_000L
        controller.onHandFrame(closedFistFrame(now))

        assertEquals(ArbiterPhase.CONFIRMED, controller.uiState.arbiter.phase)
        assertEquals(Gesture.CATCH, controller.uiState.arbiter.lastGesture)
        assertEquals(true, controller.uiState.debugTelemetry.handPresent)
    }

    @Test
    fun `swipe scan is ignored in non-touch input modes`() {
        val controller = GameController(
            clockNanos = { 0L },
            inputMode = ru.nsu.vrmp.shaman.core.experiment.InputCondition.CAMERA,
        )
        val initialYaw = controller.uiState.game.scannerYawRad
        controller.onSwipeScan(1.2)
        assertEquals(initialYaw, controller.uiState.game.scannerYawRad, 1e-9)
    }

    private fun openHandFrame(tNanos: Long): HandFrame {
        val pts = MutableList(HandFrame.LANDMARK_COUNT) { Vec3(0.5, 0.5, 0.0) }
        pts[0] = Vec3(0.5, 0.8, 0.0) // wrist
        // 4 fingers (bases 5, 9, 13, 17) extended straight upward (-y)
        val bases = listOf(5, 9, 13, 17)
        val xs = listOf(0.42, 0.48, 0.54, 0.60)
        bases.forEachIndexed { idx, base ->
            val x = xs[idx]
            pts[base] = Vec3(x, 0.6, 0.0)
            pts[base + 1] = Vec3(x, 0.45, 0.0)
            pts[base + 2] = Vec3(x, 0.30, 0.0)
            pts[base + 3] = Vec3(x, 0.15, 0.0)
        }
        return HandFrame(tNanos, true, pts)
    }

    private fun closedFistFrame(tNanos: Long): HandFrame {
        val pts = MutableList(HandFrame.LANDMARK_COUNT) { Vec3(0.5, 0.5, 0.0) }
        pts[0] = Vec3(0.5, 0.8, 0.0) // wrist
        // 4 fingers curled tightly back toward wrist
        val bases = listOf(5, 9, 13, 17)
        val xs = listOf(0.42, 0.48, 0.54, 0.60)
        bases.forEachIndexed { idx, base ->
            val x = xs[idx]
            pts[base] = Vec3(x, 0.60, 0.0)
            pts[base + 1] = Vec3(x, 0.45, 0.0)
            pts[base + 2] = Vec3(x, 0.52, 0.08)
            pts[base + 3] = Vec3(x, 0.61, 0.02)
        }
        return HandFrame(tNanos, true, pts)
    }
}
