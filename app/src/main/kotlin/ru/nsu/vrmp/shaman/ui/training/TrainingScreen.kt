package ru.nsu.vrmp.shaman.ui.training

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import ru.nsu.vrmp.shaman.camera.HandCamera
import ru.nsu.vrmp.shaman.core.calibration.CalibrationProfile
import ru.nsu.vrmp.shaman.core.experiment.InputCondition
import ru.nsu.vrmp.shaman.core.recognition.Gesture
import ru.nsu.vrmp.shaman.feedback.AndroidFeedbackPlayer
import ru.nsu.vrmp.shaman.game.BannerTone
import ru.nsu.vrmp.shaman.sensors.AndroidImuStream
import ru.nsu.vrmp.shaman.settings.AppSettings
import ru.nsu.vrmp.shaman.settings.createRecognizer
import ru.nsu.vrmp.shaman.settings.inputModeChipLabel
import ru.nsu.vrmp.shaman.training.TrainingController
import ru.nsu.vrmp.shaman.training.TrainingUiState
import ru.nsu.vrmp.shaman.ui.components.ScreenHeader
import ru.nsu.vrmp.shaman.ui.theme.ShamanTheme

@Composable
fun TrainingRoute(
    lifecycle: Lifecycle? = null,
    settings: AppSettings = AppSettings(),
    calibrationProfile: CalibrationProfile? = null,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val imuStream = remember(context) { AndroidImuStream(context) }
    val feedbackPlayer = remember { AndroidFeedbackPlayer(context) }
    DisposableEffect(feedbackPlayer) {
        onDispose { feedbackPlayer.release() }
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
        cameraError = if (granted) null else "Нет доступа к камере — используйте кнопки или выдайте доступ"
    }

    val controller = remember(feedbackPlayer, settings, calibrationProfile) {
        TrainingController(
            recognizer = createRecognizer(settings.inputMode, settings, calibrationProfile),
            inputMode = settings.inputMode,
            feedbackPlayer = feedbackPlayer,
        )
    }

    val needsImu = settings.inputMode == InputCondition.THRESHOLD || settings.inputMode == InputCondition.DTW
    if (needsImu && lifecycle != null) {
        LaunchedEffect(lifecycle, controller) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val active = java.util.concurrent.atomic.AtomicBoolean(true)
                val listener: (ru.nsu.vrmp.shaman.core.input.ImuFrame) -> Unit = { frame ->
                    if (active.get()) {
                        mainExecutor.execute { if (active.get()) controller.onInputFrame(frame) }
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
    if (settings.inputMode == InputCondition.CAMERA && cameraGranted && lifecycleOwner != null) {
        DisposableEffect(lifecycleOwner, controller) {
            val camera = HandCamera(
                context = context,
                owner = lifecycleOwner,
                onPreview = { preview ->
                    cameraError = null
                    controller.onInputFrame(preview.result.frame)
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
        settings.inputMode != InputCondition.CAMERA -> null
        !cameraGranted -> "Для тренировки жестов камеры нужен доступ к камере"
        cameraError != null -> cameraError
        else -> null
    }

    TrainingScreen(
        state = controller.uiState,
        onPracticeGesture = controller::onTouchPractice,
        onRestart = controller::restart,
        onBack = onBack,
        cameraWarning = cameraWarning,
        onRequestCamera = if (settings.inputMode == InputCondition.CAMERA && !cameraGranted) {
            { requestCamera.launch(Manifest.permission.CAMERA) }
        } else {
            null
        },
        modifier = modifier,
    )
}

@Composable
fun TrainingScreen(
    state: TrainingUiState,
    onPracticeGesture: (Gesture) -> Unit,
    onRestart: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    cameraWarning: String? = null,
    onRequestCamera: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val training = state.training
    val currentGesture = training.currentGesture
    val currentStep = training.currentStep

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val headerTitle = "Тренировка · ${inputModeChipLabel(state.inputMode)}"
        if (onBack != null) {
            ScreenHeader(
                title = headerTitle,
                onBack = onBack,
                trailing = {
                    OutlinedButton(
                        onClick = onRestart,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("Сбросить")
                    }
                },
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = headerTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                OutlinedButton(
                    onClick = onRestart,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Сбросить")
                }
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

        if (training.allCompleted || currentGesture == null || currentStep == null) {
            TrainingSummaryCard(
                state = state,
                onRestart = onRestart,
            )
        } else {
            Text(
                text = "Команда ${training.currentIndex + 1} из ${training.steps.size}",
                style = MaterialTheme.typography.labelLarge,
                color = colors.primary,
            )
            Text(
                text = gestureTitle(currentGesture),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
            )
            Text(
                text = gestureHint(currentGesture, state.inputMode),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
            )

            GestureIllustrationCard(gesture = currentGesture, inputMode = state.inputMode)

            val progress = (currentStep.successCount.toFloat() / training.targetReps.toFloat()).coerceIn(0f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Успешные повторы · ${currentStep.successCount} из ${training.targetReps}",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Попыток: ${currentStep.attemptCount}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                LinearWavyProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            TrainingFeedbackBanner(state)

            if (state.inputMode == InputCondition.TOUCH) {
                Button(
                    onClick = { onPracticeGesture(currentGesture) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp),
                ) {
                    Text("Выполнить: ${gestureButtonLabel(currentGesture)}")
                }

                // Extra gesture buttons let the user test wrong-gesture feedback too.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Gesture.entries.filter { it != currentGesture }.forEach { other ->
                        FilledTonalButton(
                            onClick = { onPracticeGesture(other) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp),
                        ) {
                            Text(gestureButtonLabel(other))
                        }
                    }
                }
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = colors.primaryContainer,
                ) {
                    Text(
                        text = if (state.inputMode == InputCondition.CAMERA) {
                            "Камера слушает жесты руки — выполните показанный жест перед экраном"
                        } else {
                            "Датчики IMU активны — выполните показанный жест телефоном"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GestureIllustrationCard(gesture: Gesture, inputMode: InputCondition) {
    val colors = MaterialTheme.colorScheme
    val caption = gestureMotionCaption(gesture, inputMode)
    if (inputMode == InputCondition.TOUCH) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = colors.surfaceContainer,
        ) {
            Text(
                text = "Тач-режим: используйте кнопки команд ниже ($caption)",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
        }
        return
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Canvas(
                modifier = Modifier
                    .size(132.dp)
                    .semantics { contentDescription = caption },
            ) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val ringColor = colors.outline.copy(alpha = 0.4f)
                drawCircle(color = ringColor, radius = size.minDimension * 0.46f, style = Stroke(2.dp.toPx()))
                drawCircle(color = ringColor, radius = size.minDimension * 0.30f, style = Stroke(1.5.dp.toPx()))

                if (inputMode == InputCondition.CAMERA) {
                    // Stylized hand palm icon for camera gestures
                    val palmR = size.minDimension * 0.14f
                    drawCircle(color = colors.primary, radius = palmR, center = center, style = Stroke(2.5.dp.toPx()))
                    when (gesture) {
                        Gesture.CATCH -> {
                            // Inward arrows showing palm closing into fist
                            val d = size.minDimension * 0.32f
                            drawLine(colors.tertiary, Offset(center.x, center.y - d), Offset(center.x, center.y - palmR - 4.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
                            drawLine(colors.tertiary, Offset(center.x - d, center.y), Offset(center.x - palmR - 4.dp.toPx(), center.y), 3.dp.toPx(), StrokeCap.Round)
                            drawLine(colors.tertiary, Offset(center.x + d, center.y), Offset(center.x + palmR + 4.dp.toPx(), center.y), 3.dp.toPx(), StrokeCap.Round)
                        }
                        Gesture.BANISH -> drawCircleArrow(center, size.minDimension * 0.38f, colors.tertiary)
                        Gesture.CANCEL -> drawShakeWaves(center, colors.tertiary)
                    }
                } else {
                    // Phone outline for IMU gestures
                    val phoneW = size.width * 0.24f
                    val phoneH = size.height * 0.40f
                    drawRoundRect(
                        color = colors.primary,
                        topLeft = Offset(center.x - phoneW / 2f, center.y - phoneH / 2f + 10.dp.toPx()),
                        size = Size(phoneW, phoneH),
                        cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                        style = Stroke(width = 2.5.dp.toPx()),
                    )
                    when (gesture) {
                        Gesture.CATCH -> drawUpArrow(center, colors.tertiary)
                        Gesture.BANISH -> drawCircleArrow(center, size.minDimension * 0.38f, colors.tertiary)
                        Gesture.CANCEL -> drawShakeWaves(center, colors.tertiary)
                    }
                }
            }

            Text(
                text = caption,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawUpArrow(center: Offset, color: Color) {
    val startY = center.y + 4.dp.toPx()
    val endY = center.y - 46.dp.toPx()
    drawLine(
        color = color,
        start = Offset(center.x, startY),
        end = Offset(center.x, endY),
        strokeWidth = 3.dp.toPx(),
        cap = StrokeCap.Round,
    )
    val head = Path().apply {
        moveTo(center.x, endY - 4.dp.toPx())
        lineTo(center.x - 8.dp.toPx(), endY + 8.dp.toPx())
        lineTo(center.x + 8.dp.toPx(), endY + 8.dp.toPx())
        close()
    }
    drawPath(head, color = color)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCircleArrow(
    center: Offset,
    radius: Float,
    color: Color,
) {
    drawArc(
        color = color,
        startAngle = -70f,
        sweepAngle = 290f,
        useCenter = false,
        topLeft = Offset(center.x - radius, center.y - radius),
        size = Size(radius * 2f, radius * 2f),
        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawShakeWaves(center: Offset, color: Color) {
    val offset = 28.dp.toPx()
    drawLine(
        color = color,
        start = Offset(center.x - offset, center.y - 12.dp.toPx()),
        end = Offset(center.x - offset - 10.dp.toPx(), center.y + 12.dp.toPx()),
        strokeWidth = 3.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = Offset(center.x + offset, center.y - 12.dp.toPx()),
        end = Offset(center.x + offset + 10.dp.toPx(), center.y + 12.dp.toPx()),
        strokeWidth = 3.dp.toPx(),
        cap = StrokeCap.Round,
    )
}

@Composable
private fun TrainingFeedbackBanner(state: TrainingUiState) {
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
        label = "training_banner",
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
                Text(title, style = MaterialTheme.typography.titleSmall, color = content)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.88f))
            }
        }
    }
}

@Composable
private fun TrainingSummaryCard(
    state: TrainingUiState,
    onRestart: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Тренировка пройдена",
                style = MaterialTheme.typography.headlineSmall,
                color = colors.onSurface,
            )
            Text(
                text = "Всего попыток (скорость обучения): ${state.training.totalAttempts}",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            state.training.steps.forEach { step ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = colors.surfaceContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(gestureTitle(step.gesture), style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "${step.successCount}/${state.training.targetReps} · попыток: ${step.attemptCount}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
            Button(
                onClick = onRestart,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
            ) {
                Text("Пройти снова")
            }
        }
    }
}

private fun gestureTitle(gesture: Gesture): String = when (gesture) {
    Gesture.CATCH -> "Поймать духа"
    Gesture.BANISH -> "Изгнать духа"
    Gesture.CANCEL -> "Отменить команду"
}

private fun gestureButtonLabel(gesture: Gesture): String = when (gesture) {
    Gesture.CATCH -> "Поймать"
    Gesture.BANISH -> "Изгнать"
    Gesture.CANCEL -> "Отмена"
}

private fun gestureHint(gesture: Gesture, inputMode: InputCondition): String = when (inputMode) {
    InputCondition.CAMERA -> when (gesture) {
        Gesture.CATCH -> "Покажите открытую ладонь фронтальной камере и сожмите её в кулак."
        Gesture.BANISH -> "Опишите круг кончиком указательного пальца перед фронтальной камерой."
        Gesture.CANCEL -> "Помашите ладонью из стороны в сторону перед камерой."
    }
    InputCondition.TOUCH -> when (gesture) {
        Gesture.CATCH -> "Нажмите кнопку «Выполнить: Поймать» ниже."
        Gesture.BANISH -> "Нажмите кнопку «Выполнить: Изгнать» ниже."
        Gesture.CANCEL -> "Нажмите кнопку «Выполнить: Отмена» ниже."
    }
    InputCondition.THRESHOLD, InputCondition.DTW -> when (gesture) {
        Gesture.CATCH -> "Сделайте короткий резкий рывок телефоном вверх."
        Gesture.BANISH -> "Опишите круг телефоном перед собой."
        Gesture.CANCEL -> "Энергично встряхните телефон."
    }
}

private fun gestureMotionCaption(gesture: Gesture, inputMode: InputCondition): String = when (inputMode) {
    InputCondition.CAMERA -> when (gesture) {
        Gesture.CATCH -> "Ладонь → кулак перед камерой"
        Gesture.BANISH -> "Круг указательным пальцем"
        Gesture.CANCEL -> "Взмах ладонью"
    }
    InputCondition.TOUCH -> when (gesture) {
        Gesture.CATCH -> "Кнопка «Поймать»"
        Gesture.BANISH -> "Кнопка «Изгнать»"
        Gesture.CANCEL -> "Кнопка «Отмена»"
    }
    InputCondition.THRESHOLD, InputCondition.DTW -> when (gesture) {
        Gesture.CATCH -> "Рывок телефона вверх"
        Gesture.BANISH -> "Круг телефоном"
        Gesture.CANCEL -> "Встряхивание телефона"
    }
}

@Preview(showBackground = true)
@Composable
private fun TrainingScreenPreview() {
    val controller = remember { TrainingController() }
    ShamanTheme(darkTheme = true) {
        Surface {
            TrainingScreen(
                state = controller.uiState,
                onPracticeGesture = {},
                onRestart = {},
            )
        }
    }
}
