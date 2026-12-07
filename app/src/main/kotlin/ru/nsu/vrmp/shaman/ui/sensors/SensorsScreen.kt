package ru.nsu.vrmp.shaman.ui.sensors

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.math.Vec3
import ru.nsu.vrmp.shaman.sensors.AndroidImuStream
import ru.nsu.vrmp.shaman.sensors.ImuRateSnapshot
import ru.nsu.vrmp.shaman.sensors.ImuSamplingRate
import ru.nsu.vrmp.shaman.sensors.ImuSensorAvailability
import ru.nsu.vrmp.shaman.sensors.ImuSignalBuffer
import ru.nsu.vrmp.shaman.sensors.SensorsController
import ru.nsu.vrmp.shaman.sensors.SensorsUiState
import ru.nsu.vrmp.shaman.ui.components.ScreenHeader
import ru.nsu.vrmp.shaman.ui.theme.ShamanTheme
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

private const val UI_REFRESH_INTERVAL_MS = 33L
private const val MAX_RENDER_POINTS = 600

private data class SignalChannelSpec(
    val label: String,
    val color: Color,
    val latestValue: Double?,
    val extractor: (ImuFrame) -> Double,
)

@Composable
fun SensorsRoute(
    lifecycle: Lifecycle,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val appContext = LocalContext.current.applicationContext
    val stream = remember { AndroidImuStream(appContext) }
    val controller = remember(stream) { SensorsController(stream) }

    LaunchedEffect(lifecycle, controller) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            controller.start()
            try {
                awaitCancellation()
            } finally {
                controller.stop()
            }
        }
    }

    LaunchedEffect(lifecycle, controller, controller.uiState.isPaused) {
        if (!controller.uiState.isPaused) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(UI_REFRESH_INTERVAL_MS)
                    controller.refresh()
                }
            }
        }
    }

    SensorsScreen(
        state = controller.uiState,
        onSelectRate = controller::selectSamplingRate,
        onTogglePause = controller::togglePause,
        onClear = controller::clearCharts,
        onCalibrateZero = controller::calibrateZeroHeading,
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
fun SensorsScreen(
    state: SensorsUiState,
    onSelectRate: (ImuSamplingRate) -> Unit,
    onTogglePause: () -> Unit,
    onClear: () -> Unit,
    onCalibrateZero: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val rates = state.rates
    val latest = state.latestFrame

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) {
            ScreenHeader(
                title = "Сигналы IMU",
                onBack = onBack,
                trailing = {
                    OutlinedButton(
                        onClick = onClear,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("Сброс")
                    }
                },
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Сигналы IMU",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Синхронизация по SensorEvent.timestamp",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                OutlinedButton(
                    onClick = onClear,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Сброс")
                }
            }
        }

        SensorStatusBanner(state = state)

        SamplingControlRow(
            selectedRate = state.samplingRate,
            isPaused = state.isPaused,
            onSelectRate = onSelectRate,
            onTogglePause = onTogglePause,
        )

        RateSummaryGrid(rates = rates)

        SignalChartCard(
            title = "Линейное ускорение",
            unit = "м/с²",
            frames = state.frames,
            minHalfRange = 10.0,
            lockRange = false,
            channels = listOf(
                SignalChannelSpec("X", colors.error, latest?.linAcc?.x) { it.linAcc.x },
                SignalChannelSpec("Y", colors.tertiary, latest?.linAcc?.y) { it.linAcc.y },
                SignalChannelSpec("Z", colors.primary, latest?.linAcc?.z) { it.linAcc.z },
            ),
        )

        SignalChartCard(
            title = "Гироскоп",
            unit = "рад/с",
            frames = state.frames,
            minHalfRange = 5.0,
            lockRange = false,
            channels = listOf(
                SignalChannelSpec("X", colors.error, latest?.gyro?.x) { it.gyro.x },
                SignalChannelSpec("Y", colors.tertiary, latest?.gyro?.y) { it.gyro.y },
                SignalChannelSpec("Z", colors.primary, latest?.gyro?.z) { it.gyro.z },
            ),
        )

        SignalChartCard(
            title = "Ориентация (GAME_ROTATION_VECTOR)",
            unit = "quat",
            frames = state.frames,
            minHalfRange = 1.0,
            lockRange = true,
            channels = listOf(
                SignalChannelSpec("W", colors.secondary, latest?.rotation?.w) { it.rotation.w },
                SignalChannelSpec("X", colors.error, latest?.rotation?.x) { it.rotation.x },
                SignalChannelSpec("Y", colors.tertiary, latest?.rotation?.y) { it.rotation.y },
                SignalChannelSpec("Z", colors.primary, latest?.rotation?.z) { it.rotation.z },
            ),
            footerContent = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = String.format(Locale.US, "Азимут (HeadingTracker): %+.1f°", state.relativeYawDeg),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    FilledTonalButton(
                        onClick = onCalibrateZero,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("Ноль")
                    }
                }
            },
        )

        Spacer(modifier = Modifier.height(4.dp))
    }
}

@Composable
private fun SensorStatusBanner(state: SensorsUiState) {
    val colors = MaterialTheme.colorScheme
    val missing = buildList {
        if (!state.availability.hasLinearAcceleration) add("TYPE_LINEAR_ACCELERATION")
        if (!state.availability.hasGyroscope) add("TYPE_GYROSCOPE")
        if (!state.availability.hasGameRotationVector) add("TYPE_GAME_ROTATION_VECTOR")
    }

    val (container, content, title, subtitle) = when {
        missing.isNotEmpty() -> QuadBanner(
            container = colors.errorContainer,
            content = colors.onErrorContainer,
            title = "Не все датчики доступны",
            subtitle = "Отсутствуют: ${missing.joinToString(", ")}",
        )

        state.isPaused -> QuadBanner(
            container = colors.tertiaryContainer,
            content = colors.onTertiaryContainer,
            title = "Пауза",
            subtitle = "Графики заморожены для осмотра пиков",
        )

        state.isListening -> QuadBanner(
            container = colors.primaryContainer,
            content = colors.onPrimaryContainer,
            title = "Поток активен · ${state.samplingRate.labelRu}",
            subtitle = "Кадров ImuFrame: ${state.rates.syncedFrameCount}",
        )

        else -> QuadBanner(
            container = colors.surfaceContainerHigh,
            content = colors.onSurfaceVariant,
            title = "Поток остановлен",
            subtitle = "Ожидание подписки на датчики",
        )
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = container,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = content)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.9f))
        }
    }
}

private data class QuadBanner(
    val container: Color,
    val content: Color,
    val title: String,
    val subtitle: String,
)

@Composable
private fun SamplingControlRow(
    selectedRate: ImuSamplingRate,
    isPaused: Boolean,
    onSelectRate: (ImuSamplingRate) -> Unit,
    onTogglePause: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val colors = MaterialTheme.colorScheme
        ImuSamplingRate.entries.forEach { preset ->
            val selected = selectedRate == preset
            val label = if (preset == ImuSamplingRate.GAME) "GAME" else "FASTEST"
            if (selected) {
                FilledTonalButton(
                    onClick = { onSelectRate(preset) },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colors.secondaryContainer,
                        contentColor = colors.onSecondaryContainer,
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text("✓ $label", maxLines = 1)
                }
            } else {
                OutlinedButton(
                    onClick = { onSelectRate(preset) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text(label, maxLines = 1)
                }
            }
        }
        FilledTonalButton(
            onClick = onTogglePause,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp),
        ) {
            Text(if (isPaused) "Продолжить" else "Пауза", maxLines = 1)
        }
    }
}

@Composable
private fun RateSummaryGrid(rates: ImuRateSnapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val periodText = rates.syncedPeriodMs?.let { String.format(Locale.US, "%.1f мс", it) } ?: "—"
            RateMetricCard(
                title = "ImuFrame (синхр.)",
                hz = rates.syncedHz,
                detail = "$periodText · ${rates.syncedFrameCount} кадр.",
                highlighted = true,
                modifier = Modifier.weight(1f),
            )
            RateMetricCard(
                title = "Линейн. ускорение",
                hz = rates.linearAccHz,
                detail = "${rates.linearAccCount} соб.",
                highlighted = false,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RateMetricCard(
                title = "Гироскоп",
                hz = rates.gyroHz,
                detail = "${rates.gyroCount} соб.",
                highlighted = false,
                modifier = Modifier.weight(1f),
            )
            RateMetricCard(
                title = "Вектор ориентации",
                hz = rates.rotationHz,
                detail = "${rates.rotationCount} соб.",
                highlighted = false,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun RateMetricCard(
    title: String,
    hz: Double?,
    detail: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = if (highlighted) colors.surfaceContainerHigh else colors.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                text = formatHz(hz),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (highlighted) colors.primary else colors.onSurface,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SignalChartCard(
    title: String,
    unit: String,
    frames: List<ImuFrame>,
    minHalfRange: Double,
    lockRange: Boolean,
    channels: List<SignalChannelSpec>,
    footerContent: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val halfRange = remember(frames, minHalfRange, lockRange, channels) {
        computeHalfRange(frames, minHalfRange, lockRange, channels)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "$title · $unit",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                )
                Text(
                    text = String.format(Locale.US, "±%.1f", halfRange),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                channels.forEach { ch ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(ch.color),
                        )
                        val formatted = ch.latestValue?.let { String.format(Locale.US, "%.2f", it) } ?: "—"
                        Text(
                            text = "${ch.label}:$formatted",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }

            val gridColor = colors.outline.copy(alpha = 0.25f)
            val zeroColor = colors.outline.copy(alpha = 0.6f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(colors.surfaceContainerHigh.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = "График $title ($unit)" },
                ) {
                    drawGrid(gridColor = gridColor, zeroColor = zeroColor)
                    if (frames.isNotEmpty()) {
                        drawWaveforms(
                            frames = frames,
                            channels = channels,
                            halfRange = halfRange,
                            windowNanos = ImuSignalBuffer.DEFAULT_WINDOW_NANOS,
                        )
                    }
                }
                if (frames.isEmpty()) {
                    Text(
                        text = "Ожидание кадров IMU…",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("-4 с", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text("-2 с", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text("0 с", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }

            footerContent?.invoke()
        }
    }
}

private fun DrawScope.drawGrid(gridColor: Color, zeroColor: Color) {
    val midY = size.height / 2f
    val padY = size.height * 0.06f
    val usableHalf = midY - padY

    // Horizontal reference lines: +1, +0.5, 0, -0.5, -1
    listOf(-1f, -0.5f, 0.5f, 1f).forEach { factor ->
        val y = midY - factor * usableHalf
        drawLine(
            color = gridColor,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = 1.dp.toPx(),
        )
    }
    drawLine(
        color = zeroColor,
        start = Offset(0f, midY),
        end = Offset(size.width, midY),
        strokeWidth = 1.2.dp.toPx(),
    )

    // Vertical 1-second grid markers across the 4-second window
    for (i in 1..3) {
        val x = size.width * (i / 4f)
        drawLine(
            color = gridColor,
            start = Offset(x, 0f),
            end = Offset(x, size.height),
            strokeWidth = 1.dp.toPx(),
        )
    }
}

private fun DrawScope.drawWaveforms(
    frames: List<ImuFrame>,
    channels: List<SignalChannelSpec>,
    halfRange: Double,
    windowNanos: Long,
) {
    val latestT = frames.last().tNanos
    val startT = latestT - windowNanos
    val midY = size.height / 2f
    val usableHalf = (size.height / 2f) - size.height * 0.06f
    val stride = if (frames.size > MAX_RENDER_POINTS) frames.size / MAX_RENDER_POINTS else 1
    val strokeWidth = 2.dp.toPx()

    channels.forEach { ch ->
        if (frames.size == 1) {
            val y = mapY(ch.extractor(frames[0]), halfRange, midY, usableHalf)
            drawCircle(color = ch.color, radius = 3.dp.toPx(), center = Offset(size.width, y))
            return@forEach
        }

        val path = Path()
        var started = false
        var idx = 0
        while (idx < frames.size) {
            val frame = frames[idx]
            val x = mapX(frame.tNanos, startT, windowNanos, size.width)
            val y = mapY(ch.extractor(frame), halfRange, midY, usableHalf)
            if (!started) {
                path.moveTo(x, y)
                started = true
            } else {
                path.lineTo(x, y)
            }
            if (idx == frames.lastIndex) break
            idx = (idx + stride).coerceAtMost(frames.lastIndex)
        }
        drawPath(
            path = path,
            color = ch.color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

private fun mapX(tNanos: Long, startT: Long, windowNanos: Long, width: Float): Float {
    val ratio = ((tNanos - startT).toDouble() / windowNanos.toDouble()).toFloat().coerceIn(0f, 1f)
    return ratio * width
}

private fun mapY(value: Double, halfRange: Double, midY: Float, usableHalf: Float): Float {
    val norm = (value / halfRange).coerceIn(-1.0, 1.0).toFloat()
    return midY - norm * usableHalf
}

private fun computeHalfRange(
    frames: List<ImuFrame>,
    minHalfRange: Double,
    lockRange: Boolean,
    channels: List<SignalChannelSpec>,
): Double {
    if (lockRange || frames.isEmpty()) return minHalfRange
    var peak = minHalfRange
    for (frame in frames) {
        for (ch in channels) {
            val v = abs(ch.extractor(frame))
            if (v.isFinite() && v > peak) {
                peak = v
            }
        }
    }
    return if (peak <= minHalfRange) minHalfRange else ceil((peak * 1.15) / 5.0) * 5.0
}

private fun formatHz(hz: Double?): String =
    hz?.let { String.format(Locale.US, "%.1f Гц", it) } ?: "—"

@Preview(showBackground = true)
@Composable
private fun SensorsScreenPreview() {
    val previewFrames = List(120) { i ->
        val tSec = i / 30.0
        val tNanos = (tSec * 1_000_000_000.0).toLong()
        ImuFrame(
            tNanos = tNanos,
            linAcc = Vec3(1.8 * sin(tSec * 4.0), 6.5 * sin(tSec * 2.5), 1.2 * cos(tSec * 3.0)),
            gyro = Vec3(0.8 * cos(tSec * 2.0), 0.5 * sin(tSec * 1.5), 3.1 * sin(tSec * 3.0)),
            rotation = Quat.fromAxisAngle(Vec3.UNIT_Z, 0.8 * sin(tSec)),
        )
    }
    val previewState = SensorsUiState(
        frames = previewFrames,
        rates = ImuRateSnapshot(
            syncedHz = 100.0,
            syncedPeriodMs = 10.0,
            linearAccHz = 100.0,
            gyroHz = 200.0,
            rotationHz = 100.0,
            syncedFrameCount = 1200L,
            linearAccCount = 1200L,
            gyroCount = 2400L,
            rotationCount = 1200L,
        ),
        latestFrame = previewFrames.last(),
        relativeYawDeg = 24.5,
        availability = ImuSensorAvailability(true, true, true),
        samplingRate = ImuSamplingRate.GAME,
        isPaused = false,
        isListening = true,
    )
    ShamanTheme(darkTheme = true) {
        Surface {
            SensorsScreen(
                state = previewState,
                onSelectRate = {},
                onTogglePause = {},
                onClear = {},
                onCalibrateZero = {},
            )
        }
    }
}
