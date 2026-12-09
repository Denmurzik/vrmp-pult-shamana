package ru.nsu.vrmp.shaman.core.experiment

import ru.nsu.vrmp.shaman.core.game.GameConfig
import ru.nsu.vrmp.shaman.core.game.GameEvent

enum class InputCondition(val id: String) {
    TOUCH("touch"),
    THRESHOLD("threshold"),
    DTW("dtw"),
    CAMERA("camera"),
}

enum class BlockPhase {
    TRAINING,
    MEASURED_ROUND,
}

data class ExperimentBlock(
    val position: Int,
    val condition: InputCondition,
    val seed: Long,
    val roundSeeds: List<Long> = List(ExperimentProtocol.ROUNDS_PER_BLOCK) { idx -> seed + idx },
)

data class ExperimentPlan(
    val participantId: String,
    val latinSquareRow: Int,
    val blocks: List<ExperimentBlock>,
)

data class RoundResult(
    val roundIndex: Int,
    val seed: Long,
    val score: Int,
    val errors: Int,
    val misses: Int,
    val cancelled: Int,
)

data class BlockResult(
    val block: ExperimentBlock,
    val score: Int,
    val errors: Int,
    val misses: Int,
    val cancelled: Int,
    val rounds: List<RoundResult> = emptyList(),
)

sealed interface ExperimentLogEntry {
    val participantId: String
    val position: Int
    val condition: InputCondition
    val tNanos: Long

    data class BlockStarted(
        override val participantId: String,
        override val position: Int,
        override val condition: InputCondition,
        val seed: Long,
        override val tNanos: Long,
        val roundSeeds: List<Long> = List(ExperimentProtocol.ROUNDS_PER_BLOCK) { idx -> seed + idx },
    ) : ExperimentLogEntry

    data class RoundStarted(
        override val participantId: String,
        override val position: Int,
        override val condition: InputCondition,
        val seed: Long,
        val isTraining: Boolean,
        val roundIndex: Int?,
        override val tNanos: Long,
    ) : ExperimentLogEntry

    data class GameEventRecorded(
        override val participantId: String,
        override val position: Int,
        override val condition: InputCondition,
        val event: GameEvent,
        val isTraining: Boolean = false,
        val roundIndex: Int? = null,
    ) : ExperimentLogEntry {
        override val tNanos: Long get() = event.tNanos
    }

    data class RoundEnded(
        override val participantId: String,
        override val position: Int,
        override val condition: InputCondition,
        val seed: Long,
        val isTraining: Boolean,
        val roundIndex: Int?,
        val score: Int,
        val errors: Int,
        val misses: Int,
        val cancelled: Int,
        override val tNanos: Long,
    ) : ExperimentLogEntry

    data class BlockEnded(
        override val participantId: String,
        override val position: Int,
        override val condition: InputCondition,
        val result: BlockResult,
        override val tNanos: Long,
    ) : ExperimentLogEntry
}

fun interface ExperimentLogSink {
    fun record(entry: ExperimentLogEntry)
}

/**
 * Balanced Williams 4×4 Latin square and position-bound seeds per docs/PROTOCOL.md.
 */
object ExperimentProtocol {

    private val PARTICIPANT_PATTERN = Regex("^P(\\d{2})$")

    private val LATIN_SQUARE_ROWS: List<List<InputCondition>> = listOf(
        listOf(InputCondition.TOUCH, InputCondition.THRESHOLD, InputCondition.CAMERA, InputCondition.DTW),
        listOf(InputCondition.THRESHOLD, InputCondition.DTW, InputCondition.TOUCH, InputCondition.CAMERA),
        listOf(InputCondition.DTW, InputCondition.CAMERA, InputCondition.THRESHOLD, InputCondition.TOUCH),
        listOf(InputCondition.CAMERA, InputCondition.TOUCH, InputCondition.DTW, InputCondition.THRESHOLD),
    )

    private val POSITION_SEEDS: List<Long> = listOf(3616L, 1201L, 11542L, 8353L)

    const val TRAINING_SEED: Long = 1001L
    const val TRAINING_DURATION_NANOS: Long = 60_000_000_000L
    const val TASK_ROUND_DURATION_NANOS: Long = 60_000_000_000L
    const val ROUNDS_PER_BLOCK: Int = 3

    fun planForParticipant(rawId: String): ExperimentPlan {
        val normalized = rawId.trim().uppercase()
        val match = PARTICIPANT_PATTERN.matchEntire(normalized)
            ?: throw IllegalArgumentException("Participant ID must follow P01..P99 format, got '$rawId'")
        val number = match.groupValues[1].toInt()
        require(number >= 1) { "Participant number must be >= 1, got '$rawId'" }

        val rowIndex = (number - 1) % LATIN_SQUARE_ROWS.size
        val conditions = LATIN_SQUARE_ROWS[rowIndex]
        val blocks = conditions.mapIndexed { idx, condition ->
            val baseSeed = POSITION_SEEDS[idx]
            ExperimentBlock(
                position = idx + 1,
                condition = condition,
                seed = baseSeed,
                roundSeeds = List(ROUNDS_PER_BLOCK) { roundIdx -> baseSeed + roundIdx },
            )
        }
        return ExperimentPlan(
            participantId = normalized,
            latinSquareRow = rowIndex + 1,
            blocks = blocks,
        )
    }
}

/**
 * Tracks execution of the 4 experimental blocks for one participant (1 min training + 3×60s measured rounds)
 * and forwards structured lifecycle/game events to [logSink] (backed by SessionRecorder).
 */
class ExperimentSession(
    participantId: String,
    private val logSink: ExperimentLogSink = ExperimentLogSink {},
) {
    val plan: ExperimentPlan = ExperimentProtocol.planForParticipant(participantId)

    private val _results = mutableListOf<BlockResult>()
    val results: List<BlockResult> get() = _results

    private var currentBlockIndex = 0
    val isFinished: Boolean get() = currentBlockIndex >= plan.blocks.size

    var currentPhase: BlockPhase = BlockPhase.TRAINING
        private set

    var currentRoundIndex: Int = 0
        private set

    private var blockStarted = false
    private var activeIsTraining = false
    private var activeRoundIndex: Int? = null
    private val currentBlockRounds = mutableListOf<RoundResult>()

    val completedRoundsInBlock: List<RoundResult> get() = currentBlockRounds.toList()

    fun currentBlock(): ExperimentBlock? = plan.blocks.getOrNull(currentBlockIndex)

    fun currentMeasuredRoundSeed(): Long? = currentBlock()?.roundSeeds?.getOrNull(currentRoundIndex)

    fun startTrainingRound(
        tNanos: Long,
        roundDurationNanos: Long = ExperimentProtocol.TRAINING_DURATION_NANOS,
    ): GameConfig {
        val block = currentBlock()
            ?: throw IllegalStateException("Experiment session already finished")
        ensureBlockStarted(block, tNanos)
        currentPhase = BlockPhase.TRAINING
        activeIsTraining = true
        activeRoundIndex = null
        logSink.record(
            ExperimentLogEntry.RoundStarted(
                participantId = plan.participantId,
                position = block.position,
                condition = block.condition,
                seed = ExperimentProtocol.TRAINING_SEED,
                isTraining = true,
                roundIndex = null,
                tNanos = tNanos,
            ),
        )
        return GameConfig(
            roundDurationNanos = roundDurationNanos,
            experimentMode = true,
        )
    }

    fun completeTrainingRound(
        score: Int,
        errors: Int,
        misses: Int,
        cancelled: Int,
        tNanos: Long,
    ) {
        val block = currentBlock()
            ?: throw IllegalStateException("Experiment session already finished")
        logSink.record(
            ExperimentLogEntry.RoundEnded(
                participantId = plan.participantId,
                position = block.position,
                condition = block.condition,
                seed = ExperimentProtocol.TRAINING_SEED,
                isTraining = true,
                roundIndex = null,
                score = score,
                errors = errors,
                misses = misses,
                cancelled = cancelled,
                tNanos = tNanos,
            ),
        )
        currentPhase = BlockPhase.MEASURED_ROUND
        activeIsTraining = false
        activeRoundIndex = null
    }

    fun startNextMeasuredRound(
        tNanos: Long,
        roundDurationNanos: Long = ExperimentProtocol.TASK_ROUND_DURATION_NANOS,
    ): GameConfig {
        val block = currentBlock()
            ?: throw IllegalStateException("Experiment session already finished")
        val roundSeed = block.roundSeeds.getOrNull(currentRoundIndex)
            ?: throw IllegalStateException("All measured rounds for block ${block.position} already completed")
        ensureBlockStarted(block, tNanos)
        currentPhase = BlockPhase.MEASURED_ROUND
        activeIsTraining = false
        activeRoundIndex = currentRoundIndex
        logSink.record(
            ExperimentLogEntry.RoundStarted(
                participantId = plan.participantId,
                position = block.position,
                condition = block.condition,
                seed = roundSeed,
                isTraining = false,
                roundIndex = currentRoundIndex,
                tNanos = tNanos,
            ),
        )
        return GameConfig(
            roundDurationNanos = roundDurationNanos,
            experimentMode = true,
        )
    }

    fun recordGameEvents(events: List<GameEvent>) {
        val block = currentBlock() ?: return
        events.forEach { event ->
            logSink.record(
                ExperimentLogEntry.GameEventRecorded(
                    participantId = plan.participantId,
                    position = block.position,
                    condition = block.condition,
                    event = event,
                    isTraining = activeIsTraining,
                    roundIndex = activeRoundIndex,
                ),
            )
        }
    }

    /**
     * Records the result of the current measured round.
     * Returns the aggregated [BlockResult] and advances to the next condition block ONLY after round 3 completes;
     * returns `null` after rounds 1 and 2.
     */
    fun completeMeasuredRound(
        score: Int,
        errors: Int,
        misses: Int,
        cancelled: Int,
        tNanos: Long,
    ): BlockResult? {
        val block = currentBlock()
            ?: throw IllegalStateException("Experiment session already finished")
        val roundIdx = currentRoundIndex
        val roundSeed = block.roundSeeds.getOrNull(roundIdx)
            ?: throw IllegalStateException("All measured rounds for block ${block.position} already completed")

        val roundResult = RoundResult(
            roundIndex = roundIdx,
            seed = roundSeed,
            score = score,
            errors = errors,
            misses = misses,
            cancelled = cancelled,
        )
        currentBlockRounds += roundResult
        logSink.record(
            ExperimentLogEntry.RoundEnded(
                participantId = plan.participantId,
                position = block.position,
                condition = block.condition,
                seed = roundSeed,
                isTraining = false,
                roundIndex = roundIdx,
                score = score,
                errors = errors,
                misses = misses,
                cancelled = cancelled,
                tNanos = tNanos,
            ),
        )

        activeIsTraining = false
        activeRoundIndex = null
        currentRoundIndex += 1

        if (currentRoundIndex < block.roundSeeds.size) {
            return null
        }

        val aggregated = BlockResult(
            block = block,
            score = currentBlockRounds.sumOf { it.score },
            errors = currentBlockRounds.sumOf { it.errors },
            misses = currentBlockRounds.sumOf { it.misses },
            cancelled = currentBlockRounds.sumOf { it.cancelled },
            rounds = currentBlockRounds.toList(),
        )
        _results += aggregated
        logSink.record(
            ExperimentLogEntry.BlockEnded(
                participantId = plan.participantId,
                position = block.position,
                condition = block.condition,
                result = aggregated,
                tNanos = tNanos,
            ),
        )

        currentBlockIndex += 1
        currentBlockRounds.clear()
        currentRoundIndex = 0
        currentPhase = BlockPhase.TRAINING
        blockStarted = false
        return aggregated
    }

    private fun ensureBlockStarted(block: ExperimentBlock, tNanos: Long) {
        if (blockStarted) return
        blockStarted = true
        logSink.record(
            ExperimentLogEntry.BlockStarted(
                participantId = plan.participantId,
                position = block.position,
                condition = block.condition,
                seed = block.seed,
                tNanos = tNanos,
                roundSeeds = block.roundSeeds,
            ),
        )
    }
}
