package ru.nsu.vrmp.shaman.experiment

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ru.nsu.vrmp.shaman.core.calibration.CalibrationProfile
import ru.nsu.vrmp.shaman.core.experiment.BlockPhase
import ru.nsu.vrmp.shaman.core.experiment.BlockResult
import ru.nsu.vrmp.shaman.core.experiment.ExperimentBlock
import ru.nsu.vrmp.shaman.core.experiment.ExperimentLogEntry
import ru.nsu.vrmp.shaman.core.experiment.ExperimentLogSink
import ru.nsu.vrmp.shaman.core.experiment.ExperimentPlan
import ru.nsu.vrmp.shaman.core.experiment.ExperimentProtocol
import ru.nsu.vrmp.shaman.core.experiment.ExperimentSession
import ru.nsu.vrmp.shaman.core.experiment.InputCondition
import ru.nsu.vrmp.shaman.core.experiment.RoundResult
import ru.nsu.vrmp.shaman.core.feedback.CommandFeedbackKind
import ru.nsu.vrmp.shaman.core.feedback.FeedbackPlanner
import ru.nsu.vrmp.shaman.core.game.CommandErrorReason
import ru.nsu.vrmp.shaman.core.game.CommandOutcome
import ru.nsu.vrmp.shaman.core.game.GameEngine
import ru.nsu.vrmp.shaman.core.game.SpiritType
import ru.nsu.vrmp.shaman.core.input.HandFrame
import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.input.TouchAction
import ru.nsu.vrmp.shaman.core.input.TouchFrame
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.orientation.HeadingTracker
import ru.nsu.vrmp.shaman.core.recognition.Gesture
import ru.nsu.vrmp.shaman.core.recognition.GestureRecognizer
import ru.nsu.vrmp.shaman.core.recognition.RecognizerEvent
import ru.nsu.vrmp.shaman.core.recognition.TouchRecognizer
import ru.nsu.vrmp.shaman.core.recording.SessionKind
import ru.nsu.vrmp.shaman.core.recording.SessionRecorder
import ru.nsu.vrmp.shaman.feedback.FeedbackPlayer
import ru.nsu.vrmp.shaman.feedback.NoOpFeedbackPlayer
import ru.nsu.vrmp.shaman.game.ArbiterAction
import ru.nsu.vrmp.shaman.game.BannerTone
import ru.nsu.vrmp.shaman.game.DebugTelemetry
import ru.nsu.vrmp.shaman.game.GameUiState
import ru.nsu.vrmp.shaman.game.TouchCommandArbiter
import ru.nsu.vrmp.shaman.recording.AndroidSessionStorage
import ru.nsu.vrmp.shaman.recording.SessionShareHelper
import ru.nsu.vrmp.shaman.settings.AppSettings
import ru.nsu.vrmp.shaman.settings.createRecognizer
import ru.nsu.vrmp.shaman.settings.recognizerParamsMap
import java.io.File

enum class ExperimentStage {
    SETUP,
    RUNNING_TRAINING,
    RUNNING_ROUND,
    BLOCK_QUESTIONNAIRE,
    RESULTS,
}

data class ExperimentUiState(
    val participantInput: String = "P01",
    val inputError: String? = null,
    val stage: ExperimentStage = ExperimentStage.SETUP,
    val plan: ExperimentPlan = ExperimentProtocol.planForParticipant("P01"),
    val currentBlock: ExperimentBlock? = null,
    val currentPhase: BlockPhase = BlockPhase.TRAINING,
    val currentRoundIndex: Int = 0,
    val completedRoundsInBlock: List<RoundResult> = emptyList(),
    val lastCompletedBlockResult: BlockResult? = null,
    val results: List<BlockResult> = emptyList(),
    val loggedEventCount: Int = 0,
    val activeGameUi: GameUiState? = null,
    val locksParticipant: Boolean = false,
    val recordedSessionCount: Int = 0,
    val exportStatus: String? = null,
) {
    val isRunning: Boolean
        get() = stage == ExperimentStage.RUNNING_TRAINING || stage == ExperimentStage.RUNNING_ROUND

    val canExport: Boolean
        get() = recordedSessionCount > 0

    val phaseLabel: String
        get() = when (stage) {
            ExperimentStage.BLOCK_QUESTIONNAIRE -> "Анкета / Следующий блок"
            ExperimentStage.RESULTS -> "Сессия завершена"
            ExperimentStage.RUNNING_TRAINING ->
                "Тренировка (1 мин · сид ${ExperimentProtocol.TRAINING_SEED})"
            ExperimentStage.RUNNING_ROUND -> {
                val roundNumber = currentRoundIndex + 1
                val roundSeed = activeGameUi?.seed
                    ?: currentBlock?.roundSeeds?.getOrNull(currentRoundIndex)
                    ?: currentBlock?.seed
                    ?: 0L
                "Раунд $roundNumber/${ExperimentProtocol.ROUNDS_PER_BLOCK} (сид $roundSeed)"
            }
            ExperimentStage.SETUP -> when (currentPhase) {
                BlockPhase.TRAINING ->
                    "Тренировка (1 мин · сид ${ExperimentProtocol.TRAINING_SEED})"
                BlockPhase.MEASURED_ROUND -> {
                    val roundNumber = currentRoundIndex + 1
                    val roundSeed = currentBlock?.roundSeeds?.getOrNull(currentRoundIndex)
                        ?: currentBlock?.seed
                        ?: 0L
                    "Раунд $roundNumber/${ExperimentProtocol.ROUNDS_PER_BLOCK} (сид $roundSeed)"
                }
            }
        }
}

/**
 * Coordinates experimental sessions per docs/PROTOCOL.md:
 * participant ID -> Latin square condition & seeds -> 1 min training (seed 1001) +
 * 3×60s measured rounds -> questionnaire -> next block, with automatic recognizer switching,
 * hardware input wiring, [SessionRecorder] persistence, and ZIP export.
 */
class ExperimentController(
    private val clockNanos: () -> Long = { SystemClock.elapsedRealtimeNanos() },
    private val feedbackPlayer: FeedbackPlayer = NoOpFeedbackPlayer,
    private val externalLogSink: ExperimentLogSink = ExperimentLogSink {},
    private val settings: AppSettings = AppSettings(),
    private val calibrationProfile: CalibrationProfile? = null,
    private val sessionStorage: AndroidSessionStorage? = null,
    private val sessionRecorderFactory: ((ExperimentBlock, String, Long) -> SessionRecorder)? = null,
) {
    private val engine = GameEngine()
    private var activeCondition: InputCondition = InputCondition.TOUCH
    private var activeRecognizer: GestureRecognizer = TouchRecognizer()
    private val headingTracker = HeadingTracker(calibrationProfile?.zeroHeadingRotation ?: Quat.IDENTITY)
    private val arbiter = TouchCommandArbiter()
    private val feedbackPlanner = FeedbackPlanner()

    private val recorderLock = Any()
    private var activeRecorder: SessionRecorder? = null
    private var activeRecorderBlockPosition: Int? = null
    private val recordedSessionDirs = mutableListOf<File>()

    private val recordedLog = mutableListOf<ExperimentLogEntry>()
    private val combinedSink = ExperimentLogSink { entry ->
        recordedLog += entry
        externalLogSink.record(entry)
        synchronized(recorderLock) {
            activeRecorder?.asExperimentLogSink()?.record(entry)
        }
    }

    private var session = ExperimentSession("P01", combinedSink)
    private var scannerYawRad = 0.0
    private var bannerTitle = "Блок эксперимента"
    private var bannerSubtitle = "Доп. события отключены · полный лог"
    private var bannerTone = BannerTone.NEUTRAL
    private var debugTelemetry = DebugTelemetry()

    var uiState by mutableStateOf(
        ExperimentUiState(
            participantInput = "P01",
            plan = session.plan,
            currentBlock = session.currentBlock(),
            currentPhase = session.currentPhase,
            currentRoundIndex = session.currentRoundIndex,
        ),
    )
        private set

    fun onParticipantIdChanged(raw: String) {
        if (uiState.locksParticipant) return
        val cleaned = raw.uppercase().take(4)
        val parsed = runCatching { ExperimentProtocol.planForParticipant(cleaned) }
        if (parsed.isSuccess) {
            val plan = parsed.getOrThrow()
            closeActiveRecorder()
            recordedSessionDirs.clear()
            recordedLog.clear()
            session = ExperimentSession(plan.participantId, combinedSink)
            uiState = uiState.copy(
                participantInput = cleaned,
                inputError = null,
                plan = plan,
                currentBlock = session.currentBlock(),
                currentPhase = session.currentPhase,
                currentRoundIndex = session.currentRoundIndex,
                completedRoundsInBlock = emptyList(),
                recordedSessionCount = 0,
                exportStatus = null,
            )
        } else {
            uiState = uiState.copy(
                participantInput = cleaned,
                inputError = "Формат кода: P01–P99",
            )
        }
    }

    fun startTrainingRound() {
        if (uiState.inputError != null || session.isFinished) return
        val block = session.currentBlock() ?: return
        val now = clockNanos()
        ensureRecorderForBlock(block, ExperimentProtocol.TRAINING_SEED)
        configureRecognizerFor(block.condition)

        val config = session.startTrainingRound(
            tNanos = now,
            roundDurationNanos = ExperimentProtocol.TRAINING_DURATION_NANOS,
        )

        val started = engine.startRound(
            seed = ExperimentProtocol.TRAINING_SEED,
            startNanos = now,
            config = config,
        )
        session.recordGameEvents(started.events)

        bannerTitle = "Тренировка (1 мин · сид ${ExperimentProtocol.TRAINING_SEED})"
        bannerSubtitle = "${conditionLabel(block.condition)} · доп. события отключены"
        bannerTone = BannerTone.NEUTRAL

        uiState = uiState.copy(
            stage = ExperimentStage.RUNNING_TRAINING,
            currentBlock = block,
            currentPhase = session.currentPhase,
            currentRoundIndex = session.currentRoundIndex,
            completedRoundsInBlock = session.completedRoundsInBlock,
            loggedEventCount = recordedLog.size,
            locksParticipant = true,
            recordedSessionCount = recordedSessionDirs.size,
            activeGameUi = GameUiState(
                roundNumber = 0,
                seed = ExperimentProtocol.TRAINING_SEED,
                game = started.state,
                arbiter = arbiter.snapshot(now),
                bannerTitle = bannerTitle,
                bannerSubtitle = bannerSubtitle,
                bannerTone = bannerTone,
                inputMode = block.condition,
                debugOverlayEnabled = settings.debugOverlayEnabled,
                debugTelemetry = debugTelemetry,
            ),
        )
    }

    fun startNextMeasuredRound() {
        if (uiState.inputError != null || session.isFinished) return
        val block = session.currentBlock() ?: return
        val roundIdx = session.currentRoundIndex
        val roundSeed = session.currentMeasuredRoundSeed() ?: return
        val now = clockNanos()
        ensureRecorderForBlock(block, roundSeed)
        configureRecognizerFor(block.condition)

        val config = session.startNextMeasuredRound(
            tNanos = now,
            roundDurationNanos = ExperimentProtocol.TASK_ROUND_DURATION_NANOS,
        )

        val started = engine.startRound(
            seed = roundSeed,
            startNanos = now,
            config = config,
        )
        session.recordGameEvents(started.events)

        val roundNumber = roundIdx + 1
        bannerTitle = "Раунд $roundNumber/${ExperimentProtocol.ROUNDS_PER_BLOCK} (сид $roundSeed)"
        bannerSubtitle = "Условие: ${conditionLabel(block.condition)} · доп. события отключены"
        bannerTone = BannerTone.NEUTRAL

        uiState = uiState.copy(
            stage = ExperimentStage.RUNNING_ROUND,
            currentBlock = block,
            currentPhase = session.currentPhase,
            currentRoundIndex = session.currentRoundIndex,
            completedRoundsInBlock = session.completedRoundsInBlock,
            loggedEventCount = recordedLog.size,
            locksParticipant = true,
            recordedSessionCount = recordedSessionDirs.size,
            activeGameUi = GameUiState(
                roundNumber = roundNumber,
                seed = roundSeed,
                game = started.state,
                arbiter = arbiter.snapshot(now),
                bannerTitle = bannerTitle,
                bannerSubtitle = bannerSubtitle,
                bannerTone = bannerTone,
                inputMode = block.condition,
                debugOverlayEnabled = settings.debugOverlayEnabled,
                debugTelemetry = debugTelemetry,
            ),
        )
    }

    fun tickBlock() {
        val active = uiState.activeGameUi ?: return
        val now = clockNanos()
        val res = engine.update(now, scannerYawRad)
        session.recordGameEvents(res.events)
        val snap = arbiter.advance(now)
        if (!res.state.finished) {
            feedbackPlanner.poll(res.state.beamProximity, attackActive = false, tNanos = now)?.let(feedbackPlayer::play)
        }
        uiState = uiState.copy(
            loggedEventCount = recordedLog.size,
            activeGameUi = active.copy(game = res.state, arbiter = snap),
        )
    }

    fun onSwipeScan(deltaYawRad: Double) {
        val active = uiState.activeGameUi ?: return
        if (activeCondition != InputCondition.TOUCH) return
        val now = clockNanos()
        val frame = TouchFrame(now, TouchAction.Scan(deltaYawRad))
        synchronized(recorderLock) { activeRecorder?.recordTouch(frame) }
        activeRecognizer.onFrame(frame)
        scannerYawRad = GameEngine.normalizeAngleRad(scannerYawRad + deltaYawRad)
        debugTelemetry = debugTelemetry.copy(yawDeg = Math.toDegrees(scannerYawRad))
        val res = engine.update(now, scannerYawRad)
        session.recordGameEvents(res.events)
        val snap = arbiter.advance(now)
        uiState = uiState.copy(
            loggedEventCount = recordedLog.size,
            activeGameUi = active.copy(
                game = res.state,
                arbiter = snap,
                debugTelemetry = debugTelemetry,
            ),
        )
    }

    fun onImuFrame(frame: ImuFrame) {
        val active = uiState.activeGameUi ?: return
        if (activeCondition == InputCondition.TOUCH) return
        synchronized(recorderLock) { activeRecorder?.recordImu(frame) }

        scannerYawRad = headingTracker.update(frame)
        debugTelemetry = debugTelemetry.copy(
            linAccNorm = frame.linAcc.norm(),
            gyroNorm = frame.gyro.norm(),
            yawDeg = Math.toDegrees(scannerYawRad),
        )
        val res = engine.update(frame.tNanos, scannerYawRad)
        session.recordGameEvents(res.events)

        if (activeCondition == InputCondition.THRESHOLD || activeCondition == InputCondition.DTW) {
            val events = activeRecognizer.onFrame(frame)
            processRecognizerEvents(events, frame.tNanos)
        } else {
            arbiter.advance(frame.tNanos)
        }
        if (!res.state.finished) {
            feedbackPlanner.poll(res.state.beamProximity, attackActive = false, tNanos = frame.tNanos)
                ?.let(feedbackPlayer::play)
        }
        publishActiveGame(active, frame.tNanos)
    }

    fun onHandFrame(frame: HandFrame) {
        val active = uiState.activeGameUi ?: return
        if (activeCondition != InputCondition.CAMERA) return
        synchronized(recorderLock) { activeRecorder?.recordHand(frame) }

        debugTelemetry = debugTelemetry.copy(handPresent = frame.present)
        val events = activeRecognizer.onFrame(frame)
        processRecognizerEvents(events, frame.tNanos)
        publishActiveGame(active, frame.tNanos)
    }

    fun onGestureButton(gesture: Gesture) {
        val active = uiState.activeGameUi ?: return
        if (activeCondition != InputCondition.TOUCH) return
        val now = clockNanos()
        val frame = TouchFrame(now, TouchAction.Press(gesture))
        synchronized(recorderLock) { activeRecorder?.recordTouch(frame) }
        val events = activeRecognizer.onFrame(frame)
        processRecognizerEvents(events, now)
        publishActiveGame(active, now)
    }

    fun finishCurrentRound() {
        val state = engine.currentState()
        val now = clockNanos()
        when (uiState.stage) {
            ExperimentStage.RUNNING_TRAINING -> {
                session.completeTrainingRound(
                    score = state.score,
                    errors = state.errors,
                    misses = state.misses,
                    cancelled = state.cancelledCount,
                    tNanos = now,
                )
                synchronized(recorderLock) { activeRecorder?.flush() }
                uiState = uiState.copy(
                    stage = ExperimentStage.SETUP,
                    currentBlock = session.currentBlock(),
                    currentPhase = session.currentPhase,
                    currentRoundIndex = session.currentRoundIndex,
                    completedRoundsInBlock = session.completedRoundsInBlock,
                    loggedEventCount = recordedLog.size,
                    activeGameUi = null,
                )
            }

            ExperimentStage.RUNNING_ROUND -> {
                val blockResult = session.completeMeasuredRound(
                    score = state.score,
                    errors = state.errors,
                    misses = state.misses,
                    cancelled = state.cancelledCount,
                    tNanos = now,
                )
                if (blockResult != null) {
                    closeActiveRecorder()
                } else {
                    synchronized(recorderLock) { activeRecorder?.flush() }
                }
                uiState = uiState.copy(
                    stage = if (blockResult != null) ExperimentStage.BLOCK_QUESTIONNAIRE else ExperimentStage.SETUP,
                    currentBlock = session.currentBlock(),
                    currentPhase = session.currentPhase,
                    currentRoundIndex = session.currentRoundIndex,
                    completedRoundsInBlock = session.completedRoundsInBlock,
                    lastCompletedBlockResult = blockResult,
                    results = session.results.toList(),
                    loggedEventCount = recordedLog.size,
                    activeGameUi = null,
                )
            }

            else -> Unit
        }
    }

    fun proceedAfterQuestionnaire() {
        if (uiState.stage != ExperimentStage.BLOCK_QUESTIONNAIRE) return
        uiState = uiState.copy(
            stage = if (session.isFinished) ExperimentStage.RESULTS else ExperimentStage.SETUP,
            currentBlock = session.currentBlock(),
            currentPhase = session.currentPhase,
            currentRoundIndex = session.currentRoundIndex,
            completedRoundsInBlock = session.completedRoundsInBlock,
            lastCompletedBlockResult = null,
        )
    }

    fun onExportZip(activityContext: Context) {
        closeActiveRecorder()
        val storage = sessionStorage ?: AndroidSessionStorage(activityContext.applicationContext)
        val dirs = synchronized(recorderLock) { recordedSessionDirs.filter { it.isDirectory } }
        if (dirs.isEmpty()) {
            feedbackPlayer.play(FeedbackPlanner.commandCue(CommandFeedbackKind.ERROR))
            uiState = uiState.copy(exportStatus = "Нет записанных сессий для экспорта")
            return
        }
        val archiveName = "${uiState.plan.participantId}_experiment_${(clockNanos() / 1_000_000L).coerceAtLeast(0L)}"
        runCatching {
            SessionShareHelper.shareSessions(
                context = activityContext,
                storage = storage,
                sessionDirs = dirs,
                archiveName = archiveName,
                chooserTitle = "Экспорт эксперимента (${uiState.plan.participantId})",
            )
        }.onSuccess { zipFile ->
            uiState = uiState.copy(exportStatus = "Архив готов: ${zipFile.name}")
        }.onFailure { err ->
            feedbackPlayer.play(FeedbackPlanner.commandCue(CommandFeedbackKind.ERROR))
            uiState = uiState.copy(exportStatus = "Ошибка экспорта: ${err.message ?: "не удалось упаковать"}")
        }
    }

    fun resetSession() {
        closeActiveRecorder()
        recordedSessionDirs.clear()
        val id = uiState.plan.participantId
        recordedLog.clear()
        session = ExperimentSession(id, combinedSink)
        uiState = ExperimentUiState(
            participantInput = id,
            plan = session.plan,
            currentBlock = session.currentBlock(),
            currentPhase = session.currentPhase,
            currentRoundIndex = session.currentRoundIndex,
        )
    }

    fun close() {
        closeActiveRecorder()
    }

    private fun configureRecognizerFor(condition: InputCondition) {
        activeCondition = condition
        activeRecognizer = createRecognizer(condition, settings, calibrationProfile)
        activeRecognizer.reset()
        arbiter.reset()
        feedbackPlanner.reset()
        scannerYawRad = if (condition == InputCondition.TOUCH) 0.0 else headingTracker.currentYawRad
    }

    private fun ensureRecorderForBlock(block: ExperimentBlock, seed: Long) {
        synchronized(recorderLock) {
            if (activeRecorder != null && activeRecorderBlockPosition == block.position) return
            closeActiveRecorderLocked()
            val factory = sessionRecorderFactory
            val recorder = when {
                factory != null -> factory(block, session.plan.participantId, seed)
                sessionStorage != null -> {
                    val ts = (clockNanos() / 1_000_000L).coerceAtLeast(0L)
                    val condName = block.condition.name.lowercase()
                    val sessionId = "${session.plan.participantId}_b${block.position}_${condName}_$ts"
                    val meta = AndroidSessionStorage.defaultDeviceMeta(
                        context = sessionStorage.contextForMeta(),
                        sessionId = sessionId,
                        kind = SessionKind.EXPERIMENT,
                        participantId = session.plan.participantId,
                        condition = condName,
                        seed = seed,
                        recognizerParams = recognizerParamsMap(block.condition, settings, calibrationProfile),
                    )
                    sessionStorage.openRecorder(meta = meta, writeLabelsFile = false)
                }
                else -> null
            }
            if (recorder != null) {
                activeRecorder = recorder
                activeRecorderBlockPosition = block.position
                val dir = recorder.sessionDir.toFile()
                if (dir !in recordedSessionDirs) {
                    recordedSessionDirs += dir
                }
            }
        }
    }

    private fun closeActiveRecorder() {
        synchronized(recorderLock) {
            closeActiveRecorderLocked()
        }
    }

    private fun closeActiveRecorderLocked() {
        activeRecorder?.runCatching { close() }
        activeRecorder = null
        activeRecorderBlockPosition = null
    }

    private fun processRecognizerEvents(events: List<RecognizerEvent>, tNanos: Long) {
        arbiter.advance(tNanos)
        for (event in events) {
            synchronized(recorderLock) {
                activeRecorder?.recordRecognizerEvent(event, activeRecognizer.id)
            }
            debugTelemetry = debugTelemetry.copy(
                lastEventText = when (event) {
                    is RecognizerEvent.Candidate -> "CANDIDATE ${event.gesture.name}"
                    is RecognizerEvent.Detected -> "DETECTED ${event.gesture.name}"
                    is RecognizerEvent.Rejected -> "REJECTED (${event.reason})"
                },
            )
            if (event is RecognizerEvent.Candidate) {
                feedbackPlayer.play(FeedbackPlanner.commandCue(CommandFeedbackKind.CANDIDATE))
            }
            val (_, action) = arbiter.onEvent(event)
            if (action != null) {
                executeAction(action)
            } else if (event is RecognizerEvent.Rejected) {
                feedbackPlayer.play(FeedbackPlanner.commandCue(CommandFeedbackKind.ERROR))
            }
        }
    }

    private fun publishActiveGame(active: GameUiState, now: Long) {
        uiState = uiState.copy(
            loggedEventCount = recordedLog.size,
            activeGameUi = active.copy(
                game = engine.currentState(),
                arbiter = arbiter.snapshot(now),
                bannerTitle = bannerTitle,
                bannerSubtitle = bannerSubtitle,
                bannerTone = bannerTone,
                debugTelemetry = debugTelemetry,
            ),
        )
    }

    private fun executeAction(action: ArbiterAction) {
        when (action) {
            is ArbiterAction.Apply -> {
                val res = engine.applyCommand(action.commandId, action.gesture, action.tNanos)
                session.recordGameEvents(res.events)
                when (val outcome = res.outcome) {
                    is CommandOutcome.Success -> {
                        feedbackPlayer.play(FeedbackPlanner.commandCue(CommandFeedbackKind.CONFIRMED))
                        bannerTitle = if (outcome.spiritType == SpiritType.WANDERING) "Дух пойман" else "Злой дух изгнан"
                        bannerSubtitle = "Записано в лог эксперимента"
                        bannerTone = BannerTone.SUCCESS
                    }

                    is CommandOutcome.Error -> {
                        feedbackPlayer.play(FeedbackPlanner.commandCue(CommandFeedbackKind.ERROR))
                        bannerTitle = when (outcome.reason) {
                            CommandErrorReason.NO_SPIRIT_IN_CONE -> "Промах: вне конуса"
                            CommandErrorReason.WRONG_GESTURE -> "Неверная команда"
                            else -> "Ошибка команды"
                        }
                        bannerSubtitle = "Можно отменить в течение 2 с"
                        bannerTone = BannerTone.ERROR
                    }

                    else -> Unit
                }
            }

            is ArbiterAction.Cancel -> {
                val res = engine.cancelCommand(action.commandId, action.tNanos)
                session.recordGameEvents(res.events)
                if (res.outcome is CommandOutcome.Cancelled) {
                    feedbackPlayer.play(FeedbackPlanner.commandCue(CommandFeedbackKind.CANCELLED))
                    bannerTitle = "Команда отменена"
                    bannerSubtitle = "Откат записан в лог"
                    bannerTone = BannerTone.WARNING
                }
            }
        }
    }

    companion object {
        fun conditionLabel(condition: InputCondition): String = when (condition) {
            InputCondition.TOUCH -> "Тач"
            InputCondition.THRESHOLD -> "Пороги"
            InputCondition.DTW -> "DTW"
            InputCondition.CAMERA -> "Камера"
        }
    }
}
