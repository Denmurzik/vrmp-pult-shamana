package ru.nsu.vrmp.shaman.ui.experiment

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import ru.nsu.vrmp.shaman.camera.HandCamera
import ru.nsu.vrmp.shaman.core.calibration.CalibrationProfile
import ru.nsu.vrmp.shaman.core.experiment.BlockPhase
import ru.nsu.vrmp.shaman.core.experiment.ExperimentProtocol
import ru.nsu.vrmp.shaman.core.experiment.InputCondition
import ru.nsu.vrmp.shaman.core.recognition.Gesture
import ru.nsu.vrmp.shaman.experiment.ExperimentController
import ru.nsu.vrmp.shaman.experiment.ExperimentStage
import ru.nsu.vrmp.shaman.experiment.ExperimentUiState
import ru.nsu.vrmp.shaman.feedback.AndroidFeedbackPlayer
import ru.nsu.vrmp.shaman.recording.AndroidSessionStorage
import ru.nsu.vrmp.shaman.sensors.AndroidImuStream
import ru.nsu.vrmp.shaman.settings.AppSettings
import ru.nsu.vrmp.shaman.ui.components.ScreenHeader
import ru.nsu.vrmp.shaman.ui.game.GameScreen
import ru.nsu.vrmp.shaman.ui.theme.ShamanTheme

@Composable
fun ExperimentRoute(
    lifecycle: Lifecycle? = null,
    settings: AppSettings = AppSettings(),
    calibrationProfile: CalibrationProfile? = null,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val activityContext = LocalContext.current
    val appContext = activityContext.applicationContext
    val mainExecutor = remember(appContext) { ContextCompat.getMainExecutor(appContext) }
    val imuStream = remember(appContext) { AndroidImuStream(appContext) }
    val storage = remember(appContext) { AndroidSessionStorage(appContext) }
    val feedbackPlayer = remember { AndroidFeedbackPlayer(appContext) }

    var cameraGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var cameraError by remember { mutableStateOf<String?>(null) }
    val requestCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraGranted = granted
        cameraError = if (granted) null else "Нет доступа к камере для блока «Камера»"
    }

    val controller = remember(feedbackPlayer, storage, settings, calibrationProfile) {
        ExperimentController(
            feedbackPlayer = feedbackPlayer,
            settings = settings,
            calibrationProfile = calibrationProfile,
            sessionStorage = storage,
        )
    }
    DisposableEffect(feedbackPlayer, controller) {
        onDispose {
            controller.close()
            feedbackPlayer.release()
        }
    }
    val state = controller.uiState
    val activeCondition = state.activeGameUi?.inputMode ?: state.currentBlock?.condition

    LaunchedEffect(state.stage, state.activeGameUi?.seed, state.activeGameUi?.game?.finished) {
        while (
            controller.uiState.isRunning &&
            controller.uiState.activeGameUi?.game?.finished == false
        ) {
            delay(50L)
            controller.tickBlock()
        }
    }

    val needsImu = state.isRunning && activeCondition != null && activeCondition != InputCondition.TOUCH
    if (needsImu && lifecycle != null) {
        LaunchedEffect(lifecycle, controller, activeCondition) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val active = java.util.concurrent.atomic.AtomicBoolean(true)
                val listener: (ru.nsu.vrmp.shaman.core.input.ImuFrame) -> Unit = { frame ->
                    if (active.get()) {
                        mainExecutor.execute { if (active.get()) controller.onImuFrame(frame) }
                    }
                }
                imuStream.addListener(listener)
                imuStream.start()
                try {
                    awaitCancellation()
                } finally {
                    active.set(false)
                    imuStream.removeListener(listener)
                    imuStream.stop()
                }
            }
        }
    }

    val lifecycleOwner = LocalView.current.findViewTreeLifecycleOwner()
    val needsCamera = state.isRunning && activeCondition == InputCondition.CAMERA
    if (needsCamera && cameraGranted && lifecycleOwner != null) {
        DisposableEffect(lifecycleOwner, controller) {
            val camera = HandCamera(
                context = appContext,
                owner = lifecycleOwner,
                onPreview = { preview ->
                    cameraError = null
                    controller.onHandFrame(preview.result.frame)
                },
                onError = {
                    cameraError = "Ошибка камеры или MediaPipe"
                },
            )
            camera.start()
            onDispose { camera.close() }
        }
    }

    val cameraWarning = when {
        !needsCamera -> null
        !cameraGranted -> "Для блока «Камера» нужен доступ к фронтальной камере"
        cameraError != null -> cameraError
        else -> null
    }

    ExperimentScreen(
        state = state,
        onParticipantChange = controller::onParticipantIdChanged,
        onStartTraining = controller::startTrainingRound,
        onStartMeasuredRound = controller::startNextMeasuredRound,
        onSwipeScan = controller::onSwipeScan,
        onCatch = { controller.onGestureButton(Gesture.CATCH) },
        onBanish = { controller.onGestureButton(Gesture.BANISH) },
        onCancel = { controller.onGestureButton(Gesture.CANCEL) },
        onCompleteRound = controller::finishCurrentRound,
        onProceedAfterQuestionnaire = controller::proceedAfterQuestionnaire,
        onExportZip = { controller.onExportZip(activityContext) },
        onResetSession = controller::resetSession,
        onBack = onBack,
        cameraWarning = cameraWarning,
        onRequestCamera = if (needsCamera && !cameraGranted) {
            { requestCamera.launch(Manifest.permission.CAMERA) }
        } else {
            null
        },
        modifier = modifier,
    )
}

@Composable
fun ExperimentScreen(
    state: ExperimentUiState,
    onParticipantChange: (String) -> Unit,
    onStartTraining: () -> Unit,
    onStartMeasuredRound: () -> Unit,
    onSwipeScan: (Double) -> Unit,
    onCatch: () -> Unit,
    onBanish: () -> Unit,
    onCancel: () -> Unit,
    onCompleteRound: () -> Unit,
    onProceedAfterQuestionnaire: () -> Unit,
    onExportZip: () -> Unit = {},
    onResetSession: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    cameraWarning: String? = null,
    onRequestCamera: (() -> Unit)? = null,
) {
    var showExitDialog by remember { mutableStateOf(false) }
    var showEarlyFinishDialog by remember { mutableStateOf(false) }
    val hasActiveSession = state.stage != ExperimentStage.SETUP ||
        state.results.isNotEmpty() ||
        state.loggedEventCount > 0

    val guardedBack: (() -> Unit)? = onBack?.let { exit ->
        {
            if (hasActiveSession && state.stage != ExperimentStage.RESULTS) {
                showExitDialog = true
            } else {
                exit()
            }
        }
    }

    if (onBack != null && hasActiveSession && state.stage != ExperimentStage.RESULTS) {
        BackHandler { showExitDialog = true }
    }

    if (showExitDialog && onBack != null) {
        AlertDialog(
            onDismissRequest = { showExitDialog = false },
            title = { Text("Прервать сессию?") },
            text = { Text("Текущий прогресс эксперимента будет остановлен. Записанные события сохранятся в файлах сессии.") },
            confirmButton = {
                Button(
                    onClick = {
                        showExitDialog = false
                        onBack()
                    },
                ) {
                    Text("Прервать")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExitDialog = false }) {
                    Text("Продолжить")
                }
            },
        )
    }

    if (showEarlyFinishDialog) {
        AlertDialog(
            onDismissRequest = { showEarlyFinishDialog = false },
            title = { Text("Завершить раунд досрочно?") },
            text = { Text("Таймер ещё идёт. Досрочное завершение зафиксирует текущий результат раунда в логе.") },
            confirmButton = {
                Button(
                    onClick = {
                        showEarlyFinishDialog = false
                        onCompleteRound()
                    },
                ) {
                    Text("Завершить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEarlyFinishDialog = false }) {
                    Text("Отмена")
                }
            },
        )
    }

    when (state.stage) {
        ExperimentStage.RUNNING_TRAINING,
        ExperimentStage.RUNNING_ROUND,
        -> {
            val activeGame = state.activeGameUi
            if (activeGame != null) {
                val isTraining = state.stage == ExperimentStage.RUNNING_TRAINING
                val roundNumber = state.currentRoundIndex + 1
                val actionLabel = when {
                    isTraining && activeGame.game.finished -> "Завершить тренировку → Раунд 1/3"
                    isTraining -> "Завершить тренировку"
                    roundNumber >= ExperimentProtocol.ROUNDS_PER_BLOCK && activeGame.game.finished ->
                        "Анкета / Следующий блок"
                    activeGame.game.finished ->
                        "Перейти к раунду ${roundNumber + 1}/${ExperimentProtocol.ROUNDS_PER_BLOCK}"
                    else -> "Завершить раунд $roundNumber/${ExperimentProtocol.ROUNDS_PER_BLOCK}"
                }
                Column(modifier = modifier.fillMaxSize()) {
                    GameScreen(
                        state = activeGame,
                        onSwipeScan = onSwipeScan,
                        onCatch = onCatch,
                        onBanish = onBanish,
                        onCancel = onCancel,
                        onNewRound = onCompleteRound,
                        onBack = guardedBack,
                        showRestartAction = false,
                        cameraWarning = cameraWarning,
                        onRequestCamera = onRequestCamera,
                        modifier = Modifier.weight(1f),
                    )
                    if (activeGame.game.finished) {
                        Button(
                            onClick = onCompleteRound,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .heightIn(min = 52.dp),
                        ) {
                            Text(actionLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { showEarlyFinishDialog = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .heightIn(min = 48.dp),
                        ) {
                            Text(actionLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        ExperimentStage.SETUP -> ExperimentSetupView(
            state = state,
            onParticipantChange = onParticipantChange,
            onStartTraining = onStartTraining,
            onStartMeasuredRound = onStartMeasuredRound,
            onBack = guardedBack,
            modifier = modifier,
        )

        ExperimentStage.BLOCK_QUESTIONNAIRE -> ExperimentQuestionnaireView(
            state = state,
            onProceed = onProceedAfterQuestionnaire,
            onBack = guardedBack,
            modifier = modifier,
        )

        ExperimentStage.RESULTS -> ExperimentResultsView(
            state = state,
            onExportZip = onExportZip,
            onResetSession = onResetSession,
            onBack = guardedBack,
            modifier = modifier,
        )
    }
}

@Composable
private fun ExperimentSetupView(
    state: ExperimentUiState,
    onParticipantChange: (String) -> Unit,
    onStartTraining: () -> Unit,
    onStartMeasuredRound: () -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val block = state.currentBlock
    val locksParticipant = state.locksParticipant

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) {
            ScreenHeader(title = "Эксперимент", onBack = onBack)
        } else {
            Text(
                text = "Эксперимент",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
            )
        }
        Text(
            text = "Порядок по латинскому квадрату · 1 мин тренировка (сид ${ExperimentProtocol.TRAINING_SEED}) + 3×60 с задание.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )

        OutlinedTextField(
            value = state.participantInput,
            onValueChange = onParticipantChange,
            label = { Text("Код участника (P01–P12)") },
            enabled = !locksParticipant,
            isError = state.inputError != null,
            supportingText = state.inputError?.let { err -> { Text(err) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        if (block != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                InfoMetricCard(
                    value = "${block.position} / ${state.plan.blocks.size}",
                    label = "Позиция",
                    modifier = Modifier.weight(1f),
                )
                val seedRange = if (block.roundSeeds.size > 1) {
                    "${block.roundSeeds.first()}–${block.roundSeeds.last()}"
                } else {
                    block.seed.toString()
                }
                InfoMetricCard(
                    value = seedRange,
                    label = "Сиды раундов",
                    modifier = Modifier.weight(1f),
                )
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = colors.surfaceContainer,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = ExperimentController.conditionLabel(block.condition),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Ряд латинского квадрата ${state.plan.latinSquareRow} · ${block.condition.id}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        text = "Следующий шаг: ${state.phaseLabel}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = colors.primary,
                    )
                }
            }
        }

        if (state.loggedEventCount > 0) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = colors.surfaceContainerHigh,
            ) {
                Text(
                    text = "Записано событий в лог: ${state.loggedEventCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        if (state.currentPhase == BlockPhase.TRAINING) {
            Button(
                onClick = onStartTraining,
                enabled = state.inputError == null && block != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp),
            ) {
                Text("Начать тренировку (1 мин)", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = onStartMeasuredRound,
                enabled = state.inputError == null && block != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                val firstSeed = block?.roundSeeds?.firstOrNull() ?: 0L
                Text(
                    text = "Пропустить → Раунд 1/3 (сид $firstSeed)",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Button(
                onClick = onStartMeasuredRound,
                enabled = state.inputError == null && block != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp),
            ) {
                Text("Начать: ${state.phaseLabel}", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ExperimentQuestionnaireView(
    state: ExperimentUiState,
    onProceed: () -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val completed = state.lastCompletedBlockResult
    val hasNextBlock = state.currentBlock != null

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) {
            ScreenHeader(title = "Эксперимент", onBack = onBack)
        }
        Text(
            text = "Анкета / Следующий блок",
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onSurface,
        )
        Text(
            text = "Выдайте участнику анкету NASA-TLX до обсуждения результатов и перехода к следующему условию.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )

        if (completed != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = colors.surfaceContainer,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Блок ${completed.block.position} · ${ExperimentController.conditionLabel(completed.block.condition)}",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Суммарно за 3 раунда: счёт ${completed.score} · ошибки ${completed.errors} · пропуски ${completed.misses} · отмены ${completed.cancelled}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    completed.rounds.forEach { round ->
                        Text(
                            text = "Раунд ${round.roundIndex + 1}/3 (сид ${round.seed}): счёт ${round.score}, ошибки ${round.errors}, пропуски ${round.misses}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        Button(
            onClick = onProceed,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp),
        ) {
            Text(if (hasNextBlock) "Следующий блок" else "Перейти к итогам сессии")
        }
    }
}

@Composable
private fun ExperimentResultsView(
    state: ExperimentUiState,
    onExportZip: () -> Unit,
    onResetSession: () -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val totalScore = state.results.sumOf { it.score }
    val totalErrors = state.results.sumOf { it.errors }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) {
            ScreenHeader(title = "Итоги эксперимента", onBack = onBack)
        }
        Text(
            text = "Сессия завершена",
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onSurface,
        )
        Text(
            text = "${state.plan.participantId} · пройдены все ${state.results.size} блока · событий в логе: ${state.loggedEventCount}",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            InfoMetricCard(
                value = "${state.results.size} / ${state.plan.blocks.size}",
                label = "Блоки",
                modifier = Modifier.weight(1f),
            )
            InfoMetricCard(
                value = totalScore.toString(),
                label = "Успешно",
                modifier = Modifier.weight(1f),
            )
            InfoMetricCard(
                value = totalErrors.toString(),
                label = "Ошибки",
                modifier = Modifier.weight(1f),
            )
        }

        state.results.forEach { result ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = colors.surfaceContainer,
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "${result.block.position} · ${ExperimentController.conditionLabel(result.block.condition)} (сид ${result.block.seed})",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Счёт: ${result.score} · Ошибки: ${result.errors} · Пропуски: ${result.misses} · Отмены: ${result.cancelled}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }

        if (state.exportStatus != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = colors.surfaceContainerHigh,
            ) {
                Text(
                    text = state.exportStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        Button(
            onClick = onExportZip,
            enabled = state.canExport,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp),
        ) {
            Text("Экспортировать")
        }

        FilledTonalButton(
            onClick = onResetSession,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
        ) {
            Text("Новая сессия")
        }
    }
}

@Composable
private fun InfoMetricCard(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ExperimentScreenPreview() {
    val controller = remember { ExperimentController() }
    ShamanTheme(darkTheme = true) {
        Surface {
            ExperimentScreen(
                state = controller.uiState,
                onParticipantChange = {},
                onStartTraining = {},
                onStartMeasuredRound = {},
                onSwipeScan = {},
                onCatch = {},
                onBanish = {},
                onCancel = {},
                onCompleteRound = {},
                onProceedAfterQuestionnaire = {},
                onResetSession = {},
            )
        }
    }
}
