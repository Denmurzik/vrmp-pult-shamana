package ru.nsu.vrmp.shaman.experiment

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.nsu.vrmp.shaman.core.experiment.BlockPhase
import ru.nsu.vrmp.shaman.core.experiment.ExperimentLogEntry
import ru.nsu.vrmp.shaman.core.experiment.ExperimentProtocol

class ExperimentControllerTest {

    @Test
    fun `controller runs 60s training seed 1001 then 3x60s measured rounds 1101-1103 and transitions after round 3`() {
        var now = 1_000_000_000L
        val log = mutableListOf<ExperimentLogEntry>()
        val controller = ExperimentController(
            clockNanos = { now },
            externalLogSink = { log += it },
        )

        // Initial setup for block 1 (P01 -> TOUCH, seeds 1101..1103)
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
        assertEquals("Раунд 1/3 (сид 1101)", controller.uiState.phaseLabel)
        assertTrue(controller.uiState.results.isEmpty())

        // Run 3 measured rounds (1101, 1102, 1103), 60s each
        val expectedSeeds = listOf(1101L, 1102L, 1103L)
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
        assertEquals(1101L, controller.uiState.activeGameUi?.seed)
        assertTrue(controller.uiState.locksParticipant)
        assertNull(controller.uiState.inputError)
    }
}
