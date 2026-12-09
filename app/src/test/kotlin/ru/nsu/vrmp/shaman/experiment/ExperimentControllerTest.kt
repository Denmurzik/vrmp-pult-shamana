package ru.nsu.vrmp.shaman.experiment

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.nsu.vrmp.shaman.core.arbiter.ArbiterPhase
import ru.nsu.vrmp.shaman.core.experiment.BlockPhase
import ru.nsu.vrmp.shaman.core.experiment.ExperimentLogEntry
import ru.nsu.vrmp.shaman.core.experiment.ExperimentProtocol
import ru.nsu.vrmp.shaman.core.experiment.InputCondition
import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.math.Vec3
import ru.nsu.vrmp.shaman.core.recognition.Gesture
import ru.nsu.vrmp.shaman.core.recording.SessionKind
import ru.nsu.vrmp.shaman.core.recording.SessionMeta
import ru.nsu.vrmp.shaman.core.recording.SessionRecorder
import java.io.File
import java.nio.file.Path

class ExperimentControllerTest {

    @Test
    fun `controller runs 60s training seed 1001 then 3x60s measured rounds 3616-3618 and transitions after round 3`() {
        var now = 1_000_000_000L
        val log = mutableListOf<ExperimentLogEntry>()
        val controller = ExperimentController(
            clockNanos = { now },
            externalLogSink = { log += it },
        )

        // Initial setup for block 1 (P01 -> TOUCH, seeds 3616..3618)
        assertEquals(ExperimentStage.SETUP, controller.uiState.stage)
        assertEquals(BlockPhase.TRAINING, controller.uiState.currentPhase)
        assertEquals("Тренировка (1 мин · сид 1001)", controller.uiState.phaseLabel)

        // Start training round -> 60s, seed 1001
        controller.startTrainingRound()
        assertEquals(ExperimentStage.RUNNING_TRAINING, controller.uiState.stage)
        val trainingGame = controller.uiState.activeGameUi
        assertNotNull(trainingGame)
        assertEquals(ExperimentProtocol.TRAINING_SEED, trainingGame!!.seed)
        assertEquals(ExperimentProtocol.TRAINING_DURATION_NANOS, trainingGame.game.remainingNanos)
        assertTrue(trainingGame.game.experimentMode)
        assertTrue(trainingGame.bannerTitle.contains("Тренировка"))
        assertTrue(trainingGame.bannerTitle.contains("1001"))

        // Advance 45s -> training must NOT be finished yet (was 45s bug before #45)
        now += 45_000_000_000L
        controller.tickBlock()
        assertFalse(controller.uiState.activeGameUi!!.game.finished)

        // Advance to 60s -> training finishes
        now += 15_000_000_000L
        controller.tickBlock()
        assertTrue(controller.uiState.activeGameUi!!.game.finished)

        controller.finishCurrentRound()
        assertEquals(ExperimentStage.SETUP, controller.uiState.stage)
        assertEquals(1, controller.uiState.currentBlock?.position)
        assertEquals(BlockPhase.MEASURED_ROUND, controller.uiState.currentPhase)
        assertEquals(0, controller.uiState.currentRoundIndex)
        assertEquals("Раунд 1/3 (сид 3616)", controller.uiState.phaseLabel)
        assertTrue(controller.uiState.results.isEmpty())

        // Run 3 measured rounds (3616, 3617, 3618), 60s each
        val expectedSeeds = listOf(3616L, 3617L, 3618L)
        expectedSeeds.forEachIndexed { idx, expectedSeed ->
            now += 1_000_000_000L
            controller.startNextMeasuredRound()
            assertEquals(ExperimentStage.RUNNING_ROUND, controller.uiState.stage)
            val roundGame = controller.uiState.activeGameUi!!
            assertEquals(expectedSeed, roundGame.seed)
            assertEquals(idx + 1, roundGame.roundNumber)
            assertEquals(ExperimentProtocol.TASK_ROUND_DURATION_NANOS, roundGame.game.remainingNanos)
            assertTrue(roundGame.bannerTitle.contains("Раунд ${idx + 1}/3"))
            assertTrue(roundGame.bannerTitle.contains(expectedSeed.toString()))

            // Must still be running at 45s
            now += 45_000_000_000L
            controller.tickBlock()
            assertFalse(controller.uiState.activeGameUi!!.game.finished)

            // Finishes at 60s
            now += 15_000_000_000L
            controller.tickBlock()
            assertTrue(controller.uiState.activeGameUi!!.game.finished)

            controller.finishCurrentRound()
            if (idx < 2) {
                assertEquals(ExperimentStage.SETUP, controller.uiState.stage)
                assertEquals(1, controller.uiState.currentBlock?.position)
                assertEquals(idx + 1, controller.uiState.currentRoundIndex)
                assertEquals("Раунд ${idx + 2}/3 (сид ${expectedSeeds[idx + 1]})", controller.uiState.phaseLabel)
            } else {
                // After round 3 -> questionnaire stage before next block
                assertEquals(ExperimentStage.BLOCK_QUESTIONNAIRE, controller.uiState.stage)
                assertEquals(1, controller.uiState.results.size)
                assertEquals(2, controller.uiState.currentBlock?.position)
                assertEquals("Анкета / Следующий блок", controller.uiState.phaseLabel)
            }
        }

        // Proceed from questionnaire to block 2 setup
        controller.proceedAfterQuestionnaire()
        assertEquals(ExperimentStage.SETUP, controller.uiState.stage)
        assertEquals(2, controller.uiState.currentBlock?.position)
        assertEquals(BlockPhase.TRAINING, controller.uiState.currentPhase)
        assertEquals("Тренировка (1 мин · сид 1001)", controller.uiState.phaseLabel)

        // Verify training vs measured distinction in logs
        val roundStarts = log.filterIsInstance<ExperimentLogEntry.RoundStarted>()
        assertEquals(4, roundStarts.size)
        assertTrue(roundStarts[0].isTraining)
        assertFalse(roundStarts[1].isTraining)
        assertFalse(roundStarts[2].isTraining)
        assertFalse(roundStarts[3].isTraining)
    }

    @Test
    fun `skipping training starts measured round 1 directly and locks participant id`() {
        var now = 1_000_000_000L
        val controller = ExperimentController(clockNanos = { now })

        assertFalse(controller.uiState.locksParticipant)
        controller.startNextMeasuredRound()

        assertEquals(ExperimentStage.RUNNING_ROUND, controller.uiState.stage)
        assertEquals(3616L, controller.uiState.activeGameUi?.seed)
        assertTrue(controller.uiState.locksParticipant)
        assertNull(controller.uiState.inputError)
    }

    @Test
    fun `experiment switches recognizer to block condition and records meta, imu, and events via SessionRecorder`(
        @TempDir tempDir: Path,
    ) {
        var now = 1_000_000_000L
        val createdDirs = mutableListOf<File>()
        val controller = ExperimentController(
            clockNanos = { now },
            sessionRecorderFactory = { block, participantId, seed ->
                val sessionId = "${participantId}_b${block.position}_${block.condition.name.lowercase()}"
                val meta = SessionMeta(
                    sessionId = sessionId,
                    kind = SessionKind.EXPERIMENT,
                    participantId = participantId,
                    condition = block.condition.name.lowercase(),
                    seed = seed,
                    device = "TestDevice",
                    appVersion = "0.1.0",
                )
                SessionRecorder(tempDir, meta).also { createdDirs += it.sessionDir.toFile() }
            },
        )

        // P02 starts with THRESHOLD in Latin square!
        controller.onParticipantIdChanged("P02")
        assertEquals(InputCondition.THRESHOLD, controller.uiState.currentBlock?.condition)

        controller.startNextMeasuredRound()
        assertEquals(InputCondition.THRESHOLD, controller.uiState.activeGameUi?.inputMode)

        // Feed IMU flick to trigger CATCH through ThresholdRecognizer -> CommandArbiter -> GameEngine
        for (i in 1..15) {
            now += 20_000_000L
            val ay = if (i in 1..6) 15.0 else 0.0
            controller.onImuFrame(ImuFrame(now, Vec3(0.0, ay, 0.0), Vec3.ZERO, Quat.IDENTITY))
        }

        assertEquals(ArbiterPhase.CONFIRMED, controller.uiState.activeGameUi?.arbiter?.phase)
        assertEquals(Gesture.CATCH, controller.uiState.activeGameUi?.arbiter?.lastGesture)

        controller.finishCurrentRound()
        controller.close()

        assertEquals(1, createdDirs.size)
        val dir = createdDirs.single()
        val metaFile = File(dir, SessionRecorder.META_FILE)
        val imuFile = File(dir, SessionRecorder.IMU_FILE)
        val eventsFile = File(dir, SessionRecorder.EVENTS_FILE)
        assertTrue(metaFile.isFile)
        assertTrue(imuFile.isFile)
        assertTrue(eventsFile.isFile)

        val metaText = metaFile.readText()
        assertTrue(metaText.contains("\"participant_id\": \"P02\""))
        assertTrue(metaText.contains("\"condition\": \"threshold\""))
        val imuLines = imuFile.readLines()
        assertTrue(imuLines.size > 10, "Expected recorded IMU rows, got ${imuLines.size}")
        val eventsText = eventsFile.readText()
        assertTrue(eventsText.contains("recognizer_detected") || eventsText.contains("round_started"))
    }
}
