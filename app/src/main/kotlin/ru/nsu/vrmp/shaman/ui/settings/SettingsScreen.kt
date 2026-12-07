package ru.nsu.vrmp.shaman.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import ru.nsu.vrmp.shaman.core.experiment.InputCondition
import ru.nsu.vrmp.shaman.settings.AppSettings
import ru.nsu.vrmp.shaman.settings.inputModeLabel
import ru.nsu.vrmp.shaman.ui.components.ScreenHeader
import ru.nsu.vrmp.shaman.ui.theme.ShamanTheme
import java.util.Locale

/**
 * Recognizer settings screen following Material 3 Expressive guidelines:
 * instant auto-save (no lost edits on Back/Sensors), 2x2 non-clipping selector grid,
 * mode-relevant parameters, and full-row accessible toggleable switch.
 */
@Composable
fun SettingsScreen(
    initialSettings: AppSettings,
    onSave: (AppSettings) -> Unit,
    onOpenSensors: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var current by remember(initialSettings) { mutableStateOf(initialSettings) }

    fun updateSettings(next: AppSettings) {
        current = next
        onSave(next)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenHeader(title = "Настройки", onBack = onBack)

        Text(
            text = "Способ управления",
            style = MaterialTheme.typography.titleSmall,
            color = colors.primary,
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            InputCondition.entries.chunked(2).forEach { rowModes ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowModes.forEach { mode ->
                        val selected = current.inputMode == mode
                        val padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        if (selected) {
                            FilledTonalButton(
                                onClick = { updateSettings(current.copy(inputMode = mode)) },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = colors.secondaryContainer,
                                    contentColor = colors.onSecondaryContainer,
                                ),
                                contentPadding = padding,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text(
                                    text = "✓ ${inputModeLabel(mode)}",
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = { updateSettings(current.copy(inputMode = mode)) },
                                contentPadding = padding,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text(
                                    text = inputModeLabel(mode),
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = "Параметры распознавателя",
            style = MaterialTheme.typography.titleSmall,
            color = colors.primary,
        )

        when (current.inputMode) {
            InputCondition.THRESHOLD -> {
                SliderCard(
                    title = "Порог рывка вверх",
                    valueLabel = String.format(Locale.US, "%.1f м/с²", current.flickStartThreshold),
                    value = current.flickStartThreshold.toFloat(),
                    valueRange = AppSettings.MIN_FLICK_THRESHOLD.toFloat()..AppSettings.MAX_FLICK_THRESHOLD.toFloat(),
                    onValueChange = { updateSettings(current.copy(flickStartThreshold = it.toDouble())) },
                )
                SliderCard(
                    title = "Угол круга изгнания",
                    valueLabel = String.format(Locale.US, "%.0f°", current.banishAngleDeg),
                    value = current.banishAngleDeg.toFloat(),
                    valueRange = AppSettings.MIN_BANISH_ANGLE_DEG.toFloat()..AppSettings.MAX_BANISH_ANGLE_DEG.toFloat(),
                    onValueChange = { updateSettings(current.copy(banishAngleDeg = it.toDouble())) },
                )
            }

            InputCondition.DTW -> {
                SliderCard(
                    title = "Порог расстояния DTW",
                    valueLabel = String.format(Locale.US, "%.2f", current.dtwRejectThreshold),
                    value = current.dtwRejectThreshold.toFloat(),
                    valueRange = AppSettings.MIN_DTW_THRESHOLD.toFloat()..AppSettings.MAX_DTW_THRESHOLD.toFloat(),
                    onValueChange = { updateSettings(current.copy(dtwRejectThreshold = it.toDouble())) },
                )
            }

            InputCondition.TOUCH -> {
                ModeInfoCard("В тач-режиме параметры IMU не используются. Свайп вращает радар, кнопки выполняют команды.")
            }

            InputCondition.CAMERA -> {
                ModeInfoCard("Фронтальная камера распознаёт кулак, круг указательным пальцем и взмах. Пороги откалиброваны под MediaPipe.")
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .toggleable(
                    value = current.debugOverlayEnabled,
                    role = Role.Switch,
                    onValueChange = { updateSettings(current.copy(debugOverlayEnabled = it)) },
                ),
            shape = MaterialTheme.shapes.medium,
            color = colors.surfaceContainer,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Отладочный оверлей сигналов",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Показывать IMU, кисть и состояние арбитра в игре",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = current.debugOverlayEnabled,
                    onCheckedChange = null,
                )
            }
        }

        Text(
            text = "Изменения сохраняются автоматически · активен режим «${inputModeLabel(current.inputMode)}»",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )

        FilledTonalButton(
            onClick = onOpenSensors,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
        ) {
            Text("Проверить датчики (IMU)")
        }
    }
}

@Composable
private fun ModeInfoCard(text: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun SliderCard(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                )
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.primary,
                )
            }
            @Suppress("DEPRECATION")
            Slider(
                value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                onValueChange = onValueChange,
                valueRange = valueRange,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    ShamanTheme(darkTheme = true) {
        Surface {
            SettingsScreen(
                initialSettings = AppSettings(inputMode = InputCondition.THRESHOLD, debugOverlayEnabled = true),
                onSave = {},
                onOpenSensors = {},
                onBack = {},
            )
        }
    }
}
