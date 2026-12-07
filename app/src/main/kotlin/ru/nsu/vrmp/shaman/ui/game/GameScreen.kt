package ru.nsu.vrmp.shaman.ui.game

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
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
import ru.nsu.vrmp.shaman.core.experiment.InputCondition
import ru.nsu.vrmp.shaman.core.game.GameConfig
import ru.nsu.vrmp.shaman.core.game.SpiritType
import ru.nsu.vrmp.shaman.core.game.TrapType
import ru.nsu.vrmp.shaman.core.recognition.Gesture
import ru.nsu.vrmp.shaman.feedback.AndroidFeedbackPlayer
import ru.nsu.vrmp.shaman.game.BannerTone
import ru.nsu.vrmp.shaman.game.DebugTelemetry
import ru.nsu.vrmp.shaman.game.GameController
import ru.nsu.vrmp.shaman.game.GameUiState
import ru.nsu.vrmp.shaman.sensors.AndroidFogMicrophone
import ru.nsu.vrmp.shaman.sensors.AndroidGameSensors
import ru.nsu.vrmp.shaman.sensors.AndroidImuStream
import ru.nsu.vrmp.shaman.settings.AppSettings
import ru.nsu.vrmp.shaman.settings.inputModeChipLabel
import ru.nsu.vrmp.shaman.ui.components.ScreenHeader
import ru.nsu.vrmp.shaman.ui.theme.ShamanTheme
import java.util.Locale

@Composable
internal fun GameRoute(
    lifecycle: Lifecycle,
    setVolumeHandler: ((() -> Boolean)?) -> Unit,
    settings: AppSettings = AppSettings(),
    calibrationProfile: CalibrationProfile? = null,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val sensors = remember(context) { AndroidGameSensors(context) }
    val imuStream = remember(context) { AndroidImuStream(context) }
    val hasMicrophone = remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) }
    var microphoneGranted by remember { mutableStateOf(AndroidFogMicrophone.hasPermission(context)) }
    val requestMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        microphoneGranted = it
    }
    var cameraGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var cameraError by remember { mutableStateOf<String?>(null) }
    val requestCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraGranted = granted
        cameraError = if (granted) null else "Нет доступа к камере — жесты руки недоступны"
    }
    val feedbackPlayer = remember(context) { AndroidFeedbackPlayer(context) }
    DisposableEffect(feedbackPlayer) {
        onDispose { feedbackPlayer.release() }
    }

    val controller = remember(feedbackPlayer, sensors, settings, calibrationProfile) {
        val config = GameConfig()
        GameController(
            feedbackPlayer = feedbackPlayer,
            config = if (sensors.hasProximitySensor) config else config.copy(attackDelayNanos = Long.MAX_VALUE),
            inputMode = settings.inputMode,
            settings = settings,
            calibrationProfile = calibrationProfile,
        )
    }
    val state = controller.uiState
    val game = state.game

    LaunchedEffect(lifecycle, controller, settings.inputMode) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            microphoneGranted = AndroidFogMicrophone.hasPermission(context)
            cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            val subscription = sensors.subscribe(controller::onProximityChanged, controller::onChargerConnected)
            setVolumeHandler(controller::onVolumePressed)
            val active = java.util.concurrent.atomic.AtomicBoolean(true)
            val imuListener: (ru.nsu.vrmp.shaman.core.input.ImuFrame) -> Unit = { frame ->
                if (active.get()) {
                    mainExecutor.execute { if (active.get()) controller.onImuFrame(frame) }
                }
            }
            val needsImu = settings.inputMode != InputCondition.TOUCH
            if (needsImu) {
                imuStream.addListener(imuListener)
                imuStream.start()
            }
            try {
                awaitCancellation()
            } finally {
                active.set(false)
                setVolumeHandler(null)
                subscription.close()
                if (needsImu) {
                    imuStream.removeListener(imuListener)
                    imuStream.stop()
                }
                controller.onProximityChanged(false)
            }
        }
    }

    val lifecycleOwner = LocalView.current.findViewTreeLifecycleOwner()
    if (settings.inputMode == InputCondition.CAMERA && cameraGranted && lifecycleOwner != null) {
        DisposableEffect(lifecycleOwner, controller) {
            val camera = HandCamera(
                context = context,
                owner = lifecycleOwner,
                onPreview = { preview ->
                    cameraError = null
                    controller.onHandFrame(preview.result.frame)
                },
                onError = {
                    cameraError = "Ошибка фронтальной камеры или MediaPipe"
                },
            )
            camera.start()
            onDispose { camera.close() }
        }
    }

    LaunchedEffect(lifecycle, game.roundStartedAtNanos, game.finished) {
        if (!game.finished) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (!controller.uiState.game.finished) {
                    controller.tick()
                    delay(50L)
                }
            }
        }
    }

    if (hasMicrophone && microphoneGranted && game.fogActive && !game.finished) {
        LaunchedEffect(lifecycle, game.roundStartedAtNanos) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (controller.uiState.game.fogActive && AndroidFogMicrophone.awaitBreath(context)) {
                    controller.onBreathDetected(game.roundStartedAtNanos)
                }
            }
        }
    }

    val cameraWarning = when {
        settings.inputMode != InputCondition.CAMERA -> null
        !cameraGranted -> "Для режима «Камера» нужен доступ к фронтальной камере"
        cameraError != null -> cameraError
        else -> null
    }

    GameScreen(
        state = state,
        onSwipeScan = controller::onSwipeScan,
        onCatch = { controller.onGestureButton(Gesture.CATCH) },
        onBanish = { controller.onGestureButton(Gesture.BANISH) },
        onCancel = { controller.onGestureButton(Gesture.CANCEL) },
        onNewRound = controller::startNewRound,
        onBack = onBack,
        microphoneEnabled = hasMicrophone && microphoneGranted,
        onEnableMicrophone = if (hasMicrophone && !microphoneGranted) {
            { requestMicrophone.launch(Manifest.permission.RECORD_AUDIO) }
        } else {
            null
        },
        cameraWarning = cameraWarning,
        onRequestCamera = if (settings.inputMode == InputCondition.CAMERA && !cameraGranted) {
            { requestCamera.launch(Manifest.permission.CAMERA) }
        } else {
            null
        },
    )
}

@Composable
fun GameScreen(
    state: GameUiState,
    onSwipeScan: (Double) -> Unit,
    onCatch: () -> Unit,
    onBanish: () -> Unit,
    onCancel: () -> Unit,
    onNewRound: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    showRestartAction: Boolean = true,
    microphoneEnabled: Boolean = false,
    onEnableMicrophone: (() -> Unit)? = null,
    cameraWarning: String? = null,
    onRequestCamera: (() -> Unit)? = null,
) {
    val game = state.game
    val colors = MaterialTheme.colorScheme
    val totalRoundNanos = 60_000_000_000L
    val timeProgress = (game.remainingNanos.toFloat() / totalRoundNanos.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header
        val roundLabel = if (state.roundNumber == 0) "Тренировка" else "Раунд ${state.roundNumber}"
        val titleText = "$roundLabel · ${inputModeChipLabel(state.inputMode)}"
        val restartButton: (@Composable () -> Unit)? = if (showRestartAction) {
            {
                OutlinedButton(
                    onClick = onNewRound,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Заново")
                }
            }
        } else {
            null
        }
        if (onBack != null) {
            ScreenHeader(
                title = titleText,
                onBack = onBack,
                trailing = restartButton,
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                restartButton?.invoke()
            }
        }

        if (cameraWarning != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = colors.errorContainer,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = cameraWarning,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    if (onRequestCamera != null) {
                        FilledTonalButton(
                            onClick = onRequestCamera,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("Разрешить")
                        }
                    }
                }
            }
        }

        // HUD metrics row: Timer / Lives / Score
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HudMetricCard(
                value = formatTimer(game.remainingNanos),
                label = "До конца",
                modifier = Modifier.weight(1f),
            )
            HudMetricCard(
                value = game.lives.toString(),
                label = "Жизни",
                modifier = Modifier.weight(1f),
            )
            HudMetricCard(
                value = game.score.toString(),
                label = "Счёт",
                modifier = Modifier.weight(1f),
            )
        }

        LinearWavyProgressIndicator(
            progress = { timeProgress },
            modifier = Modifier.fillMaxWidth(),
        )

        if (!game.experimentMode && !game.finished) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colors.surfaceContainerHigh,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "Ловушка: ${trapName(game.activeTrap)} (громк. ±)",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colors.surfaceContainerHigh,
                ) {
                    Text(
                        text = "Мана ${game.mana}/${game.maxMana}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            if (game.pendingAttack != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = colors.errorContainer,
                ) {
                    Text(
                        text = "Атака злого духа! Накройте датчик приближения ладонью (1.5 с)",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            } else if (game.isHidden) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = colors.primaryContainer,
                ) {
                    Text(
                        text = "Вы спрятались от атаки",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }

            if (game.fogActive) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = colors.tertiaryContainer,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (microphoneEnabled) {
                                "Туман сузил конус — дуньте в микрофон"
                            } else {
                                "Туман сузил конус — разрешите микрофон, чтобы рассеять его"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onTertiaryContainer,
                        )
                        if (onEnableMicrophone != null) {
                            FilledTonalButton(
                                onClick = onEnableMicrophone,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                            ) {
                                Text("Разрешить микрофон")
                            }
                        }
                    }
                }
            }
        }

        if (state.inputMode == InputCondition.CAMERA && !game.finished) {
            val handVisible = state.debugTelemetry.handPresent == true
            Surface(
                shape = MaterialTheme.shapes.small,
                color = if (handVisible) colors.primaryContainer else colors.surfaceContainerHigh,
            ) {
                Text(
                    text = if (handVisible) "Камера: кисть в кадре" else "Камера: покажите ладонь",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (handVisible) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        // Radar arc (only spirits inside cone)
        RadarArcCard(
            gameState = game,
            onSwipeScan = onSwipeScan,
            swipeEnabled = state.inputMode == InputCondition.TOUCH,
            hint = if (state.inputMode == InputCondition.TOUCH) {
                "Свайп влево или вправо вращает сканер"
            } else {
                "Поворачивайте телефон для сканирования"
            },
        )

        // Legend / visible target hint without leaking hidden spirits
        val targetHint = when (val first = game.visibleSpirits.firstOrNull()) {
            null -> "В конусе пусто"
            else -> when (first.spirit.type) {
                SpiritType.WANDERING -> if (game.experimentMode) {
                    "В луче: Блуждающий дух — Поймать"
                } else {
                    "В луче: Блуждающий дух · ловушка ${trapName(first.spirit.trapType)}"
                }
                SpiritType.EVIL -> "В луче: Злой дух — Изгнать"
            }
        }
        Text(
            text = targetHint,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )

        // Command feedback & undo window banner
        CommandBanner(state = state)

        if (state.debugOverlayEnabled) {
            DebugOverlayCard(
                inputMode = state.inputMode,
                arbiterPhase = state.arbiter.phase.name,
                telemetry = state.debugTelemetry,
            )
        }

        if (game.finished) {
            RoundSummaryCard(
                score = game.score,
                errors = game.errors,
                misses = game.misses,
                cancelled = game.cancelledCount,
                mana = if (game.experimentMode) null else game.mana,
                maxMana = game.maxMana,
                onNewRound = onNewRound,
            )
        } else if (state.inputMode == InputCondition.TOUCH) {
            // Touch controls routed through TouchRecognizer -> CommandArbiter -> GameEngine
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onCatch,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 54.dp),
                ) {
                    Text("Поймать")
                }
                FilledTonalButton(
                    onClick = onBanish,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 54.dp),
                ) {
                    Text("Изгнать")
                }
            }

            val undoLabel = if (state.arbiter.canCancel) {
                val secs = (state.arbiter.undoRemainingNanos / 1_000_000_000.0)
                String.format(Locale.US, "Отмена (%.1f с)", secs)
            } else {
                "Отмена"
            }
            OutlinedButton(
                onClick = onCancel,
                enabled = state.arbiter.canCancel,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
            ) {
                Text(undoLabel)
            }
        } else if (state.arbiter.canCancel) {
            val secs = (state.arbiter.undoRemainingNanos / 1_000_000_000.0)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = colors.primaryContainer,
            ) {
                Text(
                    text = String.format(
                        Locale.US,
                        "Окно отмены: %.1f с · %s",
                        secs,
                        if (state.inputMode == InputCondition.CAMERA) "взмах ладонью" else "встряхните телефон",
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
    }
}

@Composable
private fun DebugOverlayCard(
    inputMode: InputCondition,
    arbiterPhase: String,
    telemetry: DebugTelemetry,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val acc = telemetry.linAccNorm?.let { String.format(Locale.US, "%.2f", it) } ?: "—"
            val gyro = telemetry.gyroNorm?.let { String.format(Locale.US, "%.2f", it) } ?: "—"
            val hand = when (telemetry.handPresent) {
                true -> "да"
                false -> "нет"
                null -> "—"
            }
            Text(
                text = "DEBUG · ${inputMode.name} · Арбитр: $arbiterPhase · Yaw: ${String.format(Locale.US, "%.0f°", telemetry.yawDeg)}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.primary,
            )
            Text(
                text = "|acc|=$acc м/с² · |gyro|=$gyro рад/с · рука=$hand · ${telemetry.lastEventText}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HudMetricCard(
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
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CommandBanner(state: GameUiState) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (state.bannerTone) {
        BannerTone.SUCCESS -> colors.tertiaryContainer to colors.onTertiaryContainer
        BannerTone.WARNING -> colors.primaryContainer to colors.onPrimaryContainer
        BannerTone.ERROR -> colors.errorContainer to colors.onErrorContainer
        BannerTone.NEUTRAL -> colors.surfaceContainerHigh to colors.onSurfaceVariant
    }

    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = Triple(state.bannerTitle, state.bannerSubtitle, state.bannerTone),
        transitionSpec = {
            fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
        },
        label = "command_banner",
    ) { (title, subtitle, _) ->
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = container,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = content,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = content.copy(alpha = 0.88f),
                )
            }
        }
    }
}

@Composable
private fun RoundSummaryCard(
    score: Int,
    errors: Int,
    misses: Int,
    cancelled: Int,
    mana: Int?,
    maxMana: Int,
    onNewRound: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Раунд завершён",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Счёт: $score · Ошибки: $errors · Пропуски: $misses · Отмены: $cancelled",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (mana != null) {
                Text("Мана: $mana/$maxMana", style = MaterialTheme.typography.bodyMedium)
                if (mana < maxMana) {
                    Text("Подключите зарядку, чтобы пополнить ману у алтаря")
                }
            }
            Button(
                onClick = onNewRound,
                colors = ButtonDefaults.buttonColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
            ) {
                Text("Новый раунд")
            }
        }
    }
}

private fun trapName(trap: TrapType): String = when (trap) {
    TrapType.AMBER -> "Янтарная"
    TrapType.AZURE -> "Лазурная"
}

private fun formatTimer(nanos: Long): String {
    val totalSeconds = ((nanos + 999_999_999L) / 1_000_000_000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}

@Preview(showBackground = true)
@Composable
private fun GameScreenPreview() {
    var fakeTime = 1_000_000_000L
    val controller = remember { GameController(clockNanos = { fakeTime }) }
    ShamanTheme(darkTheme = true) {
        Surface {
            GameScreen(
                state = controller.uiState,
                onSwipeScan = {},
                onCatch = {},
                onBanish = {},
                onCancel = {},
                onNewRound = {},
            )
        }
    }
}
