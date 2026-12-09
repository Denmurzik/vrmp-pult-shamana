package ru.nsu.vrmp.shaman.core.experiment

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.nsu.vrmp.shaman.core.game.GameConfig
import ru.nsu.vrmp.shaman.core.game.GameEngine
import ru.nsu.vrmp.shaman.core.game.GameEvent
import ru.nsu.vrmp.shaman.core.game.SpiritType
import kotlin.math.abs

class ExperimentProtocolTest {

    @Test
    fun `participant IDs follow Williams 4x4 balanced latin square`() {
        val p1 = ExperimentProtocol.planForParticipant("P01")
        val p2 = ExperimentProtocol.planForParticipant("P02")
        val p3 = ExperimentProtocol.planForParticipant("P03")
        val p4 = ExperimentProtocol.planForParticipant("P04")
        val p5 = ExperimentProtocol.planForParticipant("P05")

        assertEquals(
            listOf(InputCondition.TOUCH, InputCondition.THRESHOLD, InputCondition.CAMERA, InputCondition.DTW),
            p1.blocks.map { it.condition },
        )
        assertEquals(
            listOf(InputCondition.THRESHOLD, InputCondition.DTW, InputCondition.TOUCH, InputCondition.CAMERA),
            p2.blocks.map { it.condition },
        )
        assertEquals(
            listOf(InputCondition.DTW, InputCondition.CAMERA, InputCondition.THRESHOLD, InputCondition.TOUCH),
            p3.blocks.map { it.condition },
        )
        assertEquals(
            listOf(InputCondition.CAMERA, InputCondition.TOUCH, InputCondition.DTW, InputCondition.THRESHOLD),
            p4.blocks.map { it.condition },
        )
        // P05 wraps around to row 1
        assertEquals(p1.blocks.map { it.condition }, p5.blocks.map { it.condition })
    }

    @Test
    fun `protocol constants and position round seeds match docs PROTOCOL md`() {
        assertEquals(1001L, ExperimentProtocol.TRAINING_SEED)
        assertEquals(60_000_000_000L, ExperimentProtocol.TRAINING_DURATION_NANOS)
        assertEquals(60_000_000_000L, ExperimentProtocol.TASK_ROUND_DURATION_NANOS)
        assertEquals(3, ExperimentProtocol.ROUNDS_PER_BLOCK)

        val p1 = ExperimentProtocol.planForParticipant("P01")
        val p2 = ExperimentProtocol.planForParticipant("P02")

        assertEquals(listOf(3616L, 1201L, 11542L, 8353L), p1.blocks.map { it.seed })
        assertEquals(p1.blocks.map { it.seed }, p2.blocks.map { it.seed })
        assertEquals(
            listOf(
                listOf(3616L, 3617L, 3618L),
                listOf(1201L, 1202L, 1203L),
                listOf(11542L, 11543L, 11544L),
                listOf(8353L, 8354L, 8355L),
            ),
            p1.blocks.map { it.roundSeeds },
        )
    }

    @Test
    fun `participant ID validation accepts P01 to P99 and normalizes lowercase`() {
        val p = ExperimentProtocol.planForParticipant("p07")
        assertEquals("P07", p.participantId)
        assertThrows(IllegalArgumentException::class.java) {
            ExperimentProtocol.planForParticipant("Ivan")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExperimentProtocol.planForParticipant("P00")
        }
    }

    @Test
    fun `session runs training and 3 measured rounds per block, aggregates results, and marks training in logs`() {
        val logged = mutableListOf<ExperimentLogEntry>()
        val session = ExperimentSession("P01") { entry -> logged += entry }

        assertEquals(1, session.currentBlock()?.position)
        assertEquals(BlockPhase.TRAINING, session.currentPhase)
        assertEquals(0, session.currentRoundIndex)
        assertFalse(session.isFinished)

        // Training round (60s, seed 1001)
        val trainingConfig = session.startTrainingRound(tNanos = 1_000L)
        assertTrue(trainingConfig.experimentMode)
        assertEquals(60_000_000_000L, trainingConfig.roundDurationNanos)

        session.recordGameEvents(
            listOf(GameEvent.RoundStarted(tNanos = 1_000L, seed = 1001L, experimentMode = true)),
        )
        session.completeTrainingRound(
            score = 99,
            errors = 9,
            misses = 9,
            cancelled = 9,
            tNanos = 60_000_001_000L,
        )

        // Training must not count toward block results or advance block
        assertEquals(1, session.currentBlock()?.position)
        assertEquals(BlockPhase.MEASURED_ROUND, session.currentPhase)
        assertEquals(0, session.currentRoundIndex)
        assertTrue(session.results.isEmpty())

        // Measured round 1/3 (seed 3616)
        val r1Config = session.startNextMeasuredRound(tNanos = 70_000_000_000L)
        assertTrue(r1Config.experimentMode)
        assertEquals(60_000_000_000L, r1Config.roundDurationNanos)
        session.recordGameEvents(
            listOf(GameEvent.RoundStarted(tNanos = 70_000_000_000L, seed = 3616L, experimentMode = true)),
        )
        assertNull(
            session.completeMeasuredRound(
                score = 5,
                errors = 1,
                misses = 0,
                cancelled = 1,
                tNanos = 130_000_000_000L,
            ),
        )
        assertEquals(1, session.currentBlock()?.position)
        assertEquals(1, session.currentRoundIndex)
        assertTrue(session.results.isEmpty())

        // Measured round 2/3 (seed 3617)
        session.startNextMeasuredRound(tNanos = 140_000_000_000L)
        assertNull(
            session.completeMeasuredRound(
                score = 4,
                errors = 2,
                misses = 1,
                cancelled = 0,
                tNanos = 200_000_000_000L,
            ),
        )
        assertEquals(1, session.currentBlock()?.position)
        assertEquals(2, session.currentRoundIndex)

        // Measured round 3/3 (seed 3618) -> completes block 1 and advances to block 2
        session.startNextMeasuredRound(tNanos = 210_000_000_000L)
        val block1Result = session.completeMeasuredRound(
            score = 6,
            errors = 0,
            misses = 2,
            cancelled = 1,
            tNanos = 270_000_000_000L,
        )
        assertNotNull(block1Result)
        assertEquals(15, block1Result!!.score)
        assertEquals(3, block1Result.errors)
        assertEquals(3, block1Result.misses)
        assertEquals(2, block1Result.cancelled)
        assertEquals(listOf(3616L, 3617L, 3618L), block1Result.rounds.map { it.seed })

        assertEquals(2, session.currentBlock()?.position)
        assertEquals(BlockPhase.TRAINING, session.currentPhase)
        assertEquals(0, session.currentRoundIndex)
        assertEquals(1, session.results.size)

        // Verify log structure: BlockStarted once for block 1, training marked isTraining=true, measured isTraining=false
        val blockStarts = logged.filterIsInstance<ExperimentLogEntry.BlockStarted>()
        assertEquals(1, blockStarts.size)
        assertEquals(3616L, blockStarts.single().seed)

        val roundStarts = logged.filterIsInstance<ExperimentLogEntry.RoundStarted>()
        assertEquals(4, roundStarts.size)
        assertTrue(roundStarts[0].isTraining)
        assertEquals(1001L, roundStarts[0].seed)
        assertNull(roundStarts[0].roundIndex)
        assertFalse(roundStarts[1].isTraining)
        assertEquals(3616L, roundStarts[1].seed)
        assertEquals(0, roundStarts[1].roundIndex)
        assertEquals(3617L, roundStarts[2].seed)
        assertEquals(1, roundStarts[2].roundIndex)
        assertEquals(3618L, roundStarts[3].seed)
        assertEquals(2, roundStarts[3].roundIndex)

        val gameEvents = logged.filterIsInstance<ExperimentLogEntry.GameEventRecorded>()
        assertEquals(2, gameEvents.size)
        assertTrue(gameEvents[0].isTraining)
        assertNull(gameEvents[0].roundIndex)
        assertFalse(gameEvents[1].isTraining)
        assertEquals(0, gameEvents[1].roundIndex)

        val blockEnds = logged.filterIsInstance<ExperimentLogEntry.BlockEnded>()
        assertEquals(1, blockEnds.size)
        assertEquals(block1Result, blockEnds.single().result)
    }

    @Test
    fun `session allows skipping training and finishes after all 4 blocks`() {
        val logged = mutableListOf<ExperimentLogEntry>()
        val session = ExperimentSession("P02") { logged += it }

        var t = 1_000L
        repeat(4) { blockIdx ->
            assertEquals(blockIdx + 1, session.currentBlock()?.position)
            repeat(3) { roundIdx ->
                session.startNextMeasuredRound(tNanos = t)
                t += ExperimentProtocol.TASK_ROUND_DURATION_NANOS
                val res = session.completeMeasuredRound(
                    score = 2,
                    errors = 0,
                    misses = 1,
                    cancelled = 0,
                    tNanos = t,
                )
                if (roundIdx < 2) {
                    assertNull(res)
                } else {
                    assertNotNull(res)
                    assertEquals(6, res!!.score)
                    assertEquals(3, res.misses)
                }
                t += 1_000_000_000L
            }
        }

        assertTrue(session.isFinished)
        assertNull(session.currentBlock())
        assertEquals(4, session.results.size)
        assertEquals(4, logged.filterIsInstance<ExperimentLogEntry.BlockStarted>().size)
        assertEquals(4, logged.filterIsInstance<ExperimentLogEntry.BlockEnded>().size)
    }

    @Test
    fun `seed equivalence across all 4 block positions is deterministic and balanced`() {
        val plan = ExperimentProtocol.planForParticipant("P01")
        val config = GameConfig(
            roundDurationNanos = ExperimentProtocol.TASK_ROUND_DURATION_NANOS,
            experimentMode = true,
        )

        fun runSeed(seed: Long): List<GameEvent.SpiritSpawned> {
            val engine = GameEngine()
            val spawned = mutableListOf<GameEvent.SpiritSpawned>()
            val start = engine.startRound(seed = seed, startNanos = 0L, config = config)
            spawned += start.events.filterIsInstance<GameEvent.SpiritSpawned>()

            var t = 0L
            val stepNanos = 500_000_000L
            while (t < ExperimentProtocol.TASK_ROUND_DURATION_NANOS) {
                t += stepNanos
                val update = engine.update(tNanos = t, scannerYawRad = 0.0)
                spawned += update.events.filterIsInstance<GameEvent.SpiritSpawned>()
            }
            assertTrue(engine.currentState().finished, "Round with seed $seed should finish at 60s")
            return spawned
        }

        val roundsByBlock = plan.blocks.map { block ->
            block.roundSeeds.map { seed ->
                val spawned = runSeed(seed)
                assertEquals(spawned, runSeed(seed), "Seed $seed must be deterministic")
                assertEquals(listOf(0L, 4L, 20L, 24L, 40L, 44L, 60L), spawned.map { it.tNanos / 1_000_000_000L })
                assertTrue(spawned.all { it.spirit.expiresAtNanos - it.spirit.spawnedAtNanos == 20_000_000_000L })
                spawned.map { it.spirit }
            }
        }

        for (rounds in roundsByBlock) {
            assertEquals(listOf(3, 5, 4), rounds.map { round -> round.count { it.type == SpiritType.WANDERING } })
        }

        val originAngles = roundsByBlock.map { rounds ->
            rounds.flatten().map { Math.toDegrees(abs(it.azimuthRad)) }
        }
        val successiveAngles = roundsByBlock.map { rounds ->
            rounds.flatMap { round ->
                round.zipWithNext { a, b ->
                    val separation = abs(a.azimuthRad - b.azimuthRad)
                    Math.toDegrees(minOf(separation, 2 * Math.PI - separation))
                }
            }
        }
        for (angles in listOf(originAngles, successiveAngles)) {
            val means = angles.map { it.average() }
            assertTrue(means.max() - means.min() <= 10.0, "Mean turns differ by more than 10°: $means")
        }
    }
}
